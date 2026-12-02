package com.example.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.viewmodel.VoiphoneViewModel
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import com.example.ui.theme.SteelBorder
import com.example.ui.theme.SteelGreenDark
import com.example.ui.theme.SteelGreenTint

data class SettingsItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val keywords: List<String>,
    val action: () -> Unit
)

data class SettingsCategory(
    val header: String,
    val items: List<SettingsItem>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: VoiphoneViewModel,
    onNavigateToAccounts: () -> Unit,
    onNavigateToDialPadCustomizer: () -> Unit,
    onNavigateToCallerIdCustomizer: () -> Unit,
    onNavigateToSipDiagnostics: () -> Unit,
    onNavigateToNetworkDiagnostics: () -> Unit,
    onNavigateToReliableIncoming: () -> Unit,
    onNavigateToRecordings: () -> Unit,
    onNavigateToBlocked: () -> Unit,
    onNavigateToDnd: () -> Unit,
    onNavigateToAudioQuality: () -> Unit,
    onNavigateToCodecs: () -> Unit,
    onNavigateToCountryDialing: () -> Unit,
    onNavigateToAbout: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var isAdvancedExpanded by remember { mutableStateOf(false) }
    val themeConfig by viewModel.themeConfig.collectAsState()

    // 1. Essential User-Friendly Categories
    val standardCategories = remember {
        listOf(
            SettingsCategory(
                header = "SIP ACCOUNT & REGISTRATION",
                items = listOf(
                    SettingsItem(
                        title = "SIP Accounts",
                        subtitle = "Manage VoIP credentials, server domain, authentication & status",
                        icon = Icons.Default.AccountCircle,
                        keywords = listOf("sip", "account", "registrar", "server", "domain", "credentials", "auth"),
                        action = onNavigateToAccounts
                    )
                )
            ),
            SettingsCategory(
                header = "CALLING & AUDIO",
                items = listOf(
                    SettingsItem(
                        title = "Call Quality & Audio Enhancement",
                        subtitle = "Hardware AEC, AGC dynamic gain, noise suppression & audio focus",
                        icon = Icons.Default.GraphicEq,
                        keywords = listOf("echo", "noise", "gain", "audio", "quality", "aec", "agc", "suppression", "bluetooth"),
                        action = onNavigateToAudioQuality
                    ),
                    SettingsItem(
                        title = "Call Recordings",
                        subtitle = "Browse, playback, export and manage recorded calls",
                        icon = Icons.Default.FiberManualRecord,
                        keywords = listOf("recording", "record", "audio", "wav", "aac", "storage"),
                        action = onNavigateToRecordings
                    )
                )
            ),
            SettingsCategory(
                header = "DIALING PREFERENCES",
                items = listOf(
                    SettingsItem(
                        title = "Country & International Dialing",
                        subtitle = "Default country (🇮🇳 India +91) and number prefix normalization",
                        icon = Icons.Default.Public,
                        keywords = listOf("country", "dialing", "international", "india", "+91", "prefix", "code", "calling"),
                        action = onNavigateToCountryDialing
                    )
                )
            ),
            SettingsCategory(
                header = "NOTIFICATIONS & RELIABILITY",
                items = listOf(
                    SettingsItem(
                        title = "Reliable Incoming Calls Center",
                        subtitle = "Optimize background service, battery optimization & wake locks",
                        icon = Icons.Default.Shield,
                        keywords = listOf("reliable", "incoming", "battery", "background", "notifications", "fix", "doze"),
                        action = onNavigateToReliableIncoming
                    ),
                    SettingsItem(
                        title = "Do Not Disturb (DND)",
                        subtitle = "Silence ringtone/vibration, schedule and favorite caller exceptions",
                        icon = Icons.Default.DoNotDisturbOn,
                        keywords = listOf("dnd", "do not disturb", "silence", "ringtone", "vibration", "schedule"),
                        action = onNavigateToDnd
                    )
                )
            ),
            SettingsCategory(
                header = "APPEARANCE & CONTACTS",
                items = listOf(
                    SettingsItem(
                        title = "Blocked Numbers & Spam Rules",
                        subtitle = "Block unwanted numbers, anonymous callers, or specific prefixes",
                        icon = Icons.Default.Block,
                        keywords = listOf("blocked", "block", "spam", "anonymous", "prefix", "filter"),
                        action = onNavigateToBlocked
                    ),
                    SettingsItem(
                        title = "Dial Pad Customization",
                        subtitle = "Keypad size, button spacing, tactile haptics & key tones",
                        icon = Icons.Default.Dialpad,
                        keywords = listOf("dial pad", "dialer", "font", "haptic", "vibration", "sound", "button", "size", "spacing"),
                        action = onNavigateToDialPadCustomizer
                    ),
                    SettingsItem(
                        title = "Call Screen Studio",
                        subtitle = "8 OEM presets (Vivo, OPPO, Samsung, Pixel), gallery wallpapers & buttons",
                        icon = Icons.Default.Palette,
                        keywords = listOf("call screen", "studio", "vivo", "oppo", "samsung", "pixel", "caller id", "incoming", "wallpaper", "preset"),
                        action = onNavigateToCallerIdCustomizer
                    )
                )
            )
        )
    }

    // 2. Collapsible Advanced & Technical Category
    val advancedItems = remember {
        listOf(
            SettingsItem(
                title = "SIP Audio Codecs",
                subtitle = "Opus, G.711 μ-law, A-law, G.722, GSM, AMR, iLBC priority & toggle",
                icon = Icons.Default.Audiotrack,
                keywords = listOf("codec", "codecs", "opus", "g711", "g722", "pcmu", "pcma", "bitrate"),
                action = onNavigateToCodecs
            ),
            SettingsItem(
                title = "SIP Protocol Diagnostics",
                subtitle = "Automated test suite for registration, DNS, STUN & socket handshake",
                icon = Icons.Default.Speed,
                keywords = listOf("diagnostics", "sip", "test", "handshake", "ping", "dns", "stun"),
                action = onNavigateToSipDiagnostics
            ),
            SettingsItem(
                title = "Network Diagnostics",
                subtitle = "Wi-Fi, Mobile Data, IPv4/IPv6, NAT mapping and re-registration",
                icon = Icons.Default.Wifi,
                keywords = listOf("network", "wifi", "mobile", "ipv4", "ipv6", "nat", "stun", "data"),
                action = onNavigateToNetworkDiagnostics
            )
        )
    }

    // 3. About
    val aboutItem = remember {
        SettingsItem(
            title = "About VoIPhone",
            subtitle = "Version, developer info, open-source licenses & legal",
            icon = Icons.Default.Info,
            keywords = listOf("about", "developer", "samim", "mandal", "email", "github", "twitter", "version", "licenses"),
            action = onNavigateToAbout
        )
    }

    val isSearching = searchQuery.isNotBlank()

    // Filter categories based on search
    val filteredStandardCategories = remember(searchQuery, standardCategories) {
        if (!isSearching) standardCategories
        else {
            standardCategories.mapNotNull { cat ->
                val matching = cat.items.filter { item ->
                    item.title.contains(searchQuery, ignoreCase = true) ||
                    item.subtitle.contains(searchQuery, ignoreCase = true) ||
                    item.keywords.any { it.contains(searchQuery, ignoreCase = true) }
                }
                if (matching.isNotEmpty()) cat.copy(items = matching) else null
            }
        }
    }

    val filteredAdvancedItems = remember(searchQuery, advancedItems) {
        if (!isSearching) advancedItems
        else {
            advancedItems.filter { item ->
                item.title.contains(searchQuery, ignoreCase = true) ||
                item.subtitle.contains(searchQuery, ignoreCase = true) ||
                item.keywords.any { it.contains(searchQuery, ignoreCase = true) }
            }
        }
    }

    val showAdvancedSection = !isSearching || filteredAdvancedItems.isNotEmpty()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // Search Field
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = {
                Text(
                    "Search settings (e.g. Codecs, Echo, Accounts)...",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp
                )
            },
            leadingIcon = {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(
                            Icons.Default.Clear,
                            contentDescription = "Clear search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
                .testTag("settings_search_field")
        )

        // Theme Mode Selector Chip Row (strictly Dark, Light, System Default)
        if (!isSearching) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, SteelBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "APPEARANCE MODE",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 1.sp
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val modes = listOf(
                            "Dark" to "Dark Mode",
                            "Light" to "Light Mode",
                            "System" to "System Default"
                        )
                        modes.forEach { (modeKey, modeLabel) ->
                            val isSelected = themeConfig.themeMode == modeKey
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    viewModel.preferences.updateThemeConfig(
                                        themeConfig.copy(themeMode = modeKey)
                                    )
                                },
                                label = { Text(modeLabel, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = Color.White,
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }
            }
        }

        // Settings items list
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Standard Categories
            filteredStandardCategories.forEach { category ->
                item(key = category.header) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = category.header,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, SteelBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                category.items.forEachIndexed { index, item ->
                                    SettingsItemRow(item = item)
                                    if (index < category.items.lastIndex) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outline,
                                            thickness = 0.5.dp,
                                            modifier = Modifier.padding(start = 54.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Collapsible Advanced Settings Category
            if (showAdvancedSection) {
                item(key = "advanced_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "ADVANCED & TECHNICAL",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, SteelBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                // Accordion Header Row
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { isAdvancedExpanded = !isAdvancedExpanded }
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .background(SteelGreenTint, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Tune,
                                                contentDescription = null,
                                                tint = SteelGreenDark,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = "Advanced Technical Settings",
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = "Codecs priority, SIP testing & network diagnostics",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }

                                    Icon(
                                        imageVector = if (isAdvancedExpanded || isSearching) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (isAdvancedExpanded) "Collapse" else "Expand",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }

                                AnimatedVisibility(visible = isAdvancedExpanded || isSearching) {
                                    Column {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 0.5.dp)
                                        filteredAdvancedItems.forEachIndexed { index, item ->
                                            SettingsItemRow(item = item)
                                            if (index < filteredAdvancedItems.lastIndex) {
                                                HorizontalDivider(
                                                    color = MaterialTheme.colorScheme.outline,
                                                    thickness = 0.5.dp,
                                                    modifier = Modifier.padding(start = 54.dp)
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

            // About Category
            if (!isSearching || aboutItem.title.contains(searchQuery, ignoreCase = true)) {
                item(key = "about_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "SYSTEM & INFORMATION",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, SteelBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SettingsItemRow(item = aboutItem)
                        }
                    }
                }
            }

            // Bottom Spacing
            item {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
fun SettingsItemRow(
    item: SettingsItem,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { item.action() }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(SteelGreenTint, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = SteelGreenDark,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = item.subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }

        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}
