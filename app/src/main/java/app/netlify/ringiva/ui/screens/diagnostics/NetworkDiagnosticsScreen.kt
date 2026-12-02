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
    val (networkType, networkDesc) = remember { viewModel.getNetworkInfo() }

    var stunResult by remember { mutableStateOf<StunResult?>(null) }
    var dnsResult by remember { mutableStateOf<DnsResult?>(null) }
    var isTesting by remember { mutableStateOf(false) }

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
                        Text("SIP Re-registration on Switch", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Enabled (Instant)", color = RingivaGreen, fontWeight = FontWeight.SemiBold)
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

                    Button(
                        onClick = {
                            coroutineScope.launch {
                                isTesting = true
                                stunResult = viewModel.runStunTest("stun.l.google.com:19302")
                                dnsResult = viewModel.runDnsTest("sip.voiphone.org")
                                isTesting = false
                            }
                        },
                        enabled = !isTesting,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isTesting) "Probing Network..." else "Run STUN & DNS Probe")
                    }
                }
            }

            // DNS Resolution Card
            if (dnsResult != null) {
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
                    }
                }
            }
        }
    }
}
