package app.netlify.ringiva

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.sip.SipEngine
import app.netlify.ringiva.ui.components.UpdateAvailableDialog
import app.netlify.ringiva.ui.components.VivoContactsIcon
import app.netlify.ringiva.ui.components.VivoDialIcon
import app.netlify.ringiva.ui.components.VivoFavIcon
import app.netlify.ringiva.ui.components.RingivaTopBar
import app.netlify.ringiva.ui.navigation.NavScreen
import app.netlify.ringiva.ui.screens.about.AboutScreen
import app.netlify.ringiva.ui.screens.accounts.AddEditAccountScreen
import app.netlify.ringiva.ui.screens.accounts.SipAccountsScreen
import app.netlify.ringiva.ui.screens.blocked.BlockedNumbersScreen
import app.netlify.ringiva.ui.screens.call.ActiveCallScreen
import app.netlify.ringiva.ui.screens.call.IncomingCallScreen
import app.netlify.ringiva.ui.screens.contacts.ContactsScreen
import app.netlify.ringiva.ui.screens.customize.DialPadCustomizerScreen
import app.netlify.ringiva.ui.screens.diagnostics.NetworkDiagnosticsScreen
import app.netlify.ringiva.ui.screens.diagnostics.SipDiagnosticsScreen
import app.netlify.ringiva.ui.screens.dnd.DndSettingsScreen
import app.netlify.ringiva.ui.screens.favorites.FavoritesScreen
import app.netlify.ringiva.ui.screens.keypad.KeypadScreen
import app.netlify.ringiva.ui.screens.permissions.ReliableIncomingCenterScreen
import app.netlify.ringiva.ui.screens.recordings.RecordingsScreen
import app.netlify.ringiva.ui.screens.settings.AudioQualityScreen
import app.netlify.ringiva.ui.screens.settings.CodecsSettingsScreen
import app.netlify.ringiva.ui.screens.settings.CountryDialingSettingsScreen
import app.netlify.ringiva.ui.screens.settings.NotificationSettingsScreen
import app.netlify.ringiva.ui.screens.settings.RingtoneSettingsScreen
import app.netlify.ringiva.ui.screens.settings.SettingsScreen
import app.netlify.ringiva.ui.theme.VivoCallGreen
import app.netlify.ringiva.ui.theme.VivoNavInactiveDark
import app.netlify.ringiva.ui.theme.VivoNavInactiveLight
import app.netlify.ringiva.ui.theme.RingivaTheme
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import app.netlify.ringiva.update.UpdateDownloadState
import app.netlify.ringiva.update.UpdateInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    companion object {
        /**
         * Set on the intent that opens the app for an incoming call
         * (the full-screen intent from VoipCallService, and the
         * answer action). MainActivity turns the screen on and shows
         * over the lock screen only for these launches — never for a
         * normal app open.
         */
        const val EXTRA_INCOMING_CALL = "from_incoming_call"
    }

    private val viewModel: RingivaViewModel by viewModels()

    // M8: pending sip: target from an external intent (ACTION_DIAL /
    // ACTION_VIEW). Held as state so onNewIntent (singleTask) can prefill
    // the keypad without changing the screen or adding any UI.
    private var pendingSipTarget by mutableStateOf<String?>(null)

    // FIX (1.1.25, audit M-34): the one-time initial permission
    // request, deferred while a call is ringing/active so a system
    // permission dialog can never cover an incoming call. Fired from
    // setContent once no call is on screen.
    private var initialPermissionRequestPending by mutableStateOf(false)

    /**
     * Incoming-call launch: wake the screen and show over the lock
     * screen, like a native SIM call. A full-screen intent alone does
     * NOT do this — without these flags the activity is created
     * behind the keyguard and the user only sees a notification.
     */
    private fun applyIncomingCallWindowFlags(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_INCOMING_CALL, false) != true) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Drops the incoming-call window flags once no call is on screen. */
    /**
     * FIX (1.1.23, DialDuo 0eae460): pressing a volume key while an
     * incoming call rings silences the ringtone/vibration (standard
     * phone behaviour) and is consumed — the call itself keeps
     * ringing visually and stays answerable; it is never rejected.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            val incoming = SipEngine.incomingCall.value
            if (app.netlify.ringiva.sip.CallVolumePolicy.shouldSilenceRingerOnVolumeKey(
                    keyCode = event.keyCode,
                    state = incoming?.state,
                    isIncoming = incoming?.isIncoming == true
                )
            ) {
                app.netlify.ringiva.service.VoipCallService.silenceRinger()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun clearIncomingCallWindowFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(false)
            setTurnScreenOn(false)
        } else {
            @Suppress("DEPRECATION")
            window.clearFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIncomingCallWindowFlags(intent)
        extractSipTarget(intent)?.let { pendingSipTarget = it }
    }

    /**
     * M8: extracts the destination from a sip:/sips: intent. Returns the
     * address without the scheme, e.g. "alice@example.com" or
     * "+919775663225@10.22.254.2", so the existing keypad/call flow dials
     * exactly that destination. Null when the intent carries no sip: data.
     */
    private fun extractSipTarget(intent: Intent?): String? {
        val uri = intent?.data ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "sip" && scheme != "sips") return null
        val target = uri.schemeSpecificPart
            ?.substringBefore(";")
            ?.substringBefore("?")
            ?.trim()
            .orEmpty()
        return target.ifBlank { null }
    }

    // FIX (1.1.25, audit M-34): registered once as a property (the
    // old code registered and launched on every onCreate, including
    // rotation, and could launch over a ringing incoming call).
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permsResult ->
        if (permsResult[android.Manifest.permission.READ_CONTACTS] == true) {
            viewModel.syncDeviceContacts()
        }
    }

    /** Launches the one-time initial request for whatever is still
     *  missing, and remembers that it was asked — denied permissions
     *  are re-asked at point of use (RingivaPermissionHelper), never
     *  by relaunching this bundle on every start/rotation. */
    private fun launchInitialPermissionRequest() {
        val entryPrefs = getSharedPreferences("ringiva_entry", MODE_PRIVATE)
        entryPrefs.edit().putBoolean("initial_permissions_requested", true).apply()
        initialPermissionRequestPending = false
        val missing = RingivaPermissionHelper.missingInitialPermissions(this)
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyIncomingCallWindowFlags(intent)

        // M8: a sip: link that launched the app prefills the keypad.
        pendingSipTarget = extractSipTarget(intent)

        // FIX (1.1.25, audit M-34): ask once, never during a call.
        // READ_PHONE_NUMBERS is in the bundle now so the Telecom
        // phone account can register from the start instead of
        // failing silently until the Reliable Center is found.
        val alreadyRequested = getSharedPreferences("ringiva_entry", MODE_PRIVATE)
            .getBoolean("initial_permissions_requested", false)
        val callInProgress = SipEngine.incomingCall.value != null ||
            SipEngine.activeCall.value != null
        if (RingivaPermissionHelper.shouldRequestInitial(
                missingCount = RingivaPermissionHelper
                    .missingInitialPermissions(this).size,
                alreadyRequested = alreadyRequested,
                callInProgress = callInProgress
            )
        ) {
            launchInitialPermissionRequest()
        } else if (!alreadyRequested &&
            RingivaPermissionHelper.missingInitialPermissions(this).isNotEmpty()
        ) {
            // A call is on screen: ask as soon as it ends.
            initialPermissionRequestPending = true
        }

        setContent {
            val themeConfig by viewModel.themeConfig.collectAsState()
            val activeCall by viewModel.activeCall.collectAsState()
            val incomingCall by viewModel.incomingCall.collectAsState()
            val activeAccount by viewModel.activeAccount.collectAsState()
            val currentAudioRoute by viewModel.currentAudioRoute.collectAsState()

            // FIX (1.1.23, DialDuo 9a6e550): the hardware volume rocker
            // follows call state — ring stream while an incoming call
            // rings, voice-call stream in a call, music otherwise.
            // Ringiva never set volumeControlStream before.
            LaunchedEffect(activeCall, incomingCall, currentAudioRoute) {
                val session = incomingCall ?: activeCall
                val audioManager = getSystemService(android.content.Context.AUDIO_SERVICE)
                    as? android.media.AudioManager
                @Suppress("DEPRECATION")
                val scoOn = try { audioManager?.isBluetoothScoOn == true } catch (_: Throwable) { false }
                volumeControlStream = app.netlify.ringiva.sip.CallVolumePolicy
                    .resolveVolumeControlStream(
                        state = session?.state,
                        isIncoming = session?.isIncoming == true,
                        route = currentAudioRoute,
                        isBluetoothScoOn = scoOn,
                        sdkInt = Build.VERSION.SDK_INT
                    )
            }

            // In-app updater (1.1.18): check GitHub once per launch,
            // in the background; silent when offline / up to date.
            LaunchedEffect(Unit) { viewModel.checkForUpdate() }

            // FIX (1.1.25, audit M-34): deferred one-time permission
            // request — fires only once no call is ringing/active.
            LaunchedEffect(incomingCall, activeCall, initialPermissionRequestPending) {
                if (initialPermissionRequestPending &&
                    incomingCall == null && activeCall == null
                ) {
                    launchInitialPermissionRequest()
                }
            }

            // Once no call is on screen, drop the lock-screen flags
            // set for the incoming-call launch, so a later normal
            // use of the app never shows over the lock screen.
            LaunchedEffect(incomingCall, activeCall) {
                if (incomingCall == null && activeCall == null) {
                    clearIncomingCallWindowFlags()
                }
            }

            // Real back stack (v1.1.10): Back used to jump straight to
            // Dial from any screen — a single currentScreen var with
            // no history, and both BackHandlers set Dial. Now every
            // navigation pushes, system Back / top-bar Back pops, and
            // Dial is the root: Back there exits the app as before.
            // Bottom-nav tab switches reset the stack to [Dial, tab],
            // so Back from any main tab lands on Dial.
            //
            // FIX (1.1.26, audit m-19): the stack survives process
            // death. It is held as a route CSV in rememberSaveable
            // (the ContactsScreen selection pattern) and decoded on
            // every change; normal navigation behaviour is unchanged.
            var backStackCsv by rememberSaveable {
                mutableStateOf(NavScreen.encodeBackStack(listOf(NavScreen.Dial)))
            }
            val backStack: List<NavScreen> =
                remember(backStackCsv) { NavScreen.decodeBackStack(backStackCsv) }
            fun setBackStack(stack: List<NavScreen>) {
                backStackCsv = NavScreen.encodeBackStack(stack)
            }
            val currentScreen: NavScreen = backStack.last()
            fun navigateTo(screen: NavScreen) {
                if (screen != backStack.last()) setBackStack(backStack + screen)
            }
            fun goBack() {
                if (backStack.size > 1) setBackStack(backStack.dropLast(1))
            }
            fun resetToTab(tab: NavScreen) {
                setBackStack(
                    if (tab == NavScreen.Dial) listOf(NavScreen.Dial)
                    else listOf(NavScreen.Dial, tab)
                )
            }
            // FIX (1.1.26, audit m-19): the account being edited also
            // survives process death — by id, not by entity (the
            // entity is not parcelable and must never be stale). 0 =
            // adding a new account (Room autoGenerate ids start at
            // 1). The entity is resolved from the live accounts flow,
            // so the edit screen always edits the current row.
            var accountToEditId by rememberSaveable { mutableStateOf(0L) }
            val accounts by viewModel.accounts.collectAsState()
            val accountToEdit = accounts.firstOrNull { it.id == accountToEditId }
            // In-call Contacts: the Contacts button on the call screen
            // opens the contact list over the call (the call keeps
            // running); the banner returns to the call screen.
            var showContactsDuringCall by remember { mutableStateOf(false) }
            LaunchedEffect(activeCall) {
                if (activeCall == null) showContactsDuringCall = false
            }

            // M8: sip: link handling — prefill the keypad with the existing
            // keypad state and show the Dial tab. No auto-dial and no new
            // UI: the user taps Call as usual.
            val sipTarget = pendingSipTarget
            LaunchedEffect(sipTarget) {
                if (sipTarget != null) {
                    viewModel.setEnteredNumber(sipTarget)
                    setBackStack(listOf(NavScreen.Dial))
                    pendingSipTarget = null
                }
            }

            val isMainTab = currentScreen in listOf(
                NavScreen.Dial,
                NavScreen.Contacts,
                NavScreen.Favorites,
                NavScreen.Settings
            )

            // Back stack management: system Back pops the stack; at
            // the Dial root the handler is disabled, so Back exits
            // the app as before. During a call Back never dismisses
            // the call screen; on the in-call Contacts overlay it
            // returns to the call (the banner does the same on tap).
            if (incomingCall == null && activeCall == null) {
                BackHandler(enabled = backStack.size > 1) { goBack() }
            } else if (showContactsDuringCall) {
                BackHandler { showContactsDuringCall = false }
            } else {
                BackHandler { /* consume: Back never dismisses a call screen */ }
            }

            RingivaTheme(themeMode = themeConfig.themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    // 1. If there is an active incoming call, display full-screen Incoming Call UI
                    if (incomingCall != null) {
                        IncomingCallScreen(
                            session = incomingCall!!,
                            viewModel = viewModel
                        )
                    }
                    // 2. Else if there is an active connected/dialing call, display full-screen Active Call UI
                    else if (activeCall != null) {
                        if (showContactsDuringCall) {
                            // Contacts over the call: a banner on top
                            // returns to the call screen; the call
                            // itself keeps running underneath.
                            Column(modifier = Modifier.fillMaxSize()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { showContactsDuringCall = false }
                                            .padding(horizontal = 16.dp, vertical = 12.dp)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = null,
                                            tint = Color.White
                                        )
                                        Text(
                                            text = "In call — tap to return to the call",
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                ContactsScreen(
                                    viewModel = viewModel,
                                    inCallMode = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        } else {
                            ActiveCallScreen(
                                session = activeCall!!,
                                viewModel = viewModel,
                                onOpenContacts = { showContactsDuringCall = true }
                            )
                        }
                    }
                    // 3. Normal App Navigation
                    else {
                        val isDialTab = currentScreen == NavScreen.Dial
                        Scaffold(
                            topBar = {
                                if (isMainTab) {
                                    RingivaTopBar(
                                        currentAccount = activeAccount,
                                        onAccountClick = { navigateTo(NavScreen.SipAccounts) },
                                        onReliableCenterClick = { navigateTo(NavScreen.ReliableIncomingCenter) },
                                        onSettingsClick = { navigateTo(NavScreen.Settings) }
                                    )
                                }
                            },
                            bottomBar = {
                                if (isMainTab) {
                                    RingivaBottomNav(
                                        currentScreen = currentScreen,
                                        onSelectTab = { resetToTab(it) }
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        ) { paddingValues ->
                            // Flat Vivo navbar: no floating dock, so the
                            // Scaffold content padding is all the clearance
                            // there is (no extra bottom padding).
                            Box(modifier = Modifier.padding(paddingValues)) {
                                when (currentScreen) {
                                    // 4 Main Tabs
                                    is NavScreen.Dial -> KeypadScreen(
                                        viewModel = viewModel,
                                        onNavigateToAccounts = { navigateTo(NavScreen.SipAccounts) },
                                        onNavigateToCustomizer = { navigateTo(NavScreen.DialPadCustomizer) }
                                    )
                                    is NavScreen.Contacts -> ContactsScreen(viewModel = viewModel)
                                    is NavScreen.Favorites -> FavoritesScreen(
                                        viewModel = viewModel,
                                        onNavigateToContacts = { navigateTo(NavScreen.Contacts) }
                                    )
                                    is NavScreen.Settings -> SettingsScreen(
                                        viewModel = viewModel,
                                        onNavigateToAccounts = { navigateTo(NavScreen.SipAccounts) },
                                        onNavigateToDialPadCustomizer = { navigateTo(NavScreen.DialPadCustomizer) },
                                        onNavigateToCallerIdCustomizer = { navigateTo(NavScreen.CallerIdCustomizer) },
                                        onNavigateToSipDiagnostics = { navigateTo(NavScreen.SipDiagnostics) },
                                        onNavigateToNetworkDiagnostics = { navigateTo(NavScreen.NetworkDiagnostics) },
                                        onNavigateToReliableIncoming = { navigateTo(NavScreen.ReliableIncomingCenter) },
                                        onNavigateToNotifications = { navigateTo(NavScreen.NotificationSettings) },
                                        onNavigateToRecordings = { navigateTo(NavScreen.CallRecordings) },
                                        onNavigateToBlocked = { navigateTo(NavScreen.BlockedNumbers) },
                                        onNavigateToDnd = { navigateTo(NavScreen.DndSettings) },
                                        onNavigateToAudioQuality = { navigateTo(NavScreen.AudioQualitySettings) },
                                        onNavigateToRingtone = { navigateTo(NavScreen.RingtoneSettings) },
                                        onNavigateToCodecs = { navigateTo(NavScreen.CodecsSettings) },
                                        onNavigateToCountryDialing = { navigateTo(NavScreen.CountryDialingSettings) },
                                        onNavigateToAbout = { navigateTo(NavScreen.About) }
                                    )

                                    // Sub-screens
                                    is NavScreen.SipAccounts -> SipAccountsScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() },
                                        onAddNewAccount = {
                                            accountToEditId = 0L
                                            navigateTo(NavScreen.AddEditAccount)
                                        },
                                        onEditAccount = { acc ->
                                            accountToEditId = acc.id
                                            navigateTo(NavScreen.AddEditAccount)
                                        }
                                    )
                                    is NavScreen.AddEditAccount -> {
                                        // FIX (1.1.26, audit m-19): after
                                        // process death the edit id is
                                        // restored before the accounts
                                        // flow emits. Composing the form
                                        // in that window would seed it as
                                        // "New SIP Account" with a blank
                                        // password (the password field is
                                        // plain remember), and Save would
                                        // create a duplicate / overwrite
                                        // the password. Hold the screen
                                        // until the row resolves; in
                                        // normal navigation the account is
                                        // already in the flow, so nothing
                                        // changes. If the account was
                                        // deleted while the process was
                                        // dead this stays blank and system
                                        // Back still pops the stack.
                                        if (accountToEditId == 0L || accountToEdit != null) {
                                            AddEditAccountScreen(
                                                accountToEdit = accountToEdit,
                                                viewModel = viewModel,
                                                onBack = { goBack() }
                                            )
                                        }
                                    }
                                    is NavScreen.DialPadCustomizer -> DialPadCustomizerScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.CallerIdCustomizer -> app.netlify.ringiva.ui.screens.customize.CallScreenStudioScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.SipDiagnostics -> SipDiagnosticsScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.NetworkDiagnostics -> NetworkDiagnosticsScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.ReliableIncomingCenter -> ReliableIncomingCenterScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() },
                                        onNavigateToAddAccount = {
                                            accountToEditId = 0L
                                            navigateTo(NavScreen.AddEditAccount)
                                        }
                                    )
                                    is NavScreen.CallRecordings -> RecordingsScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.BlockedNumbers -> BlockedNumbersScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.DndSettings -> DndSettingsScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.NotificationSettings -> NotificationSettingsScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.AudioQualitySettings -> AudioQualityScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.RingtoneSettings -> RingtoneSettingsScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.CodecsSettings -> CodecsSettingsScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.CountryDialingSettings -> CountryDialingSettingsScreen(
                                        viewModel = viewModel,
                                        onBack = { goBack() }
                                    )
                                    is NavScreen.About -> AboutScreen(
                                        onBack = { goBack() }
                                    )
                                    else -> KeypadScreen(
                                        viewModel = viewModel,
                                        onNavigateToAccounts = { navigateTo(NavScreen.SipAccounts) },
                                        onNavigateToCustomizer = { navigateTo(NavScreen.DialPadCustomizer) }
                                    )
                                }
                            }
                        }
                    }

                    // In-app updater (1.1.18): small popup when a newer
                    // GitHub release exists. PLACEHOLDER styling — the
                    // user previews the popup design first; this layout
                    // will be replaced by the approved design.
                    val updatePrompt by viewModel.updatePrompt.collectAsState()
                    val updateDownload by viewModel.updateDownload.collectAsState()
                    val updateContext = LocalContext.current
                    // FIX (1.1.25, audit R-11): the installer launches
                    // only when the prompt is still showing (a Cancel
                    // that raced the download can never open it), no
                    // call is ringing/active, and the downloaded APK
                    // verifies — package, exact promised version,
                    // size and digest. A failed verification deletes
                    // the file and dismisses honestly.
                    LaunchedEffect(updateDownload, updatePrompt, incomingCall, activeCall) {
                        val ready = updateDownload as? UpdateDownloadState.Ready
                            ?: return@LaunchedEffect
                        val prompt = updatePrompt ?: return@LaunchedEffect
                        if (incomingCall != null || activeCall != null) {
                            return@LaunchedEffect
                        }
                        val verified = withContext(Dispatchers.IO) {
                            UpdateInstaller.verifyDownloadedApk(
                                context = updateContext,
                                apkFile = ready.file,
                                expectedVersionName = prompt.versionName,
                                expectedDigestSha256 = prompt.apkDigestSha256,
                                expectedSizeBytes = prompt.apkSizeBytes
                            )
                        }
                        if (!verified) {
                            viewModel.dismissUpdatePrompt()
                            return@LaunchedEffect
                        }
                        try {
                            updateContext.startActivity(
                                UpdateInstaller.installIntent(updateContext, ready.file)
                            )
                            viewModel.onUpdateInstallLaunched()
                        } catch (_: Throwable) {
                            viewModel.dismissUpdatePrompt()
                        }
                    }
                    // FIX (1.1.25, audit R-11): never overlay the
                    // update popup on a ringing/active call; it shows
                    // once the call ends.
                    if (updatePrompt != null && incomingCall == null && activeCall == null) {
                        UpdateAvailableDialog(
                            prompt = updatePrompt!!,
                            downloadState = updateDownload,
                            onUpdate = {
                                if (!UpdateInstaller.canInstallPackages(updateContext)) {
                                    // No install permission yet: open the
                                    // system screen so the user can allow
                                    // it, keep the popup open so Update
                                    // can be tapped again afterwards.
                                    try {
                                        updateContext.startActivity(
                                            UpdateInstaller.unknownSourcesSettingsIntent(updateContext)
                                        )
                                    } catch (_: Throwable) {
                                    }
                                } else {
                                    viewModel.startUpdateDownload()
                                }
                            },
                            onCancel = {
                                // FIX (1.1.25, audit R-11): Cancel
                                // really cancels the download (token +
                                // disconnect), not just the popup.
                                UpdateInstaller.cancelActiveDownload()
                                viewModel.dismissUpdatePrompt()
                            }
                        )
                    }
                }
            }
        }
    }

    // Re-register the Telecom phone account whenever the app comes to
    // the foreground (Fix 3): the account can go missing if the system
    // drops it, and SIP "Registered" alone does not bring it back.
    // Cheap no-op when it is already registered and enabled.
    //
    // FIX (1.1.22): also re-register SIP on every foreground. The
    // diagnosis (ringiva-v1121-DOZE-DIAGNOSIS.md) proved that opening
    // the app did nothing for dead incoming calls — the registration /
    // NAT binding had lapsed while idle and no code path repaired it
    // (only an outgoing call did). SipEngine refreshes only stale
    // accounts and skips fresh or in-flight ones, so this is cheap.
    override fun onResume() {
        super.onResume()
        try {
            if (!app.netlify.ringiva.telecom.TelecomManagerHelper.isPhoneAccountRegistered(this)) {
                app.netlify.ringiva.telecom.TelecomManagerHelper.registerPhoneAccount(this)
            }
        } catch (_: Throwable) {}
        try {
            SipEngine.refreshRegistrationOnForeground()
        } catch (_: Throwable) {}
    }
}

