package app.netlify.ringiva.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.netlify.ringiva.BuildConfig
import app.netlify.ringiva.audio.AudioProcessingManager
import app.netlify.ringiva.audio.AudioRouteManager
import app.netlify.ringiva.audio.RingtonePlayer
import androidx.room.withTransaction
import app.netlify.ringiva.data.AccountFormPolicy
import app.netlify.ringiva.data.AccountTogglePolicy
import app.netlify.ringiva.data.BlockedMatcher
import app.netlify.ringiva.data.ContactsReconcile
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class RingivaViewModel(application: Application) : AndroidViewModel(application) {

    private val db = RingivaDatabase.getInstance(application)
    val preferences = RingivaPreferences.getInstance(application)
    val sipEngine = SipEngine.getInstance(application)
    val audioProcessing = AudioProcessingManager(application, preferences)
    val audioRoute = AudioRouteManager(application)
    private val ringtonePlayer = RingtonePlayer(application)

    // Data Flows
    val accounts = db.sipAccountDao().getAllAccountsFlow().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    // Audit M-40: prefer the enabled default for dialling, then any
    // enabled account; a disabled default must not shadow a working
    // account. The disabled fallbacks exist only so the UI can still
    // show the configured account when nothing is registered.
    val activeAccount = accounts.map { list ->
        list.find { it.isDefault && it.isEnabled }
            ?: list.find { it.isEnabled }
            ?: list.find { it.isDefault }
            ?: list.firstOrNull()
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
    val callScreenConfig = preferences.callScreenConfig
    val dndConfig = preferences.dndConfig
    // FIX (1.1.19): per-notification ON/OFF switches.
    val notificationConfig = preferences.notificationConfig
    val themeConfig = preferences.themeConfig
    val selectedCountry = preferences.selectedCountry

    private val callerIdResolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(application)

    // Codecs — the list is the codecs the PJSIP engine actually reports
    // (SipEngine.getEngineCodecs), not the static catalogue. The static list
    // below is only the pre-engine placeholder, with the persisted
    // disabled state applied.
    // FIX (1.1.25, M-08): start empty until the engine reports its
    // real codecs — never show placeholder Opus/AMR toggles.
    private val _codecs = MutableStateFlow<List<SipCodec>>(emptyList())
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
    // Audit m-12: the search index (digits/T9/formatting for every
    // contact + history row) is built once per list snapshot and
    // reused per keystroke, instead of rescanning and re-deriving
    // everything for the whole unbounded history on each digit.
    private var dialSearchIndex: DialSearch.Index? = null
    private var dialSearchIndexContacts: List<ContactEntity>? = null
    private var dialSearchIndexHistory: List<CallRecordEntity>? = null

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    val liveDialSearch: StateFlow<List<DialSearch.Result>> = combine(
        _enteredNumber.debounce(100),
        contacts,
        callHistory
    ) { query, contactsList, history ->
        if (query.isBlank()) {
            emptyList()
        } else {
            val index = synchronized(this@RingivaViewModel) {
                val cached = dialSearchIndex
                if (cached != null &&
                    dialSearchIndexContacts === contactsList &&
                    dialSearchIndexHistory === history
                ) {
                    cached
                } else {
                    DialSearch.Index(contactsList, history).also {
                        dialSearchIndex = it
                        dialSearchIndexContacts = contactsList
                        dialSearchIndexHistory = history
                    }
                }
            }
            index.findMatches(query)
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

        // Ordered one-time/startup data work (audit M-24/M-25):
        // favourites migration FIRST, then device-contacts sync,
        // then the history-name repair — in ONE coroutine, in this
        // order. The old code launched migration and sync unordered
        // (a sync could land before the migration cleared, or the
        // migration could clear a favourite starred in the first
        // seconds), and the repair could read the contacts flow's
        // initial empty value, repair nothing, and mark itself done.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!preferences.isFavoriteAutoMigrationDone()) {
                    db.contactDao().clearAllFavorites()
                    preferences.markFavoriteAutoMigrationDone()
                }
            } catch (_: Throwable) {}
            if (app.netlify.ringiva.data.DeviceContactsHelper
                    .hasContactsPermission(application)
            ) {
                syncDeviceContactsInternal()
            }
            try {
                repairMisnamedHistoryOnce()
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

        // The one-time v1.1.19 history-name repair runs at the end
        // of the ordered startup coroutine above (after sync), so it
        // always sees the real contacts list.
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

        // Audit M-40: never dial through a switched-off account
        // and fail generically inside the engine. activeAccount
        // prefers an enabled account, so a disabled one here means
        // EVERY account is off (v1.1.27 list switch) — say exactly
        // that and where to turn one back on.
        if (currentAcc != null && !currentAcc.isEnabled) {
            android.widget.Toast.makeText(
                getApplication(),
                "All SIP accounts are switched off. Turn one on in Settings → SIP Accounts.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return
        }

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
    fun toggleHold() = sipEngine.toggleHold()
    fun sendDtmf(digit: Char) = sipEngine.sendDtmf(digit)
    val currentAudioRoute: StateFlow<app.netlify.ringiva.audio.AudioDeviceRoute> = audioRoute.currentRoute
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
        // DAO one-shot, never contacts.first(): the StateFlow's
        // initial value is emptyList(), so the old repair could run
        // against zero contacts, fix nothing, and still mark itself
        // done forever (audit M-25). The done flag is set only after
        // the real lists were read and processed.
        val contactsList = db.contactDao().getAllContactsList()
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

    /**
     * Account form -> entity, ONE construction for Save and Test
     * (audit M-39): hidden fields preserved, honest validation.
     * The account screen must build through here for both buttons.
     */
    fun buildAccountForm(
        existing: SipAccountEntity?,
        fields: AccountFormPolicy.FormFields
    ): AccountFormPolicy.Result = AccountFormPolicy.build(existing, fields)

    /**
     * Stored-password read for the edit screen (audit M-26):
     * decryptResult, so an unreadable password surfaces as a failure
     * the screen must show — never a blank field Save overwrites.
     */
    fun storedPasswordResult(account: SipAccountEntity): Result<String> =
        KeystoreHelper.decryptResult(account.passwordEncrypted)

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
            try {
                // FIX (1.1.17): normalise before insert/update, so a divergent
                // sipDomain/sipServer pair, an out-of-range port, or a stale
                // outbound proxy can never be persisted again.
                val normalised = SipRegistrar.normalised(account)
                // v1.1.27: a switched-off account's badge must read
                // "Disabled" the moment it is saved. The form
                // preserves the old row's status, so save-OFF used
                // to keep showing a stale "Registered" forever.
                val acc = if (normalised.isEnabled) normalised
                    else normalised.copy(
                        status = AccountTogglePolicy.STATUS_DISABLED
                    )
                // Audit M-40: clear-defaults + insert/update in ONE
                // transaction — a crash between them used to leave
                // zero or two defaults.
                val id = db.withTransaction {
                    if (acc.isDefault) {
                        db.sipAccountDao().clearDefaultFlags()
                    }
                    val savedId = if (acc.id == 0L) {
                        db.sipAccountDao().insertAccount(acc)
                    } else {
                        db.sipAccountDao().updateAccount(acc)
                        acc.id
                    }
                    // Saving the default switched OFF promotes the
                    // next enabled account, exactly like the list
                    // switch (AccountTogglePolicy).
                    if (!acc.isEnabled) {
                        promoteNextEnabledIfDisabledDefault(savedId)
                    }
                    savedId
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
                    // Honest badge until onRegState reports the
                    // outcome — including when registration could
                    // not even start (never a stale old status).
                    try {
                        db.sipAccountDao().updateRegistrationStatus(
                            id = id,
                            status = if (added) {
                                AccountTogglePolicy.STATUS_REGISTERING
                            } else {
                                "Registration Failed"
                            },
                            error = if (added) "" else
                                "Could not start registration",
                            code = 0,
                            timestamp = System.currentTimeMillis()
                        )
                    } catch (_: Throwable) {}
                } else {
                    // "Stay registered" OFF: unregister the live delegate at
                    // once and do not re-add it.
                    try { sipEngine.removeAccount(id) } catch (_: Throwable) {}
                }
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "saveAccount failed: ${t.message}", true)
            }
        }
    }

    /**
     * Per-account ON/OFF switch on the account list (v1.1.27).
     * Same isEnabled field as the edit screen's "Stay registered"
     * switch, so the two can never disagree. Runs on IO:
     * addAccount blocks up to 10 s on the PJSIP thread wait.
     *
     * Order matters: the DB flag + badge status are persisted in
     * one transaction FIRST, then the engine registers/unregisters.
     * A process death between the two is safe both ways — death
     * ends any registration, and boot only loads enabled accounts —
     * and any pending engine work that re-checks the DB (the
     * NAT64 resurrection guard) sees the new flag immediately.
     * Persistence is the Room column, so the choice survives
     * process death and reboot exactly as saved.
     */
    fun setAccountEnabled(account: SipAccountEntity, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Re-read: the UI snapshot may be stale.
                val current = db.sipAccountDao().getAccountById(account.id)
                    ?: return@launch
                if (current.isEnabled == enabled) return@launch
                if (isAccountInLiveCall(current)) {
                    // Never delete/recreate a delegate mid-call.
                    // Nothing was changed, so the switch simply
                    // stays where it was; say why honestly.
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(
                            getApplication(),
                            "Finish the current call before switching " +
                                "this account ${if (enabled) "on" else "off"}.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    return@launch
                }
                val updated = db.withTransaction {
                    db.sipAccountDao().setEnabledAndStatus(
                        id = current.id,
                        enabled = enabled,
                        status = AccountTogglePolicy.statusFor(enabled)
                    )
                    if (!enabled) {
                        promoteNextEnabledIfDisabledDefault(current.id)
                    }
                    db.sipAccountDao().getAccountById(current.id)
                } ?: current.copy(
                    isEnabled = enabled,
                    status = AccountTogglePolicy.statusFor(enabled)
                )
                if (enabled) {
                    val added = try {
                        sipEngine.addAccount(SipRegistrar.normalised(updated))
                    } catch (t: Throwable) {
                        SipLogger.log(
                            "RingivaViewModel",
                            "setAccountEnabled: addAccount failed: ${t.message}",
                            true
                        )
                        false
                    }
                    if (!added) {
                        try {
                            db.sipAccountDao().updateRegistrationStatus(
                                id = current.id,
                                status = "Registration Failed",
                                error = "Could not start registration",
                                code = 0,
                                timestamp = System.currentTimeMillis()
                            )
                        } catch (_: Throwable) {}
                    }
                } else if (isAccountInLiveCall(current)) {
                    // A call on this account started in the race
                    // window after the guard above. The account is
                    // already persisted OFF; unregister only once
                    // the call ends instead of deleting the
                    // delegate under it. If the user switches it
                    // back ON meanwhile, the DB check stops this.
                    while (isAccountInLiveCall(current)) {
                        delay(1000L)
                        val stillOff = db.sipAccountDao()
                            .getAccountById(current.id)?.isEnabled == false
                        if (!stillOff) return@launch
                    }
                    try { sipEngine.removeAccount(current.id) }
                    catch (_: Throwable) {}
                } else {
                    // Immediate unregister: no incoming calls on a
                    // switched-off account from this moment.
                    try { sipEngine.removeAccount(current.id) }
                    catch (_: Throwable) {}
                }
            } catch (t: Throwable) {
                SipLogger.log(
                    "RingivaViewModel",
                    "setAccountEnabled failed: ${t.message}", true
                )
            }
        }
    }

    /** Live/ringing call guard for the account toggle. Sessions
     *  carry only the account name, so matching is by name (see
     *  AccountTogglePolicy — refusing is the safe side). */
    private fun isAccountInLiveCall(account: SipAccountEntity): Boolean =
        AccountTogglePolicy.isBlockedByCall(
            accountName = account.accountName,
            activeCallAccountName = sipEngine.activeCall.value?.accountName,
            incomingCallAccountName = sipEngine.incomingCall.value?.accountName
        )

    /**
     * Inside a transaction: when [disabledId] is the default and
     * switched off, promote the next enabled account to default
     * (mirrors delete promotion). No enabled account left = the
     * disabled account keeps the flag; dialling then toasts that
     * every account is off.
     */
    private suspend fun promoteNextEnabledIfDisabledDefault(disabledId: Long) {
        val accounts = db.sipAccountDao().getAllAccountsList()
        val promoteId = AccountTogglePolicy.promotionIdOnDisable(
            accounts = accounts.map {
                AccountTogglePolicy.AccountState(it.id, it.isDefault, it.isEnabled)
            },
            disablingId = disabledId
        ) ?: return
        val next = accounts.firstOrNull { it.id == promoteId } ?: return
        db.sipAccountDao().clearDefaultFlags()
        db.sipAccountDao().updateAccount(next.copy(isDefault = true))
    }

    fun deleteAccount(account: SipAccountEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Audit M-40: remove the live delegate FIRST. The old
                // order (DB delete, then remove) left a deleted
                // account registered and ringing if the process died
                // between the two. A row whose delegate is gone is
                // recoverable; a ringing deleted account is not.
                try { sipEngine.removeAccount(account.id) } catch (_: Throwable) {}
                db.withTransaction {
                    val wasDefault =
                        db.sipAccountDao().getAccountById(account.id)?.isDefault
                            ?: account.isDefault
                    db.sipAccountDao().deleteAccount(account)
                    if (wasDefault) {
                        // Promote the next account so a default always
                        // exists while accounts remain: enabled first.
                        val remaining = db.sipAccountDao().getAllAccountsList()
                        val next = remaining.firstOrNull { it.isEnabled }
                            ?: remaining.firstOrNull()
                        if (next != null) {
                            db.sipAccountDao().clearDefaultFlags()
                            db.sipAccountDao().updateAccount(
                                next.copy(isDefault = true)
                            )
                        }
                    }
                }
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "deleteAccount failed: ${t.message}", true)
            }
        }
    }

    fun setDefaultAccount(account: SipAccountEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Audit M-40 (recorded choice): Set Default also
                // enables Stay-registered, atomically, and registers
                // the account at once — a default that cannot dial
                // or receive is a lie.
                val updated = db.withTransaction {
                    db.sipAccountDao().clearDefaultFlags()
                    db.sipAccountDao().setDefaultAndEnable(account.id)
                    db.sipAccountDao().getAccountById(account.id)
                } ?: account.copy(isDefault = true, isEnabled = true)
                val added = try {
                    sipEngine.addAccount(SipRegistrar.normalised(updated))
                } catch (t: Throwable) {
                    SipLogger.log("RingivaViewModel", "setDefaultAccount: addAccount failed: ${t.message}", true)
                    false
                }
                // v1.1.27: Set Default re-enables a switched-off
                // account — its badge must not keep reading
                // "Disabled" while it registers.
                try {
                    db.sipAccountDao().updateRegistrationStatus(
                        id = account.id,
                        status = if (added) {
                            AccountTogglePolicy.STATUS_REGISTERING
                        } else {
                            "Registration Failed"
                        },
                        error = if (added) "" else
                            "Could not start registration",
                        code = 0,
                        timestamp = System.currentTimeMillis()
                    )
                } catch (_: Throwable) {}
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "setDefaultAccount failed: ${t.message}", true)
            }
        }
    }

    fun testAccountRegistration(account: SipAccountEntity, passwordPlain: String? = null) {
        viewModelScope.launch {
            _isTestingRegistration.value = true
            _testReport.value = null
            try {
                // Audit M-39: Test runs the SAME normalisation as
                // Save, on the same construction (buildAccountForm),
                // so Test can never pass/fail differently from the
                // account that would be saved.
                val normalised = SipRegistrar.normalised(account)
                val report = sipEngine.testRegistration(normalised, passwordPlain)
                _testReport.value = report

                // FIX (1.1.17): never overwrite a specific status with the
                // generic "Registration Failed" — that hid the real reason
                // ("Request Timeout", "Password Unreadable", …) behind the
                // badge. And never touch the DB status while the attempt is
                // still in flight ("Registering"): the live delegate owns the
                // status then, and the test result is not terminal yet.
                // Unsaved accounts (id = 0) have no row to stamp.
                if (report.reasonPhrase != "Registering" && account.id != 0L) {
                    val status = if (report.success) "Registered" else report.reasonPhrase
                    db.sipAccountDao().updateRegistrationStatus(
                        id = account.id,
                        status = status,
                        error = report.errorMessage,
                        code = report.statusCode,
                        timestamp = System.currentTimeMillis()
                    )
                }
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "testAccountRegistration failed: ${t.message}", true)
            } finally {
                // Audit M-35: the testing flag always resets, even
                // when the engine throws — no stuck spinner.
                _isTestingRegistration.value = false
            }
        }
    }

    fun clearTestReport() {
        _testReport.value = null
    }

    // Contacts

    // Audit R-08: one sync at a time. Concurrent syncs used to race
    // insertAll with no unique index to conflict on, duplicating
    // contacts; the mutex + reconcile transaction + unique
    // deviceLookupKey index close all three holes.
    private val contactsSyncMutex = Mutex()

    fun syncDeviceContacts() {
        if (!app.netlify.ringiva.data.DeviceContactsHelper.hasContactsPermission(getApplication())) return
        viewModelScope.launch(Dispatchers.IO) {
            syncDeviceContactsInternal()
        }
    }

    /**
     * Full reconcile sync (audit R-08): phone-book renames,
     * renumbers and deletions propagate; Ringiva-deleted device
     * contacts stay deleted (tombstones); favourites and
     * Ringiva-only contacts are preserved. A failed/empty device
     * read never deletes synced rows. Caller must be on IO.
     */
    private suspend fun syncDeviceContactsInternal() {
        contactsSyncMutex.withLock {
            _isSyncingContacts.value = true
            try {
                val deviceContacts = app.netlify.ringiva.data.DeviceContactsHelper
                    .loadDeviceContactsOrNull(getApplication())
                if (deviceContacts == null) {
                    SipLogger.log(
                        "RingivaViewModel",
                        "syncDeviceContacts: device read failed; keeping existing contacts",
                        true
                    )
                    return
                }
                val existing = db.contactDao().getAllContactsList()
                val tombstones = db.contactDao().getAllTombstoneKeys().toSet()
                val plan = ContactsReconcile.reconcile(
                    existing = existing,
                    device = deviceContacts,
                    tombstoneKeys = tombstones,
                    deviceReadOk = true
                )
                if (plan.toInsert.isNotEmpty() ||
                    plan.toUpdate.isNotEmpty() ||
                    plan.toDeleteIds.isNotEmpty()
                ) {
                    db.withTransaction {
                        if (plan.toInsert.isNotEmpty()) {
                            db.contactDao().insertAll(plan.toInsert)
                        }
                        for (update in plan.toUpdate) {
                            db.contactDao().updateContact(update)
                        }
                        for (deleteId in plan.toDeleteIds) {
                            db.contactDao().deleteContactById(deleteId)
                        }
                    }
                    SipLogger.log(
                        "RingivaViewModel",
                        "Contacts sync: +${plan.toInsert.size} " +
                            "~${plan.toUpdate.size} -${plan.toDeleteIds.size} " +
                            "(tombstoned skipped: ${plan.skippedTombstoned})"
                    )
                }
                // Keep caller-ID cache truthful even when the UI
                // collector is not running (background process).
                callerIdResolver.updateCache(db.contactDao().getAllContactsList())
            } catch (e: Throwable) {
                SipLogger.log("RingivaViewModel", "syncDeviceContacts failed: ${e.message}", true)
            } finally {
                _isSyncingContacts.value = false
            }
        }
    }

    fun toggleFavorite(contact: ContactEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Atomic SQL toggle (audit M-24): no stale snapshot.
                db.contactDao().toggleFavorite(contact.id)
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "toggleFavorite failed: ${t.message}", true)
            }
        }
    }

    /** Honest save outcome (audit M-13). */
    enum class SaveContactResult {
        /** Saved in Ringiva and in the phone address book. */
        SAVED_TO_DEVICE_AND_APP,
        /** Saved in Ringiva only, as the user chose. */
        SAVED_TO_APP_ONLY,
        /** Saved in Ringiva, but the phone-book save failed or
         *  WRITE_CONTACTS was not granted — the UI must say so,
         *  never toast phone-book success. */
        DEVICE_SAVE_FAILED,
        /** Nothing was saved. */
        FAILED
    }

    fun saveContactDetailed(
        contact: ContactEntity,
        saveToDevice: Boolean = false,
        onComplete: (SaveContactResult) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                var toStore = contact
                var result = SaveContactResult.SAVED_TO_APP_ONLY

                if (saveToDevice && contact.id == 0L && !contact.isDeviceContact) {
                    // Audit M-13: missing WRITE_CONTACTS is a FAILED
                    // phone-book save, never a silent success. The
                    // UI must request the permission before saving
                    // when the switch is on (UI-stream hook).
                    val inserted = if (app.netlify.ringiva.data.DeviceContactsHelper
                            .hasWritePermission(getApplication())
                    ) {
                        app.netlify.ringiva.data.DeviceContactsHelper
                            .insertDeviceContactReturning(
                                getApplication(),
                                contact.name,
                                contact.primaryNumber,
                                contact.sipUri
                            )
                    } else {
                        null
                    }
                    if (inserted != null) {
                        toStore = contact.copy(
                            isDeviceContact = true,
                            deviceContactId = inserted.deviceContactId,
                            deviceLookupKey = inserted.deviceLookupKey,
                            accountType = inserted.accountType,
                            accountName = inserted.accountName
                        )
                        result = SaveContactResult.SAVED_TO_DEVICE_AND_APP
                    } else {
                        result = SaveContactResult.DEVICE_SAVE_FAILED
                    }
                } else if (contact.isDeviceContact) {
                    val updated = app.netlify.ringiva.data.DeviceContactsHelper
                        .hasWritePermission(getApplication()) &&
                        app.netlify.ringiva.data.DeviceContactsHelper
                            .updateDeviceContact(
                                getApplication(),
                                contact,
                                contact.name,
                                contact.primaryNumber
                            )
                    result = if (updated) {
                        SaveContactResult.SAVED_TO_DEVICE_AND_APP
                    } else {
                        SaveContactResult.DEVICE_SAVE_FAILED
                    }
                }

                if (toStore.id == 0L) {
                    db.contactDao().insertContact(toStore)
                } else {
                    db.contactDao().updateContact(toStore)
                }
                // Explicitly saving clears any tombstone for this
                // contact, so sync keeps it from now on.
                val keys = ContactsReconcile.tombstoneKeysFor(toStore).toList()
                if (keys.isNotEmpty()) {
                    db.contactDao().deleteTombstones(keys)
                }
                withContext(Dispatchers.Main) { onComplete(result) }
            } catch (e: Throwable) {
                SipLogger.log("RingivaViewModel", "saveContact error: ${e.message}", true)
                withContext(Dispatchers.Main) {
                    onComplete(SaveContactResult.FAILED)
                }
            }
        }
    }

    fun deleteContact(
        contact: ContactEntity,
        onComplete: (Boolean) -> Unit = {}
    ) {
        deleteContact(contact, deleteFromDevice = true, onComplete = onComplete)
    }

    /**
     * Honest delete (audit R-08): when the phone-book delete fails,
     * the Ringiva row is KEPT and false is reported — the old code
     * deleted the row anyway and the next sync resurrected the
     * contact. [deleteFromDevice] = false is the explicit
     * "remove from Ringiva only" choice: row deleted, tombstone
     * written, phone-book copy untouched and never re-synced.
     * The UI confirm dialog must offer/report these honestly.
     */
    fun deleteContact(
        contact: ContactEntity,
        deleteFromDevice: Boolean,
        onComplete: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (contact.isDeviceContact && deleteFromDevice) {
                    val deviceDeleted = app.netlify.ringiva.data.DeviceContactsHelper
                        .deleteDeviceContact(getApplication(), contact)
                    if (!deviceDeleted) {
                        withContext(Dispatchers.Main) { onComplete(false) }
                        return@launch
                    }
                }
                db.withTransaction {
                    // Tombstone first, in the same transaction as the
                    // row delete, so no sync can resurrect it.
                    val keys = ContactsReconcile.tombstoneKeysFor(contact)
                    if (keys.isNotEmpty()) {
                        db.contactDao().insertTombstones(
                            keys.map {
                                app.netlify.ringiva.data.entity
                                    .DeletedDeviceContactEntity(it)
                            }
                        )
                    }
                    db.contactDao().deleteContact(contact)
                }
                withContext(Dispatchers.Main) { onComplete(true) }
            } catch (e: Throwable) {
                SipLogger.log("RingivaViewModel", "deleteContact error: ${e.message}", true)
                withContext(Dispatchers.Main) { onComplete(false) }
            }
        }
    }

    // Call Screen Studio Controls
    fun updateCallScreenConfig(config: app.netlify.ringiva.data.preferences.CallScreenConfig) {
        preferences.updateCallScreenConfig(config)
    }

    // Blocked numbers

    /**
     * Creates a blocked rule (audit M-05). [blockType] is one of
     * BlockedMatcher.TYPE_NUMBER / TYPE_SIP_URI / TYPE_PREFIX /
     * TYPE_ANONYMOUS — prefix and anonymous rules are creatable
     * through here; the settings dialog needs a type picker to
     * reach them (UI-stream hook). Matching itself is canonical
     * (BlockedMatcher), so +91/91/0/bare presentations of a blocked
     * number all match. Canonical duplicates are refused honestly
     * via [onComplete] instead of stacking identical rules.
     * Returns false synchronously when validation fails.
     */
    fun blockNumber(
        numberOrUri: String,
        label: String = "Blocked Caller",
        blockType: String? = null,
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        val type = blockType ?: if (numberOrUri.contains("@")) {
            BlockedMatcher.TYPE_SIP_URI
        } else {
            BlockedMatcher.TYPE_NUMBER
        }
        val pattern = if (type == BlockedMatcher.TYPE_ANONYMOUS) {
            "Anonymous"
        } else {
            numberOrUri.trim()
        }
        val error = BlockedMatcher.validateNewRule(pattern, type)
        if (error != null) {
            android.widget.Toast.makeText(
                getApplication(), error, android.widget.Toast.LENGTH_SHORT
            ).show()
            onComplete(false)
            return false
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val newKey = BlockedMatcher.dedupeKey(pattern, type)
                val existing = db.blockedNumberDao().getAllBlockedList()
                val duplicate = existing.any {
                    BlockedMatcher.dedupeKey(it.pattern, it.blockType) == newKey
                }
                if (duplicate) {
                    withContext(Dispatchers.Main) { onComplete(false) }
                    return@launch
                }
                db.blockedNumberDao().insertBlocked(
                    BlockedNumberEntity(
                        pattern = pattern,
                        blockType = type,
                        label = label.ifBlank { "Blocked Caller" }
                    )
                )
                withContext(Dispatchers.Main) { onComplete(true) }
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "blockNumber failed: ${t.message}", true)
                withContext(Dispatchers.Main) { onComplete(false) }
            }
        }
        return true
    }

    fun unblock(blocked: BlockedNumberEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                db.blockedNumberDao().deleteBlocked(blocked)
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "unblock failed: ${t.message}", true)
            }
        }
    }

    // Call History. Retention (audit M-25, recorded choice): NO
    // automatic deletion — history is the user's record and only
    // their own delete/clear below removes rows. Indexes keep the
    // unbounded list fast.
    fun deleteCallRecord(call: CallRecordEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                db.callRecordDao().deleteCall(call)
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "deleteCallRecord failed: ${t.message}", true)
            }
        }
    }

    // Recordings
    fun deleteRecording(rec: CallRecordingEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            // FIX (1.1.25, M-36): UI deletes the file with a checked
            // result first; here only the DB row is removed.
            try {
                db.callRecordingDao().deleteRecording(rec)
            } catch (t: Throwable) {
                SipLogger.log("RingivaViewModel", "deleteRecording failed: ${t.message}", true)
            }
        }
    }

    // Codecs toggle & priority — persisted, then applied to the engine via
    // codecSetPriority (0 = disabled). The list is re-read from the engine
    // afterwards, so a toggle the engine cannot apply disappears.
    fun toggleCodec(codecId: String) {
        // FIX (1.1.25, M-08): never disable the last enabled codec —
        // a call with no audio codec cannot work.
        val current = _codecs.value
        val target = current.firstOrNull { it.id == codecId } ?: return
        if (target.isEnabled && current.count { it.isEnabled } <= 1) return
        val updated = current.map {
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

    fun getNetworkInfo(): Pair<String, String> {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Pair("Unknown", "Unavailable")
        val network = cm.activeNetwork ?: return Pair("No Connection", "Disconnected")
        val caps = cm.getNetworkCapabilities(network) ?: return Pair("Unknown", "No capabilities")
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Pair("Wi-Fi", "Connected")
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Pair("Mobile Data", "Connected")
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Pair("Ethernet", "Connected")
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
                    apkUrl = release.apkUrl,
                    apkSizeBytes = release.apkSizeBytes,
                    apkDigestSha256 = release.apkDigestSha256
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
                    apkUrl = release.apkUrl,
                    apkSizeBytes = release.apkSizeBytes,
                    apkDigestSha256 = release.apkDigestSha256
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
        // FIX (1.1.25, R-11): Cancel really cancels the download.
        try { UpdateInstaller.cancelActiveDownload() } catch (_: Throwable) {}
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
