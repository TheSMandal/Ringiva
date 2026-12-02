package app.netlify.ringiva.ui.screens.call

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun CallTransferDialog(
    onDismiss: () -> Unit,
    onTransfer: (String, Boolean) -> Unit
) {
    var targetInput by remember { mutableStateOf("") }
    var isAttended by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Transfer SIP Call",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Enter phone number or SIP URI to transfer active call:",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = targetInput,
                    onValueChange = { targetInput = it },
                    placeholder = { Text("e.g. 1002 or user@domain.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Attended Transfer (Consultative)")
                    Switch(
                        checked = isAttended,
                        onCheckedChange = { isAttended = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (targetInput.isNotBlank()) {
                        onTransfer(targetInput, isAttended)
                    }
                },
                enabled = targetInput.isNotBlank()
            ) {
                Text("Transfer")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        shape = RoundedCornerShape(16.dp)
    )
}