/**
 * Permission timing helpers (v1.1.25, audit M-34).
 *
 * The initial bundle is asked ONCE (MainActivity remembers it) and
 * never while a call is ringing/active. After that, each permission
 * is re-asked at its point of use through these checks — e.g. the
 * call screen asks for RECORD_AUDIO before answering/dialling when
 * [hasMicPermission] is false, and the audio-route chooser asks for
 * BLUETOOTH_CONNECT via [bluetoothConnectPermission] when the
 * Bluetooth route is chosen and [shouldRequestBluetoothConnect] is
 * true. No permission is ever requested just because the app opened
 * or rotated.
 */
object RingivaPermissionHelper {

    /** The one-time bundle: mic, contacts, phone numbers (Telecom
     *  account registration), notifications on Android 13+. */
    fun initialPermissions(sdkInt: Int = Build.VERSION.SDK_INT): List<String> {
        val perms = mutableListOf(
            android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.READ_PHONE_NUMBERS
        )
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        return perms
    }

    private fun granted(context: android.content.Context, permission: String): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun missingInitialPermissions(context: android.content.Context): List<String> =
        initialPermissions().filter { !granted(context, it) }

    /** Pure timing rule: ask only when something is missing, it has
     *  not been asked before, and no call is ringing/active. */
    fun shouldRequestInitial(
        missingCount: Int,
        alreadyRequested: Boolean,
        callInProgress: Boolean
    ): Boolean = missingCount > 0 && !alreadyRequested && !callInProgress

