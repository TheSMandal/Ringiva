package app.netlify.ringiva.ui.screens.accounts

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.sip.TestRegistrationReport
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen

@Composable
fun TestRegistrationDialog(
    isLoading: Boolean,
    report: TestRegistrationReport?,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        title = {
            Text(
                text = "SIP Registration Test",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            if (isLoading) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "Connecting to SIP server & performing RFC 3261 digest handshake...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (report != null) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (report.success) Icons.Default.CheckCircle else Icons.Default.Error,
                            contentDescription = null,
                            tint = if (report.success) RingivaGreen else RingivaCallRed,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = if (report.success) "Registration Successful" else "Registration Failed",
                            fontWeight = FontWeight.Bold,
                            color = if (report.success) RingivaGreen else RingivaCallRed,
                            fontSize = 16.sp
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    ReportRow("SIP Status Code", "${report.statusCode} (${report.reasonPhrase})")
                    ReportRow("Handshake RTT", "${report.rttMs} ms")
                    ReportRow("Resolved Server IP", report.resolvedIp)
                    // FIX (1.1.17): the registrar URI this attempt actually
                    // registered to — so a stale/wrong host is visible here
                    // without logcat, instead of hiding behind the resolved IP.
                    if (report.registrarUri.isNotBlank()) {
                        ReportRow("Registrar", report.registrarUri)
                    }
                    ReportRow("Transport Protocol", report.transport)
                    if (report.serverBanner.isNotBlank()) {
                        ReportRow("SIP Server Banner", report.serverBanner)
                    }
                    if (!report.errorMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = RingivaCallRed.copy(alpha = 0.1f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = report.errorMessage,
                                color = RingivaCallRed,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!isLoading) {
                Button(onClick = onDismiss) {
                    Text("OK")
                }
            }
        },
        shape = RoundedCornerShape(16.dp)
    )
}

@Composable
private fun ReportRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}
