package com.example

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.entity.SipAccountEntity
import com.example.ui.components.VivoContactsIcon
import com.example.ui.components.VivoDialIcon
import com.example.ui.components.VivoFavIcon
import com.example.ui.components.VoiphoneTopBar
import com.example.ui.navigation.NavScreen
import com.example.ui.screens.about.AboutScreen
import com.example.ui.screens.accounts.AddEditAccountScreen
import com.example.ui.screens.accounts.SipAccountsScreen
import com.example.ui.screens.blocked.BlockedNumbersScreen
import com.example.ui.screens.call.ActiveCallScreen
import com.example.ui.screens.call.IncomingCallScreen
import com.example.ui.screens.contacts.ContactsScreen
import com.example.ui.screens.customize.DialPadCustomizerScreen
import com.example.ui.screens.diagnostics.NetworkDiagnosticsScreen
import com.example.ui.screens.diagnostics.SipDiagnosticsScreen
import com.example.ui.screens.dnd.DndSettingsScreen
import com.example.ui.screens.favorites.FavoritesScreen
import com.example.ui.screens.keypad.KeypadScreen
import com.example.ui.screens.permissions.ReliableIncomingCenterScreen
import com.example.ui.screens.recordings.RecordingsScreen
import com.example.ui.screens.settings.AudioQualityScreen
import com.example.ui.screens.settings.CodecsSettingsScreen
import com.example.ui.screens.settings.CountryDialingSettingsScreen
import com.example.ui.screens.settings.RingtoneSettingsScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.VivoCallGreen
import com.example.ui.theme.VivoNavInactiveDark
import com.example.ui.theme.VivoNavInactiveLight
import com.example.ui.theme.VoiphoneTheme
import com.example.ui.viewmodel.VoiphoneViewModel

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

    private val viewModel: VoiphoneViewModel by viewModels()

    // M8: pending sip: target from an external intent (ACTION_DIAL /
    // ACTION_VIEW). Held as state so onNewIntent (singleTask) can prefill
    // the keypad without changing the screen or adding any UI.
    private var pendingSipTarget by mutableStateOf<String?>(null)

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyIncomingCallWindowFlags(intent)

        // M8: a sip: link that launched the app prefills the keypad.
        pendingSipTarget = extractSipTarget(intent)

        val permissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permsResult ->
            if (permsResult[android.Manifest.permission.READ_CONTACTS] == true) {
                viewModel.syncDeviceContacts()
            }
        }

        val perms = mutableListOf(
            android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.READ_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())

        setContent {
            val themeConfig by viewModel.themeConfig.collectAsState()
            val activeCall by viewModel.activeCall.collectAsState()
            val incomingCall by viewModel.incomingCall.collectAsState()
            val activeAccount by viewModel.activeAccount.collectAsState()

            // Once no call is on screen, drop the lock-screen flags
            // set for the incoming-call launch, so a later normal
            // use of the app never shows over the lock screen.
            LaunchedEffect(incomingCall, activeCall) {
                if (incomingCall == null && activeCall == null) {
                    clearIncomingCallWindowFlags()
                }
            }

            var currentScreen by remember { mutableStateOf<NavScreen>(NavScreen.Dial) }
            var accountToEdit by remember { mutableStateOf<SipAccountEntity?>(null) }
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
                    currentScreen = NavScreen.Dial
                    pendingSipTarget = null
                }
            }

            // Back stack management
            val isMainTab = currentScreen in listOf(
                NavScreen.Dial,
                NavScreen.Contacts,
                NavScreen.Favorites,
                NavScreen.Settings,
                NavScreen.Keypad,
                NavScreen.Recents
            )

            if (!isMainTab) {
                BackHandler {
                    currentScreen = NavScreen.Dial
                }
            } else if (currentScreen != NavScreen.Dial && currentScreen != NavScreen.Keypad) {
                BackHandler {
                    currentScreen = NavScreen.Dial
                }
            }

            VoiphoneTheme(themeMode = themeConfig.themeMode) {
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
                        val isDialTab = currentScreen == NavScreen.Dial || currentScreen == NavScreen.Keypad || currentScreen == NavScreen.Recents
                        Scaffold(
                            topBar = {
                                if (isMainTab) {
                                    VoiphoneTopBar(
                                        currentAccount = activeAccount,
                                        onAccountClick = { currentScreen = NavScreen.SipAccounts },
                                        onReliableCenterClick = { currentScreen = NavScreen.ReliableIncomingCenter },
                                        onSettingsClick = { currentScreen = NavScreen.Settings }
                                    )
                                }
                            },
                            bottomBar = {
                                if (isMainTab) {
                                    VoiphoneBottomNav(
                                        currentScreen = currentScreen,
                                        onSelectTab = { currentScreen = it }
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
                                    is NavScreen.Dial, is NavScreen.Keypad, is NavScreen.Recents -> KeypadScreen(
                                        viewModel = viewModel,
                                        onNavigateToAccounts = { currentScreen = NavScreen.SipAccounts },
                                        onNavigateToCustomizer = { currentScreen = NavScreen.DialPadCustomizer }
                                    )
                                    is NavScreen.Contacts -> ContactsScreen(viewModel = viewModel)
                                    is NavScreen.Favorites -> FavoritesScreen(
                                        viewModel = viewModel,
                                        onNavigateToContacts = { currentScreen = NavScreen.Contacts }
                                    )
                                    is NavScreen.Settings -> SettingsScreen(
                                        viewModel = viewModel,
                                        onNavigateToAccounts = { currentScreen = NavScreen.SipAccounts },
                                        onNavigateToDialPadCustomizer = { currentScreen = NavScreen.DialPadCustomizer },
                                        onNavigateToCallerIdCustomizer = { currentScreen = NavScreen.CallerIdCustomizer },
                                        onNavigateToSipDiagnostics = { currentScreen = NavScreen.SipDiagnostics },
                                        onNavigateToNetworkDiagnostics = { currentScreen = NavScreen.NetworkDiagnostics },
                                        onNavigateToReliableIncoming = { currentScreen = NavScreen.ReliableIncomingCenter },
                                        onNavigateToRecordings = { currentScreen = NavScreen.CallRecordings },
                                        onNavigateToBlocked = { currentScreen = NavScreen.BlockedNumbers },
                                        onNavigateToDnd = { currentScreen = NavScreen.DndSettings },
                                        onNavigateToAudioQuality = { currentScreen = NavScreen.AudioQualitySettings },
                                        onNavigateToRingtone = { currentScreen = NavScreen.RingtoneSettings },
                                        onNavigateToCodecs = { currentScreen = NavScreen.CodecsSettings },
                                        onNavigateToCountryDialing = { currentScreen = NavScreen.CountryDialingSettings },
                                        onNavigateToAbout = { currentScreen = NavScreen.About }
                                    )

                                    // Sub-screens
                                    is NavScreen.SipAccounts -> SipAccountsScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Dial },
                                        onAddNewAccount = {
                                            accountToEdit = null
                                            currentScreen = NavScreen.AddEditAccount
                                        },
                                        onEditAccount = { acc ->
                                            accountToEdit = acc
                                            currentScreen = NavScreen.AddEditAccount
                                        }
                                    )
                                    is NavScreen.AddEditAccount -> AddEditAccountScreen(
                                        accountToEdit = accountToEdit,
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.SipAccounts }
                                    )
                                    is NavScreen.DialPadCustomizer -> DialPadCustomizerScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Dial }
                                    )
                                    is NavScreen.CallerIdCustomizer -> com.example.ui.screens.customize.CallScreenStudioScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.SipDiagnostics -> SipDiagnosticsScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.NetworkDiagnostics -> NetworkDiagnosticsScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.ReliableIncomingCenter -> ReliableIncomingCenterScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Dial }
                                    )
                                    // m2: these routes previously fell into
                                    // else -> KeypadScreen. They are the
                                    // Reliable Incoming Center's territory
                                    // (permissions + battery/background), so
                                    // route them there — logic-only routing,
                                    // no new UI.
                                    is NavScreen.PermissionsCenter, is NavScreen.BatteryBackgroundCenter -> ReliableIncomingCenterScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Dial }
                                    )
                                    is NavScreen.CallRecordings -> RecordingsScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.BlockedNumbers -> BlockedNumbersScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.DndSettings -> DndSettingsScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.AudioQualitySettings -> AudioQualityScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.RingtoneSettings -> RingtoneSettingsScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.CodecsSettings -> CodecsSettingsScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.CountryDialingSettings -> CountryDialingSettingsScreen(
                                        viewModel = viewModel,
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    is NavScreen.About -> AboutScreen(
                                        onBack = { currentScreen = NavScreen.Settings }
                                    )
                                    else -> KeypadScreen(
                                        viewModel = viewModel,
                                        onNavigateToAccounts = { currentScreen = NavScreen.SipAccounts },
                                        onNavigateToCustomizer = { currentScreen = NavScreen.DialPadCustomizer }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Re-register the Telecom phone account whenever the app comes to
    // the foreground (Fix 3): the account can go missing if the system
    // drops it, and SIP "Registered" alone does not bring it back.
    // Cheap no-op when it is already registered and enabled.
    override fun onResume() {
        super.onResume()
        try {
            if (!com.example.telecom.TelecomManagerHelper.isPhoneAccountRegistered(this)) {
                com.example.telecom.TelecomManagerHelper.registerPhoneAccount(this)
            }
        } catch (_: Throwable) {}
    }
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
fun VoiphoneBottomNav(
    currentScreen: NavScreen,
    onSelectTab: (NavScreen) -> Unit
) {
    // The theme mode is not passed in here (signature kept), so detect
    // dark mode from the background luminance.
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val inactiveColor = if (isDarkTheme) VivoNavInactiveDark else VivoNavInactiveLight

    val isDialSelected = currentScreen == NavScreen.Dial || currentScreen == NavScreen.Keypad || currentScreen == NavScreen.Recents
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
