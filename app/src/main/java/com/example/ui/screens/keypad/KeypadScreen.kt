package com.example.ui.screens.keypad

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audio.DtmfPlayer
import com.example.data.entity.CallRecordEntity
import com.example.data.entity.ContactEntity
import com.example.data.preferences.DialPadConfig
import com.example.ui.components.VivoDialIcon
import com.example.ui.components.VivoGridDotCentersDp
import com.example.ui.components.VivoGridDotRadiusDp
import com.example.ui.components.VivoTileDotCentersDp
import com.example.ui.components.VivoTileDotRadiusDp
import com.example.ui.screens.contacts.AddEditContactDialog
import com.example.ui.screens.recents.CallDetailDialog
import com.example.ui.theme.SteelBorder
import com.example.ui.theme.VivoBackspaceBgDark
import com.example.ui.theme.VivoBackspaceBgLight
import com.example.ui.theme.VivoBackspaceXDark
import com.example.ui.theme.VivoBackspaceXLight
import com.example.ui.theme.VivoCallGreen
import com.example.ui.theme.VivoChevronBgDark
import com.example.ui.theme.VivoChevronBgLight
import com.example.ui.theme.VivoChevronFgDark
import com.example.ui.theme.VivoChevronFgLight
import com.example.ui.theme.VivoGreenText
import com.example.ui.theme.VivoMissedRed
import com.example.ui.theme.VivoTileBgDark
import com.example.ui.theme.VivoTileBorderDark
import com.example.ui.theme.VivoTileBorderLight
import com.example.ui.theme.VivoToggleBgDark
import com.example.ui.theme.VivoToggleBgLight
import com.example.ui.theme.VivoToggleOnBgDark
import com.example.ui.theme.VivoToggleOnBgLight
import com.example.ui.theme.VivoToggleOnTextDark
import com.example.ui.theme.VivoToggleOnTextLight
import com.example.ui.viewmodel.VoiphoneViewModel
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun KeypadScreen(
    viewModel: VoiphoneViewModel,
    onNavigateToAccounts: () -> Unit,
    onNavigateToCustomizer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val enteredNumber by viewModel.enteredNumber.collectAsState()
    val callHistory by viewModel.callHistory.collectAsState()
    val matchingContacts by viewModel.matchingContacts.collectAsState()
    val dialConfig by viewModel.dialPadConfig.collectAsState()

    val dtmfPlayer = remember { DtmfPlayer(context) }
    DisposableEffect(Unit) {
        onDispose { dtmfPlayer.release() }
    }

    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f

    var isKeypadVisible by remember { mutableStateOf(true) }
    var recentsFilter by remember { mutableStateOf("all") } // "all" | "missed"
    var selectedCallForDetail by remember { mutableStateOf<CallRecordEntity?>(null) }
    var contactToSaveFromKeypad by remember { mutableStateOf<ContactEntity?>(null) }
    var contactToSaveFromRecents by remember { mutableStateOf<ContactEntity?>(null) }

    // If user begins typing digits, automatically ensure dialpad is visible
    LaunchedEffect(enteredNumber) {
        if (enteredNumber.isNotEmpty()) {
            isKeypadVisible = true
        }
    }

    // All / Missed filter: Missed = missed / rejected / failed calls.
    val visibleCalls = remember(callHistory, recentsFilter) {
        if (recentsFilter == "missed") {
            callHistory.filter {
                it.callType == "Missed" || it.callType == "Rejected" || it.callType == "Failed"
            }
        } else {
            callHistory
        }
    }

    // Coordinated scrolling: scroll up collapses keypad, scroll down expands keypad
    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (enteredNumber.isNotEmpty()) return Offset.Zero

                if (available.y < -14f) {
                    if (isKeypadVisible) {
                        isKeypadVisible = false
                    }
                } else if (available.y > 14f) {
                    if (!isKeypadVisible) {
                        isKeypadVisible = true
                    }
                }
                return Offset.Zero
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(nestedScrollConnection)
        ) {
            // Upper Content: All/Missed toggle + vertically scrollable
            // Recent Calls list (flat Vivo rows with dividers).
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                // All / Missed segmented toggle (131x29dp), centred.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 31.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    RecentsFilterToggle(
                        selected = recentsFilter,
                        onSelect = { recentsFilter = it },
                        isDarkTheme = isDarkTheme
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (visibleCalls.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier.size(48.dp)
                                )
                                Text(
                                    text = if (recentsFilter == "missed") "No missed calls" else "No Recent Calls",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (recentsFilter != "missed") {
                                    Text(
                                        text = "Calls you make or receive will appear here",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        fontSize = 13.sp,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp)
                        ) {
                            items(visibleCalls, key = { it.id }) { call ->
                                RecentCallRow(
                                    call = call,
                                    isDarkTheme = isDarkTheme,
                                    onClick = {
                                        viewModel.makeCall(call.callerNumber, call.callerName)
                                    },
                                    onInfoClick = {
                                        selectedCallForDetail = call
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Lower Content: Entered Number Display & Coordinated Collapsible Dialpad
            // Top shadow is approximated with 2dp elevation (preview CSS:
            // 0 -8px 18px rgba(0,0,0,.07)).
            Surface(
                color = MaterialTheme.colorScheme.background,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Entered Number & Real-time Contact Match or Add to Contact Action
                    if (enteredNumber.isNotEmpty()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp)
                        ) {
                            val matched = matchingContacts.firstOrNull()
                            if (matched != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(bottom = 2.dp)
                                ) {
                                    Text(
                                        text = matched.name,
                                        color = VivoGreenText,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "• Matched Contact",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp
                                    )
                                }
                            } else {
                                TextButton(
                                    onClick = {
                                        contactToSaveFromKeypad = ContactEntity(
                                            name = "",
                                            primaryNumber = enteredNumber,
                                            sipUri = if (enteredNumber.contains("@")) enteredNumber else null
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PersonAdd,
                                        contentDescription = "Save Contact",
                                        tint = VivoGreenText,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Save as Contact",
                                        color = VivoGreenText,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Text(
                                text = enteredNumber,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Collapsible Dial Pad — slide (transform-only) + fade,
                    // 320ms FastOutSlowInEasing. The old expand/shrink
                    // height animation never played (v10 defect: the height
                    // animation + re-render swallowed the slide).
                    // Finger-follow is NOT implemented: the binary slide with
                    // the 14px trigger is the required behaviour; a
                    // half-working follow would be worse than the slide.
                    AnimatedVisibility(
                        visible = isKeypadVisible,
                        enter = slideInVertically(
                            animationSpec = tween(320, easing = FastOutSlowInEasing)
                        ) { it } + fadeIn(animationSpec = tween(320)),
                        exit = slideOutVertically(
                            animationSpec = tween(320, easing = FastOutSlowInEasing)
                        ) { it } + fadeOut(animationSpec = tween(320))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 35.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // 3x4 Standard Numeric Keypad connected to dialConfig
                            ConfigurableNumericKeypad(
                                config = dialConfig,
                                onDigit = { digit ->
                                    dtmfPlayer.playTone(digit, dialConfig.buttonSound, dialConfig.hapticFeedback)
                                    viewModel.appendDigit(digit)
                                },
                                onZeroLongPress = {
                                    dtmfPlayer.playTone('0', dialConfig.buttonSound, dialConfig.hapticFeedback)
                                    viewModel.appendPlus()
                                },
                                modifier = Modifier.padding(horizontal = 19.dp)
                            )

                            Spacer(Modifier.height(8.dp))

                            // Bottom Action Row (Vivo stock): dot-grid hide
                            // button | ONE wide green call pill | backspace
                            // tag. No +91 country-code pill (country
                            // selection lives in Settings).
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 22.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                // Left: dot-grid icon (7 dots: 2 rows of 3
                                // + 1 below) that HIDES the dialler.
                                Box(
                                    modifier = Modifier
                                        .size(width = 48.dp, height = 36.dp)
                                        .clickable { isKeypadVisible = false }
                                        .testTag("dialer_hide_button")
                                        .semantics { contentDescription = "Hide keypad" },
                                    contentAlignment = Alignment.Center
                                ) {
                                    val dotColor = MaterialTheme.colorScheme.onSurface
                                    Canvas(modifier = Modifier.size(21.dp)) {
                                        for ((cx, cy) in VivoGridDotCentersDp) {
                                            drawCircle(
                                                color = dotColor,
                                                radius = VivoGridDotRadiusDp.dp.toPx(),
                                                center = Offset(cx.dp.toPx(), cy.dp.toPx())
                                            )
                                        }
                                    }
                                }

                                // Center: ONE wide green call pill 184x37dp.
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = VivoCallGreen,
                                    shadowElevation = 4.dp,
                                    modifier = Modifier
                                        .size(width = 184.dp, height = 37.dp)
                                        .clickable {
                                            viewModel.makeCall(
                                                numberOrUri = enteredNumber,
                                                name = matchingContacts.firstOrNull()?.name ?: ""
                                            )
                                        }
                                        .testTag("dialer_call_button")
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                                    ) {
                                        Icon(
                                            imageVector = VivoDialIcon,
                                            contentDescription = "Call",
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = "Call",
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                // Right: borderless backspace TAG
                                // (left-pointing tag with an X), 30x23dp
                                // canvas rendering ~30x22.5dp. v1.1.4 used
                                // 29x17dp — too short, so on the phone it
                                // looked like a tiny dark blob. Vivo's tag
                                // measures 72x54px (PIL row-profile of the
                                // Vivo screenshots); the X is 23x23px
                                // centred in the tag body. Tap =
                                // deleteDigit, long-press = clearNumber.
                                Box(
                                    modifier = Modifier
                                        .size(width = 48.dp, height = 36.dp)
                                        .pointerInput(Unit) {
                                            detectTapGestures(
                                                onTap = { viewModel.deleteDigit() },
                                                onLongPress = { viewModel.clearNumber() }
                                            )
                                        }
                                        .testTag("dialer_backspace_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Canvas(modifier = Modifier.size(width = 30.dp, height = 23.dp)) {
                                        // Tag path in its 72x54 viewBox
                                        // (traced from Vivo screenshots:
                                        // notch tip at left mid-height,
                                        // body with small corner radii),
                                        // uniformly scaled to 30x22.5dp so
                                        // the shape is not distorted.
                                        val scale = 30f / 72f
                                        val offsetYPx = ((23f - 54f * scale) / 2f).dp.toPx()
                                        withTransform({
                                            translate(left = 0f, top = offsetYPx)
                                            scale(scaleX = scale, scaleY = scale)
                                        }) {
                                            val tagPath = Path().apply {
                                                moveTo(0f, 27f)
                                                lineTo(19f, 8f)
                                                quadraticBezierTo(20f, 3f, 25f, 3f)
                                                lineTo(66f, 3f)
                                                quadraticBezierTo(71f, 3f, 71f, 8f)
                                                lineTo(71f, 46f)
                                                quadraticBezierTo(71f, 51f, 66f, 51f)
                                                lineTo(25f, 51f)
                                                quadraticBezierTo(20f, 51f, 19f, 46f)
                                                close()
                                            }
                                            drawPath(
                                                tagPath,
                                                color = if (isDarkTheme) VivoBackspaceBgDark else VivoBackspaceBgLight
                                            )
                                            // X: 23x23px, centred in the
                                            // tag body (measured x 31-54,
                                            // y 17-40 in the 72x54 box).
                                            val xPath = Path().apply {
                                                moveTo(31f, 17f)
                                                lineTo(54f, 40f)
                                                moveTo(54f, 17f)
                                                lineTo(31f, 40f)
                                            }
                                            drawPath(
                                                xPath,
                                                color = if (isDarkTheme) VivoBackspaceXDark else VivoBackspaceXLight,
                                                style = Stroke(width = 5f, cap = StrokeCap.Round)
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

        // Dial-pad restore tile (bottom-left, Vivo style) when the keypad
        // is hidden. 85x93dp at left 27dp, bottom 53dp above the Scaffold
        // content bottom. Glyph: 2 rows of 3 green dots + 1 theme dot
        // below, all dots 20px in Vivo's tile (measured).
        if (!isKeypadVisible) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (isDarkTheme) VivoTileBgDark else MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (isDarkTheme) VivoTileBorderDark else VivoTileBorderLight
                ),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 27.dp, bottom = 53.dp)
                    .size(width = 85.dp, height = 93.dp)
                    .clickable { isKeypadVisible = true }
                    .semantics { contentDescription = "Show keypad" }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    VivoTileDotCentersDp.forEachIndexed { index, (cx, cy) ->
                        val dotColor = if (index == VivoTileDotCentersDp.lastIndex) {
                            if (isDarkTheme) Color.White else Color.Black
                        } else {
                            VivoCallGreen
                        }
                        drawCircle(
                            color = dotColor,
                            radius = VivoTileDotRadiusDp.dp.toPx(),
                            center = Offset(cx.dp.toPx(), cy.dp.toPx())
                        )
                    }
                }
            }
        }
    }

    // Call Details Dialog
    selectedCallForDetail?.let { call ->
        CallDetailDialog(
            call = call,
            onDismiss = { selectedCallForDetail = null },
            onCallAgain = {
                selectedCallForDetail = null
                viewModel.makeCall(call.callerNumber, call.callerName)
            },
            onAddContact = {
                val callToSave = selectedCallForDetail
                selectedCallForDetail = null
                if (callToSave != null) {
                    val initialName = if (callToSave.callerName.isNotBlank() && callToSave.callerName != callToSave.callerNumber && callToSave.callerName != "Unknown") {
                        callToSave.callerName
                    } else {
                        ""
                    }
                    contactToSaveFromRecents = ContactEntity(
                        name = initialName,
                        primaryNumber = callToSave.callerNumber,
                        sipUri = callToSave.sipUri.ifBlank { null }
                    )
                }
            },
            onBlockNumber = {
                selectedCallForDetail = null
                viewModel.blockNumber(call.callerNumber, call.callerName)
            },
            onDelete = {
                selectedCallForDetail = null
                viewModel.deleteCallRecord(call)
            }
        )
    }

    // Add / Edit Contact Dialog from Dialpad
    contactToSaveFromKeypad?.let { contact ->
        AddEditContactDialog(
            contact = contact,
            onDismiss = { contactToSaveFromKeypad = null },
            onSave = { updated, saveToDevice ->
                viewModel.saveContact(updated, saveToDevice)
                contactToSaveFromKeypad = null
                android.widget.Toast.makeText(
                    context,
                    "Saved ${updated.name} to contacts",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    // Add / Edit Contact Dialog from Recents
    contactToSaveFromRecents?.let { contact ->
        AddEditContactDialog(
            contact = contact,
            onDismiss = { contactToSaveFromRecents = null },
            onSave = { updated, saveToDevice ->
                viewModel.saveContact(updated, saveToDevice)
                contactToSaveFromRecents = null
                android.widget.Toast.makeText(
                    context,
                    "Saved ${updated.name} to contacts",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
}

/**
 * All / Missed segmented toggle (131x29dp, radius 999).
 * Dark: bg #1C1C1E, ON bg #14532D + text #4ADE80.
 * Light: bg #F0F0F0, ON bg #DCFCE7 + text #16A34A.
 */
@Composable
private fun RecentsFilterToggle(
    selected: String,
    onSelect: (String) -> Unit,
    isDarkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = if (isDarkTheme) VivoToggleBgDark else VivoToggleBgLight
    val onBg = if (isDarkTheme) VivoToggleOnBgDark else VivoToggleOnBgLight
    val onText = if (isDarkTheme) VivoToggleOnTextDark else VivoToggleOnTextLight
    Row(
        modifier = modifier
            .width(131.dp)
            .height(29.dp)
            .background(bg, RoundedCornerShape(999.dp))
            .padding(3.dp)
    ) {
        for ((key, label) in listOf("all" to "All", "missed" to "Missed")) {
            val isOn = selected == key
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(
                        if (isOn) onBg else Color.Transparent,
                        RoundedCornerShape(999.dp)
                    )
                    .clickable { onSelect(key) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isOn) onText else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * HD badge for a call record. The app stores no VoLTE/HD flag per call, so
 * the badge is derived from the recorded codec: wideband codecs (Opus,
 * G.722) are HD calls. No VoLTE badge is shown — there is no data source
 * for it in CallRecordEntity (VoiPhone is a SIP app, no SIM).
 */
private fun badgeForCall(call: CallRecordEntity): String? {
    return if (call.codec.contains("Opus", ignoreCase = true) ||
        call.codec.contains("G.722", ignoreCase = true)
    ) {
        "HD"
    } else {
        null
    }
}

/**
 * Vivo stock Recent row: 75dp flat row with a divider under it. Direction
 * arrow at left (incoming ↙ green, outgoing ↗ muted, missed ↘ red), name
 * 14sp semibold (missed = red), number + HD badge below, time/date right
 * 11sp muted, 21dp circle chevron "›" opening the detail dialog.
 * Row tap still redials. No tap-to-expand anywhere.
 */
@Composable
fun RecentCallRow(
    call: CallRecordEntity,
    isDarkTheme: Boolean,
    onClick: () -> Unit,
    onInfoClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val timeStr = remember(call.timestamp) {
        val date = Date(call.timestamp)
        val now = Calendar.getInstance()
        val callCal = Calendar.getInstance().apply { time = date }
        if (now.get(Calendar.DAY_OF_YEAR) == callCal.get(Calendar.DAY_OF_YEAR) &&
            now.get(Calendar.YEAR) == callCal.get(Calendar.YEAR)) {
            SimpleDateFormat("h:mm a", Locale.getDefault()).format(date)
        } else {
            SimpleDateFormat("MMM d", Locale.getDefault()).format(date)
        }
    }

    val isMissed = call.callType == "Missed" || call.callType == "Rejected" || call.callType == "Failed"
    val titleColor = if (isMissed) VivoMissedRed else MaterialTheme.colorScheme.onSurface
    val (arrow, arrowColor) = when {
        isMissed -> "↘" to VivoMissedRed
        call.callType == "Incoming" -> "↙" to VivoCallGreen
        else -> "↗" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val chevBg = if (isDarkTheme) VivoChevronBgDark else VivoChevronBgLight
    val chevFg = if (isDarkTheme) VivoChevronFgDark else VivoChevronFgLight
    val badge = badgeForCall(call)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(75.dp)
                .clickable { onClick() }
                .testTag("recent_call_${call.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = arrow,
                fontSize = 15.sp,
                color = arrowColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(22.dp)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = call.callerName.ifBlank { call.callerNumber },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (badge != null) {
                        Box(
                            modifier = Modifier
                                .background(
                                    VivoCallGreen.copy(alpha = 0.12f),
                                    RoundedCornerShape(3.dp)
                                )
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = badge,
                                fontSize = 7.sp,
                                fontWeight = FontWeight.Bold,
                                color = VivoCallGreen
                            )
                        }
                    }
                    Text(
                        text = call.callerNumber,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Text(
                text = timeStr,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Box(
                modifier = Modifier
                    .size(21.dp)
                    .background(chevBg, CircleShape)
                    .clickable { onInfoClick() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "›",
                    fontSize = 14.sp,
                    color = chevFg
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
    }
}

/**
 * Configurable Numeric Keypad respecting user's DialPadConfig preferences.
 * Three equal columns (keys centred in their third, grid horizontal
 * padding 19dp) — the column centres match Vivo's measured 77.5 / 194.6 /
 * 311.7 (390dp wide).
 */
@Composable
fun ConfigurableNumericKeypad(
    config: DialPadConfig,
    onDigit: (Char) -> Unit,
    onZeroLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rows = listOf(
        listOf('1' to "", '2' to "ABC", '3' to "DEF"),
        listOf('4' to "GHI", '5' to "JKL", '6' to "MNO"),
        listOf('7' to "PQRS", '8' to "TUV", '9' to "WXYZ"),
        listOf('*' to "", '0' to "+", '#' to "")
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy((config.spacingDp / 2).coerceIn(4, 12).dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        for (row in rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for ((digit, letters) in row) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        KeypadDigitButton(
                            digit = digit,
                            letters = letters,
                            buttonSizeDp = config.buttonSizeDp,
                            cornerRadiusDp = config.cornerRadiusDp,
                            numberFontSizeSp = config.numberFontSizeSp,
                            letterFontSizeSp = config.letterFontSizeSp,
                            isBold = config.isBold,
                            backgroundStyle = config.backgroundStyle,
                            onClick = { onDigit(digit) },
                            onLongClick = {
                                if (digit == '0') {
                                    onZeroLongPress()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun KeypadDigitButton(
    digit: Char,
    letters: String,
    buttonSizeDp: Int,
    cornerRadiusDp: Int,
    numberFontSizeSp: Int,
    letterFontSizeSp: Int,
    isBold: Boolean,
    backgroundStyle: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // "Flat" (Vivo Stock, and the existing "Minimal" preset): transparent,
    // no border, no shadow. Anything else keeps its filled/bordered look.
    val isFlat = backgroundStyle == "Flat"
    val numberSize = numberFontSizeSp.coerceIn(20, 32)
    val letterSize = letterFontSizeSp.coerceIn(7, 12)
    Surface(
        shape = RoundedCornerShape(cornerRadiusDp.dp),
        color = if (isFlat) Color.Transparent else MaterialTheme.colorScheme.surface,
        border = if (isFlat) null else BorderStroke(1.dp, SteelBorder),
        shadowElevation = if (isFlat) 0.dp else 2.dp,
        modifier = modifier
            .size(buttonSizeDp.coerceIn(54, 76).dp)
            .clip(RoundedCornerShape(cornerRadiusDp.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onClick() },
                    onLongPress = { onLongClick() }
                )
            }
            .testTag("dial_key_$digit")
    ) {
        // FIX 1 — FIXED layout for EVERY key. The digit sits at a fixed
        // offset from the key top and the letters line is ALWAYS reserved
        // (an empty slot when a key has no letters), so the digit's
        // position never depends on sub-text presence. Before this fix the
        // digit "1" sat 24px lower than "2"/"3" on the user's screenshot
        // because keys without letters centred their lone digit.
        // Letters sit at the uniform Vivo gap (21-22px in 2048 ≈ 8dp):
        // digit line + 2dp spacer + letters line. Two deliberate
        // deviations from Vivo's quirks: the "+" under 0 uses the same
        // 8dp gap (Vivo's "+" gap is 32px), and "#" is aligned with "0"
        // (Vivo's "#" sits ~22px lower — a font quirk).
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = digit.toString(),
                fontSize = numberSize.sp,
                fontWeight = if (isBold) FontWeight.Bold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = (numberSize + 2).sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            if (letters.isNotEmpty()) {
                Text(
                    text = letters,
                    fontSize = letterSize.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = (letterSize + 1).sp,
                    modifier = Modifier.height((letterSize + 1).dp)
                )
            } else {
                Spacer(modifier = Modifier.height((letterSize + 1).dp))
            }
        }
    }
}
