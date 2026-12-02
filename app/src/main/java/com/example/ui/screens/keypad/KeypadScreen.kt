package com.example.ui.screens.keypad

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import com.example.ui.components.CountryCodePickerDialog
import com.example.ui.screens.contacts.AddEditContactDialog
import com.example.ui.screens.recents.CallDetailDialog
import com.example.ui.theme.SteelBorder
import com.example.ui.theme.SteelCallGreen
import com.example.ui.theme.SteelGreenDark
import com.example.ui.theme.VoiphoneCallRed
import com.example.ui.theme.VoiphoneGreen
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
    val activeAccount by viewModel.activeAccount.collectAsState()
    val selectedCountry by viewModel.selectedCountry.collectAsState()
    val callHistory by viewModel.callHistory.collectAsState()
    val matchingContacts by viewModel.matchingContacts.collectAsState()
    val dialConfig by viewModel.dialPadConfig.collectAsState()

    val dtmfPlayer = remember { DtmfPlayer(context) }
    DisposableEffect(Unit) {
        onDispose { dtmfPlayer.release() }
    }

    var isKeypadVisible by remember { mutableStateOf(true) }
    var showCountryPicker by remember { mutableStateOf(false) }
    var selectedCallForDetail by remember { mutableStateOf<CallRecordEntity?>(null) }
    var contactToSaveFromKeypad by remember { mutableStateOf<ContactEntity?>(null) }
    var contactToSaveFromRecents by remember { mutableStateOf<ContactEntity?>(null) }

    // If user begins typing digits, automatically ensure dialpad is visible
    LaunchedEffect(enteredNumber) {
        if (enteredNumber.isNotEmpty()) {
            isKeypadVisible = true
        }
    }

    // Coordinated scrolling: scroll up collapses keypad, scroll down expands keypad
    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (enteredNumber.isNotEmpty()) return Offset.Zero

                if (available.y < -15f) {
                    if (isKeypadVisible) {
                        isKeypadVisible = false
                    }
                } else if (available.y > 15f) {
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
            // Upper Content: Vertically Scrollable Recent Calls List
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (callHistory.isEmpty()) {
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
                                text = "No Recent Calls",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Calls you make or receive will appear here",
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Drag-handle grip (visual cue only — not a button,
                        // no click action) at the top of the Recent list.
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(top = 8.dp)
                                .size(width = 44.dp, height = 5.dp)
                                .background(
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    RoundedCornerShape(999.dp)
                                )
                        )
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(callHistory, key = { it.id }) { call ->
                                RecentCallCard(
                                    call = call,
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
                                        color = SteelGreenDark,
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
                                        tint = SteelGreenDark,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Save as Contact",
                                        color = SteelGreenDark,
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
                                .padding(horizontal = 16.dp, vertical = 4.dp),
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
                                }
                            )

                            Spacer(Modifier.height(8.dp))

                            // Bottom Action Row: Spacer (keeps the call
                            // button centred) | Prominent Call Button |
                            // Backspace / Country Code. The KeyboardHide
                            // toggle is removed — hide is via scroll-hide
                            // and the restore tile; tap-to-hide is not used.
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                // Left: fixed spacer, same size as the
                                // right-hand action, so Call stays centred.
                                Spacer(Modifier.width(52.dp))

                                // Center: Prominent Green Call Button
                                Surface(
                                    shape = CircleShape,
                                    color = VoiphoneGreen,
                                    shadowElevation = 6.dp,
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clickable {
                                            viewModel.makeCall(
                                                numberOrUri = enteredNumber,
                                                name = matchingContacts.firstOrNull()?.name ?: ""
                                            )
                                        }
                                        .testTag("dialer_call_button")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Call,
                                            contentDescription = "Call",
                                            tint = Color.White,
                                            modifier = Modifier.size(32.dp)
                                        )
                                    }
                                }

                                // Right: Backspace when text entered, or Country code shortcut (+91) when empty
                                Box(
                                    modifier = Modifier.size(52.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (enteredNumber.isNotEmpty()) {
                                        Surface(
                                            shape = CircleShape,
                                            color = Color.Transparent,
                                            modifier = Modifier
                                                .size(48.dp)
                                                .pointerInput(Unit) {
                                                    detectTapGestures(
                                                        onTap = { viewModel.deleteDigit() },
                                                        onLongPress = { viewModel.clearNumber() }
                                                    )
                                                }
                                                .testTag("dialer_backspace_button")
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.fillMaxSize()
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Backspace,
                                                    contentDescription = "Backspace",
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            }
                                        }
                                    } else {
                                        // Country code shortcut pill (e.g. +91 from Screenshot 1)
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                            modifier = Modifier.clickable { showCountryPicker = true }
                                        ) {
                                            Text(
                                                text = selectedCountry.dialCode,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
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
        // is hidden. Theme-aware: light tile in light mode, dark tile in
        // dark mode; the green #22C55E glyph is the same in both.
        // 92dp bottom clears the 74dp dock zone with 18dp clearance.
        if (!isKeypadVisible) {
            val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (isDarkTheme) Color(0xFF1C1C1E) else MaterialTheme.colorScheme.surface,
                border = if (isDarkTheme) null else BorderStroke(1.dp, SteelBorder),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 18.dp, bottom = 92.dp)
                    .size(56.dp)
                    .clickable { isKeypadVisible = true }
                    .semantics { contentDescription = "Show keypad" }
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    // Vivo tile glyph: 3x2 green dots + one small dot below.
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(2) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                repeat(3) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .background(SteelCallGreen, CircleShape)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(
                                if (isDarkTheme) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                CircleShape
                            )
                    )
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

    // Country Code Picker Dialog
    if (showCountryPicker) {
        CountryCodePickerDialog(
            selectedCountry = selectedCountry,
            onCountrySelected = {
                viewModel.selectCountry(it)
                showCountryPicker = false
            },
            onDismiss = { showCountryPicker = false }
        )
    }
}

/**
 * Configurable Numeric Keypad respecting user's DialPadConfig preferences.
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
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                for ((digit, letters) in row) {
                    KeypadDigitButton(
                        digit = digit,
                        letters = letters,
                        buttonSizeDp = config.buttonSizeDp,
                        cornerRadiusDp = config.cornerRadiusDp,
                        numberFontSizeSp = config.numberFontSizeSp,
                        letterFontSizeSp = config.letterFontSizeSp,
                        isBold = config.isBold,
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

@Composable
fun KeypadDigitButton(
    digit: Char,
    letters: String,
    buttonSizeDp: Int,
    cornerRadiusDp: Int,
    numberFontSizeSp: Int,
    letterFontSizeSp: Int,
    isBold: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(cornerRadiusDp.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, SteelBorder),
        shadowElevation = 2.dp,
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
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = digit.toString(),
                fontSize = numberFontSizeSp.coerceIn(20, 32).sp,
                fontWeight = if (isBold) FontWeight.Bold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = (numberFontSizeSp + 2).sp
            )
            if (letters.isNotEmpty()) {
                Text(
                    text = letters,
                    fontSize = letterFontSizeSp.coerceIn(8, 12).sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = (letterFontSizeSp + 1).sp
                )
            }
        }
    }
}

/**
 * Recent Call Card matching Screenshot 1.
 * Supports both Light and Dark mode.
 */
@Composable
fun RecentCallCard(
    call: CallRecordEntity,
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
    val titleColor = if (isMissed) VoiphoneCallRed else MaterialTheme.colorScheme.onSurface

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, SteelBorder),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .testTag("recent_call_${call.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.weight(1f)
            ) {
                // Avatar circle with initial
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, Color(0xFFE5E7EB), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    val initial = (call.callerName.ifBlank { call.callerNumber }).take(1).uppercase()
                    Text(
                        text = if (initial.isBlank() || initial == "+") "+" else initial,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Name & Call Direction
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = call.callerName.ifBlank { call.callerNumber },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val (icon, tint) = when (call.callType) {
                            "Missed", "Rejected", "Failed" -> Icons.AutoMirrored.Filled.CallMissed to VoiphoneCallRed
                            "Incoming" -> Icons.AutoMirrored.Filled.CallReceived to VoiphoneGreen
                            else -> Icons.AutoMirrored.Filled.CallMade to MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = call.callType,
                            tint = tint,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = call.callerNumber,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Right: Timestamp and Info Icon
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = timeStr,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Info button: grey circle with a white "i"
                Surface(
                    shape = CircleShape,
                    color = Color(0xFF9AA3AD),
                    modifier = Modifier
                        .size(30.dp)
                        .clickable { onInfoClick() }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Text(
                            text = "i",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
