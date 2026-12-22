package app.netlify.ringiva.ui.screens.recents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    var showDeleteConfirm by remember { mutableStateOf(false) }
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
                DetailRow(
                    "Duration",
                    when {
                        call.durationSeconds > 0 -> durStr
                        call.callType == "Missed" || call.callType == "Rejected" ||
                            call.callType == "Failed" -> "0 sec (No answer)"
                        else -> "0 sec"
                    }
                )
                DetailRow("SIP Account", honestValue(call.accountName))
                DetailRow("SIP Response", honestValue(call.sipResponse))
                DetailRow("Transport", honestValue(call.transport))
                DetailRow("Audio Codec", honestValue(call.codec))
                DetailRow("Network", honestValue(call.networkType))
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
                    IconButton(onClick = { showDeleteConfirm = true }) {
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

    // M-16: deleting a call record asks first, in the same dialog
    // style as the contact-delete confirmation.
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = RingivaCallRed,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = { Text("Delete Call Record?", fontWeight = FontWeight.Bold) },
            text = {
                Text("This call will be removed from your history. This action cannot be undone.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RingivaCallRed)
                ) {
                    Text("Delete Permanently", color = androidx.compose.ui.graphics.Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }
}

/** Unmeasured values show as Unknown, never as a made-up fact. */
private fun honestValue(value: String): String =
    if (value.isBlank() || value.equals("Negotiating...", ignoreCase = true)) {
        "Unknown"
    } else {
        value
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
