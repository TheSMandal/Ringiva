package app.netlify.ringiva.ui.screens.contacts

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.data.DeviceContactsHelper
import app.netlify.ringiva.data.SipUriUtils
import app.netlify.ringiva.data.entity.ContactEntity
import androidx.compose.runtime.saveable.rememberSaveable
import app.netlify.ringiva.ui.components.RingivaLogo
import app.netlify.ringiva.ui.components.SaveContactFlowHost
import app.netlify.ringiva.ui.components.SaveContactFlowState
import app.netlify.ringiva.ui.theme.VivoCallGreen
import app.netlify.ringiva.ui.theme.VivoChevronBgDark
import app.netlify.ringiva.ui.theme.VivoChevronBgLight
import app.netlify.ringiva.ui.theme.VivoChevronFgDark
import app.netlify.ringiva.ui.theme.VivoChevronFgLight
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel

@Composable
fun ContactsScreen(
    viewModel: RingivaViewModel,
    modifier: Modifier = Modifier,
    // In-call mode: the list opens over an active call (from the
    // Contacts button on the call screen). The add FAB is hidden and
    // calling another contact is blocked with a toast — the current
    // call must end first. Viewing/searching still works.
    inCallMode: Boolean = false
) {
    val context = LocalContext.current
    val contacts by viewModel.contacts.collectAsState()
    val isSyncing by viewModel.isSyncingContacts.collectAsState()
    var searchQuery by rememberSaveable { mutableStateOf("") }

    var selectedContactForDetail by remember { mutableStateOf<ContactEntity?>(null) }
    var selectedContactForEdit by remember { mutableStateOf<ContactEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    // Select mode (M-04): ✓ toggles it on, title shows "N selected",
    // ★ adds the selection to favourites, the trash icon deletes the
    // selection after a confirmation, ✕ clears and exits. Before
    // this fix ✓ and ✕ both just exited — selecting did nothing.
    var selectMode by rememberSaveable { mutableStateOf(false) }
    // Selection survives process death as a comma-joined id list
    // (plain saveable String; the custom-saver delegate form does not
    // resolve in this Compose version).
    var selectedIdsCsv by rememberSaveable { mutableStateOf("") }
    val selectedIds: Set<Long> =
        if (selectedIdsCsv.isEmpty()) emptySet()
        else selectedIdsCsv.split(",").mapNotNull { it.toLongOrNull() }.toSet()
    fun setSelectedIds(ids: Set<Long>) { selectedIdsCsv = ids.joinToString(",") }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    var bulkDeletePendingPermission by remember { mutableStateOf(false) }

    // Save-contact permission flow (M-13), shared with Keypad/Recents.
    val saveContactFlow = remember { SaveContactFlowState() }

    // Sync feedback (m-06): only for a sync the user asked for.
    var syncRequestedByUser by remember { mutableStateOf(false) }
    var syncSeenRunning by remember { mutableStateOf(false) }

    var hasContactsPermission by remember {
        mutableStateOf(DeviceContactsHelper.hasReadPermission(context))
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasContactsPermission = isGranted
        if (isGranted) {
            syncRequestedByUser = true
            viewModel.syncDeviceContacts()
        } else {
            syncRequestedByUser = false
            Toast.makeText(
                context,
                "Contact permission not granted — phone contacts will not be shown",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // Bulk-delete WRITE_CONTACTS request (only when the selection
    // contains phone contacts). Granted: delete. Denied: keep the
    // selection and say so — never claim a delete that did not happen.
    val bulkDeletePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && bulkDeletePendingPermission) {
            bulkDeletePendingPermission = false
            val toDelete = contacts.filter { it.id in selectedIds }
            toDelete.forEach { viewModel.deleteContact(it) }
            Toast.makeText(
                context,
                "${toDelete.size} contacts removed",
                Toast.LENGTH_SHORT
            ).show()
            selectMode = false
            setSelectedIds(emptySet())
        } else {
            bulkDeletePendingPermission = false
            Toast.makeText(
                context,
                "Permission required to delete phone contacts — nothing was deleted",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    LaunchedEffect(isSyncing) {
        if (isSyncing && syncRequestedByUser) {
            syncSeenRunning = true
        } else if (!isSyncing && syncSeenRunning) {
            syncSeenRunning = false
            syncRequestedByUser = false
            Toast.makeText(context, "Phone contacts synced", Toast.LENGTH_SHORT).show()
        }
    }

    val filteredContacts = remember(contacts, searchQuery) {
        if (searchQuery.isBlank()) contacts
        else contacts.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
            it.primaryNumber.contains(searchQuery) ||
            (it.secondaryNumber?.contains(searchQuery) == true) ||
            (it.sipUri?.contains(searchQuery, ignoreCase = true) == true)
        }
    }

    // Group by first letter (strip a leading '+'); '#' first, then A-Z.
    // FIX 3: NO right-side alphabet index — the #, A, D, G, J, M, P, T,
    // W, Z letters on the right edge overlapped the row chevrons in the
    // user's screenshot, so the index (and all jump logic) is deleted.
    // Row chevrons now sit cleanly at the right edge with no overlap.
    val sections = remember(filteredContacts) {
        val map = linkedMapOf<String, MutableList<ContactEntity>>()
        for (contact in filteredContacts) {
            val key = sectionOf(contact.name)
            map.getOrPut(key) { mutableListOf() }.add(contact)
        }
        map.keys
            .sortedWith(compareBy({ it != "#" }, { it }))
            .map { it to map[it]!! }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Title row: "Contacts" 27sp + select toggle (38dp circle).
            // The 22sp title measured only 32px tall on his phone, far
            // smaller than Vivo's Contacts title.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (selectMode) "${selectedIds.size} selected" else "Contacts",
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (selectMode) {
                        val hasSelection = selectedIds.isNotEmpty()
                        // Bulk favourite (★) — same 38dp circle style.
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .clickable(enabled = hasSelection) {
                                    val selected = contacts.filter { it.id in selectedIds }
                                    val toFavourite = selected.filter { !it.isFavorite }
                                    toFavourite.forEach { viewModel.toggleFavorite(it) }
                                    Toast.makeText(
                                        context,
                                        if (toFavourite.isEmpty()) {
                                            "Already in favourites"
                                        } else {
                                            "${toFavourite.size} added to favourites"
                                        },
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    selectMode = false
                                    setSelectedIds(emptySet())
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "★",
                                fontSize = 18.sp,
                                color = if (hasSelection) Color(0xFFF59E0B)
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        // Bulk delete — confirmation first (below).
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .clickable(enabled = hasSelection) {
                                    showBulkDeleteConfirm = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete selected contacts",
                                tint = if (hasSelection) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        // Clear (✕) — clears the selection, exits select mode.
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .clickable {
                                    selectMode = false
                                    setSelectedIds(emptySet())
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "✕", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .clickable { selectMode = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "✓", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }

            // Search pill: 48dp tall, radius 999, with the sync refresh
            // (↻) at the right end, as in the preview. The 31dp pill
            // felt cramped next to Vivo's search box.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 3.dp)
                    .height(48.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(23.dp)
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search name, number or SIP URI...",
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("contact_search_field")
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { searchQuery = "" },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = "Clear",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        if (hasContactsPermission) {
                            syncRequestedByUser = true
                            Toast.makeText(
                                context,
                                "Syncing phone contacts...",
                                Toast.LENGTH_SHORT
                            ).show()
                            viewModel.syncDeviceContacts()
                        } else {
                            permissionLauncher.launch(android.Manifest.permission.READ_CONTACTS)
                        }
                    },
                    modifier = Modifier
                        .size(28.dp)
                        .testTag("sync_contacts_button")
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Sync Phone Contacts",
                            tint = VivoCallGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (isSyncing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Count text ("N contacts").
            Text(
                text = "${filteredContacts.size} contacts",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 2.dp, bottom = 6.dp)
            )

            // Permission Prompt if READ_CONTACTS not yet granted
            if (!hasContactsPermission) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 0.dp)
                        .padding(bottom = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContactPhone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Show Mobile Contacts",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Grant contact access to dial and manage your phone's address book.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = {
                                permissionLauncher.launch(android.Manifest.permission.READ_CONTACTS)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Allow", fontSize = 13.sp)
                        }
                    }
                }
            }

            if (filteredContacts.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RingivaLogo(size = 64.dp)
                        Text(
                            text = if (searchQuery.isBlank()) "No Contacts Yet" else "No matching contacts",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (!hasContactsPermission) {
                                "Tap 'Allow' above to load your saved phone contacts."
                            } else {
                                "Tap the + button to add a new contact or tap Sync."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    sections.forEach { (letter, list) ->
                        item(key = "section_$letter") {
                            // Section square: 37x34dp green, letter white.
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 14.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 37.dp, height = 34.dp)
                                        .background(VivoCallGreen, RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = letter,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        items(
                            list,
                            key = { "${it.id}_${it.deviceContactId}_${it.primaryNumber}" }
                        ) { contact ->
                            ContactItemCard(
                                contact = contact,
                                selectMode = selectMode,
                                isSelected = contact.id in selectedIds,
                                onClick = {
                                    if (selectMode) {
                                        setSelectedIds(
                                            if (contact.id in selectedIds) {
                                                selectedIds - contact.id
                                            } else {
                                                selectedIds + contact.id
                                            }
                                        )
                                    } else {
                                        selectedContactForDetail = contact
                                    }
                                },
                                onToggleFavorite = { viewModel.toggleFavorite(contact) }
                            )
                        }
                    }
                }
            }
        }

        // Green "+" FAB 57dp, right 27dp, bottom 38dp above content bottom.
        // Hidden in in-call mode (no adding contacts mid-call).
        if (!inCallMode) {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = VivoCallGreen,
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 27.dp, bottom = 38.dp)
                    .size(57.dp)
                    .testTag("add_contact_fab")
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Add Contact",
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }

    // Contact Details Modal Sheet
    if (selectedContactForDetail != null) {
        ContactDetailDialog(
            contact = selectedContactForDetail!!,
            onDismiss = { selectedContactForDetail = null },
            onCall = { number, name ->
                if (inCallMode) {
                    Toast.makeText(
                        context,
                        "End the current call first to call another contact",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    viewModel.makeCall(number, name)
                }
            },
            onToggleFavorite = { contact ->
                viewModel.toggleFavorite(contact)
                selectedContactForDetail = contact.copy(isFavorite = !contact.isFavorite)
            },
            onEdit = { contact ->
                selectedContactForEdit = contact
            },
            onDelete = { contact ->
                viewModel.deleteContact(contact) { success ->
                    val msg = if (success) "Contact deleted" else "Contact removed from Ringiva"
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    // Add or Edit Contact Dialog
    if (showAddDialog || selectedContactForEdit != null) {
        AddEditContactDialog(
            contact = selectedContactForEdit,
            onDismiss = {
                showAddDialog = false
                selectedContactForEdit = null
            },
            onSave = { updated, saveToDevice ->
                // M-13: request WRITE_CONTACTS at save time when the
                // phone book is involved; the toast reports the real
                // outcome from the ViewModel result.
                saveContactFlow.request(context, updated, saveToDevice) { contact, toDevice, denied ->
                    viewModel.saveContactDetailed(contact, toDevice) { result ->
                        val msg = when {
                            denied -> "Saved in Ringiva only — phone address book permission was not granted"
                            result == RingivaViewModel.SaveContactResult.SAVED_TO_DEVICE_AND_APP -> "Contact saved to phone address book"
                            result == RingivaViewModel.SaveContactResult.DEVICE_SAVE_FAILED -> "Saved in Ringiva — could not save to phone address book"
                            result == RingivaViewModel.SaveContactResult.FAILED -> "Could not save contact"
                            else -> "Contact saved in Ringiva"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                    showAddDialog = false
                    selectedContactForEdit = null
                }
            }
        )
    }
    // Bulk-delete confirmation (M-04), same dialog style as the
    // single contact-delete confirmation.
    if (showBulkDeleteConfirm) {
        val selected = contacts.filter { it.id in selectedIds }
        val hasDeviceContacts = selected.any { it.isDeviceContact }
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = {
                Text(
                    text = "Delete ${selected.size} contacts?",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    if (hasDeviceContacts) {
                        "The selected contacts will be deleted. Contacts from your phone address book will also be removed from the phone. This action cannot be undone."
                    } else {
                        "The selected contacts will be deleted from Ringiva. This action cannot be undone."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBulkDeleteConfirm = false
                        if (hasDeviceContacts &&
                            !DeviceContactsHelper.hasWritePermission(context)
                        ) {
                            bulkDeletePendingPermission = true
                            bulkDeletePermissionLauncher.launch(
                                android.Manifest.permission.WRITE_CONTACTS
                            )
                        } else {
                            selected.forEach { viewModel.deleteContact(it) }
                            Toast.makeText(
                                context,
                                "${selected.size} contacts removed",
                                Toast.LENGTH_SHORT
                            ).show()
                            selectMode = false
                            setSelectedIds(emptySet())
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("Delete Permanently", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) {
                    Text("Cancel")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }

    SaveContactFlowHost(saveContactFlow)
}

/** Section letter for a contact name: strip a leading '+', first char
 *  upper-cased; A-Z keeps its letter, anything else groups under '#'. */
private fun sectionOf(name: String): String {
    val first = name.replace(Regex("^\\+"), "").firstOrNull()?.uppercaseChar() ?: '#'
    return if (first in 'A'..'Z') first.toString() else "#"
}

/**
 * Vivo stock contact row: 75dp flat row with a divider under it.
 * Avatar 52dp, name 16sp (amber ★ when favourite), number 13.5sp,
 * SIP green 12.5sp, star toggle 22dp, 21dp chevron circle opening the
 * detail sheet. No call button in the row (preview: star + chevron
 * only) — calling is from the detail sheet. In select mode a 24dp
 * selection circle appears at the left and the row toggles selection.
 */
@Composable
fun ContactItemCard(
    contact: ContactEntity,
    selectMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    val avatarColor = remember(contact) {
        try {
            Color(app.netlify.ringiva.data.SafeColor.parseArgbOrNull(contact.avatarColorHex) ?.toInt() ?: 0xFF757575.toInt())
        } catch (_: Throwable) {
            RingivaGreen
        }
    }

    val formattedNumber = remember(contact.primaryNumber) {
        SipUriUtils.formatDisplayNumber(contact.primaryNumber)
    }

    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val chevBg = if (isDarkTheme) VivoChevronBgDark else VivoChevronBgLight
    val chevFg = if (isDarkTheme) VivoChevronFgDark else VivoChevronFgLight

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(75.dp)
                .clickable { onClick() }
                .testTag("contact_item_${contact.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (selectMode) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .border(
                            2.dp,
                            if (isSelected) VivoCallGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            CircleShape
                        )
                        .background(
                            if (isSelected) VivoCallGreen else Color.Transparent,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Text(
                            text = "✓",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(avatarColor),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = contact.name.take(1).uppercase().ifBlank { "?" },
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = contact.name,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (contact.isFavorite) {
                        Text(
                            text = "★",
                            color = Color(0xFFF59E0B),
                            fontSize = 16.sp
                        )
                    }
                }

                Text(
                    text = formattedNumber,
                    fontSize = 13.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (!contact.sipUri.isNullOrBlank()) {
                    Text(
                        text = contact.sipUri,
                        fontSize = 12.5.sp,
                        color = RingivaGreen,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = "Toggle Favorite",
                    tint = if (contact.isFavorite) Color(0xFFF59E0B) else Color(0xFF9CA3AF),
                    modifier = Modifier.size(22.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(21.dp)
                    .background(chevBg, CircleShape)
                    .clickable { onClick() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "›",
                    fontSize = 14.sp,
                    color = chevFg
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
    }
}
