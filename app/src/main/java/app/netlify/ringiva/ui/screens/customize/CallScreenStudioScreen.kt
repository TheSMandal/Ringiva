package app.netlify.ringiva.ui.screens.customize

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
import androidx.compose.runtime.saveable.rememberSaveable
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
import app.netlify.ringiva.data.preferences.CallGesture
import app.netlify.ringiva.data.preferences.CallScreenConfig
import app.netlify.ringiva.data.preferences.CallScreenDesign
import app.netlify.ringiva.data.preferences.CallScreenDesigns
import app.netlify.ringiva.data.preferences.EndButtonStyle
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel

private enum class StudioPreviewState { INCOMING, OUTGOING, ACTIVE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallScreenStudioScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentConfig by viewModel.callScreenConfig.collectAsState()
    var previewStateName by rememberSaveable { mutableStateOf(StudioPreviewState.INCOMING.name) }
    val previewState = try {
        StudioPreviewState.valueOf(previewStateName)
    } catch (_: Throwable) {
        StudioPreviewState.INCOMING
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.updateCallScreenConfig(currentConfig.copy(
                backgroundType = "Image",
                customImageUri = uri.toString()
            ))
        }
    }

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

    val accentColors = listOf(
        Pair("#41C364", "Vivo Green"),
        Pair("#2DD4BF", "Teal"),
        Pair("#FACC15", "Yellow"),
        Pair("#3B82F6", "Blue"),
        Pair("#EB0028", "OnePlus Red"),
        Pair("#FF6900", "Orange")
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
                            // Reset to the SELECTED design's stock look.
                            viewModel.updateCallScreenConfig(CallScreenConfig.forDesign(currentConfig.preset))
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
            // 1. Live Interactive Preview (Incoming / Outgoing / Active)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Black)
            ) {
                StudioLivePreview(
                    config = currentConfig,
                    state = previewState,
                    modifier = Modifier.fillMaxWidth().height(340.dp)
                )
            }

            // Preview state toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                StudioPreviewState.entries.forEach { state ->
                    val label = when (state) {
                        StudioPreviewState.INCOMING -> "Incoming"
                        StudioPreviewState.OUTGOING -> "Outgoing"
                        StudioPreviewState.ACTIVE -> "Active"
                    }
                    FilterChip(
                        selected = previewState == state,
                        onClick = { previewStateName = state.name },
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = Color.White
                        )
                    )
                    if (state != StudioPreviewState.ACTIVE) Spacer(Modifier.width(8.dp))
                }
            }

            // 2. All 20 stock designs — tap to select
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "ALL 20 STOCK DESIGNS",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Tap a design to select it — it applies immediately and is used for incoming, outgoing and active calls. No Apply step needed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                CallScreenDesigns.ALL.forEach { design ->
                    val isSelected = currentConfig.preset == design.id
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                // M-07: selecting a design keeps the
                                // user's customisations (background,
                                // accent, avatar, name size, gesture,
                                // banner) instead of wiping them.
                                viewModel.updateCallScreenConfig(
                                    currentConfig.copy(
                                        preset = design.id,
                                        buttonShape = if (design.endStyle == EndButtonStyle.PILL) "Pill" else "Circle",
                                        showSipUri = false
                                    )
                                )
                            }
                            .then(
                                if (isSelected) Modifier.border(
                                    2.5.dp,
                                    MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(16.dp)
                                ) else Modifier
                            )
                            .testTag("studio_design_${design.id}"),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DesignMiniPreview(
                                design = design,
                                modifier = Modifier.size(width = 76.dp, height = 128.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${design.brand} ${design.os}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    text = design.note,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3
                                )
                                Text(
                                    text = gestureLabel(design.gesture),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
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
                    selectedTabIndex = when (currentConfig.backgroundType) {
                        "Gradient" -> 0
                        "Solid" -> 1
                        else -> 2
                    }
                ) {
                    Tab(
                        selected = currentConfig.backgroundType == "Gradient",
                        onClick = { viewModel.updateCallScreenConfig(currentConfig.copy(backgroundType = "Gradient")) },
                        text = { Text("Gradient") }
                    )
                    Tab(
                        selected = currentConfig.backgroundType == "Solid",
                        onClick = { viewModel.updateCallScreenConfig(currentConfig.copy(backgroundType = "Solid")) },
                        text = { Text("Solid Color") }
                    )
                    Tab(
                        selected = currentConfig.backgroundType == "Image",
                        onClick = {
                            // m-06: with no photo chosen yet, open
                            // the picker instead of selecting an
                            // empty Image background that silently
                            // falls back to the gradient.
                            if (currentConfig.customImageUri.isNullOrBlank()) {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.ImageOnly
                                    )
                                )
                            } else {
                                viewModel.updateCallScreenConfig(
                                    currentConfig.copy(backgroundType = "Image")
                                )
                            }
                        },
                        text = { Text("Gallery Photo") }
                    )
                }

                when (currentConfig.backgroundType) {
                    "Gradient" -> {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // The selected design's own gradient first.
                            Card(
                                modifier = Modifier
                                    .size(width = 100.dp, height = 54.dp)
                                    .clickable { viewModel.updateCallScreenConfig(currentConfig.copy(gradientId = "design")) }
                                    .then(
                                        if (currentConfig.gradientId == "design") Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                                        else Modifier
                                    ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(currentConfig.bgTop, currentConfig.bgBottom)
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Stock",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            gradients.forEach { (id, name) ->
                                val isSelected = currentConfig.gradientId == id
                                Card(
                                    modifier = Modifier
                                        .size(width = 100.dp, height = 54.dp)
                                        .clickable { viewModel.updateCallScreenConfig(currentConfig.copy(gradientId = id)) }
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
                                val isSelected = currentConfig.solidColorHex.equals(hex, ignoreCase = true)
                                val col = try { Color(android.graphics.Color.parseColor(hex)) } catch (_: Throwable) { Color.Black }
                                Card(
                                    modifier = Modifier
                                        .size(width = 100.dp, height = 54.dp)
                                        .clickable { viewModel.updateCallScreenConfig(currentConfig.copy(solidColorHex = hex)) }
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

                            if (!currentConfig.customImageUri.isNullOrBlank()) {
                                TextButton(
                                    onClick = {
                                        viewModel.updateCallScreenConfig(currentConfig.copy(
                                            customImageUri = null,
                                            backgroundType = "Gradient"
                                        ))
                                    }
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = RingivaCallRed)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Remove Custom Photo", color = RingivaCallRed)
                                }
                            }
                        }
                    }
                }
            }

            // 4. Accent colour
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "ACCENT COLOUR",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = currentConfig.accentColorHex.isBlank(),
                        onClick = { viewModel.updateCallScreenConfig(currentConfig.copy(accentColorHex = "")) },
                        label = { Text("Stock") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = Color.White
                        )
                    )
                    accentColors.forEach { (hex, name) ->
                        val isSelected = currentConfig.accentColorHex.equals(hex, ignoreCase = true)
                        val col = try { Color(android.graphics.Color.parseColor(hex)) } catch (_: Throwable) { Color.Gray }
                        FilterChip(
                            selected = isSelected,
                            onClick = { viewModel.updateCallScreenConfig(currentConfig.copy(accentColorHex = hex)) },
                            label = { Text(name) },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(col)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            // 5. Avatar style + caller-name size
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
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
                        Pair("Minimal", "Minimal Modern"),
                        Pair("FullBleed", "Full-Bleed Photo")
                    ).forEach { (style, label) ->
                        FilterChip(
                            selected = currentConfig.avatarStyle == style,
                            onClick = { viewModel.updateCallScreenConfig(currentConfig.copy(avatarStyle = style)) },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                Text(
                    text = "CALLER NAME SIZE",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Pair("S", "Small"), Pair("M", "Medium"), Pair("L", "Large")).forEach { (size, label) ->
                        FilterChip(
                            selected = currentConfig.nameSize == size,
                            onClick = { viewModel.updateCallScreenConfig(currentConfig.copy(nameSize = size)) },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                Text(
                    text = "ANSWER GESTURE",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = currentConfig.gestureOverride.isBlank(),
                        onClick = { viewModel.updateCallScreenConfig(currentConfig.copy(gestureOverride = "")) },
                        label = { Text("Stock") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = Color.White
                        )
                    )
                    CallGesture.entries.forEach { gesture ->
                        FilterChip(
                            selected = currentConfig.gestureOverride == gesture.name,
                            onClick = { viewModel.updateCallScreenConfig(currentConfig.copy(gestureOverride = gesture.name)) },
                            label = { Text(gestureLabel(gesture)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            // 6. Switch for the account banner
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
                        SettingsIconCircle(icon = Icons.Default.AccountCircle)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Show SIP Account Banner", fontWeight = FontWeight.SemiBold)
                            Text("Shows the account name on calls, for example 'via Alliance'", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = currentConfig.showAccountBanner,
                            onCheckedChange = { viewModel.updateCallScreenConfig(currentConfig.copy(showAccountBanner = it)) }
                        )
                    }

                }
            }

        }
    }
}

fun gestureLabel(gesture: CallGesture): String = when (gesture) {
    CallGesture.SWIPE_UP -> "Swipe up to answer"
    CallGesture.DRAG_UP -> "Drag up to answer"
    CallGesture.PILL_H -> "Drag pill sideways"
    CallGesture.SLIDER -> "Slide to answer"
    CallGesture.DRAG_CENTRE -> "Drag to centre"
    CallGesture.DRAG_H -> "Drag sideways"
    CallGesture.TWO_BUTTONS -> "Tap Answer / Decline"
    CallGesture.ANY_DIR -> "Swipe any direction"
}

/** Small phone mock of one design, for the Studio list rows. It
 *  renders the design's REAL incoming layout in miniature — its own
 *  background gradient, accent avatar, HD badge, and, at the bottom,
 *  its REAL answer gesture (swipe-up circles, slider track, drag
 *  pill, two buttons, drag-to-centre ring). That is what makes the
 *  20 rows visibly different at a glance: before, every row showed
 *  the same generic avatar + two buttons, so the previews all looked
 *  almost the same. */
@Composable
private fun DesignMiniPreview(
    design: CallScreenDesign,
    modifier: Modifier = Modifier
) {
    val bgTop = CallScreenConfig.parseHexOr(design.bgTopHex, Color(0xFF101018))
    val bgBottom = CallScreenConfig.parseHexOr(design.bgBottomHex, Color(0xFF23232F))
    val fg = CallScreenConfig.parseHexOr(design.fgHex, Color.White)
    val sub = CallScreenConfig.parseHexOr(design.subHex, Color.White.copy(alpha = 0.75f))
    val accent = CallScreenConfig.parseHexOr(design.accentHex, RingivaGreen)
    val decline = CallScreenConfig.parseHexOr(design.declineHex, RingivaCallRed)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
            .padding(6.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(accent),
                    contentAlignment = Alignment.Center
                ) {
                    Text("S", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    "Samim",
                    color = fg,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                if (design.hasHdBadge) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = fg.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = "HD",
                            color = fg,
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            MiniAnswerGesture(design = design, accent = accent, decline = decline, fg = fg, sub = sub)
        }
    }
}

/** The design's real answer gesture, drawn small for the list
 *  preview. Non-interactive — a picture of the gesture, not the
 *  gesture itself. */
@Composable
private fun MiniAnswerGesture(
    design: CallScreenDesign,
    accent: Color,
    decline: Color,
    fg: Color,
    sub: Color
) {
    when (design.gesture) {
        CallGesture.SLIDER -> {
            // iPhone: slide-to-answer track with the thumb on the left.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(fg.copy(alpha = 0.15f))
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(accent)
                        .align(Alignment.CenterStart),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(9.dp))
                }
            }
        }
        CallGesture.PILL_H, CallGesture.DRAG_H -> {
            // Pixel / Xiaomi / Huawei / Honor: horizontal drag pill.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(fg.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.CallEnd, contentDescription = null, tint = decline, modifier = Modifier.size(10.dp))
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(fg.copy(alpha = 0.9f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null, tint = Color.DarkGray, modifier = Modifier.size(8.dp))
                    }
                    Icon(Icons.Default.Call, contentDescription = null, tint = accent, modifier = Modifier.size(10.dp))
                }
            }
        }
        CallGesture.TWO_BUTTONS -> {
            // Nothing OS: tap ANSWER / DECLINE pills.
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(decline)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Decline", color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(accent)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Answer", color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        CallGesture.DRAG_CENTRE -> {
            // Samsung One UI: centre ring with the two icons below it.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .border(1.5.dp, fg.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("·", color = fg.copy(alpha = 0.6f), fontSize = 10.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(decline),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(8.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(accent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(8.dp))
                    }
                }
            }
        }
        else -> {
            // SWIPE_UP / DRAG_UP / ANY_DIR: up-arrow + answer/decline.
            // PILL end style (OnePlus) shows pill buttons instead of
            // circles, like the real panel.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
                if (design.endStyle == EndButtonStyle.PILL) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(decline)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(8.dp))
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(8.dp))
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(CircleShape)
                                .background(decline),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(8.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(CircleShape)
                                .background(accent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(8.dp))
                        }
                    }
                }
            }
        }
    }
}

