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
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.example.ui.theme.VoiphoneGreen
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
 * 4-Tab Bottom Navigation matching Vivo Stock Phone:
 * 1. Dial (Keypad + Recent Calls)
 * 2. Contacts
 * 3. Favourites
 * 4. Settings
 */
@Composable
fun VoiphoneBottomNav(
    currentScreen: NavScreen,
    onSelectTab: (NavScreen) -> Unit
) {
    val unselectedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)

    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp,
        windowInsets = WindowInsets.navigationBars
    ) {
        val isDialSelected = currentScreen == NavScreen.Dial || currentScreen == NavScreen.Keypad || currentScreen == NavScreen.Recents

        // 1. Dial
        NavigationBarItem(
            selected = isDialSelected,
            onClick = { onSelectTab(NavScreen.Dial) },
            icon = { Icon(Icons.Default.Dialpad, contentDescription = "Dial") },
            label = {
                Text(
                    "Dial",
                    fontSize = 11.sp,
                    fontWeight = if (isDialSelected) FontWeight.Bold else FontWeight.Normal
                )
            },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = VoiphoneGreen,
                selectedTextColor = VoiphoneGreen,
                unselectedIconColor = unselectedColor,
                unselectedTextColor = unselectedColor,
                indicatorColor = Color.Transparent
            ),
            modifier = Modifier.testTag("nav_dial")
        )

        // 2. Contacts
        val isContactsSelected = currentScreen == NavScreen.Contacts
        NavigationBarItem(
            selected = isContactsSelected,
            onClick = { onSelectTab(NavScreen.Contacts) },
            icon = { Icon(Icons.Default.Contacts, contentDescription = "Contacts") },
            label = {
                Text(
                    "Contacts",
                    fontSize = 11.sp,
                    fontWeight = if (isContactsSelected) FontWeight.Bold else FontWeight.Normal
                )
            },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = VoiphoneGreen,
                selectedTextColor = VoiphoneGreen,
                unselectedIconColor = unselectedColor,
                unselectedTextColor = unselectedColor,
                indicatorColor = Color.Transparent
            ),
            modifier = Modifier.testTag("nav_contacts")
        )

        // 3. Favourites
        val isFavSelected = currentScreen == NavScreen.Favorites
        NavigationBarItem(
            selected = isFavSelected,
            onClick = { onSelectTab(NavScreen.Favorites) },
            icon = { Icon(Icons.Default.Star, contentDescription = "Favourites") },
            label = {
                Text(
                    "Favourites",
                    fontSize = 11.sp,
                    fontWeight = if (isFavSelected) FontWeight.Bold else FontWeight.Normal
                )
            },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = VoiphoneGreen,
                selectedTextColor = VoiphoneGreen,
                unselectedIconColor = unselectedColor,
                unselectedTextColor = unselectedColor,
                indicatorColor = Color.Transparent
            ),
            modifier = Modifier.testTag("nav_favorites")
        )

        // 4. Settings
        val isSettingsSelected = currentScreen == NavScreen.Settings
        NavigationBarItem(
            selected = isSettingsSelected,
            onClick = { onSelectTab(NavScreen.Settings) },
            icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
            label = {
                Text(
                    "Settings",
                    fontSize = 11.sp,
                    fontWeight = if (isSettingsSelected) FontWeight.Bold else FontWeight.Normal
                )
            },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = VoiphoneGreen,
                selectedTextColor = VoiphoneGreen,
                unselectedIconColor = unselectedColor,
                unselectedTextColor = unselectedColor,
                indicatorColor = Color.Transparent
            ),
            modifier = Modifier.testTag("nav_settings")
        )
    }
}
