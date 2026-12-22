package app.netlify.ringiva.ui.screens.contacts

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.data.DeviceContactsHelper
import app.netlify.ringiva.data.entity.ContactEntity
import app.netlify.ringiva.ui.theme.RingivaGreen
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@Composable
fun AddEditContactDialog(
    contact: ContactEntity?,
    onDismiss: () -> Unit,
    onSave: (ContactEntity, Boolean) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(contact?.name ?: "") }
    var primaryNumber by rememberSaveable { mutableStateOf(contact?.primaryNumber ?: "") }
    var secondaryNumber by rememberSaveable { mutableStateOf(contact?.secondaryNumber ?: "") }
    var sipUri by rememberSaveable { mutableStateOf(contact?.sipUri ?: "") }
    var isFavorite by rememberSaveable { mutableStateOf(contact?.isFavorite ?: false) }
    var saveToDevice by rememberSaveable { mutableStateOf(contact?.isDeviceContact ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (contact == null) "Add New Contact" else "Edit Contact",
                    fontWeight = FontWeight.Bold
                )
                if (contact?.isDeviceContact == true) {
                    Text(
                        text = "Phone Address Book (${DeviceContactsHelper.getAccountDescription(contact)})",
                        fontSize = 12.sp,
                        color = RingivaGreen
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Full Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = primaryNumber,
                    onValueChange = { primaryNumber = it },
                    label = { Text("Primary Phone Number *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = secondaryNumber,
                    onValueChange = { secondaryNumber = it },
                    label = { Text("Secondary Number (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = sipUri,
                    onValueChange = { sipUri = it },
                    label = { Text("SIP Address (e.g. user@domain.com)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (contact == null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, SteelBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.PhoneAndroid,
                                    contentDescription = null,
                                    tint = RingivaGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text("Save to Phone Address Book", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Make contact available system-wide", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Switch(
                                checked = saveToDevice,
                                onCheckedChange = { saveToDevice = it }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Add to Favorites")
                    Switch(
                        checked = isFavorite,
                        onCheckedChange = { isFavorite = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank() && primaryNumber.isNotBlank()) {
                        val updated = (contact ?: ContactEntity(name = name, primaryNumber = primaryNumber)).copy(
                            name = name.trim(),
                            primaryNumber = primaryNumber.trim(),
                            secondaryNumber = secondaryNumber.trim().ifBlank { null },
                            sipUri = sipUri.trim().ifBlank { null },
                            isFavorite = isFavorite
                        )
                        onSave(updated, saveToDevice)
                    }
                },
                enabled = name.isNotBlank() && primaryNumber.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Save Contact")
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
