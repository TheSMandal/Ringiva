package com.example.ui.screens.customize

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.preferences.DialPadConfig
import com.example.ui.components.DialPadPresets
import com.example.ui.components.DialPadView
import com.example.ui.viewmodel.VoiphoneViewModel
import androidx.compose.foundation.BorderStroke
import com.example.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DialPadCustomizerScreen(
    viewModel: VoiphoneViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentConfig by viewModel.dialPadConfig.collectAsState()
    var previewConfig by remember(currentConfig) { mutableStateOf(currentConfig) }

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
                        val defaultPreset = DialPadPresets.presets[0]
                        previewConfig = defaultPreset
                        viewModel.preferences.updateDialPadConfig(defaultPreset)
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

                    DialPadView(
                        config = previewConfig,
                        onDigitPress = {},
                        onZeroLongPress = {}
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
                                previewConfig = presetItem
                                viewModel.preferences.updateDialPadConfig(presetItem)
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
                    Column {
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

                    // Button Spacing
                    Column {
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

                    // Corner Radius
                    Column {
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

                    // Number Font Size
                    Column {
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

                    // Toggles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Haptic Feedback (Vibration)", fontSize = 14.sp)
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
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("DTMF Button Audio Sound", fontSize = 14.sp)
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
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Animated Press Feedback", fontSize = 14.sp)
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
