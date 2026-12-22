package app.netlify.ringiva.ui.screens.contacts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.data.DeviceContactsHelper
import app.netlify.ringiva.data.SipUriUtils
import app.netlify.ringiva.data.entity.ContactEntity
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@Composable
fun ContactDetailDialog(
    contact: ContactEntity,
    onDismiss: () -> Unit,
    onCall: (String, String) -> Unit,
    onToggleFavorite: (ContactEntity) -> Unit,
    onEdit: (ContactEntity) -> Unit,
    onDelete: (ContactEntity) -> Unit
) {
    val context = LocalContext.current
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val writePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onDelete(contact)
            onDismiss()
        } else {
            Toast.makeText(
                context,
                "Permission required to delete device contacts",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val accountDescription = remember(contact) {
        DeviceContactsHelper.getAccountDescription(contact)
    }

    val isSynced = remember(contact) {
        DeviceContactsHelper.isSynchronizedAccount(contact)
    }

    val avatarColor = remember(contact) {
        try {
            Color(app.netlify.ringiva.data.SafeColor.parseArgbOrNull(contact.avatarColorHex) ?.toInt() ?: 0xFF757575.toInt())
        } catch (_: Throwable) {
            RingivaGreen
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Large Header Avatar & Name
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(avatarColor),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = contact.name.take(1).uppercase().ifBlank { "?" },
                        color = Color.White,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = contact.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )

                    // Origin & Account Ownership Badge
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (contact.isDeviceContact) {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                        } else {
                            RingivaGreen.copy(alpha = 0.15f)
                        }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = if (contact.isDeviceContact) {
                                    if (isSynced) Icons.Default.CloudSync else Icons.Default.PhoneAndroid
                                } else {
                                    Icons.Default.VerifiedUser
                                },
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = if (contact.isDeviceContact) MaterialTheme.colorScheme.onSecondaryContainer else RingivaGreen
                            )
                            Text(
                                text = accountDescription,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (contact.isDeviceContact) MaterialTheme.colorScheme.onSecondaryContainer else RingivaGreen
                            )
                        }
                    }
                }

                // 2. Action Buttons Row (Call, Favorite, Edit, Delete)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Call Action
                    DetailCircleAction(
                        icon = Icons.Default.Call,
                        label = "Call",
                        color = RingivaGreen,
                        onClick = {
                            onCall(contact.primaryNumber, contact.name)
                            onDismiss()
                        }
                    )

                    // Favorite Action
                    DetailCircleAction(
                        icon = if (contact.isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                        label = if (contact.isFavorite) "Favorited" else "Favorite",
                        color = if (contact.isFavorite) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { onToggleFavorite(contact) }
                    )

                    // Edit Action
                    DetailCircleAction(
                        icon = Icons.Default.Edit,
                        label = "Edit",
                        color = MaterialTheme.colorScheme.primary,
                        onClick = {
                            onEdit(contact)
                            onDismiss()
                        }
                    )

                    // Delete Action
                    DetailCircleAction(
                        icon = Icons.Default.Delete,
                        label = "Delete",
                        color = RingivaCallRed,
                        onClick = { showDeleteConfirm = true }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                // 3. Numbers & Address Information
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Primary Number
                    ContactDetailInfoRow(
                        icon = Icons.Default.Phone,
                        label = "Primary Number",
                        value = contact.primaryNumber,
                        formattedValue = SipUriUtils.formatDisplayNumber(contact.primaryNumber),
                        onCall = { onCall(contact.primaryNumber, contact.name); onDismiss() },
                        onCopy = {
                            copyToClipboard(context, contact.primaryNumber, "Phone number copied")
                        }
                    )

                    // Secondary Number (if available)
                    if (!contact.secondaryNumber.isNullOrBlank()) {
                        ContactDetailInfoRow(
                            icon = Icons.Default.PhoneIphone,
                            label = "Secondary Number",
                            value = contact.secondaryNumber,
                            formattedValue = SipUriUtils.formatDisplayNumber(contact.secondaryNumber),
                            onCall = { onCall(contact.secondaryNumber, contact.name); onDismiss() },
                            onCopy = {
                                copyToClipboard(context, contact.secondaryNumber, "Secondary number copied")
                            }
                        )
                    }

                    // SIP Address (if available)
                    if (!contact.sipUri.isNullOrBlank()) {
                        ContactDetailInfoRow(
                            icon = Icons.Default.AlternateEmail,
                            label = "SIP Address",
                            value = contact.sipUri,
                            formattedValue = contact.sipUri,
                            onCall = { onCall(contact.sipUri, contact.name); onDismiss() },
                            onCopy = {
                                copyToClipboard(context, contact.sipUri, "SIP address copied")
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
        shape = RoundedCornerShape(20.dp)
    )

    // Delete Confirmation Dialog with Synchronized Account warning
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
            title = {
                Text(
                    text = if (isSynced) "Delete Synchronized Contact?" else "Delete Contact?",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                if (isSynced) {
                    Text(
                        text = "This contact is stored in your $accountDescription.\n\nDeleting this contact through Ringiva will permanently remove it from your device and synchronize that deletion across all devices connected to this account.\n\nDo you want to proceed?"
                    )
                } else if (contact.isDeviceContact) {
                    Text(
                        text = "This will delete '${contact.name}' from your phone's address book. This action cannot be undone."
                    )
                } else {
                    Text(
                        text = "Are you sure you want to delete '${contact.name}' from Ringiva contacts?"
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        if (contact.isDeviceContact && !DeviceContactsHelper.hasWritePermission(context)) {
                            writePermissionLauncher.launch(android.Manifest.permission.WRITE_CONTACTS)
                        } else {
                            onDelete(contact)
                            onDismiss()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RingivaCallRed),
                    modifier = Modifier.testTag("confirm_delete_contact_button")
                ) {
                    Text("Delete Permanently", color = Color.White)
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

@Composable
private fun DetailCircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    color: Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = color.copy(alpha = 0.15f),
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable { onClick() }
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(imageVector = icon, contentDescription = label, tint = color, modifier = Modifier.size(24.dp))
            }
        }
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ContactDetailInfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    formattedValue: String,
    onCall: () -> Unit,
    onCopy: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, SteelBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                    Text(
                        text = formattedValue,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onCall, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.Call,
                        contentDescription = "Call",
                        tint = RingivaGreen,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String, message: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("Contact Info", text)
    clipboard.setPrimaryClip(clip)
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
