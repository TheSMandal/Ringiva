package com.example

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.entity.SipAccountEntity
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
import com.example.ui.screens.recents.RecentsScreen
import com.example.ui.screens.recordings.RecordingsScreen
import com.example.ui.screens.settings.AudioQualityScreen
import com.example.ui.screens.settings.CodecsSettingsScreen
import com.example.ui.screens.settings.CountryDialingSettingsScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.SteelDockInactive
import com.example.ui.theme.SteelGreenDark
import com.example.ui.theme.SteelTeal
import com.example.ui.theme.VoiphoneTheme
import com.example.ui.viewmodel.VoiphoneViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: VoiphoneViewModel by viewModels()

    // M8: pending sip: target from an external intent (ACTION_DIAL /
    // ACTION_VIEW). Held as state so onNewIntent (singleTask) can prefill
    // the keypad without changing the screen or adding any UI.
    private var pendingSipTarget by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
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

            var currentScreen by remember { mutableStateOf<NavScreen>(NavScreen.Dial) }
            var accountToEdit by remember { mutableStateOf<SipAccountEntity?>(null) }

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
                        ActiveCallScreen(
                            session = activeCall!!,
                            viewModel = viewModel
                        )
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
                            // 12dp extra clearance below the floating dock
                            // (dock zone 74dp + 12dp = 86dp, as in the preview).
                            Box(modifier = Modifier.padding(paddingValues).padding(bottom = 12.dp)) {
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
}

/**
 * 4-Tab Bottom Navigation — Zayn Play floating glass dock:
 * 1. Dial (Keypad + Recent Calls)
 * 2. Contacts
 * 3. Favourites
 * 4. Settings
 *
 * Translucent white (82%) + shadow, 64dp tall, 16dp side margins, 10dp
 * bottom gap. Selected tab is a fixed green-to-teal gradient pill
 * (#16A34A -> #14B8A6) with white icon + label; unselected tabs are
 * #6B7280.
 *
 * Limitation (honest): true backdrop blur (CSS backdrop-filter: blur)
 * has no Compose equivalent — content scrolling underneath the dock is
 * NOT visibly blurred the way the HTML preview blurs it. Modifier.blur()
 * blurs the composable itself, not the background, so it cannot
 * reproduce this.
 */
@Composable
fun VoiphoneBottomNav(
    currentScreen: NavScreen,
    onSelectTab: (NavScreen) -> Unit
) {
    // The theme mode is not passed in here (signature kept), so detect
    // dark mode from the background luminance: light #F1F5F9 vs dark #000000.
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val dockColor = if (isDarkTheme) {
        Color(0xFF1C1C1E).copy(alpha = 0.85f)
    } else {
        Color.White.copy(alpha = 0.82f)
    }

    val isDialSelected = currentScreen == NavScreen.Dial || currentScreen == NavScreen.Keypad || currentScreen == NavScreen.Recents
    val isContactsSelected = currentScreen == NavScreen.Contacts
    val isFavSelected = currentScreen == NavScreen.Favorites
    val isSettingsSelected = currentScreen == NavScreen.Settings

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = dockColor,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DockTab(
                    selected = isDialSelected,
                    icon = Icons.Default.Dialpad,
                    label = "Dial",
                    contentDescription = "Dial",
                    testTag = "nav_dial",
                    onClick = { onSelectTab(NavScreen.Dial) }
                )
                DockTab(
                    selected = isContactsSelected,
                    icon = Icons.Default.Person,
                    label = "Contacts",
                    contentDescription = "Contacts",
                    testTag = "nav_contacts",
                    onClick = { onSelectTab(NavScreen.Contacts) }
                )
                DockTab(
                    selected = isFavSelected,
                    icon = Icons.Default.Star,
                    label = "Favourites",
                    contentDescription = "Favourites",
                    testTag = "nav_favorites",
                    onClick = { onSelectTab(NavScreen.Favorites) }
                )
                DockTab(
                    selected = isSettingsSelected,
                    icon = Icons.Default.Settings,
                    label = "Settings",
                    contentDescription = "Settings",
                    testTag = "nav_settings",
                    onClick = { onSelectTab(NavScreen.Settings) }
                )
            }
        }
    }
}

@Composable
private fun RowScope.DockTab(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    contentDescription: String,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color.Transparent,
        shadowElevation = if (selected) 4.dp else 0.dp,
        modifier = modifier
            .weight(1f)
            .fillMaxHeight()
            .clickable { onClick() }
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (selected) {
                        Modifier.background(
                            Brush.linearGradient(listOf(SteelGreenDark, SteelTeal)),
                            RoundedCornerShape(999.dp)
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = if (selected) Color.White else SteelDockInactive,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = label,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) Color.White else SteelDockInactive
                )
            }
        }
    }
}
