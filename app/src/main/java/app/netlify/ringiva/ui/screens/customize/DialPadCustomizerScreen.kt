package app.netlify.ringiva.ui.screens.customize

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.RoundedCorner
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import app.netlify.ringiva.audio.DtmfPlayer
import app.netlify.ringiva.data.preferences.DialPadConfig
import app.netlify.ringiva.ui.components.DialPadPresets
import app.netlify.ringiva.ui.screens.keypad.ConfigurableNumericKeypad
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DialPadCustomizerScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentConfig by viewModel.dialPadConfig.collectAsState()
    var previewConfig by remember(currentConfig) { mutableStateOf(currentConfig) }
    // Preview digits behave like the real Dial tab (M-06): they type
    // into this number line, with the same key tone/haptics.
    var previewNumber by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val dtmfPlayer = remember { DtmfPlayer(context) }
    DisposableEffect(Unit) {
        onDispose { dtmfPlayer.release() }
    }

    // M-07: choosing a preset/reset keeps the user's toggle choices
    // (haptics, key sound, animated press) instead of silently
    // turning them back on.
    fun mergePreset(preset: DialPadConfig): DialPadConfig = preset.copy(
        hapticFeedback = previewConfig.hapticFeedback,
        buttonSound = previewConfig.buttonSound,
        animatedPress = previewConfig.animatedPress
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Dial Pad Customizer", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        val merged = mergePreset(DialPadPresets.presets[0])
                        previewConfig = merged
                        viewModel.preferences.updateDialPadConfig(merged)
                    }) {
                        Icon(Icons.Default.RestartAlt, contentDescription = "Reset to Default")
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
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Live Interactive Preview Box
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, SteelBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "LIVE INTERACTIVE PREVIEW (${previewConfig.preset})",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        letterSpacing = 1.sp
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (previewNumber.isEmpty()) {
                            Text(
                                text = "Tap keys to preview",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                text = previewNumber,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // The REAL Dial keypad composable — the preview
                    // cannot drift from the Dial tab again.
                    ConfigurableNumericKeypad(
                        config = previewConfig,
                        onDigit = { digit ->
                            dtmfPlayer.playTone(
                                digit,
                                previewConfig.buttonSound,
                                previewConfig.hapticFeedback
                            )
                            if (previewNumber.length < 32) previewNumber += digit
                        },
                        onZeroLongPress = {
                            dtmfPlayer.playTone(
                                '0',
                                previewConfig.buttonSound,
                                previewConfig.hapticFeedback
                            )
                            if (previewNumber.length < 32) previewNumber += "+"
                        },
                        modifier = Modifier.padding(horizontal = 3.dp)
                    )
                }
            }

            // Presets Horizontal Row
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(
                    text = "Design Presets & Manufacturer Styles",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DialPadPresets.presets.forEach { presetItem ->
                        val isSelected = previewConfig.preset == presetItem.preset
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                val merged = mergePreset(presetItem)
                                previewConfig = merged
                                viewModel.preferences.updateDialPadConfig(merged)
                            },
                            label = { Text(presetItem.preset, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }
            }

            // Sliders & Custom Controls
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Fine-Tuning Controls",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall
                    )

                    // Button Size
                    // FIX 4: this row had no icon slot — Straighten in
                    // the standard 40dp circle.
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsIconCircle(icon = Icons.Default.Straighten)
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Button Size", fontSize = 13.sp)
                                Text("${previewConfig.buttonSizeDp} dp", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            Slider(
                                value = previewConfig.buttonSizeDp.toFloat(),
                                onValueChange = {
                                    previewConfig = previewConfig.copy(buttonSizeDp = it.toInt())
                                    viewModel.preferences.updateDialPadConfig(previewConfig)
                                },
                                valueRange = 56f..84f
                            )
                        }
                    }

                    // Button Spacing
                    // FIX 4: this row had no icon slot — SpaceBar in the
                    // standard 40dp circle.
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsIconCircle(icon = Icons.Default.SpaceBar)
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Button Spacing", fontSize = 13.sp)
                                Text("${previewConfig.spacingDp} dp", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            Slider(
                                value = previewConfig.spacingDp.toFloat(),
                                onValueChange = {
                                    previewConfig = previewConfig.copy(spacingDp = it.toInt())
                                    viewModel.preferences.updateDialPadConfig(previewConfig)
                                },
                                valueRange = 6f..24f
                            )
                        }
                    }

                    // Corner Radius
                    // FIX 4: this row had no icon slot — RoundedCorner in
                    // the standard 40dp circle.
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsIconCircle(icon = Icons.Default.RoundedCorner)
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Corner Radius", fontSize = 13.sp)
                                Text("${previewConfig.cornerRadiusDp} dp", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            Slider(
                                value = previewConfig.cornerRadiusDp.toFloat(),
                                onValueChange = {
                                    previewConfig = previewConfig.copy(cornerRadiusDp = it.toInt())
                                    viewModel.preferences.updateDialPadConfig(previewConfig)
                                },
                                valueRange = 4f..42f
                            )
                        }
                    }

                    // Number Font Size
                    // FIX 4: this row had no icon slot — TextFields in
                    // the standard 40dp circle.
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsIconCircle(icon = Icons.Default.TextFields)
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Number Font Size", fontSize = 13.sp)
                                Text("${previewConfig.numberFontSizeSp} sp", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            Slider(
                                value = previewConfig.numberFontSizeSp.toFloat(),
                                onValueChange = {
                                    previewConfig = previewConfig.copy(numberFontSizeSp = it.toInt())
                                    viewModel.preferences.updateDialPadConfig(previewConfig)
                                },
                                valueRange = 20f..38f
                            )
                        }
                    }

                    // Toggles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // FIX 4: this row had no icon slot — Vibration in
                        // the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.Vibration)
                        Text(
                            "Haptic Feedback (Vibration)",
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = previewConfig.hapticFeedback,
                            onCheckedChange = {
                                previewConfig = previewConfig.copy(hapticFeedback = it)
                                viewModel.preferences.updateDialPadConfig(previewConfig)
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // FIX 4: this row had no icon slot — VolumeUp in
                        // the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.VolumeUp)
                        Text(
                            "DTMF Button Audio Sound",
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = previewConfig.buttonSound,
                            onCheckedChange = {
                                previewConfig = previewConfig.copy(buttonSound = it)
                                viewModel.preferences.updateDialPadConfig(previewConfig)
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // FIX 4: this row had no icon slot — TouchApp in
                        // the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.TouchApp)
                        Text(
                            "Animated Press Feedback",
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = previewConfig.animatedPress,
                            onCheckedChange = {
                                previewConfig = previewConfig.copy(animatedPress = it)
                                viewModel.preferences.updateDialPadConfig(previewConfig)
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
