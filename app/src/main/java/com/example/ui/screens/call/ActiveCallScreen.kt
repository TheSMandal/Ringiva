package com.example.ui.screens.call

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.audio.AudioDeviceRoute
import com.example.data.SipUriUtils
import com.example.data.preferences.CallScreenConfig
import com.example.sip.ActiveCallSession
import com.example.sip.CallState
import com.example.ui.components.DialPadView
import com.example.ui.theme.VoiphoneCallRed
import com.example.ui.theme.VoiphoneGreen
import com.example.ui.viewmodel.VoiphoneViewModel
import com.example.ui.theme.SteelBlue

@Composable
fun ActiveCallScreen(
    session: ActiveCallSession,
    viewModel: VoiphoneViewModel,
    modifier: Modifier = Modifier
) {
    BackHandler {
        // Prevent accidental back dismiss; user must tap end call
    }

    var showDtmfKeypad by remember { mutableStateOf(false) }
    var showTransferDialog by remember { mutableStateOf(false) }
    var showRouteChooser by remember { mutableStateOf(false) }
    val dialConfig by viewModel.dialPadConfig.collectAsState()
    val screenConfig by viewModel.callScreenConfig.collectAsState()
    val currentAudioRoute by viewModel.currentAudioRoute.collectAsState()
    val speakerRoutes by viewModel.speakerRoutes.collectAsState()

    val identity = SipUriUtils.buildIdentity(
        rawName = session.remoteName,
        rawNumberOrUri = session.remoteNumber.ifBlank { session.remoteSipUri },
        accountName = session.accountName
    )

    val customBgColor = try {
        Color(android.graphics.Color.parseColor(screenConfig.solidColorHex))
    } catch (_: Throwable) {
        Color(0xFF050709)
    }

    val accentColor = try {
        Color(android.graphics.Color.parseColor(screenConfig.accentColorHex))
    } catch (_: Throwable) {
        VoiphoneGreen
    }

    val durationMins = session.durationSeconds / 60
    val durationSecs = session.durationSeconds % 60
    val durationText = String.format("%02d:%02d", durationMins, durationSecs)

    val callStatusText = when (session.state) {
        CallState.DIALING -> "Calling..."
        CallState.RINGING -> "Ringing..."
        CallState.CONNECTED -> durationText
        CallState.ON_HOLD -> "On Hold ($durationText)"
        CallState.TRANSFERRING -> "Transferring..."
        CallState.DISCONNECTED -> "Call Ended"
        else -> "Connecting..."
    }

    val statusColor = when {
        session.isOnHold -> Color(0xFFF59E0B)
        session.state == CallState.CONNECTED -> accentColor
        session.state == CallState.DISCONNECTED -> VoiphoneCallRed
        else -> Color.White.copy(alpha = 0.7f)
    }

    // The Speaker button shows the CURRENT route at a glance (icon +
    // label change with it): Earpiece / Speaker (loudspeaker) /
    // Bluetooth. It is the only audio-route button on this screen.
    val routeIcon = audioRouteIcon(currentAudioRoute)
    val routeLabel = audioRouteLabel(currentAudioRoute)

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                when (screenConfig.backgroundType) {
                    "Gradient" -> Modifier.background(CallScreenConfig.getGradientBrush(screenConfig.gradientId))
                    "Solid" -> Modifier.background(customBgColor)
                    else -> Modifier.background(Color.Black)
                }
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Optional Custom Gallery Image Background with Scrim
        if (screenConfig.backgroundType == "Image" && !screenConfig.customImageUri.isNullOrBlank()) {
            AsyncImage(
                model = Uri.parse(screenConfig.customImageUri),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.6f),
                                Color.Black.copy(alpha = 0.88f)
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. Top Recipient Identity (Name, Number, Status, Avatar)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 16.dp)
            ) {
                // Recording Badge Indicator if active
                if (session.isRecording) {
                    Surface(
                        shape = CircleShape,
                        color = VoiphoneCallRed.copy(alpha = 0.2f),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(VoiphoneCallRed)
                            )
                            Text(
                                text = "RECORDING",
                                color = VoiphoneCallRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                    }
                }

                // Account Banner if enabled
                if (screenConfig.showAccountBanner && session.accountName.isNotBlank()) {
                    Text(
                        text = "via ${session.accountName}",
                        color = accentColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Contact Name
                Text(
                    text = identity.displayName,
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )

                // Dialed Number (only shown if distinct from display name)
                if (identity.displayNumber.isNotBlank() && identity.displayNumber != identity.displayName) {
                    Text(
                        text = identity.displayNumber,
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Normal
                    )
                }

                // Call State / Timer
                Text(
                    text = callStatusText,
                    color = statusColor,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(Modifier.height(8.dp))

                // Avatar matching OEM preset
                val initial = identity.displayName.take(1).uppercase().ifBlank { "?" }
                val avatarColor = try {
                    Color(android.graphics.Color.parseColor(identity.avatarColorHex))
                } catch (_: Throwable) {
                    accentColor
                }

                when (screenConfig.avatarStyle) {
                    "GlowCircle" -> {
                        Box(
                            modifier = Modifier
                                .size(96.dp)
                                .border(2.5.dp, accentColor.copy(alpha = 0.8f), CircleShape)
                                .padding(5.dp)
                                .clip(CircleShape)
                                .background(avatarColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 38.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    "SquareRound" -> {
                        Box(
                            modifier = Modifier
                                .size(90.dp)
                                .clip(RoundedCornerShape(26.dp))
                                .background(avatarColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    "Minimal" -> {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .border(1.5.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.1f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    else -> {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(CircleShape)
                                .background(avatarColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 38.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // 2. Center Content: In-Call DTMF dialpad OR 2x3 Controls Matrix
            if (showDtmfKeypad) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    DialPadView(
                        config = dialConfig.copy(buttonSizeDp = 58, spacingDp = 10),
                        onDigitPress = { digit -> viewModel.sendDtmf(digit) },
                        onZeroLongPress = {},
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { showDtmfKeypad = false }) {
                        Text(
                            text = "Hide Keypad",
                            color = accentColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else {
                // 2x3 In-Call Action Grid (Mute, Keypad, Audio Route / Bluetooth, Hold, Record, Transfer)
                Column(
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Row 1: Mute | Keypad | Audio Route (Bluetooth/Speaker/Earpiece)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        InCallActionButton(
                            icon = if (session.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            label = if (session.isMuted) "Unmute" else "Mute",
                            isActive = session.isMuted,
                            activeColor = accentColor,
                            onClick = { viewModel.toggleMute() }
                        )

                        InCallActionButton(
                            icon = Icons.Default.Dialpad,
                            label = "Keypad",
                            isActive = showDtmfKeypad,
                            onClick = { showDtmfKeypad = true }
                        )

                        // ONE Speaker button for all three routes: a tap
                        // cycles Earpiece → Loudspeaker → Bluetooth
                        // (Bluetooth only while one is connected); a
                        // long-press opens the route chooser instead.
                        InCallActionButton(
                            icon = routeIcon,
                            label = routeLabel,
                            isActive = currentAudioRoute == AudioDeviceRoute.BLUETOOTH || currentAudioRoute == AudioDeviceRoute.SPEAKERPHONE,
                            activeColor = if (currentAudioRoute == AudioDeviceRoute.BLUETOOTH) Color(0xFF3B82F6) else accentColor,
                            onClick = { viewModel.toggleAudioRoute() },
                            onLongClick = { showRouteChooser = true }
                        )
                    }

                    // Row 2: Hold | Record | Transfer
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        InCallActionButton(
                            icon = if (session.isOnHold) Icons.Default.PlayArrow else Icons.Default.Pause,
                            label = if (session.isOnHold) "Unhold" else "Hold",
                            isActive = session.isOnHold,
                            activeColor = Color(0xFFF59E0B),
                            onClick = { viewModel.toggleHold() }
                        )

                        InCallActionButton(
                            icon = Icons.Default.FiberManualRecord,
                            label = if (session.isRecording) "Stop Rec" else "Record",
                            isActive = session.isRecording,
                            activeColor = VoiphoneCallRed,
                            onClick = { viewModel.toggleRecording() }
                        )

                        InCallActionButton(
                            icon = Icons.Default.PhoneForwarded,
                            label = "Transfer",
                            isActive = false,
                            onClick = { showTransferDialog = true }
                        )
                    }
                }
            }

            // 3. Bottom: Prominent End Call Button
            Surface(
                shape = if (screenConfig.buttonShape == "RoundedSquare") RoundedCornerShape(22.dp) else CircleShape,
                color = VoiphoneCallRed,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .size(68.dp)
                    .clickable { viewModel.endCall() }
                    .testTag("end_call_button")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(
                        imageVector = Icons.Default.CallEnd,
                        contentDescription = "End Call",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }
        }
    }

    if (showTransferDialog) {
        CallTransferDialog(
            onDismiss = { showTransferDialog = false },
            onTransfer = { target, isAttended ->
                viewModel.transferCall(target, isAttended)
                showTransferDialog = false
            }
        )
    }

    if (showRouteChooser) {
        AudioRouteChooserDialog(
            routes = speakerRoutes,
            currentRoute = currentAudioRoute,
            onRouteSelected = { route ->
                viewModel.setAudioRoute(route)
                showRouteChooser = false
            },
            onDismiss = { showRouteChooser = false }
        )
    }
}

private fun audioRouteIcon(route: AudioDeviceRoute): ImageVector = when (route) {
    AudioDeviceRoute.BLUETOOTH -> Icons.Default.BluetoothAudio
    AudioDeviceRoute.SPEAKERPHONE -> Icons.Default.VolumeUp
    AudioDeviceRoute.WIRED_HEADSET -> Icons.Default.Headset
    AudioDeviceRoute.EARPIECE -> Icons.Default.PhoneInTalk
}

private fun audioRouteLabel(route: AudioDeviceRoute): String = when (route) {
    AudioDeviceRoute.BLUETOOTH -> "Bluetooth"
    AudioDeviceRoute.SPEAKERPHONE -> "Speaker"
    AudioDeviceRoute.WIRED_HEADSET -> "Headset"
    AudioDeviceRoute.EARPIECE -> "Earpiece"
}

/** Long-press chooser for the Speaker button: jump straight to a
 *  route instead of tapping through the cycle. The list comes from
 *  speakerRoutes, so Bluetooth appears here ONLY while a Bluetooth
 *  audio device is actually connected — it is never listed (not even
 *  greyed out) when nothing is connected. */
@Composable
private fun AudioRouteChooserDialog(
    routes: List<AudioDeviceRoute>,
    currentRoute: AudioDeviceRoute,
    onRouteSelected: (AudioDeviceRoute) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Audio output",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                routes.forEach { route ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onRouteSelected(route) }
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = audioRouteIcon(route),
                            contentDescription = null,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = audioRouteLabel(route),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        if (route == currentRoute) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Current route",
                                tint = VoiphoneGreen
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        shape = RoundedCornerShape(16.dp)
    )
}

@Composable
private fun InCallActionButton(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    activeColor: Color = SteelBlue,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val buttonBg = if (isActive) activeColor else Color.White.copy(alpha = 0.15f)
    val iconColor = Color.White

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = buttonBg,
            modifier = Modifier
                .size(60.dp)
                .then(
                    if (onLongClick != null) {
                        // Long-press without the experimental
                        // combinedClickable API (see the v1.1.5 CI
                        // lesson): pointerInput + detectTapGestures,
                        // the pattern the dial-pad keys use.
                        Modifier.pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { onClick() },
                                onLongPress = { onLongClick() }
                            )
                        }
                    } else {
                        Modifier.clickable { onClick() }
                    }
                )
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = iconColor,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        Text(
            text = label,
            color = if (isActive) activeColor else Color.White.copy(alpha = 0.8f),
            fontSize = 12.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}
