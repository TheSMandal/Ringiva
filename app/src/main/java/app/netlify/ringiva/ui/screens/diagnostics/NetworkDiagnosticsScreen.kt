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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.sip.DnsResult
import app.netlify.ringiva.sip.StunResult
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkDiagnosticsScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    // Real current network, re-read on every probe — not frozen at
    // first composition (M-15).
    var networkInfo by remember { mutableStateOf(viewModel.getNetworkInfo()) }
    val networkType = networkInfo.first
    // The ViewModel description invents speed/generation labels;
    // show only what the transport check actually measured.
    val networkDesc = when {
        networkInfo.second.contains("High Speed") -> "Connected"
        networkInfo.second.contains("4G/5G") -> "Connected"
        else -> networkInfo.second
    }

    var stunResult by remember { mutableStateOf<StunResult?>(null) }
    var dnsResult by remember { mutableStateOf<DnsResult?>(null) }
    var dnsNote by remember { mutableStateOf<String?>(null) }
    var isTesting by remember { mutableStateOf(false) }

    // FIX (1.1.15): the probe used to run only on button tap, and the DNS
    // lookup always queried the hardcoded sample "sip.voiphone.org" — a
    // stale VoiPhone-era literal the user never typed. It is NOT derived
    // from the app name (DeveloperConfig.APP_NAME is only used for UI
    // labels, and the literal still says "voiphone" after the Ringiva
    // rebrand). The probe now runs by itself when the screen opens, STUN
    // uses the account's configured server (public fallback), and DNS
    // looks up the account's real server. No account -> an honest
    // message, never an invented domain.
    val activeAccount by viewModel.activeAccount.collectAsState()

    fun runProbe() {
        networkInfo = viewModel.getNetworkInfo()
        coroutineScope.launch {
            isTesting = true
            // STUN: the account's configured server, else Google's public
            // one; if that query fails, try Cloudflare's.
            val stunServer = activeAccount?.stunServer?.ifBlank { "stun.l.google.com:19302" }
                ?: "stun.l.google.com:19302"
            var stun = viewModel.runStunTest(stunServer)
            if (!stun.success) {
                stun = viewModel.runStunTest("stun.cloudflare.com:3478")
            }
            stunResult = stun
            // DNS: the configured SIP account's real server — sipServer
            // is the host the account registers to, sipDomain the
            // fallback. Never the sample domain, never a Ringiva domain
            // (no such server exists).
            val dnsDomain = activeAccount?.let { acc ->
                acc.sipServer.ifBlank { acc.sipDomain }.takeIf { it.isNotBlank() }
            }
            if (dnsDomain == null) {
                dnsResult = null
                dnsNote = "No SIP account configured — add an account in Settings → SIP Accounts to look up its server."
            } else {
                dnsNote = null
                dnsResult = viewModel.runDnsTest(dnsDomain)
            }
            isTesting = false
        }
    }

    // Run the probe by itself when the screen opens; it re-runs when the
    // account arrives (the flow starts as null) or changes.
    LaunchedEffect(activeAccount) { runProbe() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Network Diagnostics", fontWeight = FontWeight.Bold) },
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Current Active Interface
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // FIX 4: the section header's bare icon is wrapped
                        // in the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.Wifi)
                        Text(
                            text = "Active Network Interface",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Transport Type", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(networkType, fontWeight = FontWeight.SemiBold)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Details", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(networkDesc, fontWeight = FontWeight.SemiBold)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("SIP Registration", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val regStatus = activeAccount?.let {
                            if (it.isEnabled) it.status else "Disabled"
                        }
                        Text(
                            text = regStatus ?: "No account",
                            color = if (regStatus == "Registered") RingivaGreen
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // STUN NAT Traversal Card
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // FIX 4: the section header's bare icon is wrapped
                        // in the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.Router)
                        Text(
                            text = "STUN & NAT Traversal (RFC 5389)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (stunResult == null) {
                        Text(
                            text = "Query public STUN servers to detect WAN IP and NAT firewall behavior.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val res = stunResult!!
                        if (!res.success) {
                            // FIX (1.1.15): a failed probe used to show
                            // "Unavailable" / 0 / "Unknown" / 0 ms with no
                            // reason. Show the real failure reason instead.
                            Text(
                                text = "Probe failed: ${res.error ?: "STUN query timed out"}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = "Check that UDP traffic to the STUN server is allowed on this network, then tap \"Run STUN & DNS Probe\" to try again.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("External Public IP", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(res.publicIp.ifEmpty { "Unavailable" }, fontWeight = FontWeight.SemiBold)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Mapped Public Port", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(res.publicPort.toString(), fontWeight = FontWeight.SemiBold)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("NAT Mapping Type", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(res.natType, color = RingivaGreen, fontWeight = FontWeight.SemiBold)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("STUN Round Trip Latency", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${res.rttMs} ms", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    Button(
                        onClick = { runProbe() },
                        enabled = !isTesting,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isTesting) "Probing Network..." else "Run STUN & DNS Probe")
                    }
                }
            }

            // DNS Resolution Card
            if (dnsResult != null || dnsNote != null) {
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // FIX 4: the section header's bare icon is
                            // wrapped in the standard 40dp circle.
                            SettingsIconCircle(icon = Icons.Default.Dns)
                            Text(
                                text = "DNS Endpoint Lookup",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (dnsNote != null) {
                            Text(dnsNote!!, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            val dns = dnsResult!!
                            Text("Domain: ${dns.domain}", fontSize = 13.sp)
                            Text("Lookup Latency: ${dns.lookupTimeMs} ms", fontSize = 13.sp)
                            Text(
                                text = "IPv4: " + (if (dns.ipv4Addresses.isNotEmpty()) dns.ipv4Addresses.joinToString(", ") else "None"),
                                fontSize = 13.sp
                            )
                            Text(
                                text = "IPv6: " + (if (dns.ipv6Addresses.isNotEmpty()) dns.ipv6Addresses.joinToString(", ") else "None"),
                                fontSize = 13.sp
                            )
                            if (dns.error != null) {
                                // FIX (1.1.15): show the real lookup
                                // failure instead of bare "None" with no
                                // reason.
                                Text(
                                    text = "Lookup failed: ${dns.error}",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
