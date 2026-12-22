package app.netlify.ringiva.ui.screens.keypad

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.scale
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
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
import androidx.compose.ui.graphics.StrokeJoin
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.audio.DtmfPlayer
import app.netlify.ringiva.data.DialSearch
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.ContactEntity
import app.netlify.ringiva.data.preferences.DialPadConfig
import androidx.compose.runtime.saveable.rememberSaveable
import app.netlify.ringiva.ui.components.SaveContactFlowHost
import app.netlify.ringiva.ui.components.SaveContactFlowState
import app.netlify.ringiva.ui.components.VivoDialIcon
import app.netlify.ringiva.ui.components.VivoGridDotCentersDp
import app.netlify.ringiva.ui.components.VivoGridDotRadiusDp
import app.netlify.ringiva.ui.components.VivoTileDotCentersDp
import app.netlify.ringiva.ui.components.VivoTileDotRadiusDp
import app.netlify.ringiva.ui.screens.contacts.AddEditContactDialog
import app.netlify.ringiva.ui.screens.recents.CallDetailDialog
import app.netlify.ringiva.ui.theme.SteelBorder
import app.netlify.ringiva.ui.theme.VivoCallGreen
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.theme.VivoChevronBgDark
import app.netlify.ringiva.ui.theme.VivoChevronBgLight
import app.netlify.ringiva.ui.theme.VivoChevronFgDark
import app.netlify.ringiva.ui.theme.VivoChevronFgLight
import app.netlify.ringiva.ui.theme.VivoGreenText
import app.netlify.ringiva.ui.theme.VivoMissedRed
import app.netlify.ringiva.ui.theme.VivoTileBgDark
import app.netlify.ringiva.ui.theme.VivoTileBorderDark
import app.netlify.ringiva.ui.theme.VivoTileBorderLight
import app.netlify.ringiva.ui.theme.VivoToggleBgDark
import app.netlify.ringiva.ui.theme.VivoToggleBgLight
import app.netlify.ringiva.ui.theme.VivoToggleOnBgDark
import app.netlify.ringiva.ui.theme.VivoToggleOnBgLight
import app.netlify.ringiva.ui.theme.VivoToggleOnTextDark
import app.netlify.ringiva.ui.theme.VivoToggleOnTextLight
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun KeypadScreen(
    viewModel: RingivaViewModel,
    onNavigateToAccounts: () -> Unit,
    onNavigateToCustomizer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val enteredNumber by viewModel.enteredNumber.collectAsState()
    val callHistory by viewModel.callHistory.collectAsState()
    val matchingContacts by viewModel.matchingContacts.collectAsState()
    val liveSearch by viewModel.liveDialSearch.collectAsState()
    val dialConfig by viewModel.dialPadConfig.collectAsState()

    val dtmfPlayer = remember { DtmfPlayer(context) }
    DisposableEffect(Unit) {
        onDispose { dtmfPlayer.release() }
    }

    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f

    var isKeypadVisible by rememberSaveable { mutableStateOf(true) }
    var recentsFilter by rememberSaveable { mutableStateOf("all") } // "all" | "missed"
    var selectedCallForDetail by remember { mutableStateOf<CallRecordEntity?>(null) }
    var contactToSaveFromKeypad by remember { mutableStateOf<ContactEntity?>(null) }
    var contactToSaveFromRecents by remember { mutableStateOf<ContactEntity?>(null) }
    val saveContactFlow = remember { SaveContactFlowState() }

    // Copy-paste in the dial pad: clipboard access + the long-press menu
    // state + the number read from the clipboard (null = no number there).
    val clipboardManager = remember(context) {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }
    var showNumberMenu by remember { mutableStateOf(false) }
    var clipboardNumber by remember { mutableStateOf<String?>(null) }

    // If user begins typing digits, automatically ensure dialpad is visible
    LaunchedEffect(enteredNumber) {
        if (enteredNumber.isNotEmpty()) {
            isKeypadVisible = true
        }
    }

    // No automatic clipboard read on open: the old Paste chip read the
    // clipboard every time this screen opened with an empty field, so
    // any copied number showed a "Paste <number>" pill on every app
    // open (v1.1.16 fix). The clipboard is now read only when the user
    // long-presses the number field (see below) — that is the manual
    // paste path, and it stays.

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
            // Recent Calls list (flat Vivo rows with dividers). While
            // digits are typed (v1.1.12 live search), the toggle hides
            // and this area shows the live matches above the keypad
            // instead — contacts + recents, green highlight, tap calls.
            // Clearing the field brings the normal recents back.
            val isSearching = enteredNumber.isNotEmpty()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                // All / Missed segmented toggle (131x29dp), centred.
                // Hidden while searching: Vivo's search shows only matches.
                if (!isSearching) {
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
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (isSearching) {
                        // Vivo-style live matches above the keypad.
                        if (liveSearch.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No matching contacts or calls",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 14.dp)
                            ) {
                                items(
                                    liveSearch,
                                    key = { it.dialNumber + "|" + it.isContact + "|" + it.timestamp }
                                ) { result ->
                                    DialSearchRow(
                                        result = result,
                                        isDarkTheme = isDarkTheme,
                                        onClick = {
                                            // FIX (1.1.19): tapping a suggestion
                                            // fills the FULL number into the dial
                                            // field — it does NOT call at once.
                                            // The user then presses Call to dial
                                            // exactly what the field shows.
                                            viewModel.setEnteredNumber(result.dialNumber)
                                        }
                                    )
                                }
                            }
                        }
                    } else if (visibleCalls.isEmpty()) {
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
                                        // Never pass a raw SIP URI as the
                                        // display name for the redial.
                                        val display = app.netlify.ringiva.data.SipUriUtils.historyDisplay(
                                            call.callerName, call.callerNumber, call.sipUri
                                        )
                                        viewModel.makeCall(call.callerNumber, display.name)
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
                    // The field is always present — even when empty — so
                    // long-press always opens the Copy / Paste menu
                    // (v1.1.16: the automatic Paste chip is gone, and
                    // this is the manual paste path for an empty field).
                    // "Save as Contact" still needs a dialled number.
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                    ) {
                        // The single-match suggestion line above the
                        // typed number is gone by request — only
                        // "Save as Contact" remains, shown when no
                        // contact matches. The live-search match list
                        // and the Call pill's matched name are
                        // separate and stay untouched.
                        if (enteredNumber.isNotEmpty() && matchingContacts.firstOrNull() == null) {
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

                        // Long-press the number field for Copy / Paste.
                        // The field stays long-pressable while empty
                        // (40.dp minimum height) so paste still works
                        // with nothing dialled — the clipboard is read
                        // only here, on the user's long-press, never
                        // automatically. Uses detectTapGestures like
                        // the digit keys and the backspace —
                        // combinedClickable is still experimental
                        // in this Compose version and fails the
                        // release build without an opt-in.
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 40.dp)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onLongPress = {
                                            clipboardNumber =
                                                readClipboardNumber(clipboardManager)
                                            showNumberMenu = true
                                        }
                                    )
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = enteredNumber,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                            DropdownMenu(
                                expanded = showNumberMenu,
                                onDismissRequest = { showNumberMenu = false }
                            ) {
                                // Paste replaces the dialled number
                                // with the clipboard number (sanitised:
                                // spaces, dashes and brackets stripped,
                                // '+' and digits kept). Disabled when
                                // the clipboard holds no number.
                                DropdownMenuItem(
                                    text = { Text("Paste") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.ContentPaste,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showNumberMenu = false
                                        clipboardNumber?.let {
                                            viewModel.setEnteredNumber(it)
                                        }
                                    },
                                    enabled = clipboardNumber != null
                                )
                                DropdownMenuItem(
                                    text = { Text("Copy") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.ContentCopy,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showNumberMenu = false
                                        clipboardManager.setPrimaryClip(
                                            ClipData.newPlainText(
                                                "number",
                                                enteredNumber
                                            )
                                        )
                                    }
                                )
                            }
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
                                            // FIX (1.1.19): the call target name
                                            // comes from an EXACT same-number
                                            // match only. Before this fix the
                                            // first substring suggestion's name
                                            // was passed, so dialling partial
                                            // digits "9775" showed contact
                                            // "Rumi" (saved 9775675823) as the
                                            // call target. exactMatchName
                                            // returns "" for a partial dial.
                                            // The call always dials exactly
                                            // what the number field shows.
                                            viewModel.makeCall(
                                                numberOrUri = enteredNumber,
                                                name = viewModel.exactMatchName(enteredNumber)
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

                                // Right: backspace GLYPH — outline-only
                                // tag + X, NO fill, 30x19dp. Colours per
                                // the user's rule: WHITE in dark mode,
                                // BLACK in light mode — the same colour
                                // as the keypad digits (onSurface). The
                                // v1.1.4 filled olive/cream tag rendered
                                // as a tiny dark blob on the phone; the
                                // outline glyph matches the preview
                                // exactly (70x48 viewBox, notch at 31%,
                                // X slightly bolder than Vivo). Tap =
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
                                    val glyphColor = MaterialTheme.colorScheme.onSurface
                                    Canvas(modifier = Modifier.size(width = 30.dp, height = 19.dp)) {
                                        // Exact copy of the preview SVG
                                        // (voiphone-20-v15.html): 70x48
                                        // viewBox rendered at 30x19, so the
                                        // scale is non-uniform exactly like
                                        // the SVG width/height attributes.
                                        // The scale MUST come from the real
                                        // canvas size in pixels: the canvas
                                        // is 30x19 DP (70x44px at 2.34x),
                                        // not 30x19 pixels. The old
                                        // constants (30f/70f, 19f/48f)
                                        // shrank the tag to ~30x19 PIXELS
                                        // (~11x7dp on his phone) — the
                                        // v1.1.9 check only verified the
                                        // path shape, never the rendered
                                        // size. With size.width/70f the
                                        // 70-unit path spans exactly
                                        // size.width, so the tag renders
                                        // at the full 30x19dp.
                                        withTransform({
                                            scale(scaleX = size.width / 70f, scaleY = size.height / 48f)
                                        }) {
                                            val tagOutline = Path().apply {
                                                moveTo(0f, 24f)
                                                lineTo(22f, 1f)
                                                quadraticBezierTo(23f, 0f, 26f, 0f)
                                                lineTo(64f, 0f)
                                                quadraticBezierTo(70f, 0f, 70f, 6f)
                                                lineTo(70f, 42f)
                                                quadraticBezierTo(70f, 48f, 64f, 48f)
                                                lineTo(26f, 48f)
                                                quadraticBezierTo(23f, 48f, 22f, 47f)
                                                close()
                                            }
                                            drawPath(
                                                tagOutline,
                                                color = glyphColor,
                                                style = Stroke(width = 4.5f, join = StrokeJoin.Round)
                                            )
                                            val xPath = Path().apply {
                                                moveTo(30f, 11f)
                                                lineTo(53f, 35f)
                                                moveTo(53f, 11f)
                                                lineTo(30f, 35f)
                                            }
                                            drawPath(
                                                xPath,
                                                color = glyphColor,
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
                val display = app.netlify.ringiva.data.SipUriUtils.historyDisplay(
                    call.callerName, call.callerNumber, call.sipUri
                )
                viewModel.makeCall(call.callerNumber, display.name)
            },
            onAddContact = {
                val callToSave = selectedCallForDetail
                selectedCallForDetail = null
                if (callToSave != null) {
                    // Pre-fill a real name only — a URI or a number
                    // never belongs in the name field.
                    val display = app.netlify.ringiva.data.SipUriUtils.historyDisplay(
                        callToSave.callerName, callToSave.callerNumber, callToSave.sipUri
                    )
                    val initialName = if (display.number.isNotBlank()) display.name else ""
                    contactToSaveFromRecents = ContactEntity(
                        name = initialName,
                        primaryNumber = callToSave.callerNumber,
                        sipUri = callToSave.sipUri.ifBlank { null }
                    )
                }
            },
            onBlockNumber = {
                selectedCallForDetail = null
                val display = app.netlify.ringiva.data.SipUriUtils.historyDisplay(
                    call.callerName, call.callerNumber, call.sipUri
                )
                viewModel.blockNumber(call.callerNumber, display.name)
                android.widget.Toast.makeText(
                    context, "Number blocked", android.widget.Toast.LENGTH_SHORT
                ).show()
            },
            onDelete = {
                selectedCallForDetail = null
                viewModel.deleteCallRecord(call)
                android.widget.Toast.makeText(
                    context, "Call record deleted", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    // Add / Edit Contact Dialog from Dialpad
    contactToSaveFromKeypad?.let { contact ->
        AddEditContactDialog(
            contact = contact,
            onDismiss = { contactToSaveFromKeypad = null },
            onSave = { updated, saveToDevice ->
                // M-13: WRITE_CONTACTS requested at save time when
                // needed; toast reports the real outcome.
                saveContactFlow.request(context, updated, saveToDevice) { contact, toDevice, denied ->
                    viewModel.saveContactDetailed(contact, toDevice) { result ->
                        val msg = when {
                            denied -> "Saved in Ringiva only — phone address book permission was not granted"
                            result == RingivaViewModel.SaveContactResult.SAVED_TO_DEVICE_AND_APP -> "Saved ${contact.name} to phone address book"
                            result == RingivaViewModel.SaveContactResult.DEVICE_SAVE_FAILED -> "Saved in Ringiva — could not save to phone address book"
                            result == RingivaViewModel.SaveContactResult.FAILED -> "Could not save contact"
                            else -> "Saved ${contact.name} to contacts"
                        }
                        android.widget.Toast.makeText(
                            context, msg, android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    contactToSaveFromKeypad = null
                }
            }
        )
    }

    // Add / Edit Contact Dialog from Recents
    contactToSaveFromRecents?.let { contact ->
        AddEditContactDialog(
            contact = contact,
            onDismiss = { contactToSaveFromRecents = null },
            onSave = { updated, saveToDevice ->
                // M-13: WRITE_CONTACTS requested at save time when
                // needed; toast reports the real outcome.
                saveContactFlow.request(context, updated, saveToDevice) { contact, toDevice, denied ->
                    viewModel.saveContactDetailed(contact, toDevice) { result ->
                        val msg = when {
                            denied -> "Saved in Ringiva only — phone address book permission was not granted"
                            result == RingivaViewModel.SaveContactResult.SAVED_TO_DEVICE_AND_APP -> "Saved ${contact.name} to phone address book"
                            result == RingivaViewModel.SaveContactResult.DEVICE_SAVE_FAILED -> "Saved in Ringiva — could not save to phone address book"
                            result == RingivaViewModel.SaveContactResult.FAILED -> "Could not save contact"
                            else -> "Saved ${contact.name} to contacts"
                        }
                        android.widget.Toast.makeText(
                            context, msg, android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    contactToSaveFromRecents = null
                }
            }
        )
    }
    SaveContactFlowHost(saveContactFlow)
}

/**
 * All / Missed segmented toggle (150x34dp, radius 999). Text 15.5sp —
 * the 12.5sp text measured only 18px tall on his phone, far smaller
 * than Vivo's toggle. Dark: bg #1C1C1E, ON bg #14532D + text #4ADE80.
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
            .width(150.dp)
            .height(34.dp)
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
                    fontSize = 15.5.sp,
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
 * for it in CallRecordEntity (Ringiva is a SIP app, no SIM).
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
 * arrow at left (incoming ↙ green, outgoing ↗ muted, missed ↘ red, 20sp
 * in a 28dp box), name 17sp semibold (missed = red), number/state + HD
 * badge below at 13sp, time/date right 13sp muted, 21dp circle chevron
 * "›" opening the detail dialog. Unsaved callers show the telecom
 * circle under the number ("West Bengal, India") when the series maps
 * to one unambiguous circle; unknown series show no second line.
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
    // Display-time sanitising (Fix 4): already-stored rows may carry a
    // raw SIP URI as the name — derive the lines from the stored
    // number/URI instead. Unsaved: ONLY the +91 number, shown once
    // (number = "" hides the second line). Saved: name + number.
    val display = remember(call) {
        app.netlify.ringiva.data.SipUriUtils.historyDisplay(call.callerName, call.callerNumber, call.sipUri)
    }
    // State line (v1.1.10): for an UNSAVED caller (display.number is
    // blank — the number is already the main line), show the telecom
    // circle below the number, e.g. "West Bengal, India" for
    // +91 97756 63225 — like Vivo's stock dialler. Only when the
    // series maps to one unambiguous circle; unknown -> null, so no
    // second line is shown (never guessed, never faked).
    val stateLine = remember(call, display) {
        if (display.number.isBlank()) {
            app.netlify.ringiva.data.TelecomCircle.stateLineForNumber(
                call.callerNumber.ifBlank { call.sipUri }
            )
        } else null
    }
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
                fontSize = 20.sp,
                color = arrowColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(28.dp)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = display.name,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // Second line: saved caller -> number; unsaved caller
                // -> state ("West Bengal, India") when the series is
                // known, otherwise no second line at all. The HD
                // badge still shows on its own when there is no
                // second line.
                if (display.number.isNotBlank() || badge != null || stateLine != null) {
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
                        if (display.number.isNotBlank()) {
                            Text(
                                text = display.number,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (stateLine != null) {
                            Text(
                                text = stateLine,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Text(
                text = timeStr,
                fontSize = 13.sp,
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
 * Vivo-style live-search row (v1.1.12): the same 75dp flat row as
 * RecentCallRow — name 17sp, number/state 13sp, time 13sp — but the
 * matched digits/letters are highlighted in Ringiva green (#22C55E),
 * and the whole row dials the number directly on tap (no chevron, no
 * detail dialog), exactly like Vivo. Contact matches have no direction
 * arrow (Vivo shows none); the empty 28dp slot keeps the text aligned
 * with recent rows. Unsaved callers show the telecom circle under the
 * number ("West Bengal, India") when the series maps to one.
 */
@Composable
private fun DialSearchRow(
    result: DialSearch.Result,
    isDarkTheme: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isMissed = result.callType == "Missed" || result.callType == "Rejected" || result.callType == "Failed"
    val titleColor = if (isMissed) VivoMissedRed else MaterialTheme.colorScheme.onSurface
    val arrow: String? = when {
        isMissed -> "↘"
        result.callType == "Incoming" -> "↙"
        result.callType == "Outgoing" -> "↗"
        else -> null
    }
    val arrowColor = when {
        isMissed -> VivoMissedRed
        result.callType == "Incoming" -> VivoCallGreen
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(75.dp)
                .clickable { onClick() }
                .testTag("dial_search_${result.dialNumber.filter { it.isDigit() }}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (result.isContact || arrow == null) {
                Spacer(modifier = Modifier.width(28.dp))
            } else {
                Text(
                    text = arrow,
                    fontSize = 20.sp,
                    color = arrowColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(28.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = annotatedWithHighlight(result.displayName, result.nameHighlight, RingivaGreen),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (result.displayNumber.isNotBlank() || result.stateLine != null) {
                    Text(
                        text = if (result.displayNumber.isNotBlank()) {
                            annotatedWithHighlight(result.displayNumber, result.numberHighlight, RingivaGreen)
                        } else {
                            AnnotatedString(result.stateLine ?: "")
                        },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!result.isContact) {
                Text(
                    text = formatRecentTime(result.timestamp),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
    }
}

/**
 * Text with the matched ranges coloured green (Vivo highlights the
 * matched digits; Ringiva's green is #22C55E). Ranges are inclusive
 * and are clipped to the text length.
 */
private fun annotatedWithHighlight(
    text: String,
    ranges: List<IntRange>,
    highlight: Color
): AnnotatedString {
    if (ranges.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        for (range in ranges) {
            val start = range.first.coerceIn(0, text.length)
            val end = (range.last + 1).coerceIn(0, text.length)
            if (start < end) {
                addStyle(SpanStyle(color = highlight), start, end)
            }
        }
    }
}

/** "h:mm a" today, "MMM d" otherwise — same as RecentCallRow. */
private fun formatRecentTime(timestamp: Long): String {
    val date = Date(timestamp)
    val now = Calendar.getInstance()
    val callCal = Calendar.getInstance().apply { time = date }
    return if (now.get(Calendar.DAY_OF_YEAR) == callCal.get(Calendar.DAY_OF_YEAR) &&
        now.get(Calendar.YEAR) == callCal.get(Calendar.YEAR)) {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(date)
    } else {
        SimpleDateFormat("MMM d", Locale.getDefault()).format(date)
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
        verticalArrangement = Arrangement.spacedBy(config.spacingDp.dp),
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
                            transparencyAlpha = config.transparencyAlpha,
                            animatedPress = config.animatedPress,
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

@OptIn(ExperimentalFoundationApi::class)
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
    transparencyAlpha: Float,
    animatedPress: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // M-06: the real Dial keypad renders exactly what the Dial Pad
    // Customizer preview shows — same style mapping as DialPadButton
    // (Glass / Outlined / Flat / Glyph / Filled), same transparency,
    // same animated press, and the configured size/font sizes with
    // no clamping. Before this fix non-Flat styles collapsed to one
    // filled look and sizes were clamped, so the picked design
    // looked different on the Dial tab from the approved preview.
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && animatedPress) 0.92f else 1.0f,
        label = "scale"
    )
    val shape = RoundedCornerShape(cornerRadiusDp.dp)
    val containerColor = when (backgroundStyle) {
        "Glass" -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f * transparencyAlpha)
        "Outlined" -> Color.Transparent
        "Flat" -> Color.Transparent
        "Glyph" -> Color(0xFF18181B)
        else -> MaterialTheme.colorScheme.surface.copy(alpha = transparencyAlpha)
    }
    val contentColor = when {
        backgroundStyle == "Glyph" -> Color(0xFFFAFAFA)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val border = when (backgroundStyle) {
        "Outlined" -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
        "Glyph" -> BorderStroke(1.dp, Color(0xFF3F3F46))
        "Filled" -> BorderStroke(1.dp, SteelBorder)
        else -> null
    }
    Surface(
        shape = shape,
        color = containerColor,
        border = border,
        modifier = modifier
            .size(buttonSizeDp.dp)
            .scale(scale)
            .clip(shape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = MaterialTheme.colorScheme.primary),
                onClick = onClick,
                onLongClick = onLongClick
            )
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
                fontSize = numberFontSizeSp.sp,
                fontWeight = if (isBold) FontWeight.Bold else FontWeight.Medium,
                color = contentColor,
                lineHeight = (numberFontSizeSp + 2).sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            if (letters.isNotEmpty()) {
                Text(
                    text = letters,
                    fontSize = letterFontSizeSp.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.sp,
                    color = contentColor.copy(alpha = 0.65f),
                    lineHeight = (letterFontSizeSp + 1).sp,
                    modifier = Modifier.height((letterFontSizeSp + 1).dp)
                )
            } else {
                Spacer(modifier = Modifier.height((letterFontSizeSp + 1).dp))
            }
        }
    }
}
