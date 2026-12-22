package app.netlify.ringiva.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.audio.DtmfPlayer
import app.netlify.ringiva.data.preferences.DialPadConfig
import app.netlify.ringiva.ui.theme.SteelBorder

@Immutable
data class DialKey(
    val digit: Char,
    val letters: String,
    val testTag: String
)

@Composable
fun DialPadView(
    config: DialPadConfig,
    onDigitPress: (Char) -> Unit,
    onZeroLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val dtmfPlayer = remember { DtmfPlayer(context) }
    DisposableEffect(Unit) {
        onDispose { dtmfPlayer.release() }
    }

    val keys = remember {
        listOf(
            listOf(DialKey('1', "", "dial_key_1"), DialKey('2', "ABC", "dial_key_2"), DialKey('3', "DEF", "dial_key_3")),
            listOf(DialKey('4', "GHI", "dial_key_4"), DialKey('5', "JKL", "dial_key_5"), DialKey('6', "MNO", "dial_key_6")),
            listOf(DialKey('7', "PQRS", "dial_key_7"), DialKey('8', "TUV", "dial_key_8"), DialKey('9', "WXYZ", "dial_key_9")),
            listOf(DialKey('*', "", "dial_key_star"), DialKey('0', "+", "dial_key_0"), DialKey('#', "", "dial_key_hash"))
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(config.spacingDp.dp)
    ) {
        for (row in keys) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(config.spacingDp.dp, Alignment.CenterHorizontally)
            ) {
                for (key in row) {
                    DialPadButton(
                        key = key,
                        config = config,
                        onPress = {
                            dtmfPlayer.playTone(key.digit, config.buttonSound, config.hapticFeedback)
                            onDigitPress(key.digit)
                        },
                        onLongPress = {
                            if (key.digit == '0') {
                                dtmfPlayer.playTone('0', config.buttonSound, config.hapticFeedback)
                                onZeroLongPress()
                            }
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DialPadButton(
    key: DialKey,
    config: DialPadConfig,
    onPress: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && config.animatedPress) 0.92f else 1.0f,
        label = "scale"
    )

    val shape = RoundedCornerShape(config.cornerRadiusDp.dp)

    val containerColor = when (config.backgroundStyle) {
        "Glass" -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f * config.transparencyAlpha)
        "Outlined" -> Color.Transparent
        "Flat" -> Color.Transparent
        "Glyph" -> Color(0xFF18181B)
        // "Filled" (Steel Pro default): white key surface.
        else -> MaterialTheme.colorScheme.surface.copy(alpha = config.transparencyAlpha)
    }

    val contentColor = when {
        config.backgroundStyle == "Glyph" -> Color(0xFFFAFAFA)
        else -> MaterialTheme.colorScheme.onSurface
    }

    val border = when (config.backgroundStyle) {
        "Outlined" -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
        "Glyph" -> BorderStroke(1.dp, Color(0xFF3F3F46))
        // Steel Pro: 1dp steel border on filled keys.
        "Filled" -> BorderStroke(1.dp, SteelBorder)
        else -> null
    }

    Surface(
        shape = shape,
        color = containerColor,
        border = border,
        modifier = modifier
            .size(config.buttonSizeDp.dp)
            .scale(scale)
            .clip(shape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = MaterialTheme.colorScheme.primary),
                onClick = onPress,
                onLongClick = onLongPress
            )
            .testTag(key.testTag)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = key.digit.toString(),
                fontSize = config.numberFontSizeSp.sp,
                fontWeight = if (config.isBold) FontWeight.Bold else FontWeight.Medium,
                color = contentColor,
                lineHeight = (config.numberFontSizeSp + 2).sp
            )
            // Same fixed layout as the real Dial keypad: the letters
            // line is always reserved so every digit sits at the
            // same height.
            Spacer(modifier = Modifier.height(2.dp))
            if (key.letters.isNotEmpty()) {
                Text(
                    text = key.letters,
                    fontSize = config.letterFontSizeSp.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.sp,
                    color = contentColor.copy(alpha = 0.65f),
                    lineHeight = (config.letterFontSizeSp + 1).sp,
                    modifier = Modifier.height((config.letterFontSizeSp + 1).dp)
                )
            } else {
                Spacer(modifier = Modifier.height((config.letterFontSizeSp + 1).dp))
            }
        }
    }
}