    fun hasMicPermission(context: android.content.Context): Boolean =
        granted(context, android.Manifest.permission.RECORD_AUDIO)

    fun hasContactsPermission(context: android.content.Context): Boolean =
        granted(context, android.Manifest.permission.READ_CONTACTS)

    /** The runtime Bluetooth permission to request, or null below
     *  Android 12 where the capped legacy BLUETOOTH permission
     *  already covers the route. */
    fun bluetoothConnectPermission(
        sdkInt: Int = Build.VERSION.SDK_INT
    ): String? =
        if (sdkInt >= Build.VERSION_CODES.S) {
            android.Manifest.permission.BLUETOOTH_CONNECT
        } else {
            null
        }

    fun hasBluetoothConnectPermission(context: android.content.Context): Boolean {
        val permission = bluetoothConnectPermission() ?: return true
        return granted(context, permission)
    }

    /** True when choosing the Bluetooth route must first ask for
     *  BLUETOOTH_CONNECT (Android 12+, not yet granted). */
    fun shouldRequestBluetoothConnect(context: android.content.Context): Boolean =
        bluetoothConnectPermission() != null &&
            !hasBluetoothConnectPermission(context)
}

/**
 * Vivo stock flat bottom bar (v15): pinned to the bottom edge, 64dp tall,
 * NO top divider, NO margins, NO floating pill, ONLY 3 tabs
 * (Dial / Contacts / Favourites). Active tab: green #41C364 icon + label;
 * inactive: measured Vivo grey. Icons are the traced Vivo shapes
 * (VivoIcons.kt) — the v15 redraws were proven wrong and are not used.
 * When the current screen is Settings, NO tab is highlighted.
 * Sizes preserve the traced icons' aspect: Dial 19x19, Contacts 24x20,
 * Favourites 22x22 (the v15 spec's 19x18 / 24x18 / 22x20 would squash
 * the true Vivo shapes ~10% vertically).
 */
