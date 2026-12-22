package app.netlify.ringiva.ui.screens.settings

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.PhoneCallback
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.netlify.ringiva.data.NotificationConfig
import app.netlify.ringiva.service.SipKeepAliveService
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.theme.SteelBorder
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel

/**
 * FIX (1.1.19): Notifications settings (user, 2026-12-03). One ON/OFF
 * switch per notification type the app posts — each switch really gates
 * its notification (see VoipCallService / SipKeepAliveService). ALL
 * default ON: by default everything stays exactly as before; nothing
 * changes until the user flips a switch here. The full-screen incoming
 * call still arrives with every switch off — it is launched directly
 * (Display over other apps), not through a notification.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val notificationConfig by viewModel.notificationConfig.collectAsState()
    var currentConfig by remember(notificationConfig) { mutableStateOf(notificationConfig) }
    val settingsContext = LocalContext.current

    fun apply(updated: NotificationConfig) {
        currentConfig = updated
        viewModel.preferences.updateNotificationConfig(updated)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notifications", fontWeight = FontWeight.Bold) },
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            NotificationToggleCard(
                icon = Icons.Default.PhoneCallback,
                title = "Incoming call notification",
                subtitle = "Full-screen incoming call alert. When off, the full-screen call still arrives — it uses 'Display over other apps' instead of a notification. Without that permission, a locked-phone call rings but shows nothing until you unlock.",
                checked = currentConfig.incomingCall,
                testTag = "notif_incoming_switch",
                onCheckedChange = { apply(currentConfig.copy(incomingCall = it)) }
            )

            NotificationToggleCard(
                icon = Icons.Default.PhoneInTalk,
                title = "Active call notification",
                subtitle = "Ongoing call with duration and End Call. When off, no notification shows during a call.",
                checked = currentConfig.activeCall,
                testTag = "notif_active_switch",
                onCheckedChange = { apply(currentConfig.copy(activeCall = it)) }
            )

            NotificationToggleCard(
                icon = Icons.Default.DoNotDisturbOn,
                title = "Silenced calls (DND) notification",
                subtitle = "Quiet notification for calls silenced by Do Not Disturb. When off, a silenced call waits with no notification at all.",
                checked = currentConfig.silencedCall,
                testTag = "notif_silenced_switch",
                onCheckedChange = { apply(currentConfig.copy(silencedCall = it)) }
            )

            NotificationToggleCard(
                icon = Icons.Default.PlayCircle,
                title = "Background service notification",
                subtitle = "Keeps Ringiva ready for incoming calls while the app is closed. When off, the service stops and incoming calls may not arrive while the app is closed.",
                checked = currentConfig.backgroundService,
                testTag = "notif_service_switch",
                onCheckedChange = {
                    apply(currentConfig.copy(backgroundService = it))
                    // The switch really gates the service: turning it off
                    // stops the running service at once, so its
                    // notification disappears immediately; turning it on
                    // starts it again. SipKeepAliveService.start() itself
                    // also refuses to start while this is off.
                    if (it) {
                        SipKeepAliveService.start(settingsContext)
                    } else {
                        // FIX (1.1.25, R-12): stop() also cancels both
                        // revival alarms, so OFF cannot be undone by a
                        // pending watchdog/heartbeat alarm.
                        try { SipKeepAliveService.stop(settingsContext) } catch (_: Throwable) {}
                    }
                }
            )
        }
    }
}

@Composable
private fun NotificationToggleCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SteelBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                SettingsIconCircle(icon = icon)
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag(testTag)
            )
        }
    }
}
