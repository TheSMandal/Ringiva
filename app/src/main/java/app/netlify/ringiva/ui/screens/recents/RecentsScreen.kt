package app.netlify.ringiva.ui.screens.recents

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.ContactEntity
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import app.netlify.ringiva.ui.components.RingivaLogo
import app.netlify.ringiva.ui.components.SaveContactFlowHost
import app.netlify.ringiva.ui.components.SaveContactFlowState
import app.netlify.ringiva.ui.screens.contacts.AddEditContactDialog
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import java.text.SimpleDateFormat
import java.util.*
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentsScreen(
    viewModel: RingivaViewModel,
    modifier: Modifier = Modifier
) {
    val allCalls by viewModel.callHistory.collectAsState()
    val context = LocalContext.current
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("All", "Incoming", "Outgoing", "Missed", "Rejected", "Failed")

    var selectedCallForDetail by remember { mutableStateOf<CallRecordEntity?>(null) }
    var contactToSaveFromRecents by remember { mutableStateOf<ContactEntity?>(null) }
    val saveContactFlow = remember { SaveContactFlowState() }

    val filteredCalls = remember(allCalls, selectedTab) {
        when (selectedTab) {
            1 -> allCalls.filter { it.callType == "Incoming" }
            2 -> allCalls.filter { it.callType == "Outgoing" }
            3 -> allCalls.filter { it.callType == "Missed" }
            4 -> allCalls.filter { it.callType == "Rejected" }
            5 -> allCalls.filter { it.callType == "Failed" }
            else -> allCalls
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // Top filter chips
        ScrollableTabRow(
            selectedTabIndex = selectedTab,
            edgePadding = 0.dp,
            divider = {},
            indicator = {},
            containerColor = Color.Transparent,
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            tabs.forEachIndexed { index, tabTitle ->
                val isSelected = selectedTab == index
                FilterChip(
                    selected = isSelected,
                    onClick = { selectedTab = index },
                    label = { Text(tabTitle) },
                    modifier = Modifier.padding(end = 6.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = Color.White
                    )
                )
            }
        }

        if (filteredCalls.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RingivaLogo(size = 64.dp)
                    Text(
                        text = "No ${tabs[selectedTab]} Calls",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Your SIP call history will appear here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filteredCalls, key = { it.id }) { call ->
                    CallHistoryItem(
                        call = call,
                        onClick = { selectedCallForDetail = call },
                        onCallClick = {
                            // Never pass a raw SIP URI as the display
                            // name for the redial.
                            val display = app.netlify.ringiva.data.SipUriUtils.historyDisplay(
                                call.callerName, call.callerNumber, call.sipUri
                            )
                            viewModel.makeCall(call.callerNumber, display.name)
                        }
                    )
                }
            }
        }
    }

    selectedCallForDetail?.let { call ->
        CallDetailDialog(
            call = call,
            onDismiss = { selectedCallForDetail = null },
            onCallAgain = {
                selectedCallForDetail = null
                val display = app.netlify.ringiva.data.SipUriUtils.historyDisplay(
                    call.callerName, call.callerNumber, call.sipUri
                )
                viewModel.makeCall(call.callerNumber, display.name)
            },
            onAddContact = {
                val callToSave = selectedCallForDetail
                selectedCallForDetail = null
                if (callToSave != null) {
                    // Pre-fill a real name only — a URI or a number
                    // never belongs in the name field.
                    val display = app.netlify.ringiva.data.SipUriUtils.historyDisplay(
                        callToSave.callerName, callToSave.callerNumber, callToSave.sipUri
                    )
                    val initialName = if (display.number.isNotBlank()) display.name else ""
                    contactToSaveFromRecents = ContactEntity(
                        name = initialName,
                        primaryNumber = callToSave.callerNumber,
                        sipUri = callToSave.sipUri.ifBlank { null }
                    )
                }
            },
            onBlockNumber = {
                selectedCallForDetail = null
                val display = app.netlify.ringiva.data.SipUriUtils.historyDisplay(
                    call.callerName, call.callerNumber, call.sipUri
                )
                viewModel.blockNumber(call.callerNumber, display.name)
                android.widget.Toast.makeText(
                    context, "Number blocked", android.widget.Toast.LENGTH_SHORT
                ).show()
            },
            onDelete = {
                selectedCallForDetail = null
                viewModel.deleteCallRecord(call)
                android.widget.Toast.makeText(
                    context, "Call record deleted", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    contactToSaveFromRecents?.let { contact ->
        AddEditContactDialog(
            contact = contact,
            onDismiss = { contactToSaveFromRecents = null },
            onSave = { updated, saveToDevice ->
                saveContactFlow.request(context, updated, saveToDevice) { contact, toDevice, denied ->
                    viewModel.saveContactDetailed(contact, toDevice) { result ->
                        val msg = when {
                            denied -> "Saved in Ringiva only — phone address book permission was not granted"
                            result == RingivaViewModel.SaveContactResult.SAVED_TO_DEVICE_AND_APP -> "Saved ${contact.name} to phone address book"
                            result == RingivaViewModel.SaveContactResult.DEVICE_SAVE_FAILED -> "Saved in Ringiva — could not save to phone address book"
                            result == RingivaViewModel.SaveContactResult.FAILED -> "Could not save contact"
                            else -> "Saved ${contact.name} to contacts"
                        }
                        android.widget.Toast.makeText(
                            context, msg, android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    contactToSaveFromRecents = null
                }
            }
        )
    }
    SaveContactFlowHost(saveContactFlow)
}

@Composable
fun CallHistoryItem(
    call: CallRecordEntity,
    onClick: () -> Unit,
    onCallClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val timeStr = remember(call.timestamp) {
        SimpleDateFormat("h:mm a • MMM d", Locale.getDefault()).format(Date(call.timestamp))
    }
    // Display-time sanitising (Fix 4): already-stored rows may carry a
    // raw SIP URI as the name — derive it from the stored number/URI
    // instead. Unsaved: ONLY the +91 number. Saved: name (+ number is
    // shown on the Dial tab's row, not here). v1.1.10: same Vivo-like
    // sizes as the Dial-tab row (name 20sp, time 14sp, bigger icon)
    // plus the state line under unsaved numbers. v1.1.11: 20sp was a
    // touch too big on the user's phone, so name 17sp, time 13sp.
    val display = remember(call) {
        app.netlify.ringiva.data.SipUriUtils.historyDisplay(call.callerName, call.callerNumber, call.sipUri)
    }
    val displayName = display.name
    // State line (v1.1.10): unsaved caller (display.number blank) ->
    // telecom circle under the name, e.g. "West Bengal, India" for
    // +91 97756 63225. Unknown series -> no line, never guessed.
    val stateLine = remember(call, display) {
        if (display.number.isBlank()) {
            app.netlify.ringiva.data.TelecomCircle.stateLineForNumber(
                call.callerNumber.ifBlank { call.sipUri }
            )
        } else null
    }
    val isMissedOrRejected = call.callType == "Missed" || call.callType == "Rejected" || call.callType == "Failed"

    val icon = when (call.callType) {
        "Incoming" -> Icons.AutoMirrored.Filled.CallReceived
        "Outgoing" -> Icons.AutoMirrored.Filled.CallMade
        "Missed" -> Icons.AutoMirrored.Filled.CallMissed
        "Rejected" -> Icons.Default.CallEnd
        else -> Icons.Default.Error
    }

    val iconColor = when (call.callType) {
        "Incoming" -> Color(0xFF3B82F6)
        "Outgoing" -> RingivaGreen
        "Missed", "Rejected", "Failed" -> RingivaCallRed
        else -> Color.Gray
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, SteelBorder),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .testTag("call_history_item_${call.id}")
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
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(iconColor.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = call.callType,
                        tint = iconColor,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isMissedOrRejected) RingivaCallRed else MaterialTheme.colorScheme.onSurface
                    )
                    if (stateLine != null) {
                        Text(
                            text = stateLine,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = timeStr,
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("•", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = call.codec.ifBlank { "Unknown" },
                            style = MaterialTheme.typography.bodySmall,
                            color = RingivaGreen,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            IconButton(
                onClick = onCallClick,
                modifier = Modifier.testTag("call_back_button_${call.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.Call,
                    contentDescription = "Call",
                    tint = RingivaGreen
                )
            }
        }
    }
}