@Composable
fun RingivaBottomNav(
    currentScreen: NavScreen,
    onSelectTab: (NavScreen) -> Unit
) {
    // The theme mode is not passed in here (signature kept), so detect
    // dark mode from the background luminance.
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val inactiveColor = if (isDarkTheme) VivoNavInactiveDark else VivoNavInactiveLight

    val isDialSelected = currentScreen == NavScreen.Dial
    val isContactsSelected = currentScreen == NavScreen.Contacts
    val isFavSelected = currentScreen == NavScreen.Favorites

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(MaterialTheme.colorScheme.surface),
        verticalAlignment = Alignment.CenterVertically
    ) {
        VivoNavTab(
            selected = isDialSelected,
            icon = VivoDialIcon,
            iconWidth = 19.dp,
            iconHeight = 19.dp,
            label = "Dial",
            contentDescription = "Dial",
            testTag = "nav_dial",
            selectedColor = VivoCallGreen,
            inactiveColor = inactiveColor,
            onClick = { onSelectTab(NavScreen.Dial) }
        )
        VivoNavTab(
            selected = isContactsSelected,
            icon = VivoContactsIcon,
            iconWidth = 24.dp,
            iconHeight = 20.dp,
            label = "Contacts",
            contentDescription = "Contacts",
            testTag = "nav_contacts",
            selectedColor = VivoCallGreen,
            inactiveColor = inactiveColor,
            onClick = { onSelectTab(NavScreen.Contacts) }
        )
        VivoNavTab(
            selected = isFavSelected,
            icon = VivoFavIcon,
            iconWidth = 22.dp,
            iconHeight = 22.dp,
            label = "Favourites",
            contentDescription = "Favourites",
            testTag = "nav_favorites",
            selectedColor = VivoCallGreen,
            inactiveColor = inactiveColor,
            onClick = { onSelectTab(NavScreen.Favorites) }
        )
    }
}

@Composable
private fun RowScope.VivoNavTab(
    selected: Boolean,
    icon: ImageVector,
    iconWidth: androidx.compose.ui.unit.Dp,
    iconHeight: androidx.compose.ui.unit.Dp,
    label: String,
    contentDescription: String,
    testTag: String,
    selectedColor: Color,
    inactiveColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val color = if (selected) selectedColor else inactiveColor
    Box(
        modifier = modifier
            .weight(1f)
            .fillMaxHeight()
            .clickable { onClick() }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = color,
                modifier = Modifier.size(width = iconWidth, height = iconHeight)
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = color
            )
        }
    }
}
