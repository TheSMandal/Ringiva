package app.netlify.ringiva.ui.screens.recents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun CallDetailDialog(
    call: CallRecordEntity,
    onDismiss: () -> Unit,
    onCallAgain: () -> Unit,
    onAddContact: () -> Unit,
    onBlockNumber: () -> Unit,
    onDelete: () -> Unit
) {
    val dateStr = SimpleDateFormat("EEEE, MMM d, yyyy • h:mm a", Locale.getDefault()).format(Date(call.timestamp))
    val mins = call.durationSeconds / 60
    val secs = call.durationSeconds % 60
    val durStr = String.format("%d min %02d sec", mins, secs)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            // Display-time sanitising (Fix 4): an already-stored row
            // may carry a raw SIP URI as the name — show the +91
            // number (or the saved name + number) instead.
            val display = app.netlify.ringiva.data.SipUriUtils.historyDisplay(
                call.callerName, call.callerNumber, call.sipUri
            )
            Column {
                Text(
                    text = display.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                if (display.number.isNotBlank() && display.number != display.name) {
                    Text(
                        text = display.number,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                DetailRow("Call Type", call.callType)
                DetailRow("Date & Time", dateStr)
                DetailRow("Duration", if (call.durationSeconds > 0) durStr else "0 sec (No answer)")
                DetailRow("SIP Account", call.accountName)
                DetailRow("SIP Response", call.sipResponse)
                DetailRow("Transport", call.transport)
                DetailRow("Audio Codec", call.codec)
                DetailRow("Network", call.networkType)
                // No raw SIP URI row: the user must never see a URI as
                // caller information (Fix 4). The URI stays in the
                // record for diagnostics, it just never reaches the UI.

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    IconButton(onClick = onCallAgain) {
                        Icon(Icons.Default.Call, contentDescription = "Call", tint = RingivaGreen)
                    }
                    IconButton(onClick = onAddContact) {
                        Icon(Icons.Default.PersonAdd, contentDescription = "Add Contact")
                    }
                    IconButton(onClick = onBlockNumber) {
                        Icon(Icons.Default.Block, contentDescription = "Block", tint = RingivaCallRed)
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
        shape = RoundedCornerShape(16.dp)
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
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
