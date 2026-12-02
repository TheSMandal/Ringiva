package com.example.ui.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.SettingsIconCircle
import com.example.ui.theme.VoiphoneGreen
import com.example.ui.viewmodel.VoiphoneViewModel
import androidx.compose.foundation.BorderStroke
import com.example.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioQualityScreen(
    viewModel: VoiphoneViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val features by viewModel.audioProcessing.features.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Call Quality & Audio", fontWeight = FontWeight.Bold) },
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // FIX 4: the header's bare GraphicEq icon is wrapped
                    // in the standard 40dp circle.
                    SettingsIconCircle(icon = Icons.Default.GraphicEq)
                    Column {
                        Text(
                            text = "Hardware DSP & Audio Filters",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Inspect acoustic echo cancellation, microphone gain standardizer, and noise suppression.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Audio features list
            features.forEach { feat ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, SteelBorder),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // FIX 4: each feature card had no icon slot — a real
                    // per-feature icon in the standard 40dp circle.
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SettingsIconCircle(icon = audioFeatureIcon(feat.featureName))

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = feat.featureName,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (feat.isHardwareSupported) VoiphoneGreen.copy(alpha = 0.2f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                                ) {
                                    Text(
                                        text = feat.statusText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (feat.isHardwareSupported) VoiphoneGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            Text(
                                text = feat.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Per-feature icon for the audio-processing feature cards (FIX 4). */
private fun audioFeatureIcon(featureName: String): ImageVector = when {
    featureName.contains("Echo", ignoreCase = true) -> Icons.Default.Hearing
    featureName.contains("Noise", ignoreCase = true) -> Icons.Default.VolumeOff
    featureName.contains("Gain", ignoreCase = true) -> Icons.Default.GraphicEq
    featureName.contains("Focus", ignoreCase = true) -> Icons.Default.PhoneInTalk
    featureName.contains("Proximity", ignoreCase = true) -> Icons.Default.MicOff
    else -> Icons.Default.GraphicEq
}
