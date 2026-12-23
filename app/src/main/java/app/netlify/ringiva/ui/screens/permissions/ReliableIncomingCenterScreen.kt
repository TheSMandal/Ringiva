package app.netlify.ringiva.ui.screens.permissions

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import app.netlify.ringiva.service.SipKeepAliveService
import app.netlify.ringiva.sip.NetworkMonitoringManager
import app.netlify.ringiva.telecom.TelecomManagerHelper
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.theme.SteelGreenDark
import app.netlify.ringiva.ui.theme.SteelGreenTint
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

data class ReliableStatusItem(
    val title: String,
    val description: String,
    val icon: ImageVector,
    val isOk: Boolean,
    val failureReason: String? = null,
    val fixAction: (() -> Unit)? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReliableIncomingCenterScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    // M-14: with no SIP account, Fix must go to Add Account instead
    // of doing nothing. MainActivity passes the navigation.
    onNavigateToAddAccount: () -> Unit = {}
) {
    val context = LocalContext.current
    val activeAccount by viewModel.activeAccount.collectAsState()
    val accounts by viewModel.accounts.collectAsState()
    val notificationConfig by viewModel.notificationConfig.collectAsState()
    val networkStatus by NetworkMonitoringManager.getInstance(context).networkStatus.collectAsState()
    val isNetworkOnline by NetworkMonitoringManager.getInstance(context).isNetworkAvailable.collectAsState()

    // Re-check every real permission state when the user comes back
    // from a Settings screen: without this the rows keep showing the
    // values from when the screen was first opened, even after the
    // user flips a switch. Reading refreshTick in the remember() keys
    // below is what re-runs the checks.
    var refreshTick by remember { mutableStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 1. Notification Permission Check
    val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    } else true

    // 2. Microphone Permission Check
    val hasMic = ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.RECORD_AUDIO
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    // 3. Battery Optimization Exemption Check. Unknown (Android did
    // not answer) is not OK — never fake-pass it.
    val batteryExempt: Boolean? = remember(refreshTick) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            true
        } else {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName)
        }
    }
    val hasBatteryExemption = batteryExempt == true

    // 4. SIP Registration Check
    // A switched-off account is never "registered", whatever a
    // stale status row from an older build says (v1.1.27).
    val isSipRegistered = accounts.any {
        it.isEnabled && it.status == "Registered"
    }

    // 5. Full-screen intent permission (Android 14+). Before 14 this
    // is granted at install time; on 14+ the user must switch it on
    // in Settings, or an incoming call only shows as a small
    // notification instead of filling the screen like a SIM call.
    // Never hardcode this to true — NotificationManager is the only
    // source of truth.
    val hasFullScreenIntent = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.canUseFullScreenIntent() == true
        } else {
            true
        }
    }

    // 6. Telecom phone account: is our self-managed account actually
    // registered (and enabled) with the system Telecom service?
    // The state distinguishes MISSING (never registered) from DISABLED
    // (registered but switched off in system Settings — only the user
    // can switch it back on) so Fix can do the right thing.
    val telecomState = remember(refreshTick) {
        TelecomManagerHelper.getPhoneAccountState(context)
    }
    val isTelecomAccountOk = telecomState is TelecomManagerHelper.PhoneAccountState.Registered
    // Last Fix result, shown until the next re-check: a failed Fix
    // must say so instead of silently leaving the old error.
    var telecomFixResult by remember { mutableStateOf<String?>(null) }

    // 7. Background keep-alive service: is the foreground service
    // that holds the SIP stack open actually running in this process?
    val isKeepAliveRunning = remember(refreshTick) {
        SipKeepAliveService.isRunning
    }

    // 8. Display over other apps (SYSTEM_ALERT_WINDOW). The user's
    // rule is ALWAYS full-screen — even while inside another app.
    // A full-screen intent alone cannot do that: unlocked and in use,
    // Android shows only a small banner. Only this permission lets
    // VoipCallService open the call screen directly over any app.
    val canDrawOverlays = remember(refreshTick) {
        Settings.canDrawOverlays(context)
    }

    // Detect Manufacturer Restrictions
    val manufacturer = Build.MANUFACTURER.lowercase()
    val isKnownAggressiveManufacturer = manufacturer.contains("xiaomi") ||
            manufacturer.contains("redmi") ||
            manufacturer.contains("poco") ||
            manufacturer.contains("samsung") ||
            manufacturer.contains("oppo") ||
            manufacturer.contains("realme") ||
            manufacturer.contains("vivo") ||
            manufacturer.contains("oneplus") ||
            manufacturer.contains("huawei")

    val manufacturerAdvice = when {
        manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") ->
            "Xiaomi MIUI / HyperOS: Enable 'Autostart' and set Battery Saver to 'No restrictions' in App Info."
        manufacturer.contains("samsung") ->
            "Samsung One UI: In Device Care -> Battery -> Background usage limits, add Ringiva to 'Never sleeping apps'."
        manufacturer.contains("oppo") || manufacturer.contains("realme") ->
            "Oppo / Realme ColorOS: In App Battery Management, enable 'Allow background activity' and 'Allow auto-startup'."
        manufacturer.contains("vivo") ->
            "Vivo FuntouchOS / OriginOS: In Battery Settings, enable 'High background power consumption' for Ringiva."
        manufacturer.contains("oneplus") ->
            "OnePlus OxygenOS: Set Battery Optimization for Ringiva to 'Don't optimize'."
        manufacturer.contains("huawei") ->
            "Huawei EMUI / HarmonyOS: In App Launch settings, set Ringiva to 'Manage manually' and enable all switches."
        else ->
            "Android System: Ensure background execution and foreground service permissions remain unrestricted."
    }

    // Telecom Phone Account needs READ_PHONE_NUMBERS before
    // TelecomManager.getPhoneAccount() will answer: without it the
    // check throws SecurityException ("Neither user ... has
    // android.permission.READ_PHONE_NUMBERS") and re-registering
    // can never be seen to succeed — which is why the old Fix
    // (retry the same call) failed forever. The Fix button
    // therefore asks for the permission first, through this
    // launcher (same Compose pattern as MainActivity's
    // RequestMultiplePermissions). telecomPermissionDenied tracks
    // that we already asked once: after a denial the system
    // prompt will not reappear, so the next Fix tap opens the
    // app's Settings page where the Phone permission can be
    // switched on by hand.
    var telecomPermissionDenied by remember { mutableStateOf(false) }
    val telecomPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            telecomPermissionDenied = false
            val ok = TelecomManagerHelper.registerPhoneAccount(context)
            telecomFixResult = if (ok) null else "Registration failed — tap Fix to try again"
        } else {
            telecomPermissionDenied = true
            telecomFixResult =
                "Phone permission denied — open Settings and allow the Phone permission for Ringiva"
        }
        refreshTick++
    }

    // Extra real checks (M-14): contacts, Bluetooth, the incoming
    // notification channel, and the background-service switch.
    val hasContacts = remember(refreshTick) {
        ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.READ_CONTACTS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val hasBluetooth = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.BLUETOOTH_CONNECT
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    val incomingChannelOk = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val channel = nm?.getNotificationChannel("voiphone_incoming_calls")
            // Created when the call service first runs; missing is
            // not a failure, switched off is.
            channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
        } else {
            true
        }
    }
    val backgroundSwitchOn = notificationConfig.backgroundService

    var showBackgroundConfirm by remember { mutableStateOf(false) }
    var showMicRationale by remember { mutableStateOf(false) }

    fun openSettingsSafely(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(
                context,
                "Could not open Settings on this phone",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // Point-of-use permission requests (M-34): each Fix asks for the
    // permission it needs, here, instead of dead-ending in Settings.
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(
                context,
                "Microphone permission not granted — calls will have no outgoing audio",
                Toast.LENGTH_LONG
            ).show()
        }
        refreshTick++
    }
    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.syncDeviceContacts()
        } else {
            Toast.makeText(
                context,
                "Contact permission not granted — caller names may not be shown",
                Toast.LENGTH_LONG
            ).show()
        }
        refreshTick++
    }
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(
                context,
                "Bluetooth permission not granted — headset audio may not work",
                Toast.LENGTH_LONG
            ).show()
        }
        refreshTick++
    }

    val items = listOf(
        ReliableStatusItem(
            title = "Notification Permission",
            description = "High-priority incoming call alerts, heads-up popups, and lock-screen ringing.",
            icon = Icons.Default.Notifications,
            isOk = hasNotif,
            failureReason = "Notification permission denied",
            fixAction = {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                openSettingsSafely(intent)
            }
        ),
        ReliableStatusItem(
            title = "SIP Account Registration",
            description = "Active SIP account must be registered with the server registrar to route incoming calls.",
            icon = Icons.Default.AccountCircle,
            isOk = isSipRegistered,
            failureReason = if (accounts.isEmpty()) "No SIP account configured — tap Fix to add one" else "No SIP account is registered",
            fixAction = {
                if (accounts.isEmpty()) {
                    onNavigateToAddAccount()
                } else {
                    val toTest = accounts.firstOrNull { it.status != "Registered" }
                        ?: activeAccount ?: accounts.first()
                    viewModel.testAccountRegistration(toTest)
                }
            }
        ),
        ReliableStatusItem(
            title = "Battery Optimization",
            description = "Must be exempted from OS Doze mode so Android does not suspend background sockets.",
            icon = Icons.Default.BatteryChargingFull,
            isOk = hasBatteryExemption,
            failureReason = if (batteryExempt == null) "Battery status unknown" else "Battery optimization may interfere with background incoming calls",
            fixAction = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        context.startActivity(intent)
                    } catch (_: Exception) {
                        openSettingsSafely(
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        )
                    }
                }
            }
        ),
        ReliableStatusItem(
            title = "Microphone Access",
            description = "Required to transmit audio voice packets upon answering incoming calls.",
            icon = Icons.Default.Mic,
            isOk = hasMic,
            failureReason = "Microphone permission not granted",
            fixAction = { showMicRationale = true }
        ),
        ReliableStatusItem(
            title = "Network Connectivity",
            description = "Current interface: $networkStatus.",
            icon = Icons.Default.Wifi,
            isOk = isNetworkOnline,
            failureReason = "Network unavailable (Offline)",
            fixAction = null
        ),
        ReliableStatusItem(
            title = "Full-Screen Incoming Call",
            description = "Android 14 and newer needs this switched on in Settings, or an incoming call only shows as a small notification instead of filling the screen like a SIM call.",
            icon = Icons.Default.PhoneInTalk,
            isOk = hasFullScreenIntent,
            failureReason = "Full-screen calls are not allowed — open Settings and switch it on",
            fixAction = {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        context.startActivity(intent)
                    } else {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        context.startActivity(intent)
                    }
                } catch (_: Exception) {
                    // Fall back to the app's Settings page if the
                    // special-access screen is missing on this device.
                    openSettingsSafely(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            }
                        )
                }
            }
        ),
        ReliableStatusItem(
            title = "Telecom Phone Account",
            description = "Ringiva's calling account must be registered with the system so incoming calls are routed to the app.",
            icon = Icons.Default.PhoneAndroid,
            isOk = isTelecomAccountOk,
            failureReason = when (val state = telecomState) {
                is TelecomManagerHelper.PhoneAccountState.Disabled ->
                    "Calling account is registered but switched off — open system call settings and enable Ringiva"
                is TelecomManagerHelper.PhoneAccountState.Failed ->
                    if (telecomPermissionDenied) {
                        "Phone permission denied — open Settings and allow the Phone permission for Ringiva"
                    } else {
                        "Registration failed: ${state.reason}"
                    }
                else -> telecomFixResult
                    ?: "Calling account is not registered with the system"
            },
            fixAction = {
                when (telecomState) {
                    // Disabled cannot be fixed by re-registering: only
                    // the user can enable it, in the system call
                    // settings where the account lives.
                    is TelecomManagerHelper.PhoneAccountState.Disabled -> {
                        try {
                            context.startActivity(Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS))
                        } catch (_: Exception) {
                            openSettingsSafely(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    }
                                )
                        }
                    }
                    // Missing / failed: the registration check itself
                    // needs READ_PHONE_NUMBERS — ask for it first.
                    // Only once it is granted can
                    // registerPhoneAccount() be seen to succeed.
                    // Already denied once: the system prompt will not
                    // reappear, so go straight to the app's Settings
                    // page where the Phone permission can be switched
                    // on by hand.
                    else -> {
                        val hasPhoneNumbersPermission = ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.READ_PHONE_NUMBERS
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (hasPhoneNumbersPermission) {
                            val ok = TelecomManagerHelper.registerPhoneAccount(context)
                            telecomFixResult = if (ok) {
                                null
                            } else {
                                "Registration failed — tap Fix to try again"
                            }
                            refreshTick++
                        } else if (telecomPermissionDenied) {
                            openSettingsSafely(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    }
                                )
                        } else {
                            telecomPermissionLauncher.launch(android.Manifest.permission.READ_PHONE_NUMBERS)
                        }
                    }
                }
            }
        ),
        ReliableStatusItem(
            title = "Background Call Service",
            description = "Keeps the app running in the background so incoming calls arrive even when Ringiva is closed.",
            icon = Icons.Default.PlayCircle,
            isOk = isKeepAliveRunning && backgroundSwitchOn,
            failureReason = if (!backgroundSwitchOn) {
                "Background service is switched off in Settings → Notifications"
            } else {
                "Background service is not running — incoming calls may be missed"
            },
            fixAction = {
                // M-14: never flip the user's switch silently. If it
                // is off, ask first (dialog below); if it is already
                // on, just start the service.
                if (backgroundSwitchOn) {
                    SipKeepAliveService.start(context)
                    refreshTick++
                } else {
                    showBackgroundConfirm = true
                }
            }
        ),
        ReliableStatusItem(
            title = "Display Over Other Apps",
            description = "Lets an incoming call fill the whole screen even while you are using another app. Without it, a call that arrives while you are in another app only shows as a small banner at the top.",
            icon = Icons.Default.Fullscreen,
            isOk = canDrawOverlays,
            failureReason = "Not allowed — calls will not fill the screen while you are in another app",
            fixAction = {
                try {
                    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    context.startActivity(intent)
                } catch (_: Exception) {
                    // Fall back to the app's Settings page if the
                    // overlay screen is missing on this device.
                    openSettingsSafely(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            }
                        )
                }
            }
        ),
        ReliableStatusItem(
            title = "Contacts Access",
            description = "Lets Ringiva show caller names and favourite exceptions for incoming calls.",
            icon = Icons.Default.Contacts,
            isOk = hasContacts,
            failureReason = "Contact permission not granted — caller names may not be shown",
            fixAction = {
                contactsPermissionLauncher.launch(android.Manifest.permission.READ_CONTACTS)
            }
        ),
        ReliableStatusItem(
            title = "Bluetooth Access",
            description = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "Needed to use a Bluetooth headset for call audio."
            } else {
                "Not needed on this Android version."
            },
            icon = Icons.Default.Bluetooth,
            isOk = hasBluetooth,
            failureReason = "Bluetooth permission not granted — headset audio may not work",
            fixAction = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    bluetoothPermissionLauncher.launch(
                        android.Manifest.permission.BLUETOOTH_CONNECT
                    )
                }
            }
        ),
        ReliableStatusItem(
            title = "Incoming Call Notification Channel",
            description = "The high-priority channel incoming calls alert through. It is created when the call service first runs.",
            icon = Icons.Default.NotificationsActive,
            isOk = incomingChannelOk,
            failureReason = "Incoming-call notification channel is switched off",
            fixAction = {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                openSettingsSafely(intent)
            }
        )
    )

    val failedItems = items.filter { !it.isOk }
    val isAllReady = failedItems.isEmpty()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reliable Incoming Calls", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        modifier = modifier.fillMaxSize()
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // High-Level Status Indicator Banner
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isAllReady) RingivaGreen.copy(alpha = 0.15f) else Color(0xFFF59E0B).copy(alpha = 0.15f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = if (isAllReady) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (isAllReady) RingivaGreen else Color(0xFFF59E0B),
                        modifier = Modifier.size(36.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (isAllReady) "Incoming Calls: Ready" else "Incoming Calls: Attention Required",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isAllReady) RingivaGreen else Color(0xFFD97706)
                        )
                        if (isAllReady) {
                            Text(
                                text = "All checks above pass. Ringiva is prepared to receive incoming calls when backgrounded or locked.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                text = "Background calls may be delayed or missed due to:\n" +
                                        failedItems.joinToString("\n") { "• " + (it.failureReason ?: it.title) },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Manufacturer Specific Background Guidance
            if (isKnownAggressiveManufacturer) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, SteelBorder),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhoneAndroid,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Device Manufacturer Detected (${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }})",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                        Text(
                            text = manufacturerAdvice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                openSettingsSafely(intent)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("Open Device App Settings", fontSize = 12.sp)
                        }
                    }
                }
            }

            // Individual Component Status Rows
            items.forEach { item ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, SteelBorder),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            // FIX 4: each status icon is wrapped in the
                            // 40dp circle, tinted by status (green ok /
                            // amber not-ok).
                            SettingsIconCircle(
                                icon = item.icon,
                                backgroundColor = if (item.isOk) SteelGreenTint else Color(0xFFF59E0B).copy(alpha = 0.12f),
                                iconTint = if (item.isOk) SteelGreenDark else Color(0xFFD97706)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = item.title,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = item.description,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!item.isOk && item.failureReason != null) {
                                    Text(
                                        text = item.failureReason,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = RingivaCallRed
                                    )
                                }
                            }
                        }

                        if (item.isOk) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = RingivaGreen.copy(alpha = 0.2f)
                            ) {
                                Text(
                                    text = "Ready",
                                    color = RingivaGreen,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        } else if (item.fixAction != null) {
                            Button(
                                onClick = item.fixAction,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text("Fix", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    // M-14: turning the background-service switch back on needs the
    // user's say-so, in the app's existing dialog style.
    if (showBackgroundConfirm) {
        AlertDialog(
            onDismissRequest = { showBackgroundConfirm = false },
            title = { Text("Turn On Background Service?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "The background service is switched off in Settings → Notifications. " +
                        "Turning it on keeps Ringiva ready for incoming calls while the app is closed."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBackgroundConfirm = false
                        viewModel.preferences.updateNotificationConfig(
                            viewModel.preferences.notificationConfig.value.copy(
                                backgroundService = true
                            )
                        )
                        SipKeepAliveService.start(context)
                        refreshTick++
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text("Turn On")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBackgroundConfirm = false }) {
                    Text("Cancel")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }

    // M-34: microphone rationale before the system prompt.
    if (showMicRationale) {
        AlertDialog(
            onDismissRequest = { showMicRationale = false },
            title = { Text("Microphone Access", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Ringiva needs the microphone so the other side can hear you on calls. " +
                        "Without it, calls connect with no outgoing audio."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showMicRationale = false
                        micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text("Allow")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMicRationale = false }) {
                    Text("Not Now")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }
}
