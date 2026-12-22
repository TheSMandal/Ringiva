package app.netlify.ringiva.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.sip.CallQualityStats
import app.netlify.ringiva.ui.theme.RingivaGreen
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@Composable
fun CallQualityMonitorView(
    stats: CallQualityStats,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SteelBorder),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Analytics,
                        contentDescription = "Diagnostics",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Call Quality Monitor",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                CallQualityBadge(rating = stats.rating)
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

            // Grid of telemetry
            Row(modifier = Modifier.fillMaxWidth()) {
                MetricItem(
                    label = "Codec",
                    value = stats.codec ?: "Unknown",
                    icon = Icons.Default.GraphicEq,
                    modifier = Modifier.weight(1f)
                )
                MetricItem(
                    label = "Bitrate",
                    value = stats.bitrate ?: "Unknown",
                    icon = Icons.Default.Speed,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                MetricItem(
                    label = "Packet Loss",
                    value = stats.packetLossPct?.let { "$it%" } ?: "Unknown",
                    icon = Icons.Default.CompareArrows,
                    modifier = Modifier.weight(1f)
                )
                MetricItem(
                    label = "Jitter",
                    value = stats.jitterMs?.let { "$it ms" } ?: "Unknown",
                    icon = Icons.Default.Timeline,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                MetricItem(
                    label = "RTT / Latency",
                    value = stats.rttMs?.let { "$it ms" } ?: "Unknown",
                    icon = Icons.Default.Timer,
                    modifier = Modifier.weight(1f)
                )
                MetricItem(
                    label = "Network",
                    // No media sample yet: the stored network/route
                    // are defaults, not measurements.
                    value = if (stats.codec == null) "Unknown" else stats.networkType,
                    icon = Icons.Default.Wifi,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                MetricItem(
                    label = "Audio Route",
                    value = if (stats.codec == null) "Unknown" else stats.audioRoute,
                    icon = Icons.Default.VolumeUp,
                    modifier = Modifier.weight(1f)
                )
                MetricItem(
                    label = "Encryption",
                    value = when (stats.isEncrypted) {
                        true -> "SRTP" // suite is not measured; do not claim AES-128
                        false -> "Unencrypted"
                        null -> "Unknown"
                    },
                    icon = if (stats.isEncrypted == true) Icons.Default.Lock else Icons.Default.LockOpen,
                    modifier = Modifier.weight(1f)
                )
            }

            // RTP Status Line
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "RTP Session",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (stats.codec == null) "Unknown" else stats.rtpStatus,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = RingivaGreen
                    )
                }
            }

            TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("Close Monitor")
            }
        }
    }
}

@Composable
private fun MetricItem(
    label: String,
    value: String,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp)
        )
        Column {
            Text(
                text = label,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
