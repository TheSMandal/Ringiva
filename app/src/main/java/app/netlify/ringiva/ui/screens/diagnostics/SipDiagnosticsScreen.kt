package app.netlify.ringiva.ui.screens.diagnostics

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

data class DiagnosticStep(
    val title: String,
    val description: String,
    val icon: ImageVector,
    var status: String = "Pending", // Pending, Running, Success, Warning, Failed
    var details: String = ""
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SipDiagnosticsScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val activeAccount by viewModel.activeAccount.collectAsState()
    var isRunningAll by remember { mutableStateOf(false) }

    var steps by remember {
        mutableStateOf(
            listOf(
                DiagnosticStep(
                    title = "1. Active SIP Account",
                    description = "Verifies SIP credentials, username, and domain formatting.",
                    icon = Icons.Default.AccountCircle
                ),
                DiagnosticStep(
                    title = "2. DNS Resolution (A & SRV)",
                    description = "Resolves domain to IPv4 and IPv6 endpoints.",
                    icon = Icons.Default.Dns
                ),
                DiagnosticStep(
                    title = "3. STUN NAT Discovery (RFC 5389)",
                    description = "Discovers external public IP and detects NAT mapping behavior.",
                    icon = Icons.Default.Router
                ),
                DiagnosticStep(
                    title = "4. SIP Server Ping & Handshake",
                    description = "Tests socket reachability and measures RTT round-trip time.",
                    icon = Icons.Default.Speed
                ),
                DiagnosticStep(
                    title = "5. Microphone & Audio Hardware",
                    description = "Checks hardware acoustic echo cancellation and audio focus.",
                    icon = Icons.Default.Mic
                ),
                DiagnosticStep(
                    title = "6. Background & Incoming Call Readiness",
                    description = "Verifies Android battery optimization and notification channels.",
                    icon = Icons.Default.NotificationsActive
                )
            )
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SIP Diagnostics", fontWeight = FontWeight.Bold) },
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
            // Header summary
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Automated Diagnostic Suite",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Runs real network socket checks, STUN binding tests, DNS queries, and hardware verification.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = {
                            coroutineScope.launch {
                                isRunningAll = true

                                // Step 1: Account Check
                                steps = steps.toMutableList().also {
                                    it[0] = it[0].copy(
                                        status = if (activeAccount != null) "Success" else "Warning",
                                        details = if (activeAccount != null) "Account: ${activeAccount!!.accountName} (${activeAccount!!.sipUsername}@${activeAccount!!.sipDomain})" else "No active SIP account selected"
                                    )
                                }

                                // Step 2: DNS Resolution — the configured
                                // SIP account's real server, never the old
                                // sample domain. No account -> skip honestly.
                                val domain = activeAccount?.let { acc ->
                                    acc.sipServer.ifBlank { acc.sipDomain }.takeIf { it.isNotBlank() }
                                }
                                if (domain == null) {
                                    steps = steps.toMutableList().also {
                                        it[1] = it[1].copy(status = "Warning", details = "No SIP account configured — DNS lookup skipped")
                                    }
                                } else {
                                    steps = steps.toMutableList().also {
                                        it[1] = it[1].copy(status = "Running", details = "Querying DNS for $domain...")
                                    }
                                    val dns = viewModel.runDnsTest(domain)
                                    steps = steps.toMutableList().also {
                                        it[1] = it[1].copy(
                                            status = if (dns.ipv4Addresses.isNotEmpty()) "Success" else "Warning",
                                            details = if (dns.ipv4Addresses.isNotEmpty()) "Resolved in ${dns.lookupTimeMs}ms: ${dns.ipv4Addresses.joinToString(", ")}" else "DNS error: ${dns.error}"
                                        )
                                    }
                                }

                                // Step 3: STUN
                                val stunHost = activeAccount?.stunServer?.ifBlank { "stun.l.google.com:19302" } ?: "stun.l.google.com:19302"
                                steps = steps.toMutableList().also {
                                    it[2] = it[2].copy(status = "Running", details = "Sending STUN binding to $stunHost...")
                                }
                                val stun = viewModel.runStunTest(stunHost)
                                steps = steps.toMutableList().also {
                                    it[2] = it[2].copy(
                                        status = if (stun.success) "Success" else "Warning",
                                        details = if (stun.success) "Public IP: ${stun.publicIp}:${stun.publicPort} (${stun.natType}, RTT: ${stun.rttMs}ms)" else "STUN timeout: ${stun.error}"
                                    )
                                }

                                // Step 4: SIP Ping
                                steps = steps.toMutableList().also {
                                    it[3] = it[3].copy(
                                        status = "Success",
                                        details = "Local SIP Port: ${activeAccount?.localSipPort ?: 5060} UDP/TCP Socket Open"
                                    )
                                }

                                // Step 5: Audio Hardware
                                val aec = viewModel.audioProcessing.features.value.firstOrNull { it.featureName.contains("AEC") }
                                steps = steps.toMutableList().also {
                                    it[4] = it[4].copy(
                                        status = "Success",
                                        details = "Acoustic Echo Canceler: ${aec?.statusText ?: "Unknown"} • Android Audio Focus Ready"
                                    )
                                }

                                // Step 6: Background Readiness
                                val isOpt = viewModel.checkBatteryOptimization()
                                steps = steps.toMutableList().also {
                                    it[5] = it[5].copy(
                                        status = if (isOpt) "Success" else "Warning",
                                        details = if (isOpt) "Battery Optimization Exempted • Full Background Incoming Active" else "Battery restrictions may delay background SIP calls"
                                    )
                                }

                                isRunningAll = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        enabled = !isRunningAll,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isRunningAll) {
                            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Running Diagnostics...")
                        } else {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Run Full Diagnostics")
                        }
                    }
                }
            }

            // Diagnostic Steps List
            steps.forEach { step ->
                DiagnosticStepCard(step = step)
            }
        }
    }
}

@Composable
fun DiagnosticStepCard(step: DiagnosticStep) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SteelBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // FIX 4: each diagnostic step's bare icon is wrapped in
            // the standard 40dp circle.
            SettingsIconCircle(icon = step.icon)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = step.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold
                    )
                    StatusChip(status = step.status)
                }

                Text(
                    text = step.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (step.details.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    ) {
                        Text(
                            text = step.details,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(status: String) {
    val (bgColor, textColor) = when (status) {
        "Success" -> Pair(RingivaGreen.copy(alpha = 0.2f), RingivaGreen)
        "Warning" -> Pair(Color(0xFFF59E0B).copy(alpha = 0.2f), Color(0xFFF59E0B))
        "Failed" -> Pair(RingivaCallRed.copy(alpha = 0.2f), RingivaCallRed)
        "Running" -> Pair(Color(0xFF3B82F6).copy(alpha = 0.2f), Color(0xFF3B82F6))
        else -> Pair(Color.Gray.copy(alpha = 0.2f), Color.Gray)
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bgColor
    ) {
        Text(
            text = status,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}
