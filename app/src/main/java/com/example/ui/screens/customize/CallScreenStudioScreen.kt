package com.example.ui.screens.customize

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.preferences.CallScreenConfig
import com.example.ui.components.SettingsIconCircle
import com.example.ui.theme.VoiphoneCallRed
import com.example.ui.theme.VoiphoneGreen
import com.example.ui.viewmodel.VoiphoneViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallScreenStudioScreen(
    viewModel: VoiphoneViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentConfig by viewModel.callScreenConfig.collectAsState()
    var draftConfig by remember(currentConfig) { mutableStateOf(currentConfig) }
    var previewModeIncoming by remember { mutableStateOf(true) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            draftConfig = draftConfig.copy(
                backgroundType = "Image",
                customImageUri = uri.toString(),
                preset = "Custom"
            )
        }
    }

    val presets = listOf(
        "Vivo",
        "OPPO",
        "Motorola",
        "Samsung",
        "Google Pixel",
        "Minimal Modern",
        "Classic",
        "Custom"
    )

    val gradients = listOf(
        Pair("vivo_neon", "Vivo Emerald"),
        Pair("ocean_teal", "Ocean Teal"),
        Pair("cosmic_violet", "Cosmic Violet"),
        Pair("sunset_ruby", "Sunset Ruby"),
        Pair("deep_night", "Deep Night"),
        Pair("emerald_glow", "Emerald Glow")
    )

    val solidColors = listOf(
        Pair("#000000", "AMOLED Black"),
        Pair("#050709", "Near Black"),
        Pair("#0F172A", "Slate Night"),
        Pair("#064E3B", "Dark Emerald"),
        Pair("#18181B", "Zinc Charcoal"),
        Pair("#1E1B4B", "Cosmic Deep")
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Call Screen Studio", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            viewModel.applyCallScreenPreset("Vivo")
                            draftConfig = CallScreenConfig.getPresetConfig("Vivo")
                        }
                    ) {
                        Text("Reset", color = MaterialTheme.colorScheme.primary)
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
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 1. Live Interactive Preview
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Black)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(310.dp)
                        .then(
                            when (draftConfig.backgroundType) {
                                "Gradient" -> Modifier.background(CallScreenConfig.getGradientBrush(draftConfig.gradientId))
                                "Solid" -> {
                                    val c = try { Color(android.graphics.Color.parseColor(draftConfig.solidColorHex)) }
                                    catch (_: Throwable) { Color.Black }
                                    Modifier.background(c)
                                }
                                else -> Modifier.background(Color.Black)
                            }
                        )
                        .padding(16.dp)
                ) {
                    if (draftConfig.backgroundType == "Image" && !draftConfig.customImageUri.isNullOrBlank()) {
                        AsyncImage(
                            model = Uri.parse(draftConfig.customImageUri),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color.Black.copy(alpha = 0.5f), Color.Black.copy(alpha = 0.85f))
                                    )
                                )
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Top Status in Preview
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = if (previewModeIncoming) "INCOMING CALL" else "ACTIVE 01:24",
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }

                            if (draftConfig.showAccountBanner) {
                                Text(
                                    text = "via Alliance",
                                    color = VoiphoneGreen,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // Middle Avatar & Caller in Preview
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val accentCol = try {
                                Color(android.graphics.Color.parseColor(draftConfig.accentColorHex))
                            } catch (_: Throwable) {
                                VoiphoneGreen
                            }

                            when (draftConfig.avatarStyle) {
                                "GlowCircle" -> {
                                    Box(
                                        modifier = Modifier
                                            .size(68.dp)
                                            .border(2.5.dp, accentCol.copy(alpha = 0.8f), CircleShape)
                                            .padding(4.dp)
                                            .clip(CircleShape)
                                            .background(accentCol),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("S", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                "SquareRound" -> {
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(accentCol),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("S", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                "Minimal" -> {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .border(1.5.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.1f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("S", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                else -> {
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(accentCol),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("S", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            Text(
                                text = "Samim Mandal",
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "+91 97756 63225",
                                color = Color.White.copy(alpha = 0.75f),
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                        }

                        // Bottom Action Buttons in Preview
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (draftConfig.buttonShape == "Pill") {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = VoiphoneCallRed,
                                    modifier = Modifier.height(40.dp).width(90.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("Decline", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = VoiphoneGreen,
                                    modifier = Modifier.height(40.dp).width(90.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("Answer", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            } else if (draftConfig.buttonShape == "RoundedSquare") {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(VoiphoneCallRed),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                                }
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(VoiphoneGreen),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(50.dp)
                                        .clip(CircleShape)
                                        .background(VoiphoneCallRed),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                                }
                                Box(
                                    modifier = Modifier
                                        .size(50.dp)
                                        .clip(CircleShape)
                                        .background(VoiphoneGreen),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                                }
                            }
                        }
                    }
                }
            }

            // Preview Mode Toggle (Incoming vs Active Call)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                FilterChip(
                    selected = previewModeIncoming,
                    onClick = { previewModeIncoming = true },
                    label = { Text("Incoming Call View") },
                    leadingIcon = { Icon(Icons.Default.CallReceived, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = !previewModeIncoming,
                    onClick = { previewModeIncoming = false },
                    label = { Text("Active Call View") },
                    leadingIcon = { Icon(Icons.Default.PhoneInTalk, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
            }

            // 2. Style Presets (8 OEM Presets)
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "STYLE PRESETS",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presets.forEach { presetName ->
                        val isSelected = draftConfig.preset == presetName
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                draftConfig = CallScreenConfig.getPresetConfig(presetName)
                            },
                            label = { Text(presetName) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            // 3. Background Customizer (Gradient, Solid, Gallery Image)
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "BACKGROUND TYPE",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                TabRow(
                    selectedTabIndex = when (draftConfig.backgroundType) {
                        "Gradient" -> 0
                        "Solid" -> 1
                        else -> 2
                    }
                ) {
                    Tab(
                        selected = draftConfig.backgroundType == "Gradient",
                        onClick = { draftConfig = draftConfig.copy(backgroundType = "Gradient", preset = "Custom") },
                        text = { Text("Gradient") }
                    )
                    Tab(
                        selected = draftConfig.backgroundType == "Solid",
                        onClick = { draftConfig = draftConfig.copy(backgroundType = "Solid", preset = "Custom") },
                        text = { Text("Solid Color") }
                    )
                    Tab(
                        selected = draftConfig.backgroundType == "Image",
                        onClick = { draftConfig = draftConfig.copy(backgroundType = "Image", preset = "Custom") },
                        text = { Text("Gallery Photo") }
                    )
                }

                // Background Sub-options
                when (draftConfig.backgroundType) {
                    "Gradient" -> {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            gradients.forEach { (id, name) ->
                                val isSelected = draftConfig.gradientId == id
                                Card(
                                    modifier = Modifier
                                        .size(width = 100.dp, height = 54.dp)
                                        .clickable {
                                            draftConfig = draftConfig.copy(gradientId = id, preset = "Custom")
                                        }
                                        .then(
                                            if (isSelected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                                            else Modifier
                                        ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(CallScreenConfig.getGradientBrush(id)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = name,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }
                    "Solid" -> {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            solidColors.forEach { (hex, name) ->
                                val isSelected = draftConfig.solidColorHex.equals(hex, ignoreCase = true)
                                val col = try { Color(android.graphics.Color.parseColor(hex)) } catch (_: Throwable) { Color.Black }
                                Card(
                                    modifier = Modifier
                                        .size(width = 100.dp, height = 54.dp)
                                        .clickable {
                                            draftConfig = draftConfig.copy(solidColorHex = hex, preset = "Custom")
                                        }
                                        .then(
                                            if (isSelected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                                            else Modifier
                                        ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(col),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = name,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }
                    "Image" -> {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Choose Photo from Phone Gallery")
                            }

                            if (!draftConfig.customImageUri.isNullOrBlank()) {
                                TextButton(
                                    onClick = {
                                        draftConfig = draftConfig.copy(
                                            customImageUri = null,
                                            backgroundType = "Gradient"
                                        )
                                    }
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = VoiphoneCallRed)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Remove Custom Photo", color = VoiphoneCallRed)
                                }
                            }
                        }
                    }
                }
            }

            // 4. Button & Avatar Shapes
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "ACTION BUTTON SHAPE",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Circle", "Pill", "RoundedSquare").forEach { shape ->
                        FilterChip(
                            selected = draftConfig.buttonShape == shape,
                            onClick = { draftConfig = draftConfig.copy(buttonShape = shape, preset = "Custom") },
                            label = { Text(shape) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                Text(
                    text = "AVATAR STYLE",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        Pair("GlowCircle", "Vivo Glow Ring"),
                        Pair("SquareRound", "Squircle"),
                        Pair("LargeCircle", "Large Circle"),
                        Pair("Minimal", "Minimal Modern")
                    ).forEach { (style, label) ->
                        FilterChip(
                            selected = draftConfig.avatarStyle == style,
                            onClick = { draftConfig = draftConfig.copy(avatarStyle = style, preset = "Custom") },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            // 5. Switches for Banner & SIP URI
            Card(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // FIX 4: this row had no icon slot — AccountCircle
                        // in the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.AccountCircle)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Show SIP Account Banner", fontWeight = FontWeight.SemiBold)
                            Text("Displays 'via Alliance' badge on calls", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = draftConfig.showAccountBanner,
                            onCheckedChange = { draftConfig = draftConfig.copy(showAccountBanner = it) }
                        )
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // FIX 4: this row had no icon slot — Language in
                        // the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.Language)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Show Technical SIP URI", fontWeight = FontWeight.SemiBold)
                            Text("Shows raw sip: address under phone number", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = draftConfig.showSipUri,
                            onCheckedChange = { draftConfig = draftConfig.copy(showSipUri = it) }
                        )
                    }
                }
            }

            // 6. Save & Apply Button
            Button(
                onClick = {
                    viewModel.updateCallScreenConfig(draftConfig)
                    onBack()
                },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(52.dp)
                    .testTag("apply_call_screen_style_button")
            ) {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Apply Call Screen Style", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
