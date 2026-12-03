package app.netlify.ringiva.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.netlify.ringiva.BuildConfig
import app.netlify.ringiva.audio.AudioProcessingManager
import app.netlify.ringiva.audio.AudioRouteManager
import app.netlify.ringiva.audio.RingtonePlayer
import app.netlify.ringiva.data.DialSearch
import app.netlify.ringiva.data.RingivaDatabase
import app.netlify.ringiva.data.entity.*
import app.netlify.ringiva.data.preferences.*
import app.netlify.ringiva.data.security.KeystoreHelper
import app.netlify.ringiva.service.VoipCallService
import app.netlify.ringiva.sip.*
import app.netlify.ringiva.update.UpdateChecker
import app.netlify.ringiva.update.UpdateDownloadState
import app.netlify.ringiva.update.UpdateInstaller
import app.netlify.ringiva.update.UpdatePrompt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RingivaViewModel(application: Application) : AndroidViewModel(application) {

    private val db = RingivaDatabase.getInstance(application)
    val preferences = RingivaPreferences(application)
    val sipEngine = SipEngine.getInstance(application)
    val audioProcessing = AudioProcessingManager(application, preferences)
    val audioRoute = AudioRouteManager(application)
    private val ringtonePlayer = RingtonePlayer(application)

    // Data Flows
    val accounts = db.sipAccountDao().getAllAccountsFlow().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    val activeAccount = accounts.map { list ->
        list.find { it.isDefault } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val contacts = db.contactDao().getAllContactsFlow().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    val favorites = db.contactDao().getFavoritesFlow().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    val callHistory = db.callRecordDao().getAllCallsFlow().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    val recordings = db.callRecordingDao().getAllRecordingsFlow().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    val blockedNumbers = db.blockedNumberDao().getAllBlockedFlow().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    // Active & Incoming Calls
    val activeCall = sipEngine.activeCall
    val incomingCall = sipEngine.incomingCall

    // Preferences Flows
    val dialPadConfig = preferences.dialPadConfig
    val callerIdConfig = preferences.callerIdConfig
    val callScreenConfig = preferences.callScreenConfig
    val dndConfig = preferences.dndConfig
    // FIX (1.1.19): per-notification ON/OFF switches.
    val notificationConfig = preferences.notificationConfig
    val recordingConfig = preferences.recordingConfig
    val themeConfig = preferences.themeConfig
    val selectedCountry = preferences.selectedCountry

    val callerIdResolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(application)

    // Codecs — the list is the codecs the PJSIP engine actually reports
    // (SipEngine.getEngineCodecs), not the static catalogue. The static list
    // below is only the pre-engine placeholder, with the persisted
    // disabled state applied.
    private val _codecs = MutableStateFlow(
        CodecRegistry.getDefaultCodecs().map {
            it.copy(isEnabled = !preferences.getDisabledCodecIds().contains(it.id))
        }
    )
    val codecs: StateFlow<List<SipCodec>> = _codecs.asStateFlow()

    /** Re-reads the codec list from the engine (drops any toggle the engine cannot apply). */
    fun refreshCodecsFromEngine() {
        viewModelScope.launch(Dispatchers.IO) {
            val real = try { sipEngine.getEngineCodecs() } catch (_: Throwable) { null }
            if (real != null) _codecs.value = real
        }
    }

    // Keypad Input
    private val _enteredNumber = MutableStateFlow("")
    val enteredNumber: StateFlow<String> = _enteredNumber.asStateFlow()

    // Fast background debounced contact matching for dialpad using CallerIdResolver
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    val matchingContacts: StateFlow<List<ContactEntity>> = combine(
        _enteredNumber.debounce(100),
        contacts
    ) { query, _ ->
        if (query.isBlank()) {
            emptyList()
        } else {
            callerIdResolver.findMatchesForDialpad(query, 4)
        }
    }.flowOn(Dispatchers.Default).stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    // Vivo-style live search (v1.1.12): while digits are typed on the
    // dial pad, matches from contacts + call history appear above the
    // keypad. Same 100ms debounce as matchingContacts; the list is
    // empty while the dial field is empty, so the normal recents show.
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    val liveDialSearch: StateFlow<List<DialSearch.Result>> = combine(
        _enteredNumber.debounce(100),
        contacts,
        callHistory
    ) { query, contactsList, history ->
        if (query.isBlank()) {
            emptyList()
        } else {
            DialSearch.findMatches(query, contactsList, history)
        }
    }.flowOn(Dispatchers.Default).stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    // Test Registration State
    private val _testReport = MutableStateFlow<TestRegistrationReport?>(null)
    val testReport: StateFlow<TestRegistrationReport?> = _testReport.asStateFlow()

    private val _isTestingRegistration = MutableStateFlow(false)
    val isTestingRegistration: StateFlow<Boolean> = _isTestingRegistration.asStateFlow()

    private val _isSyncingContacts = MutableStateFlow(false)
    val isSyncingContacts: StateFlow<Boolean> = _isSyncingContacts.asStateFlow()

    // Keep track of recorded call IDs to prevent duplicate CallRecord insertions
    private val recordedCallIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    // Bug 2: guards against double-tap. With the engine call now async
    // (below), two rapid taps would otherwise fire two INVITEs — DialDuo
    // blocks exactly this in makeCallOnThread ("two INVITEs for the same
    // destination get fired and the failed second one tears the first
    // call's session/UI down"). Set and cleared only on the main thread,
    // so UI taps are serialised exactly as the old blocking call did.
    private var placingCall = false

    init {
        // Keep in-memory caller ID resolver cache synced with database
        viewModelScope.launch {
            contacts.collect { list ->
                callerIdResolver.updateCache(list)
            }
        }

        // One-time v1.1.9 migration: clear the auto-favourites that
        // came from the phone's STARRED sync (Fix 2). Runs once, before
        // any sync can re-add anything — and the fixed sync never sets
        // isFavorite from STARRED again, so Favourites stays EMPTY
        // until the user stars someone inside Ringiva.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!preferences.isFavoriteAutoMigrationDone()) {
                    db.contactDao().clearAllFavorites()
                    preferences.markFavoriteAutoMigrationDone()
                }
            } catch (_: Throwable) {}
        }

        // Re-register the Telecom phone account when SIP registration
        // comes up (Fix 3): SIP "Registered" and the Telecom account
        // are two different things, and the account must exist for
        // incoming calls to be routed to the app.
        viewModelScope.launch(Dispatchers.IO) {
            var lastRegisteredFor: Long? = null
            activeAccount.collect { acc ->
                val key = if (acc?.status == "Registered") acc.id else null
                if (key != null && key != lastRegisteredFor) {
                    lastRegisteredFor = key
                    try {
                        val ctx = getApplication<Application>().applicationContext
                        if (!app.netlify.ringiva.telecom.TelecomManagerHelper.isPhoneAccountRegistered(ctx)) {
                            app.netlify.ringiva.telecom.TelecomManagerHelper.registerPhoneAccount(ctx)
                        }
                    } catch (_: Throwable) {}
                } else if (key == null) {
                    lastRegisteredFor = null
                }
            }
        }

        // Auto-sync phone address book if permission is granted
        if (app.netlify.ringiva.data.DeviceContactsHelper.hasContactsPermission(application)) {
            syncDeviceContacts()
        }

        // The PJSIP endpoint starts asynchronously: retry a few times so the
        // Codecs screen shows the codecs the engine really reports. Until
        // then the static list (with persisted toggles) stays as placeholder.
        viewModelScope.launch(Dispatchers.IO) {
            repeat(4) { attempt ->
                delay(if (attempt == 0) 1000L else 3000L)
                val real = try { sipEngine.getEngineCodecs() } catch (_: Throwable) { null }
                if (real != null) {
                    _codecs.value = real
                    return@launch
                }
            }
        }

        // One-time v1.1.19 repair: rows stored by the partial-dial bug
        // carry a contact's name with only a prefix of the contact's
        // number ("Rumi" / "9775"). Clear the wrong name so recents/live
        // search stop presenting the contact as the call target. Only
        // rows matching exactly that shape are touched; every other row
        // is left alone. Guarded by a preference flag, like the v1.1.9
        // migration above.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repairMisnamedHistoryOnce()
            } catch (_: Throwable) {}
        }
    }

    // Keypad Actions
    fun appendDigit(digit: Char) {
        _enteredNumber.value += digit
    }

    fun appendPlus() {
        if (_enteredNumber.value.isEmpty()) {
            _enteredNumber.value = "+"
        } else {
            _enteredNumber.value += "+"
        }
    }

    fun deleteDigit() {
        if (_enteredNumber.value.isNotEmpty()) {
            _enteredNumber.value = _enteredNumber.value.dropLast(1)
        }
    }

    fun clearNumber() {
        _enteredNumber.value = ""
    }

    fun setEnteredNumber(number: String) {
        _enteredNumber.value = number
    }

    // Calling Actions
    fun selectCountry(country: CountryDialingInfo) {
        preferences.updateSelectedCountry(country)
    }

    fun resetDefaultCountry() {
        preferences.resetToDefaultCountry()
    }

    fun makeCall(numberOrUri: String = _enteredNumber.value, name: String = "") {
        val trimmedInput = numberOrUri.trim()
        if (trimmedInput.isBlank()) {
            // Check if there is a previous call in history to redial (standard Android dialer behavior)
            val lastCall = callHistory.value.firstOrNull { it.callerNumber.isNotBlank() }
            if (lastCall != null && _enteredNumber.value.isBlank()) {
                _enteredNumber.value = lastCall.callerNumber
                SipLogger.log("RingivaViewModel", "[UI-CALL-REDIAL] Auto-filled last call number: '${lastCall.callerNumber}'", false)
                android.widget.Toast.makeText(
                    getApplication(),
                    "Redial: ${lastCall.callerNumber}",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                return
            }
            SipLogger.log("RingivaViewModel", "[UI-CALL-INIT] MakeCall ignored: no number entered", false)
            android.widget.Toast.makeText(
                getApplication(),
                "Please enter a number or SIP URI to call",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }

        SipLogger.log("RingivaViewModel", "[UI-CALL-INIT] User triggered makeCall with input='$trimmedInput', name='$name'")
        val currentAcc = activeAccount.value

        // Check microphone permission before calling
        val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
            getApplication(),
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        SipLogger.log("RingivaViewModel", "[UI-CALL-PERM] RECORD_AUDIO permission granted=$hasMic, activeAccount=${currentAcc?.accountName ?: "NONE"}")

        if (!hasMic) {
            android.widget.Toast.makeText(
                getApplication(),
                "Microphone permission is required to place SIP calls",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }

        // Normalize destination number according to user-selected country code rules
        val targetNumber = CountryDialingHelper.normalizeOutgoingNumber(numberOrUri, selectedCountry.value)
        // FIX (1.1.19): the displayed call-target name must come from an
        // EXACT same-number match only. Before this fix a non-blank passed
        // name won unconditionally, so the call pill dialling partial
        // digits "9775" showed contact "Rumi" (saved 9775675823) as if the
        // user were calling Rumi. validatedCallName drops any claimed name
        // that is not the exact match's name, and returns "" for a partial
        // dial. The loose resolver is NOT used here on purpose.
        val resolvedName = callerIdResolver.validatedCallName(targetNumber, name)
            .ifBlank { callerIdResolver.validatedCallName(trimmedInput, name) }
        SipLogger.log("RingivaViewModel", "[UI-CALL-NORMALIZED] Normalized destination: '$targetNumber', resolvedName='$resolvedName'")

        // Bug 2 (DialDuo parity): startOutgoingCall blocks on the PJSIP
        // worker thread (runOnPjsipThreadAndWait, up to 10 s). Calling it
        // here on the main thread froze the UI — every tab tap did nothing
        // until it returned. DialDuo's identical helper documents "only
        // call from a non-main thread" and routes makeCall through
        // Dispatchers.IO, so do the same: the engine call runs on IO and
        // the service start / error toast come back on Main.
        if (placingCall) {
            SipLogger.log("RingivaViewModel", "[UI-CALL-INIT] MakeCall ignored: a call is already being placed", false)
            return
        }
        placingCall = true
        viewModelScope.launch(Dispatchers.IO) {
            val callStarted = try {
                sipEngine.startOutgoingCall(targetNumber, resolvedName, currentAcc)
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "[UI-CALL-RESULT] startOutgoingCall threw: ${t.message}", true)
                false
            }
            SipLogger.log("RingivaViewModel", "[UI-CALL-RESULT] sipEngine.startOutgoingCall returned: $callStarted")
            withContext(Dispatchers.Main) {
                placingCall = false
                if (callStarted) {
                    VoipCallService.startServiceForOutgoingCall(getApplication(), targetNumber, resolvedName)
                } else {
                    val errorMsg = sipEngine.lastCallError ?: "Unable to place call. Please check your SIP account configuration in Settings."
                    android.widget.Toast.makeText(
                        getApplication(),
                        errorMsg,
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    fun answerCall() {
        sipEngine.answerIncomingCall()
    }

    fun rejectCall() {
        sipEngine.rejectIncomingCall()
    }

    fun endCall() {
        sipEngine.endCall()
    }

    fun toggleMute() = sipEngine.toggleMute()
    fun toggleSpeaker() = sipEngine.toggleSpeaker()
    fun toggleBluetooth() = sipEngine.toggleBluetooth()
    fun toggleHold() = sipEngine.toggleHold()
    fun sendDtmf(digit: Char) = sipEngine.sendDtmf(digit)
    // transferCall blocks on the PJSIP worker thread
    // (runOnPjsipThreadAndWait, up to 10 s) — calling it on the main
    // thread froze the UI, the same pattern as the makeCall tab-freeze
    // fixed in v1.1.2. Route it through Dispatchers.IO like makeCall;
    // the transfer result is already surfaced via lastCallError.
    fun transferCall(targetUri: String, isAttended: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            sipEngine.transferCall(targetUri, isAttended)
        }
    }

    val currentAudioRoute: StateFlow<app.netlify.ringiva.audio.AudioDeviceRoute> = audioRoute.currentRoute
    val availableAudioRoutes: StateFlow<List<app.netlify.ringiva.audio.AudioDeviceRoute>> = audioRoute.availableRoutes
    val isBluetoothConnected: StateFlow<Boolean> = audioRoute.isBluetoothConnected

    /** Routes the Speaker button offers — tap cycle and long-press
     *  chooser: Earpiece → Loudspeaker → Bluetooth (Bluetooth only
     *  while a Bluetooth audio device is actually connected). */
    val speakerRoutes: StateFlow<List<app.netlify.ringiva.audio.AudioDeviceRoute>> = audioRoute.speakerRoutes

    fun toggleAudioRoute() {
        audioRoute.toggleRoute()
    }

    fun setAudioRoute(route: app.netlify.ringiva.audio.AudioDeviceRoute) {
        audioRoute.setRoute(route)
    }

    fun toggleRecording(): Boolean {
        return sipEngine.toggleRecording()
    }

    /**
     * FIX (1.1.19): name for the call pill. Only the EXACT same-number
     * match's name — never the first substring suggestion's name, so a
     * partial dial like "9775" shows no contact name as the call target.
     */
    fun exactMatchName(number: String): String {
        if (number.isBlank()) return ""
        return callerIdResolver.resolveExact(number)?.name ?: ""
    }

    /**
     * FIX (1.1.19): one-time repair of history rows written by the
     * partial-dial bug. A row is repaired only when its stored name equals
     * a contact's name AND its stored digits are a STRICT prefix of that
     * contact's digits — the exact shape the bug produced. The wrong name
     * is cleared, so the row displays just its number from then on.
     */
    private suspend fun repairMisnamedHistoryOnce() {
        if (preferences.isHistoryNameRepairDone()) return
        val contactsList = contacts.first()
        val records = db.callRecordDao().getAllCalls()
        var repaired = 0
        for (record in records) {
            val storedName = record.callerName.trim()
            if (storedName.isBlank()) continue
            val storedDigits = record.callerNumber.filter { it.isDigit() }
            if (storedDigits.isEmpty()) continue
            val owner = contactsList.firstOrNull { c ->
                c.name == storedName &&
                    (isStrictPrefixOf(storedDigits, c.primaryNumber) ||
                        (!c.secondaryNumber.isNullOrBlank() &&
                            isStrictPrefixOf(storedDigits, c.secondaryNumber)))
            }
            if (owner != null) {
                db.callRecordDao().updateCall(record.copy(callerName = ""))
                repaired++
            }
        }
        preferences.markHistoryNameRepairDone()
        if (repaired > 0) {
            SipLogger.log("RingivaViewModel", "History name repair (1.1.19): cleared $repaired misnamed row(s)")
        }
    }

    private fun isStrictPrefixOf(prefixDigits: String, fullNumber: String): Boolean {
        val full = fullNumber.filter { it.isDigit() }
        return full.length > prefixDigits.length && full.startsWith(prefixDigits)
    }

    // Account Management
    fun saveAccount(account: SipAccountEntity) {
        // FIX (1.1.19): saving an account must REGISTER it immediately.
        // Before this fix save wrote the DB only — a new account had no
        // delegate until the process restarted, and an edited account kept
        // its OLD delegate/config live, while the badge already showed
        // the DB status. That is the "Registered but calls end" defect:
        // the engine ran a stale delegate while the user believed the
        // saved account was live. Runs on IO: addAccount blocks up to
        // 10 s on the PJSIP thread wait and must never run on Main.
        viewModelScope.launch(Dispatchers.IO) {
            // FIX (1.1.17): normalise before insert/update, so a divergent
            // sipDomain/sipServer pair, an out-of-range port, or a stale
            // outbound proxy can never be persisted again.
            val acc = SipRegistrar.normalised(account)
            if (acc.isDefault) {
                db.sipAccountDao().clearDefaultFlags()
            }
            val id = if (acc.id == 0L) {
                db.sipAccountDao().insertAccount(acc)
            } else {
                db.sipAccountDao().updateAccount(acc)
                acc.id
            }
            val saved = acc.copy(id = id)
            if (saved.isEnabled) {
                // "Stay registered" ON (default): register the saved
                // config in the live engine at once — no restart, no
                // toggle dance.
                val added = try {
                    sipEngine.addAccount(saved)
                } catch (t: Throwable) {
                    SipLogger.log("RingivaViewModel", "saveAccount: addAccount failed: ${t.message}", true)
                    false
                }
                if (added) {
                    // Honest badge until onRegState reports the outcome.
                    try {
                        db.sipAccountDao().updateRegistrationStatus(
                            id = id,
                            status = "Registering",
                            error = "",
                            code = 0,
                            timestamp = System.currentTimeMillis()
                        )
                    } catch (_: Throwable) {}
                }
            } else {
                // "Stay registered" OFF: unregister the live delegate at
                // once and do not re-add it.
                try { sipEngine.removeAccount(id) } catch (_: Throwable) {}
            }
        }
    }

    fun deleteAccount(account: SipAccountEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            db.sipAccountDao().deleteAccount(account)
            // FIX (1.1.19): before this fix the delegate stayed registered
            // until the process restarted after a delete.
            try { sipEngine.removeAccount(account.id) } catch (_: Throwable) {}
        }
    }

    fun setDefaultAccount(account: SipAccountEntity) {
        viewModelScope.launch {
            db.sipAccountDao().clearDefaultFlags()
            db.sipAccountDao().updateAccount(account.copy(isDefault = true))
        }
    }

    fun testAccountRegistration(account: SipAccountEntity, passwordPlain: String? = null) {
        viewModelScope.launch {
            _isTestingRegistration.value = true
            _testReport.value = null
            val report = sipEngine.testRegistration(account, passwordPlain)
            _testReport.value = report
            _isTestingRegistration.value = false

            // FIX (1.1.17): never overwrite a specific status with the
            // generic "Registration Failed" — that hid the real reason
            // ("Request Timeout", "Password Unreadable", …) behind the
            // badge. And never touch the DB status while the attempt is
            // still in flight ("Registering"): the live delegate owns the
            // status then, and the test result is not terminal yet.
            if (report.reasonPhrase == "Registering") return@launch
            val status = if (report.success) "Registered" else report.reasonPhrase
            db.sipAccountDao().updateRegistrationStatus(
                id = account.id,
                status = status,
                error = report.errorMessage,
                code = report.statusCode,
                timestamp = System.currentTimeMillis()
            )
        }
    }

    fun clearTestReport() {
        _testReport.value = null
    }

    // Contacts
    fun syncDeviceContacts() {
        if (!app.netlify.ringiva.data.DeviceContactsHelper.hasContactsPermission(getApplication())) return
        viewModelScope.launch(Dispatchers.IO) {
            _isSyncingContacts.value = true
            try {
                val deviceContacts = app.netlify.ringiva.data.DeviceContactsHelper.loadDeviceContacts(getApplication())
                if (deviceContacts.isNotEmpty()) {
                    val existingNumbers = db.contactDao().getAllPhoneNumbers()
                        .map { it.filter { ch -> ch.isDigit() || ch == '+' } }
                        .toSet()
                    val newContacts = deviceContacts.filter { dc ->
                        val clean = dc.primaryNumber.filter { ch -> ch.isDigit() || ch == '+' }
                        clean.isNotBlank() && !existingNumbers.contains(clean)
                    }
                    if (newContacts.isNotEmpty()) {
                        db.contactDao().insertAll(newContacts)
                        SipLogger.log("RingivaViewModel", "Imported ${newContacts.size} new device contacts into Ringiva")
                    }
                }
            } catch (e: Throwable) {
                SipLogger.log("RingivaViewModel", "syncDeviceContacts failed: ${e.message}", true)
            } finally {
                _isSyncingContacts.value = false
            }
        }
    }

    fun toggleFavorite(contact: ContactEntity) {
        viewModelScope.launch {
            db.contactDao().setFavorite(contact.id, !contact.isFavorite)
        }
    }

    fun saveContact(
        contact: ContactEntity,
        saveToDevice: Boolean = false,
        onComplete: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            var deviceSuccess = true
            try {
                if (saveToDevice && contact.id == 0L && !contact.isDeviceContact) {
                    if (app.netlify.ringiva.data.DeviceContactsHelper.hasWritePermission(getApplication())) {
                        deviceSuccess = app.netlify.ringiva.data.DeviceContactsHelper.insertDeviceContact(
                            getApplication(),
                            contact.name,
                            contact.primaryNumber,
                            contact.sipUri
                        )
                    }
                } else if (contact.isDeviceContact) {
                    if (app.netlify.ringiva.data.DeviceContactsHelper.hasWritePermission(getApplication())) {
                        deviceSuccess = app.netlify.ringiva.data.DeviceContactsHelper.updateDeviceContact(
                            getApplication(),
                            contact,
                            contact.name,
                            contact.primaryNumber
                        )
                    }
                }

                if (contact.id == 0L) {
                    db.contactDao().insertContact(contact)
                } else {
                    db.contactDao().updateContact(contact)
                }
                withContext(Dispatchers.Main) {
                    onComplete(deviceSuccess)
                }
            } catch (e: Throwable) {
                SipLogger.log("RingivaViewModel", "saveContact error: ${e.message}", true)
                withContext(Dispatchers.Main) {
                    onComplete(false)
                }
            }
        }
    }

    fun deleteContact(
        contact: ContactEntity,
        onComplete: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            var deviceSuccess = true
            try {
                if (contact.isDeviceContact) {
                    deviceSuccess = app.netlify.ringiva.data.DeviceContactsHelper.deleteDeviceContact(
                        getApplication(),
                        contact
                    )
                }
                db.contactDao().deleteContact(contact)
                withContext(Dispatchers.Main) {
                    onComplete(deviceSuccess)
                }
            } catch (e: Throwable) {
                SipLogger.log("RingivaViewModel", "deleteContact error: ${e.message}", true)
                withContext(Dispatchers.Main) {
                    onComplete(false)
                }
            }
        }
    }

    // Call Screen Studio Controls
    fun updateCallScreenConfig(config: app.netlify.ringiva.data.preferences.CallScreenConfig) {
        preferences.updateCallScreenConfig(config)
    }

    fun applyCallScreenPreset(presetName: String) {
        val preset = app.netlify.ringiva.data.preferences.CallScreenConfig.getPresetConfig(presetName)
        preferences.updateCallScreenConfig(preset)
    }

    // Blocked numbers
    fun blockNumber(numberOrUri: String, label: String = "Blocked Caller") {
        viewModelScope.launch {
            val blocked = BlockedNumberEntity(
                pattern = numberOrUri,
                blockType = if (numberOrUri.contains("@")) "SipUri" else "Number",
                label = label
            )
            db.blockedNumberDao().insertBlocked(blocked)
        }
    }

    fun unblock(blocked: BlockedNumberEntity) {
        viewModelScope.launch {
            db.blockedNumberDao().deleteBlocked(blocked)
        }
    }

    // Call History
    fun deleteCallRecord(call: CallRecordEntity) {
        viewModelScope.launch {
            db.callRecordDao().deleteCall(call)
        }
    }

    fun clearCallHistory() {
        viewModelScope.launch {
            db.callRecordDao().clearHistory()
        }
    }

    // Recordings
    fun deleteRecording(rec: CallRecordingEntity) {
        viewModelScope.launch {
            try {
                java.io.File(rec.filePath).delete()
            } catch (_: Exception) {}
            db.callRecordingDao().deleteRecording(rec)
        }
    }

    fun renameRecording(rec: CallRecordingEntity, newName: String) {
        viewModelScope.launch {
            db.callRecordingDao().renameRecording(rec.id, newName)
        }
    }

    // Codecs toggle & priority — persisted, then applied to the engine via
    // codecSetPriority (0 = disabled). The list is re-read from the engine
    // afterwards, so a toggle the engine cannot apply disappears.
    fun toggleCodec(codecId: String) {
        val updated = _codecs.value.map {
            if (it.id == codecId) it.copy(isEnabled = !it.isEnabled) else it
        }
        _codecs.value = updated
        preferences.setDisabledCodecIds(updated.filter { !it.isEnabled }.map { it.id }.toSet())
        refreshCodecsFromEngine()
    }

    // Echo cancellation toggle — persisted, then applied to the engine via
    // AudDevManager.setEcOptions (SipEngine.setEchoCancellation). Unlike the
    // old screen, which only displayed a hardware-availability claim, this
    // switch genuinely turns the engine's echo canceller on/off. Default ON.
    fun setEchoCancellation(enabled: Boolean) {
        preferences.setEchoCancellationEnabled(enabled)
        app.netlify.ringiva.sip.SipEngine.setEchoCancellation(enabled)
        audioProcessing.refreshStatuses()
    }

    // Incoming call ringtone — persisted; the incoming-call path
    // (VoipCallService) reads it on every incoming call and plays the
    // resolved sound, so a change here takes effect on the next call.
    fun updateRingtoneConfig(config: app.netlify.ringiva.data.preferences.RingtoneConfig) {
        preferences.updateRingtoneConfig(config)
    }

    // Diagnostics Helpers
    suspend fun runStunTest(server: String): StunResult {
        val parts = server.split(":")
        val host = parts[0]
        val port = parts.getOrNull(1)?.toIntOrNull() ?: 19302
        return StunClient.query(host, port)
    }

    suspend fun runDnsTest(domain: String): DnsResult {
        return DnsResolver.resolve(domain)
    }

    fun checkBatteryOptimization(): Boolean {
        val pm = getApplication<Application>().getSystemService(Context.POWER_SERVICE) as? PowerManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm?.isIgnoringBatteryOptimizations(getApplication<Application>().packageName) ?: true
        } else true
    }

    fun getNetworkInfo(): Pair<String, String> {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Pair("Unknown", "Unavailable")
        val network = cm.activeNetwork ?: return Pair("No Connection", "Disconnected")
        val caps = cm.getNetworkCapabilities(network) ?: return Pair("Unknown", "No capabilities")
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Pair("Wi-Fi", "High Speed Local Wireless")
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Pair("Mobile Data", "Cellular (4G/5G)")
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Pair("Ethernet", "Wired LAN")
            else -> Pair("Active Network", "Online")
        }
    }

    // ---- In-app updater (1.1.18) ----
    // On every app launch the app checks GitHub for a newer release.
    // When one exists, MainActivity shows a small popup (Update /
    // Cancel) with the new version and a short changelog. Cancel only
    // dismisses that showing — nothing is remembered, so the popup
    // comes back on the next launch until the app is updated. The
    // check runs in the background and fails silently when offline or
    // when GitHub is unreachable: no popup, no error, no toast.
    private val _updatePrompt = MutableStateFlow<UpdatePrompt?>(null)
    val updatePrompt: StateFlow<UpdatePrompt?> = _updatePrompt.asStateFlow()

    private val _updateDownload = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val updateDownload: StateFlow<UpdateDownloadState> = _updateDownload.asStateFlow()

    private var updateDownloadJob: Job? = null

    fun checkForUpdate() {
        if (_updatePrompt.value != null) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val release = UpdateChecker.fetchLatestRelease() ?: return@launch
                if (!UpdateChecker.isNewerVersion(release.tag, BuildConfig.VERSION_NAME)) return@launch
                _updatePrompt.value = UpdatePrompt(
                    versionName = release.versionName,
                    changelog = release.changelog,
                    apkUrl = release.apkUrl
                )
            } catch (_: Throwable) {
                // Offline / GitHub unreachable: fail silently.
            }
        }
    }

    /** Manual "Check for updates" from Settings (1.1.18). The SAME
     *  check and the SAME popup as the launch flow — no second
     *  updater. Only the outcome reporting differs: when there is no
     *  newer version, or the check cannot reach GitHub, the Settings
     *  screen shows one brief message (a Toast) instead of staying
     *  silent. The in-progress flag drives the row's "Checking…"
     *  subtitle and is always cleared — no stuck spinner, even when
     *  the check fails. */
    private val _manualCheckInProgress = MutableStateFlow(false)
    val manualCheckInProgress: StateFlow<Boolean> = _manualCheckInProgress.asStateFlow()

    private val _manualCheckMessage = MutableStateFlow<String?>(null)
    val manualCheckMessage: StateFlow<String?> = _manualCheckMessage.asStateFlow()

    fun consumeManualCheckMessage() {
        _manualCheckMessage.value = null
    }

    fun checkForUpdateManual() {
        if (_updatePrompt.value != null) return // Popup already showing.
        if (_manualCheckInProgress.value) return // Already checking.
        viewModelScope.launch(Dispatchers.IO) {
            _manualCheckInProgress.value = true
            try {
                val release = UpdateChecker.fetchLatestRelease()
                if (release == null) {
                    _manualCheckMessage.value =
                        "Couldn't check for updates. Check your connection and try again."
                    return@launch
                }
                if (!UpdateChecker.isNewerVersion(release.tag, BuildConfig.VERSION_NAME)) {
                    _manualCheckMessage.value = "You're on the latest version"
                    return@launch
                }
                _updatePrompt.value = UpdatePrompt(
                    versionName = release.versionName,
                    changelog = release.changelog,
                    apkUrl = release.apkUrl
                )
            } catch (_: Throwable) {
                _manualCheckMessage.value =
                    "Couldn't check for updates. Check your connection and try again."
            } finally {
                _manualCheckInProgress.value = false
            }
        }
    }

    /** Cancel only dismisses this showing; the next launch checks again. */
    fun dismissUpdatePrompt() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _updateDownload.value = UpdateDownloadState.Idle
        _updatePrompt.value = null
    }

    /** Downloads the universal APK to app-private cache storage. The
     *  UI fires the system installer when the state becomes Ready. */
    fun startUpdateDownload() {
        val prompt = _updatePrompt.value ?: return
        if (_updateDownload.value is UpdateDownloadState.Downloading) return
        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch(Dispatchers.IO) {
            _updateDownload.value = UpdateDownloadState.Downloading(0f)
            val tag = prompt.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dir = java.io.File(getApplication<Application>().cacheDir, "updates").apply { mkdirs() }
            val file = java.io.File(dir, "Ringiva-$tag-universal.apk")
            val ok = try {
                UpdateInstaller.downloadApk(prompt.apkUrl, file) { downloaded, total ->
                    if (total > 0) {
                        _updateDownload.value = UpdateDownloadState.Downloading(
                            (downloaded.toFloat() / total).coerceIn(0f, 1f)
                        )
                    }
                }
            } catch (_: Throwable) {
                false
            }
            _updateDownload.value =
                if (ok) UpdateDownloadState.Ready(file) else UpdateDownloadState.Failed
        }
    }

    /** Called after the system installer has been launched: the prompt
     *  goes away — the installed app (or the still-old one, if the
     *  user backs out of the installer) checks again next launch. */
    fun onUpdateInstallLaunched() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _updateDownload.value = UpdateDownloadState.Idle
        _updatePrompt.value = null
    }
}
