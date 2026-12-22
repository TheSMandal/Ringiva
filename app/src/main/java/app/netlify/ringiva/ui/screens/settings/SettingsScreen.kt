package app.netlify.ringiva.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.theme.VivoCallGreen
import app.netlify.ringiva.ui.theme.VivoCallGreenLight
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel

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

@Composable
fun SettingsScreen(
    viewModel: RingivaViewModel,
    onNavigateToAccounts: () -> Unit,
    onNavigateToDialPadCustomizer: () -> Unit,
    onNavigateToCallerIdCustomizer: () -> Unit,
    onNavigateToSipDiagnostics: () -> Unit,
    onNavigateToNetworkDiagnostics: () -> Unit,
    onNavigateToReliableIncoming: () -> Unit,
    onNavigateToNotifications: () -> Unit,
    onNavigateToRecordings: () -> Unit,
    onNavigateToBlocked: () -> Unit,
    onNavigateToDnd: () -> Unit,
    onNavigateToAudioQuality: () -> Unit,
    onNavigateToRingtone: () -> Unit,
    onNavigateToCodecs: () -> Unit,
    onNavigateToCountryDialing: () -> Unit,
    onNavigateToAbout: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isAdvancedExpanded by rememberSaveable { mutableStateOf(false) }
    val themeConfig by viewModel.themeConfig.collectAsState()
    // Current ringtone, shown in the Ringtone row's subtitle.
    val ringtoneConfig by viewModel.preferences.ringtoneConfig.collectAsState()
    val selectedCountry by viewModel.selectedCountry.collectAsState()
    val settingsContext = LocalContext.current

    // Manual "Check for updates" (1.1.18): runs the same GitHub check
    // as the launch flow. A newer version opens the same update
    // popup; up-to-date / offline surfaces one brief Toast instead.
    val manualCheckInProgress by viewModel.manualCheckInProgress.collectAsState()
    val manualCheckMessage by viewModel.manualCheckMessage.collectAsState()
    LaunchedEffect(manualCheckMessage) {
        manualCheckMessage?.let {
            android.widget.Toast.makeText(settingsContext, it, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.consumeManualCheckMessage()
        }
    }

    // 1. Essential User-Friendly Categories
    // FIX 4 (main list): every row's 40dp circle carries a REAL
    // matching icon — never an empty circle or a lone dot.
    val standardCategories = remember(ringtoneConfig, selectedCountry) {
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
                        subtitle = "Echo cancellation, audio support & proximity screen blank",
                        icon = Icons.Default.GraphicEq,
                        keywords = listOf("echo", "noise", "gain", "audio", "quality", "aec", "agc", "suppression", "bluetooth"),
                        action = onNavigateToAudioQuality
                    ),
                    SettingsItem(
                        title = "Ringtone",
                        subtitle = "Incoming call sound: ${app.netlify.ringiva.audio.ringtoneDisplayName(settingsContext, ringtoneConfig)} (${app.netlify.ringiva.audio.ringtoneSourceLabel(ringtoneConfig.source)})",
                        icon = Icons.Default.MusicNote,
                        keywords = listOf("ringtone", "sound", "call sound", "incoming", "tone", "custom", "music", "melody"),
                        action = onNavigateToRingtone
                    ),
                    SettingsItem(
                        title = "Call Recordings",
                        subtitle = "Browse, play back, share and manage recorded calls",
                        icon = Icons.Default.Mic,
                        keywords = listOf("recording", "record", "audio", "wav", "storage"),
                        action = onNavigateToRecordings
                    )
                )
            ),
            SettingsCategory(
                header = "DIALING PREFERENCES",
                items = listOf(
                    SettingsItem(
                        title = "Country & International Dialing",
                        subtitle = "Default country (${selectedCountry.flagEmoji} ${selectedCountry.countryName} ${selectedCountry.dialCode}) and number prefix normalization",
                        icon = Icons.Default.Public,
                        keywords = listOf("country", "dialing", "international", "india", "+91", "prefix", "code", "calling", selectedCountry.countryName.lowercase(), selectedCountry.dialCode),
                        action = onNavigateToCountryDialing
                    )
                )
            ),
            SettingsCategory(
                header = "NOTIFICATIONS & RELIABILITY",
                items = listOf(
                    // FIX (1.1.19): one ON/OFF switch per notification
                    // type. All default ON — today's behaviour.
                    SettingsItem(
                        title = "Notifications",
                        subtitle = "Turn each notification on or off: incoming, active call, silenced calls, background service",
                        icon = Icons.Default.Notifications,
                        keywords = listOf("notification", "notifications", "incoming call", "active call", "background service", "silenced", "alert", "shade", "banner"),
                        action = onNavigateToNotifications
                    ),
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
                        subtitle = "20 call screen designs, gallery photo background & buttons",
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
                subtitle = "G.722, G.711 A-law/μ-law, iLBC, GSM — priority & on/off",
                icon = Icons.Default.Audiotrack,
                keywords = listOf("codec", "codecs", "g711", "g722", "pcmu", "pcma", "ilbc", "gsm", "bitrate"),
                action = onNavigateToCodecs
            ),
            SettingsItem(
                title = "SIP Protocol Diagnostics",
                subtitle = "Checks for account, DNS, STUN, server reachability & readiness",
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
            title = "About Ringiva",
            subtitle = "Version, developer info & links",
            icon = Icons.Default.Info,
            keywords = listOf("about", "developer", "samim", "mandal", "email", "github", "twitter", "version", "links"),
            action = onNavigateToAbout
        )
    }

    // 4. Manual update check (1.1.18) — same check + popup as the
    // launch flow. Subtitle flips to "Checking…" while the check runs.
    val checkUpdatesItem = remember(manualCheckInProgress) {
        SettingsItem(
            title = "Check for updates",
            subtitle = if (manualCheckInProgress) "Checking for updates…" else "Check for a newer version of Ringiva",
            icon = Icons.Default.SystemUpdate,
            keywords = listOf("update", "updates", "version", "upgrade", "new version", "check"),
            action = { viewModel.checkForUpdateManual() }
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

    // m-02: search matches per row — Appearance included, and About /
    // Check for updates no longer appear together when only one matches.
    fun SettingsItem.matchesSearch(): Boolean =
        title.contains(searchQuery, ignoreCase = true) ||
            subtitle.contains(searchQuery, ignoreCase = true) ||
            keywords.any { it.contains(searchQuery, ignoreCase = true) }
    val showAppearance = !isSearching ||
        listOf("appearance", "dark", "light", "theme", "system", "mode")
            .any { it.contains(searchQuery, ignoreCase = true) }
    val showAboutItem = !isSearching || aboutItem.matchesSearch()
    val showCheckUpdatesItem = !isSearching || checkUpdatesItem.matchesSearch()
    val hasSearchResults = filteredStandardCategories.isNotEmpty() ||
        filteredAdvancedItems.isNotEmpty() || showAppearance ||
        showAboutItem || showCheckUpdatesItem

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Search pill (31dp, preview .search style).
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp)
                .height(31.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Box(modifier = Modifier.weight(1f)) {
                if (searchQuery.isEmpty()) {
                    Text(
                        text = "Search settings (e.g. Codecs, Echo, Accounts)...",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_search_field")
                )
            }
            if (searchQuery.isNotEmpty()) {
                IconButton(
                    onClick = { searchQuery = "" },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Clear,
                        contentDescription = "Clear search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Appearance Mode (preview .modebtns): 3 buttons, selected =
        // green gradient with white text, unselected = surface + border.
        // The section carries a real DarkMode icon circle (FIX 4).
        if (showAppearance) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "APPEARANCE MODE",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    SettingsIconCircle(icon = Icons.Default.DarkMode)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Appearance Mode",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Dark, Light or System Default",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val modes = listOf(
                        "Dark" to "Dark Mode",
                        "Light" to "Light Mode",
                        "System" to "System Default"
                    )
                    modes.forEach { (modeKey, modeLabel) ->
                        val isSelected = themeConfig.themeMode == modeKey
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (isSelected) {
                                        Modifier.background(
                                            Brush.linearGradient(
                                                listOf(VivoCallGreen, VivoCallGreenLight)
                                            ),
                                            RoundedCornerShape(12.dp)
                                        )
                                    } else {
                                        Modifier
                                            .background(
                                                MaterialTheme.colorScheme.surface,
                                                RoundedCornerShape(12.dp)
                                            )
                                            .border(
                                                1.dp,
                                                MaterialTheme.colorScheme.outline,
                                                RoundedCornerShape(12.dp)
                                            )
                                    }
                                )
                                .clickable {
                                    viewModel.preferences.updateThemeConfig(
                                        themeConfig.copy(themeMode = modeKey)
                                    )
                                }
                                .padding(vertical = 12.dp, horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = modeLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
            }
        }

        // Settings items list — flat rows with dividers, no cards.
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            // Standard Categories
            filteredStandardCategories.forEach { category ->
                item(key = category.header) {
                    Column {
                        Text(
                            text = category.header,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp)
                        )
                        category.items.forEach { item ->
                            SettingsItemRow(item = item)
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outline,
                                thickness = 1.dp
                            )
                        }
                    }
                }
            }

            // Collapsible Advanced Settings Category
            if (showAdvancedSection) {
                item(key = "advanced_section") {
                    Column {
                        Text(
                            text = "ADVANCED & TECHNICAL",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp)
                        )
                        // Accordion Header Row (gear icon — FIX 4).
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { isAdvancedExpanded = !isAdvancedExpanded }
                                .padding(horizontal = 4.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                SettingsIconCircle(icon = Icons.Default.Settings)
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Advanced Technical Settings",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Codecs priority, SIP testing & network diagnostics",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 13.sp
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
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline,
                            thickness = 1.dp
                        )

                        AnimatedVisibility(visible = isAdvancedExpanded || isSearching) {
                            Column {
                                filteredAdvancedItems.forEach { item ->
                                    SettingsItemRow(item = item)
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outline,
                                        thickness = 1.dp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // About Category — each row matches search on its own.
            if (showAboutItem || showCheckUpdatesItem) {
                item(key = "about_section") {
                    Column {
                        Text(
                            text = "SYSTEM & INFORMATION",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp)
                        )
                        if (showAboutItem) {
                            SettingsItemRow(item = aboutItem)
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outline,
                                thickness = 1.dp
                            )
                        }
                        if (showCheckUpdatesItem) {
                            SettingsItemRow(item = checkUpdatesItem)
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outline,
                                thickness = 1.dp
                            )
                        }
                    }
                }
            }

            // Honest empty state instead of a blank list.
            if (isSearching && !hasSearchResults) {
                item(key = "search_empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "No settings match \"$searchQuery\"",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Try a different word, for example Codecs, Echo or Accounts.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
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
            .padding(horizontal = 4.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            SettingsIconCircle(icon = item.icon)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = item.subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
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