/** The big live preview card at the top of the Studio. Non-interactive. */
@Composable
private fun StudioLivePreview(
    config: CallScreenConfig,
    state: StudioPreviewState,
    modifier: Modifier = Modifier
) {
    val design = config.design
    val fg = config.fgColor
    val sub = config.subColor
    val accent = config.accentColor
    val decline = config.declineColor
    val statusText = when (state) {
        StudioPreviewState.INCOMING -> "INCOMING CALL"
        StudioPreviewState.OUTGOING -> "CALLING…"
        StudioPreviewState.ACTIVE -> "ACTIVE 01:24"
    }
    Box(
        modifier = modifier
            .background(config.backgroundBrush())
            .padding(16.dp)
    ) {
        if (config.backgroundType == "Image" && !config.customImageUri.isNullOrBlank()) {
            AsyncImage(
                model = Uri.parse(config.customImageUri),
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = fg.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = statusText,
                        color = fg.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                if (config.showAccountBanner) {
                    Text(
                        text = "via Alliance",
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val avatarSize = if (state == StudioPreviewState.INCOMING) 68.dp else 56.dp
                Box(
                    modifier = Modifier
                        .size(avatarSize)
                        .clip(if (config.avatarStyle == "SquareRound") RoundedCornerShape(20.dp) else CircleShape)
                        .background(accent),
                    contentAlignment = Alignment.Center
                ) {
                    Text("S", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "Samim Mandal",
                    color = fg,
                    fontSize = (config.nameSizeSp - 6f).coerceAtLeast(16f).sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "+91 97756 63225",
                    color = sub,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
                if (design.hasHdBadge) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = fg.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = "HD",
                            color = fg,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            when (state) {
                StudioPreviewState.INCOMING -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(decline),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                        }
                        Text(
                            text = gestureLabel(config.effectiveGesture),
                            color = sub,
                            fontSize = 11.sp
                        )
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(accent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                        }
                    }
                }
                else -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val previewButtons = listOf(
                            Icons.Default.Mic to "Mute",
                            Icons.Default.Dialpad to "Keypad",
                            Icons.Default.VolumeUp to "Speaker",
                            Icons.Default.Pause to "Hold",
                            Icons.Default.FiberManualRecord to "Record",
                            Icons.Default.People to "Contacts"
                        )
                        previewButtons.chunked(3).forEach { row ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                row.forEach { (icon, label) ->
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(fg.copy(alpha = 0.15f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(18.dp))
                                        }
                                        Text(label, color = sub, fontSize = 9.sp)
                                    }
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(decline),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                        }
                    }
                }
            }
        }
    }
}
