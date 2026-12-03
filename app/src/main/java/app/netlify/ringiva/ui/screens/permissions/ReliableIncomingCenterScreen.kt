package app.netlify.ringiva.ui.screens.permissions

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager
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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activeAccount by viewModel.activeAccount.collectAsState()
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

    // 3. Battery Optimization Exemption Check
    val hasBatteryExemption = viewModel.checkBatteryOptimization()

    // 4. SIP Registration Check
    val isSipRegistered = activeAccount?.status == "Registered"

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
                context.startActivity(intent)
            }
        ),
        ReliableStatusItem(
            title = "SIP Account Registration",
            description = "Active SIP account must be registered with the server registrar to route incoming calls.",
            icon = Icons.Default.AccountCircle,
            isOk = isSipRegistered,
            failureReason = if (activeAccount == null) "No SIP account configured" else "SIP account not registered (${activeAccount?.status})",
            fixAction = {
                if (activeAccount != null) {
                    viewModel.testAccountRegistration(activeAccount!!)
                }
            }
        ),
        ReliableStatusItem(
            title = "Battery Optimization",
            description = "Must be exempted from OS Doze mode so Android does not suspend background sockets.",
            icon = Icons.Default.BatteryChargingFull,
            isOk = hasBatteryExemption,
            failureReason = "Battery optimization may interfere with background incoming calls",
            fixAction = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        context.startActivity(intent)
                    } catch (_: Exception) {
                        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        context.startActivity(intent)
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
            fixAction = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
                context.startActivity(intent)
            }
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
                    try {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    } catch (_: Exception) {}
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
                            try {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            } catch (_: Exception) {}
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
                            try {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            } catch (_: Exception) {}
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
            isOk = isKeepAliveRunning,
            failureReason = "Background service is not running — incoming calls may be missed",
            fixAction = {
                // FIX (1.1.19): this Fix exists to make the background
                // service run. If the user turned its notification off
                // in Settings → Notifications, the service cannot start
                // without the switch lying about it — so tapping Fix
                // turns the switch back ON first, then starts it.
                viewModel.preferences.updateNotificationConfig(
                    viewModel.preferences.notificationConfig.value.copy(backgroundService = true)
                )
                SipKeepAliveService.start(context)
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
                    try {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    } catch (_: Exception) {}
                }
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
                                text = "All system permissions, battery exemptions, and SIP network sockets are verified. Ringiva is fully prepared to receive incoming calls when backgrounded or locked.",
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
                                context.startActivity(intent)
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
}
