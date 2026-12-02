package com.example.ui.screens.call

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.SipUriUtils
import com.example.data.preferences.CallGesture
import com.example.data.preferences.EndButtonStyle
import com.example.sip.ActiveCallSession
import com.example.ui.viewmodel.VoiphoneViewModel
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun IncomingCallScreen(
    session: ActiveCallSession,
    viewModel: VoiphoneViewModel,
    modifier: Modifier = Modifier
) {
    BackHandler {
        // User must explicitly answer or decline the call
    }

    val screenConfig by viewModel.callScreenConfig.collectAsState()
    val design = screenConfig.design
    val fg = screenConfig.fgColor
    val sub = screenConfig.subColor
    val accentColor = screenConfig.accentColor
    val declineColor = screenConfig.declineColor

    val identity = SipUriUtils.buildIdentity(
        rawName = session.remoteName,
        rawNumberOrUri = session.remoteNumber.ifBlank { session.remoteSipUri },
        accountName = session.accountName
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(screenConfig.backgroundBrush())
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Optional Custom Gallery Image Background
        if (screenConfig.backgroundType == "Image" && !screenConfig.customImageUri.isNullOrBlank()) {
            AsyncImage(
                model = Uri.parse(screenConfig.customImageUri),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Dark scrim overlay for legibility
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.55f),
                                Color.Black.copy(alpha = 0.85f)
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. Top Bar / Status Header
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = fg.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "INCOMING CALL",
                        color = fg.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }

                if (screenConfig.showAccountBanner && session.accountName.isNotBlank()) {
                    Text(
                        text = "via ${session.accountName}",
                        color = accentColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                // The selected design's name, so the active design is
                // identifiable on a real incoming call at a glance
                // (Studio fix: without it, the SWIPE_UP designs differ
                // only in background hue + accent, which look alike).
                Text(
                    text = "${design.brand} · ${design.os}",
                    color = sub,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            // 2. Middle Section: Avatar & Caller ID (per design)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // Avatar initial: the first letter or digit of the
                // display name — never a URI character. For an unsaved
                // caller the name IS the +91 number, so the initial is
                // its first digit (never "<" from a raw SIP URI).
                val initial = identity.displayName.firstOrNull { it.isLetterOrDigit() }
                    ?.uppercaseChar()?.toString() ?: "?"
                val avatarColor = try {
                    Color(android.graphics.Color.parseColor(identity.avatarColorHex))
                } catch (_: Throwable) {
                    accentColor
                }

                when (screenConfig.avatarStyle) {
                    "GlowCircle" -> {
                        Box(
                            modifier = Modifier
                                .size(118.dp)
                                .border(3.dp, accentColor.copy(alpha = 0.8f), CircleShape)
                                .padding(6.dp)
                                .clip(CircleShape)
                                .background(avatarColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 46.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    "SquareRound" -> {
                        Box(
                            modifier = Modifier
                                .size(110.dp)
                                .clip(RoundedCornerShape(32.dp))
                                .background(avatarColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 44.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    "Minimal" -> {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .border(1.5.dp, fg.copy(alpha = 0.4f), CircleShape)
                                .clip(CircleShape)
                                .background(fg.copy(alpha = 0.1f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = fg,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    "FullBleed" -> {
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
                                .size(110.dp)
                                .clip(CircleShape)
                                .background(avatarColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = initial,
                                color = Color.White,
                                fontSize = 44.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = identity.displayName,
                        color = fg,
                        fontSize = screenConfig.nameSizeSp.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    if (identity.displayNumber.isNotBlank() && identity.displayNumber != identity.displayName) {
                        Text(
                            text = identity.displayNumber,
                            color = sub,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Normal,
                            textAlign = TextAlign.Center
                        )
                    }

                    // The raw SIP URI is NEVER shown on the incoming
                    // screen — not even when the Studio's "show SIP
                    // URI" option is on. An unsaved caller shows only
                    // the +91 number; a saved caller shows name +
                    // number. (The URI still lives in the session for
                    // diagnostics, it just never reaches this UI.)
                }
            }

            // 3. Bottom Section: the design's real answer gesture.
            // Every gesture also answers/declines on TAP of the icon,
            // so the call can never get stuck if a drag is missed.
            IncomingAnswerArea(
                gesture = screenConfig.effectiveGesture,
                endStyle = design.endStyle,
                accent = accentColor,
                decline = declineColor,
                fg = fg,
                sub = sub,
                onAnswer = { viewModel.answerCall() },
                onDecline = { viewModel.rejectCall() }
            )
        }
    }
}

/** The bottom answer area, rendered per the design's real stock
 *  gesture. Tap on an icon always works as a fallback, so a missed
 *  drag can never leave an incoming call unanswerable. */
@Composable
private fun IncomingAnswerArea(
    gesture: CallGesture,
    endStyle: EndButtonStyle,
    accent: Color,
    decline: Color,
    fg: Color,
    sub: Color,
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    when (gesture) {
        CallGesture.TWO_BUTTONS -> AnswerDeclineButtons(
            endStyle = endStyle, accent = accent, decline = decline, fg = fg,
            onAnswer = onAnswer, onDecline = onDecline
        )
        CallGesture.SLIDER -> SlideToAnswer(
            accent = accent, decline = decline, fg = fg, sub = sub,
            onAnswer = onAnswer, onDecline = onDecline
        )
        CallGesture.PILL_H, CallGesture.DRAG_H -> HorizontalDragPill(
            accent = accent, decline = decline, fg = fg, sub = sub,
            onAnswer = onAnswer, onDecline = onDecline
        )
        CallGesture.SWIPE_UP, CallGesture.DRAG_UP -> SwipeUpAnswer(
            accent = accent, decline = decline, fg = fg, sub = sub,
            hint = if (gesture == CallGesture.DRAG_UP) "Drag up to answer" else "Swipe up to answer",
            onAnswer = onAnswer, onDecline = onDecline
        )
        CallGesture.ANY_DIR -> AnyDirectionAnswer(
            accent = accent, decline = decline, fg = fg, sub = sub,
            onAnswer = onAnswer, onDecline = onDecline
        )
        CallGesture.DRAG_CENTRE -> DragToCentreAnswer(
            accent = accent, decline = decline, fg = fg, sub = sub,
            onAnswer = onAnswer, onDecline = onDecline
        )
    }
}

/** Tap Answer / Decline (Nothing OS and the unlocked state of the
 *  other designs). */
@Composable
private fun AnswerDeclineButtons(
    endStyle: EndButtonStyle,
    accent: Color,
    decline: Color,
    fg: Color,
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (endStyle == EndButtonStyle.PILL) {
            Button(
                onClick = onDecline,
                colors = ButtonDefaults.buttonColors(containerColor = decline),
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .height(56.dp)
                    .widthIn(min = 120.dp)
                    .testTag("decline_call_button")
            ) {
                Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White)
                Spacer(Modifier.width(8.dp))
                Text("Decline", fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = onAnswer,
                colors = ButtonDefaults.buttonColors(containerColor = accent),
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .height(56.dp)
                    .widthIn(min = 120.dp)
                    .testTag("answer_call_button")
            ) {
                Icon(Icons.Default.Call, contentDescription = "Answer", tint = Color.White)
                Spacer(Modifier.width(8.dp))
                Text("Answer", fontWeight = FontWeight.SemiBold)
            }
        } else {
            AnswerIconButton(
                bg = decline, onClick = onDecline, testTag = "decline_call_button",
                label = "Decline", fg = fg
            ) { Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White, modifier = Modifier.size(36.dp)) }
            AnswerIconButton(
                bg = accent, onClick = onAnswer, testTag = "answer_call_button",
                label = "Answer", fg = fg
            ) { Icon(Icons.Default.Call, contentDescription = "Answer", tint = Color.White, modifier = Modifier.size(36.dp)) }
        }
    }
}

@Composable
private fun AnswerIconButton(
    bg: Color,
    onClick: () -> Unit,
    testTag: String,
    label: String,
    fg: Color,
    content: @Composable () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(bg)
                .clickable { onClick() }
                .testTag(testTag),
            contentAlignment = Alignment.Center
        ) { content() }
        Text(
            text = label,
            color = fg.copy(alpha = 0.8f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/** iPhone slide-to-answer: drag the green thumb right to answer. */
@Composable
private fun SlideToAnswer(
    accent: Color,
    decline: Color,
    fg: Color,
    sub: Color,
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var trackWidthPx by remember { mutableStateOf(0) }
    val thumb = remember { Animatable(0f, Float.VectorConverter) }
    val thumbSizePx = with(density) { 56.dp.toPx() }
    val maxOffset = (trackWidthPx - thumbSizePx).coerceAtLeast(1f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .onSizeChanged { trackWidthPx = it.width }
                .clip(RoundedCornerShape(32.dp))
                .background(fg.copy(alpha = 0.15f))
                .pointerInput(maxOffset) {
                    detectDragGestures(
                        onDrag = { change, drag ->
                            change.consume()
                            scope.launch {
                                thumb.snapTo((thumb.value + drag.x).coerceIn(0f, maxOffset))
                            }
                        },
                        onDragEnd = {
                            scope.launch {
                                if (thumb.value >= maxOffset * 0.8f) {
                                    onAnswer()
                                } else {
                                    thumb.animateTo(0f)
                                }
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "slide to answer",
                color = fg.copy(alpha = 0.75f),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(thumb.value.roundToInt(), 0) }
                    .align(Alignment.CenterStart)
                    .padding(start = 4.dp)
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(accent)
                    .clickable { onAnswer() }
                    .testTag("answer_call_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Call, contentDescription = "Slide to answer", tint = Color.White, modifier = Modifier.size(26.dp))
            }
        }
        Button(
            onClick = onDecline,
            colors = ButtonDefaults.buttonColors(containerColor = decline),
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .height(52.dp)
                .widthIn(min = 160.dp)
                .testTag("decline_call_button")
        ) {
            Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text("Decline", fontWeight = FontWeight.SemiBold)
        }
        Text("or tap the green thumb", color = sub, fontSize = 12.sp)
    }
}

/** Horizontal pill: drag the knob right to answer, left to decline
 *  (Google Pixel / Xiaomi HyperOS and Huawei / Honor drag sideways). */
@Composable
private fun HorizontalDragPill(
    accent: Color,
    decline: Color,
    fg: Color,
    sub: Color,
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val knob = remember { Animatable(0f, Float.VectorConverter) }
    val thresholdPx = with(density) { 90.dp.toPx() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .clip(RoundedCornerShape(36.dp))
                .background(fg.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Tap fallback: the red icon declines, the green one answers.
                Icon(
                    Icons.Default.CallEnd, contentDescription = "Decline", tint = decline,
                    modifier = Modifier.size(28.dp).clickable { onDecline() }
                )
                Text("drag", color = sub, fontSize = 13.sp)
                Icon(
                    Icons.Default.Call, contentDescription = "Answer", tint = accent,
                    modifier = Modifier.size(28.dp).clickable { onAnswer() }
                )
            }
            Box(
                modifier = Modifier
                    .offset { IntOffset(knob.value.roundToInt(), 0) }
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(fg.copy(alpha = 0.9f))
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDrag = { change, drag ->
                                change.consume()
                                scope.launch {
                                    knob.snapTo((knob.value + drag.x).coerceIn(-thresholdPx * 1.4f, thresholdPx * 1.4f))
                                }
                            },
                            onDragEnd = {
                                scope.launch {
                                    when {
                                        knob.value >= thresholdPx -> onAnswer()
                                        knob.value <= -thresholdPx -> onDecline()
                                        else -> knob.animateTo(0f)
                                    }
                                }
                            }
                        )
                    }
                    .testTag("answer_call_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Call, contentDescription = "Drag to answer or decline", tint = Color.DarkGray, modifier = Modifier.size(28.dp))
            }
        }
        Text("Drag right to answer  •  left to decline", color = sub, fontSize = 12.sp)
    }
}

/** Swipe / drag up to answer (Vivo, Realme, Motorola, Sony, ASUS,
 *  Nokia, Tecno, Infinix, Lenovo, HTC, Oppo drag-up). */
@Composable
private fun SwipeUpAnswer(
    accent: Color,
    decline: Color,
    fg: Color,
    sub: Color,
    hint: String,
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val thresholdPx = with(density) { 100.dp.toPx() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Accent-coloured (not muted) so the answer area carries
            // the design's brand colour — one more visible difference
            // between the otherwise identical SWIPE_UP designs.
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = null, tint = accent, modifier = Modifier.size(28.dp))
            Text(hint, color = accent, fontSize = 13.sp)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnswerIconButton(
                bg = decline, onClick = onDecline, testTag = "decline_call_button",
                label = "Decline", fg = fg
            ) { Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White, modifier = Modifier.size(36.dp)) }
            Box(
                modifier = Modifier
                    .offset { IntOffset(offset.value.x.roundToInt(), offset.value.y.roundToInt()) }
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(accent)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDrag = { change, drag ->
                                change.consume()
                                scope.launch {
                                    offset.snapTo(
                                        Offset(
                                            (offset.value.x + drag.x).coerceIn(-40f, 40f),
                                            (offset.value.y + drag.y).coerceIn(-thresholdPx * 1.6f, 0f)
                                        )
                                    )
                                }
                            },
                            onDragEnd = {
                                scope.launch {
                                    if (offset.value.y <= -thresholdPx) onAnswer()
                                    else offset.animateTo(Offset.Zero)
                                }
                            }
                        )
                    }
                    .clickable { onAnswer() }
                    .testTag("answer_call_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Call, contentDescription = "Answer", tint = Color.White, modifier = Modifier.size(36.dp))
            }
        }
    }
}

/** LG: swipe the Answer icon in any direction to answer. */
@Composable
private fun AnyDirectionAnswer(
    accent: Color,
    decline: Color,
    fg: Color,
    sub: Color,
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val thresholdPx = with(density) { 90.dp.toPx() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Text("Swipe the green icon any way to answer", color = sub, fontSize = 13.sp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnswerIconButton(
                bg = decline, onClick = onDecline, testTag = "decline_call_button",
                label = "Decline", fg = fg
            ) { Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White, modifier = Modifier.size(36.dp)) }
            Box(
                modifier = Modifier
                    .offset { IntOffset(offset.value.x.roundToInt(), offset.value.y.roundToInt()) }
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(accent)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDrag = { change, drag ->
                                change.consume()
                                scope.launch {
                                    offset.snapTo(offset.value + drag)
                                }
                            },
                            onDragEnd = {
                                scope.launch {
                                    if (hypot(offset.value.x, offset.value.y) >= thresholdPx) onAnswer()
                                    else offset.animateTo(Offset.Zero)
                                }
                            }
                        )
                    }
                    .clickable { onAnswer() }
                    .testTag("answer_call_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Call, contentDescription = "Answer", tint = Color.White, modifier = Modifier.size(36.dp))
            }
        }
    }
}

/** Samsung One UI: drag the Answer (or Decline) icon to the centre
 *  circle. The centre target is a ring in the middle of the area. */
@Composable
private fun DragToCentreAnswer(
    accent: Color,
    decline: Color,
    fg: Color,
    sub: Color,
    onAnswer: () -> Unit,
    onDecline: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val answerOffset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val declineOffset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var areaSizePx by remember { mutableStateOf(Offset.Zero) }
    val iconSizePx = with(density) { 72.dp.toPx() }
    val triggerPx = with(density) { 64.dp.toPx() }

    // Target centre (px, relative to the drag area) and each icon's
    // centre, computed from the measured area size.
    fun centreOf(offset: Offset, startX: Float, startY: Float): Offset =
        Offset(startX + offset.x + iconSizePx / 2f, startY + offset.y + iconSizePx / 2f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Text("Drag an icon to the centre circle", color = sub, fontSize = 13.sp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
                .onSizeChanged { areaSizePx = Offset(it.width.toFloat(), it.height.toFloat()) }
        ) {
            // Centre target ring
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .align(Alignment.Center)
                    .border(2.dp, fg.copy(alpha = 0.35f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("Drop", color = fg.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            // Answer icon (bottom-left), draggable to the centre
            val areaW = areaSizePx.x
            val areaH = areaSizePx.y
            if (areaW > 0f) {
                val target = Offset(areaW / 2f, areaH / 2f)
                val answerStart = Offset(8f, areaH - iconSizePx - 8f)
                val declineStart = Offset(areaW - iconSizePx - 8f, areaH - iconSizePx - 8f)
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (answerStart.x + answerOffset.value.x).roundToInt(),
                                (answerStart.y + answerOffset.value.y).roundToInt()
                            )
                        }
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(accent)
                        .pointerInput(target, answerStart) {
                            detectDragGestures(
                                onDrag = { change, drag ->
                                    change.consume()
                                    scope.launch { answerOffset.snapTo(answerOffset.value + drag) }
                                },
                                onDragEnd = {
                                    scope.launch {
                                        val c = centreOf(answerOffset.value, answerStart.x, answerStart.y)
                                        if (hypot(c.x - target.x, c.y - target.y) <= triggerPx) onAnswer()
                                        else answerOffset.animateTo(Offset.Zero)
                                    }
                                }
                            )
                        }
                        .clickable { onAnswer() }
                        .testTag("answer_call_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Call, contentDescription = "Answer", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (declineStart.x + declineOffset.value.x).roundToInt(),
                                (declineStart.y + declineOffset.value.y).roundToInt()
                            )
                        }
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(decline)
                        .pointerInput(target, declineStart) {
                            detectDragGestures(
                                onDrag = { change, drag ->
                                    change.consume()
                                    scope.launch { declineOffset.snapTo(declineOffset.value + drag) }
                                },
                                onDragEnd = {
                                    scope.launch {
                                        val c = centreOf(declineOffset.value, declineStart.x, declineStart.y)
                                        if (hypot(c.x - target.x, c.y - target.y) <= triggerPx) onDecline()
                                        else declineOffset.animateTo(Offset.Zero)
                                    }
                                }
                            )
                        }
                        .clickable { onDecline() }
                        .testTag("decline_call_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.CallEnd, contentDescription = "Decline", tint = Color.White, modifier = Modifier.size(34.dp))
                }
            }
        }
    }
}
