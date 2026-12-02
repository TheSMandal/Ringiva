package app.netlify.ringiva.ui.screens.customize

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.data.preferences.CallerIdConfig
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallerIdCustomizerScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentConfig by viewModel.callerIdConfig.collectAsState()
    var previewConfig by remember(currentConfig) { mutableStateOf(currentConfig) }

    val presets = listOf(
        "Ringiva Modern",
        "Classic Android",
        "Minimalist",
        "Glass Horizon",
        "AMOLED Pure",
        "Bold Impact",
        "Vivo-Inspired Glow",
        "OPPO-Inspired Color",
        "OnePlus-Inspired Clean",
        "iOS-Inspired Pill",
        "Nothing-Inspired Glyph"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Caller ID Customizer", fontWeight = FontWeight.Bold) },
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
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Live Preview Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                        .background(
                            Brush.verticalGradient(
                                if (previewConfig.backgroundMode == "AMOLED") listOf(Color.Black, Color.Black)
                                else listOf(Color(0xFF064E3B), Color(0xFF0F172A))
                            )
                        )
                        .padding(16.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Top Badge
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = "INCOMING SIP CALL",
                                color = RingivaGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }

                        // Middle Content
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(RingivaGreen),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("S", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                text = "Samim Mandal",
                                color = Color.White,
                                fontSize = previewConfig.nameFontSizeSp.sp,
                                fontWeight = if (previewConfig.isBold) FontWeight.Bold else FontWeight.Normal,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "+1 (555) 019-2831",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = previewConfig.numberFontSizeSp.sp,
                                textAlign = TextAlign.Center
                            )
                            if (previewConfig.showSipUri) {
                                Text(
                                    text = "sip:samim@voiphone.org",
                                    color = Color.White.copy(alpha = 0.5f),
                                    fontSize = previewConfig.uriFontSizeSp.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        // Mini Call Buttons
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(48.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(RingivaCallRed, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(RingivaGreen, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }

            // Presets Horizontal Row
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(
                    text = "Caller ID Styles & Presets",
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
                    presets.forEach { presetTitle ->
                        val isSelected = previewConfig.preset == presetTitle
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                val updated = previewConfig.copy(
                                    preset = presetTitle,
                                    backgroundMode = if (presetTitle.contains("AMOLED")) "AMOLED" else "Gradient"
                                )
                                previewConfig = updated
                                viewModel.preferences.updateCallerIdConfig(updated)
                            },
                            label = { Text(presetTitle, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }
            }

            // Typography & Appearance Controls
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
                        text = "Typography & Sizing Controls",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall
                    )

                    // Caller Name Font Size
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Caller Name Font Size", fontSize = 13.sp)
                            Text("${previewConfig.nameFontSizeSp} sp", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Slider(
                            value = previewConfig.nameFontSizeSp.toFloat(),
                            onValueChange = {
                                previewConfig = previewConfig.copy(nameFontSizeSp = it.toInt())
                                viewModel.preferences.updateCallerIdConfig(previewConfig)
                            },
                            valueRange = 18f..36f
                        )
                    }

                    // Number Font Size
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Phone Number Font Size", fontSize = 13.sp)
                            Text("${previewConfig.numberFontSizeSp} sp", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Slider(
                            value = previewConfig.numberFontSizeSp.toFloat(),
                            onValueChange = {
                                previewConfig = previewConfig.copy(numberFontSizeSp = it.toInt())
                                viewModel.preferences.updateCallerIdConfig(previewConfig)
                            },
                            valueRange = 14f..26f
                        )
                    }

                    // Toggles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Show SIP URI on Screen", fontSize = 14.sp)
                        Switch(
                            checked = previewConfig.showSipUri,
                            onCheckedChange = {
                                previewConfig = previewConfig.copy(showSipUri = it)
                                viewModel.preferences.updateCallerIdConfig(previewConfig)
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Show SIP Account Name", fontSize = 14.sp)
                        Switch(
                            checked = previewConfig.showAccountName,
                            onCheckedChange = {
                                previewConfig = previewConfig.copy(showAccountName = it)
                                viewModel.preferences.updateCallerIdConfig(previewConfig)
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
