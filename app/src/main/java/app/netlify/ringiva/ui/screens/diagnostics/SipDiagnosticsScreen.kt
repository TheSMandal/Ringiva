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
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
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
    val context = LocalContext.current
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
                    title = "2. DNS Resolution (A / AAAA)",
                    description = "Resolves the SIP server name to IPv4 and IPv6 addresses.",
                    icon = Icons.Default.Dns
                ),
                DiagnosticStep(
                    title = "3. STUN NAT Discovery (RFC 5389)",
                    description = "Discovers external public IP and detects NAT mapping behavior.",
                    icon = Icons.Default.Router
                ),
                DiagnosticStep(
                    title = "4. SIP Server Reachability",
                    description = "Contacts your SIP server on its configured port and measures the response time.",
                    icon = Icons.Default.Speed
                ),
                DiagnosticStep(
                    title = "5. Microphone & Echo Cancellation",
                    description = "Checks the microphone permission and the echo cancellation setting.",
                    icon = Icons.Default.Mic
                ),
                DiagnosticStep(
                    title = "6. Background & Incoming Call Readiness",
                    description = "Checks battery optimization, notifications and full-screen call permission.",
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
                        text = "Runs real DNS, STUN and SIP server checks, plus microphone, echo cancellation and background-readiness checks.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = {
                            coroutineScope.launch {
                                isRunningAll = true

                                // Step 1: Account Check — present is not
                                // the same as registered; say which.
                                steps = steps.toMutableList().also {
                                    val acc = activeAccount
                                    it[0] = it[0].copy(
                                        status = when {
                                            acc == null -> "Warning"
                                            acc.status == "Registered" -> "Success"
                                            else -> "Warning"
                                        },
                                        details = when {
                                            acc == null -> "No SIP account configured"
                                            acc.status == "Registered" -> "Account: ${acc.accountName} • Registered"
                                            else -> "Account: ${acc.accountName} • Not registered (${acc.status})"
                                        }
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
                                            status = if (dns.ipv4Addresses.isNotEmpty() || dns.ipv6Addresses.isNotEmpty()) "Success" else "Warning",
                                            details = if (dns.ipv4Addresses.isNotEmpty() || dns.ipv6Addresses.isNotEmpty()) {
                                                "Resolved in ${dns.lookupTimeMs} ms" +
                                                    (if (dns.ipv4Addresses.isNotEmpty()) " • IPv4: ${dns.ipv4Addresses.joinToString(", ")}" else "") +
                                                    (if (dns.ipv6Addresses.isNotEmpty()) " • IPv6: ${dns.ipv6Addresses.joinToString(", ")}" else "")
                                            } else "DNS lookup failed: ${dns.error ?: "no addresses returned"}"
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

                                // Step 4: real SIP server probe. TCP/TLS
                                // accounts get a real socket connect;
                                // UDP accounts get a real SIP OPTIONS
                                // request and we wait for the server's
                                // reply. No reply is reported as no
                                // reply — never as success.
                                val probeAccount = activeAccount
                                if (probeAccount == null) {
                                    steps = steps.toMutableList().also {
                                        it[3] = it[3].copy(status = "Warning", details = "No SIP account configured — server check skipped")
                                    }
                                } else {
                                    steps = steps.toMutableList().also {
                                        it[3] = it[3].copy(status = "Running", details = "Contacting SIP server...")
                                    }
                                    val probe = probeSipServer(
                                        rawHost = probeAccount.sipServer.ifBlank { probeAccount.sipDomain },
                                        fallbackPort = probeAccount.sipPort,
                                        transport = probeAccount.transport
                                    )
                                    steps = steps.toMutableList().also {
                                        it[3] = it[3].copy(status = probe.first, details = probe.second)
                                    }
                                }

                                // Step 5: microphone permission + the
                                // real echo-cancellation setting (with
                                // its route-aware tails). AEC off is
                                // the user's choice, not a failure.
                                val micGranted = ContextCompat.checkSelfPermission(
                                    context, android.Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                val ecOn = viewModel.preferences.echoCancellationEnabled.value
                                steps = steps.toMutableList().also {
                                    it[4] = it[4].copy(
                                        status = if (micGranted) "Success" else "Warning",
                                        details = "Microphone permission: ${if (micGranted) "granted" else "not granted"} • " +
                                            if (ecOn) "Echo cancellation: On (200 ms loudspeaker / 80 ms earpiece)"
                                            else "Echo cancellation: Off"
                                    )
                                }

                                // Step 6: battery exemption (unknown if
                                // Android does not answer), notifications
                                // really enabled incl. the incoming-call
                                // channel, and full-screen permission.
                                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                                val batteryExempt: Boolean? = when {
                                    Build.VERSION.SDK_INT < Build.VERSION_CODES.M -> true
                                    pm == null -> null
                                    else -> pm.isIgnoringBatteryOptimizations(context.packageName)
                                }
                                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                                val notifPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    ContextCompat.checkSelfPermission(
                                        context, android.Manifest.permission.POST_NOTIFICATIONS
                                    ) == PackageManager.PERMISSION_GRANTED
                                } else true
                                val notifEnabled = nm?.areNotificationsEnabled() == true
                                val incomingChannelOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    val channel = nm?.getNotificationChannel("voiphone_incoming_calls")
                                    // Channel is created when the call
                                    // service first runs; missing is not
                                    // a failure, switched-off is.
                                    channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
                                } else true
                                val fullScreenOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                    nm?.canUseFullScreenIntent() == true
                                } else true
                                val step6Problems = mutableListOf<String>()
                                if (batteryExempt == false) step6Problems += "battery optimization is on"
                                if (batteryExempt == null) step6Problems += "battery status unknown"
                                if (!notifPermission) step6Problems += "notification permission not granted"
                                if (!notifEnabled) step6Problems += "notifications are switched off"
                                if (!incomingChannelOk) step6Problems += "incoming-call notification channel is off"
                                if (!fullScreenOk) step6Problems += "full-screen calls not allowed"
                                steps = steps.toMutableList().also {
                                    it[5] = it[5].copy(
                                        status = if (step6Problems.isEmpty()) "Success" else "Warning",
                                        details = if (step6Problems.isEmpty()) {
                                            "Battery exempt • Notifications on • Full-screen calls allowed"
                                        } else {
                                            "Needs attention: " + step6Problems.joinToString(", ")
                                        }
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

/**
 * Real SIP server reachability probe (M-01). TCP/TLS: a real socket
 * connect to the configured host/port. UDP: a real SIP OPTIONS
 * request; any SIP reply proves the server answered. A timeout is
 * reported honestly as no reply (some servers ignore OPTIONS), never
 * as success. Returns (status, details).
 */
private suspend fun probeSipServer(
    rawHost: String,
    fallbackPort: Int,
    transport: String
): Pair<String, String> = withContext(Dispatchers.IO) {
    // Strip scheme / user / path / params a stored host may carry.
    var hostPart = rawHost.trim()
        .removePrefix("sips:").removePrefix("sip:")
        .substringBefore("/").substringBefore(";")
        .substringAfter("@")
    var explicitPort: Int? = null
    val host: String = if (hostPart.startsWith("[")) {
        val close = hostPart.indexOf(']')
        if (close > 0) {
            val rest = hostPart.substring(close + 1)
            if (rest.startsWith(":")) explicitPort = rest.drop(1).toIntOrNull()
            hostPart.substring(1, close)
        } else hostPart
    } else {
        if (hostPart.count { it == ':' } == 1) {
            explicitPort = hostPart.substringAfter(":").toIntOrNull()
            hostPart = hostPart.substringBefore(":")
        }
        hostPart
    }
    if (host.isBlank()) return@withContext "Warning" to "SIP server address is empty — server check skipped"
    val port = explicitPort ?: fallbackPort.takeIf { it in 1..65535 } ?: 5060
    val started = System.currentTimeMillis()
    try {
        if (transport.equals("TCP", ignoreCase = true) || transport.equals("TLS", ignoreCase = true)) {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 4000)
            }
            val ms = System.currentTimeMillis() - started
            "Success" to "Connected to $host:$port (${transport.uppercase()}) in $ms ms"
        } else {
            DatagramSocket().use { socket ->
                socket.soTimeout = 4000
                val address = InetAddress.getByName(host)
                val branch = "z9hG4bK" + System.currentTimeMillis().toString(16)
                val request = buildString {
                    append("OPTIONS sip:$host SIP/2.0\r\n")
                    append("Via: SIP/2.0/UDP ${socket.localAddress?.hostAddress ?: "0.0.0.0"}:${socket.localPort};branch=$branch;rport\r\n")
                    append("Max-Forwards: 70\r\n")
                    append("From: <sip:ringiva@$host>;tag=ringiva-diag\r\n")
                    append("To: <sip:$host>\r\n")
                    append("Call-ID: ringiva-diag-${System.currentTimeMillis()}@$host\r\n")
                    append("CSeq: 1 OPTIONS\r\n")
                    append("Content-Length: 0\r\n\r\n")
                }
                val bytes = request.toByteArray(Charsets.UTF_8)
                socket.send(DatagramPacket(bytes, bytes.size, address, port))
                val buffer = ByteArray(2048)
                val reply = DatagramPacket(buffer, buffer.size)
                socket.receive(reply)
                val ms = System.currentTimeMillis() - started
                val firstLine = String(reply.data, 0, reply.length, Charsets.UTF_8)
                    .lineSequence().firstOrNull()?.trim().orEmpty()
                if (firstLine.startsWith("SIP/2.0")) {
                    "Success" to "Server replied in $ms ms: $firstLine"
                } else {
                    "Warning" to "Unexpected reply from $host:$port (UDP) in $ms ms"
                }
            }
        }
    } catch (_: SocketTimeoutException) {
        "Warning" to "No reply from $host:$port (UDP) within 4 seconds — the server may be unreachable, or may not answer OPTIONS"
    } catch (e: Exception) {
        "Failed" to "Could not reach $host:$port (${transport.uppercase()}): ${e.message ?: e.javaClass.simpleName}"
    }
}
