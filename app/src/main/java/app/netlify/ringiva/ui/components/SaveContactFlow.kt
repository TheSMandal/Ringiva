package app.netlify.ringiva.ui.components

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.netlify.ringiva.data.DeviceContactsHelper
import app.netlify.ringiva.data.entity.ContactEntity

/**
 * Save-contact permission flow (M-13 / M-34), shared by Contacts,
 * Keypad and Recents so every "save contact" path behaves the same.
 *
 * Saving to the phone address book (or editing a phone contact)
 * needs WRITE_CONTACTS. Before this flow the permission was never
 * requested at save time and the success toast was shown anyway, so
 * the contact silently never reached the phone book.
 *
 * [request] either saves immediately (no permission needed, or it is
 * already granted) or shows a short rationale first, then the system
 * permission prompt. Denying still saves the contact in Ringiva —
 * the save callback is told [permissionDenied] so its toast can say
 * exactly that instead of claiming a phone-book save.
 */
class SaveContactFlowState {
    internal var pendingContact by mutableStateOf<ContactEntity?>(null)
    internal var pendingSaveToDevice by mutableStateOf(false)
    internal var showRationale by mutableStateOf(false)
    internal var pendingSave: ((ContactEntity, Boolean, Boolean) -> Unit)? = null

    /**
     * @param save performs the actual save; arguments are
     * (contact, saveToDevice, permissionDenied).
     */
    fun request(
        context: Context,
        contact: ContactEntity,
        saveToDevice: Boolean,
        save: (ContactEntity, Boolean, Boolean) -> Unit
    ) {
        val needsWritePermission =
            (saveToDevice && contact.id == 0L && !contact.isDeviceContact) ||
                contact.isDeviceContact
        if (needsWritePermission && !DeviceContactsHelper.hasWritePermission(context)) {
            pendingContact = contact
            pendingSaveToDevice = saveToDevice
            pendingSave = save
            showRationale = true
        } else {
            save(contact, saveToDevice, false)
        }
    }

    internal fun clearPending() {
        pendingContact = null
        pendingSave = null
        showRationale = false
    }
}

@Composable
fun SaveContactFlowHost(state: SaveContactFlowState) {
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val contact = state.pendingContact
        val save = state.pendingSave
        val saveToDevice = state.pendingSaveToDevice
        state.clearPending()
        if (contact != null && save != null) {
            if (granted) {
                save(contact, saveToDevice, false)
            } else {
                // Honest fallback: Ringiva-only save, and the toast
                // (in the caller's save callback) says so.
                save(contact, false, true)
            }
        }
    }

    if (state.showRationale) {
        AlertDialog(
            onDismissRequest = { state.showRationale = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.PhoneAndroid,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = { Text("Save to Phone Address Book?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Ringiva needs permission to write contacts so this contact can be " +
                        "saved to your phone address book. Without it, the contact is " +
                        "saved in Ringiva only."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        state.showRationale = false
                        permissionLauncher.launch(android.Manifest.permission.WRITE_CONTACTS)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text("Allow")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val contact = state.pendingContact
                        val save = state.pendingSave
                        state.clearPending()
                        if (contact != null && save != null) {
                            save(contact, false, true)
                        }
                    }
                ) {
                    Text("Save in Ringiva Only")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }
}
