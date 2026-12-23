package app.netlify.ringiva.ui.screens.call

import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import app.netlify.ringiva.audio.AudioDeviceRoute
import app.netlify.ringiva.data.SipUriUtils
import app.netlify.ringiva.data.preferences.CallArrangement
import app.netlify.ringiva.data.preferences.CallControl
import app.netlify.ringiva.data.preferences.CallScreenConfig
import app.netlify.ringiva.data.preferences.EndButtonStyle
import app.netlify.ringiva.sip.ActiveCallSession
import app.netlify.ringiva.sip.CallState
import app.netlify.ringiva.sip.labelOrNull
import app.netlify.ringiva.sip.formatRecordingElapsed
import app.netlify.ringiva.ui.components.DialPadView
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel

/** One of the six in-call controls. All six actually work. */
private data class ControlItem(
    val control: CallControl,
    val icon: ImageVector,
    val label: String,
    val isActive: Boolean,
    val activeColor: Color,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
    // Optional small line under the label (1.1.18: the live recording
    // elapsed time under "Stop Rec", shown only while recording).
    val subLabel: String? = null
)

@Composable
fun ActiveCallScreen(
    session: ActiveCallSession,
    viewModel: RingivaViewModel,
    modifier: Modifier = Modifier,
    onOpenContacts: () -> Unit = {}
) {
    BackHandler {
        // Prevent accidental back dismiss; user must tap end call
    }

    var showDtmfKeypad by remember { mutableStateOf(false) }
    var showRouteChooser by remember { mutableStateOf(false) }
    var showBtRationale by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.setAudioRoute(AudioDeviceRoute.BLUETOOTH)
        } else {
            Toast.makeText(
                context,
                "Bluetooth permission not granted — headset audio may not work",
                Toast.LENGTH_LONG
            ).show()
        }
    }
    val dialConfig by viewModel.dialPadConfig.collectAsState()
    val screenConfig by viewModel.callScreenConfig.collectAsState()
    val currentAudioRoute by viewModel.currentAudioRoute.collectAsState()
    val speakerRoutes by viewModel.speakerRoutes.collectAsState()

    val identity = SipUriUtils.buildIdentity(
        rawName = session.remoteName,
        rawNumberOrUri = session.remoteNumber.ifBlank { session.remoteSipUri },
        accountName = session.accountName
    )

    val design = screenConfig.design
    val fg = screenConfig.fgColor
    val sub = screenConfig.subColor
    val accentColor = screenConfig.accentColor
    val declineColor = screenConfig.declineColor

    val isOutgoing = session.state == CallState.DIALING || session.state == CallState.RINGING
    val arrangement = if (isOutgoing) design.arrangementOutgoing else design.arrangementActive

    val durationMins = session.durationSeconds / 60
    val durationSecs = session.durationSeconds % 60
    val durationText = String.format("%02d:%02d", durationMins, durationSecs)

    val callStatusText = when (session.state) {
        CallState.DIALING -> "Calling..."
        CallState.RINGING -> "Ringing..."
        CallState.CONNECTED -> durationText
        CallState.ON_HOLD -> "On Hold ($durationText)"
        CallState.DISCONNECTED -> "Call Ended"
        else -> "Connecting..."
    }

    val statusColor = when {
        session.isOnHold -> Color(0xFFF59E0B)
        session.state == CallState.CONNECTED -> accentColor
        session.state == CallState.DISCONNECTED -> RingivaCallRed
        else -> sub
    }

    // The Speaker button shows the CURRENT route at a glance (icon +
    // label change with it): Earpiece / Speaker (loudspeaker) /
    // Bluetooth. It is the only audio-route button on this screen.
    val routeIcon = audioRouteIcon(currentAudioRoute)
    val routeLabel = audioRouteLabel(currentAudioRoute)

    // The six controls, in this design's real order. All six work:
    // Mute, Keypad (DTMF), Speaker (v1.1.6 3-way), Hold, Record,
    // Contacts (opens the contacts list over the call).
    val controls = design.buttonOrder.map { control ->
        when (control) {
            CallControl.MUTE -> ControlItem(
                control = control,
                icon = if (session.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                label = if (session.isMuted) "Unmute" else "Mute",
                isActive = session.isMuted,
                activeColor = accentColor,
                onClick = { viewModel.toggleMute() }
            )
            CallControl.KEYPAD -> ControlItem(
                control = control,
                icon = Icons.Default.Dialpad,
                label = "Keypad",
                isActive = showDtmfKeypad,
                activeColor = accentColor,
                onClick = { showDtmfKeypad = true }
            )
            CallControl.SPEAKER -> ControlItem(
                control = control,
                icon = routeIcon,
                label = routeLabel,
                isActive = currentAudioRoute == AudioDeviceRoute.BLUETOOTH || currentAudioRoute == AudioDeviceRoute.SPEAKERPHONE,
                activeColor = if (currentAudioRoute == AudioDeviceRoute.BLUETOOTH) Color(0xFF3B82F6) else accentColor,
                onClick = { viewModel.toggleAudioRoute() },
                onLongClick = { showRouteChooser = true }
            )
            CallControl.HOLD -> ControlItem(
                control = control,
                icon = if (session.isOnHold) Icons.Default.PlayArrow else Icons.Default.Pause,
                label = if (session.isOnHold) "Unhold" else "Hold",
                isActive = session.isOnHold,
                activeColor = Color(0xFFF59E0B),
                onClick = { viewModel.toggleHold() }
            )
            CallControl.RECORD -> ControlItem(
                control = control,
                icon = Icons.Default.FiberManualRecord,
                label = if (session.isRecording) "Stop Rec" else "Record",
                isActive = session.isRecording,
                activeColor = RingivaCallRed,
                onClick = {
                    // M-36: a failed record start/stop must say so.
                    if (!viewModel.toggleRecording()) {
                        Toast.makeText(
                            context,
                            if (session.isRecording) {
                                "Could not stop recording"
                            } else {
                                "Could not start recording"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                // FIX (1.1.18): while recording, the elapsed recording
                // time (mm:ss, ticking live with the call timer) shows
                // under "Stop Rec". Nothing shows when not recording.
                subLabel = if (session.isRecording) formatRecordingElapsed(session.recordingDurationMs) else null
            )
            CallControl.CONTACTS -> ControlItem(
                control = control,
                icon = Icons.Default.People,
                label = "Contacts",
                isActive = false,
                activeColor = accentColor,
                onClick = onOpenContacts
            )
        }
    }

    // Outgoing calls: the avatar pulses (ringing) — the gallery's
    // outgoing state (big avatar + pulsing ring, no timer yet).
    val pulse = rememberInfiniteTransition(label = "outgoing_pulse")
    val pulseAlpha by pulse.animateFloat(
        initialValue = 0.15f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(screenConfig.backgroundBrush())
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
                // Account Banner if enabled
                if (screenConfig.showAccountBanner && session.accountName.isNotBlank()) {
                    Text(
                        text = "via ${session.accountName}",
                        color = accentColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Contact Name (size from the Studio's caller-name size)
                Text(
                    text = identity.displayName,
                    color = fg,
                    fontSize = screenConfig.nameSizeSp.sp,
                    fontWeight = FontWeight.Bold
                )

                // Dialed Number (only shown if distinct from display name)
                if (identity.displayNumber.isNotBlank() && identity.displayNumber != identity.displayName) {
                    Text(
                        text = identity.displayNumber,
                        color = sub,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Normal
                    )
                }

                // Call State / Timer (+ HD badge on Vivo's design)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = callStatusText,
                        color = statusColor,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    // HD only when the negotiated codec is really
                    // wideband — never just because the design has
                    // an HD badge slot (M-15).
                    val negotiatedCodec = session.stats.codec.orEmpty()
                    val isHdCodec = negotiatedCodec.contains("G.722", ignoreCase = true) ||
                        negotiatedCodec.contains("G722", ignoreCase = true) ||
                        negotiatedCodec.contains("Opus", ignoreCase = true)
                    if (design.hasHdBadge && session.state == CallState.CONNECTED && isHdCodec) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = fg.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = "HD",
                                color = fg,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    // Measured call quality (v1.1.27), same pill
                    // style as the HD badge beside it. Shown only
                    // while connected/on hold AND only once a real
                    // RTCP sample has been rated — UNAVAILABLE
                    // shows nothing, never a guessed quality. The
                    // six call buttons are untouched.
                    val qualityLabel = session.stats.rating.labelOrNull()
                    if (qualityLabel != null &&
                        (session.state == CallState.CONNECTED ||
                            session.state == CallState.ON_HOLD)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = fg.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = "Quality: $qualityLabel",
                                color = fg,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Avatar matching the selected design's avatar style
                val initial = identity.displayName.take(1).uppercase().ifBlank { "?" }
                val avatarColor = try {
                    Color(app.netlify.ringiva.data.SafeColor.parseArgbOrNull(identity.avatarColorHex) ?.toInt() ?: 0xFF757575.toInt())
                } catch (_: Throwable) {
                    accentColor
                }

                Box(contentAlignment = Alignment.Center) {
                    if (isOutgoing) {
                        // Pulsing ring while the call is ringing out.
                        Box(
                            modifier = Modifier
                                .size(128.dp)
                                .border(2.dp, accentColor.copy(alpha = pulseAlpha), CircleShape)
                        )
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
                                    .border(1.5.dp, fg.copy(alpha = 0.3f), CircleShape)
                                    .clip(CircleShape)
                                    .background(fg.copy(alpha = 0.1f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = initial,
                                    color = fg,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        "FullBleed" -> {
                            // Full-bleed photo style: a large avatar with
                            // a wide soft ring of the contact colour.
                            Box(
                                modifier = Modifier
                                    .size(120.dp)
                                    .border(10.dp, avatarColor.copy(alpha = 0.25f), CircleShape)
                                    .padding(6.dp)
                                    .clip(CircleShape)
                                    .background(avatarColor),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = initial,
                                    color = Color.White,
                                    fontSize = 48.sp,
                                    fontWeight = FontWeight.Bold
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
            }

            // 2. Center Content: In-Call DTMF dialpad OR the design's
            //    6-button control grid (same 6 in Outgoing and Active).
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
                ControlGrid(
                    controls = controls,
                    arrangement = arrangement,
                    fg = fg,
                    sub = sub,
                    accent = accentColor,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 3. Bottom: End Call Button (circle or pill per design).
            // PILL is a compact centred 240x56dp pill: the old
            // widthIn(min=200dp) + fillMaxSize Row stretched it to
            // the full Column width (~346dp, 87.6% of the screen).
            // Height stays exactly 56dp; icon, text, padding,
            // colour, radius and tap behaviour are unchanged.
            if (design.endStyle == EndButtonStyle.PILL) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = RingivaCallRed,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .height(56.dp)
                        .width(240.dp)
                        .clickable { viewModel.endCall() }
                        .testTag("end_call_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxHeight()
                            .padding(horizontal = 24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CallEnd,
                            contentDescription = "End Call",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "End Call",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else {
                Surface(
                    shape = CircleShape,
                    color = RingivaCallRed,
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
    }

    if (showRouteChooser) {
        AudioRouteChooserDialog(
            routes = speakerRoutes,
            currentRoute = currentAudioRoute,
            onRouteSelected = { route ->
                showRouteChooser = false
                // M-34: Bluetooth route needs BLUETOOTH_CONNECT on
                // Android 12+ — explain, then ask, at point of use.
                val needsBtPermission = route == AudioDeviceRoute.BLUETOOTH &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    ContextCompat.checkSelfPermission(
                        context, android.Manifest.permission.BLUETOOTH_CONNECT
                    ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                if (needsBtPermission) {
                    showBtRationale = true
                } else {
                    viewModel.setAudioRoute(route)
                }
            },
            onDismiss = { showRouteChooser = false }
        )
    }

    if (showBtRationale) {
        AlertDialog(
            onDismissRequest = { showBtRationale = false },
            title = { Text("Bluetooth Access", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Ringiva needs Bluetooth permission to use your headset for call audio."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBtRationale = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            bluetoothPermissionLauncher.launch(
                                android.Manifest.permission.BLUETOOTH_CONNECT
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor)
                ) {
                    Text("Allow")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBtRationale = false }) {
                    Text("Not Now")
                }
            },
            shape = RoundedCornerShape(16.dp)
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

/** The design's 6-button control grid, laid out per its arrangement. */
@Composable
private fun ControlGrid(
    controls: List<ControlItem>,
    arrangement: CallArrangement,
    fg: Color,
    sub: Color,
    accent: Color,
    modifier: Modifier = Modifier
) {
    when (arrangement) {
        CallArrangement.CIRCLES_2COL -> {
            Column(
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = modifier
            ) {
                controls.chunked(2).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        row.forEach { item ->
                            ControlCircleButton(item = item, fg = fg, sub = sub)
                        }
                    }
                }
            }
        }
        CallArrangement.PILLS_3X2 -> {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = modifier
            ) {
                controls.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { item ->
                            ControlPillButton(item = item, fg = fg, sub = sub, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        CallArrangement.FROSTED_3X2 -> {
            Column(
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = modifier
            ) {
                controls.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        row.forEach { item ->
                            ControlCircleButton(item = item, fg = fg, sub = sub, frosted = true)
                        }
                    }
                }
            }
        }
        CallArrangement.BOTTOM_SHEET -> {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = fg.copy(alpha = 0.10f),
                modifier = modifier
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(fg.copy(alpha = 0.35f))
                    )
                    controls.chunked(3).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            row.forEach { item ->
                                ControlCircleButton(item = item, fg = fg, sub = sub)
                            }
                        }
                    }
                }
            }
        }
        else -> {
            // CIRCLES_3X2 (default): 2 rows x 3 columns of circles.
            Column(
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = modifier
            ) {
                controls.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        row.forEach { item ->
                            ControlCircleButton(item = item, fg = fg, sub = sub)
                        }
                    }
                }
            }
        }
    }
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
                                tint = RingivaGreen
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
private fun ControlCircleButton(
    item: ControlItem,
    fg: Color,
    sub: Color,
    frosted: Boolean = false,
    size: Dp = 60.dp
) {
    val buttonBg = if (item.isActive) item.activeColor
        else if (frosted) Color.White.copy(alpha = 0.22f)
        else fg.copy(alpha = 0.15f)
    val iconColor = if (item.isActive) Color.White else fg
    // Capture the long-press handler once (avoids a smart-cast on
    // item.onLongClick inside the gesture lambda).
    val longClick = item.onLongClick

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = buttonBg,
            modifier = Modifier
                .size(size)
                .then(
                    if (longClick != null) {
                        // Long-press without the experimental
                        // combinedClickable API (see the v1.1.5 CI
                        // lesson): pointerInput + detectTapGestures,
                        // the pattern the dial-pad keys use.
                        Modifier.pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { item.onClick() },
                                onLongPress = { longClick() }
                            )
                        }
                    } else {
                        Modifier.clickable { item.onClick() }
                    }
                )
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = item.label,
                    tint = iconColor,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        Text(
            text = item.label,
            color = if (item.isActive) item.activeColor else sub,
            fontSize = 12.sp,
            fontWeight = if (item.isActive) FontWeight.SemiBold else FontWeight.Medium
        )
        // 1.1.18: live recording elapsed time under "Stop Rec".
        if (item.subLabel != null) {
            Text(
                text = item.subLabel,
                color = item.activeColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ControlPillButton(
    item: ControlItem,
    fg: Color,
    sub: Color,
    modifier: Modifier = Modifier
) {
    val buttonBg = if (item.isActive) item.activeColor else fg.copy(alpha = 0.15f)
    val contentColor = if (item.isActive) Color.White else fg
    val longClick = item.onLongClick
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = buttonBg,
        modifier = modifier
            .height(56.dp)
            .then(
                if (longClick != null) {
                    Modifier.pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { item.onClick() },
                            onLongPress = { longClick() }
                        )
                    }
                } else {
                    Modifier.clickable { item.onClick() }
                }
            )
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize()
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.label,
                tint = contentColor,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = item.label,
                color = if (item.isActive) contentColor else sub,
                fontSize = 11.sp,
                fontWeight = if (item.isActive) FontWeight.SemiBold else FontWeight.Medium
            )
            // 1.1.18: live recording elapsed time under "Stop Rec".
            // Inside the red pill the timer is white (contentColor),
            // like the label above it.
            if (item.subLabel != null) {
                Text(
                    text = item.subLabel,
                    color = contentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
