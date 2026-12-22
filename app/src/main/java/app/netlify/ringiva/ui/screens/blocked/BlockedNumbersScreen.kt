package app.netlify.ringiva.ui.screens.blocked

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.data.entity.BlockedNumberEntity
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.components.RingivaLogo
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlockedNumbersScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val blockedList by viewModel.blockedNumbers.collectAsState()
    var showAddDialog by remember { mutableStateOf(false) }
    var inputPattern by rememberSaveable { mutableStateOf("") }
    var inputLabel by rememberSaveable { mutableStateOf("") }
    // M-05: the rule type the user picked (Number / Prefix /
    // Anonymous / SipUri). The engine already matches all four;
    // before this picker only Number/SipUri could ever be created.
    var inputType by rememberSaveable { mutableStateOf("Number") }
    var itemToUnblock by remember { mutableStateOf<BlockedNumberEntity?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Blocked Numbers & URIs", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Add Block Rule", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            )
        },
        modifier = modifier.fillMaxSize()
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            if (blockedList.isEmpty()) {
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
                            text = "No Blocked Callers",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Block unwanted phone numbers, SIP URIs, prefixes, or anonymous calls.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { showAddDialog = true },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Text("Add Block Rule")
                        }
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(blockedList, key = { it.id }) { item ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, SteelBorder),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    // FIX 4: the bare red Block icon is
                                    // wrapped in the 40dp red-tint circle.
                                    SettingsIconCircle(
                                        icon = Icons.Default.Block,
                                        backgroundColor = RingivaCallRed.copy(alpha = 0.12f),
                                        iconTint = RingivaCallRed
                                    )
                                    Column {
                                        Text(
                                            text = if (item.blockType == "Anonymous") {
                                                "Anonymous callers"
                                            } else {
                                                item.pattern
                                            },
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                        Text(
                                            text = "${item.blockType} • ${item.label}",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                IconButton(onClick = { itemToUnblock = item }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Unblock")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        val trimmedPattern = inputPattern.trim()
        val effectivePattern = if (inputType == "Anonymous") "Anonymous" else trimmedPattern
        val isDuplicate = blockedList.any {
            it.blockType == inputType &&
                it.pattern.trim().equals(effectivePattern, ignoreCase = true)
        }
        val canBlock = (inputType == "Anonymous" || trimmedPattern.isNotBlank()) && !isDuplicate
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add Block Rule", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "Number" to "Number",
                            "Prefix" to "Prefix",
                            "Anonymous" to "Anonymous",
                            "SipUri" to "SIP URI"
                        ).forEach { (type, label) ->
                            FilterChip(
                                selected = inputType == type,
                                onClick = { inputType = type },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }
                    if (inputType == "Anonymous") {
                        Text(
                            text = "All anonymous and withheld-number callers will be blocked.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        OutlinedTextField(
                            value = inputPattern,
                            onValueChange = { inputPattern = it },
                            label = {
                                Text(
                                    when (inputType) {
                                        "Prefix" -> "Number Prefix"
                                        "SipUri" -> "SIP URI"
                                        else -> "Phone Number"
                                    }
                                )
                            },
                            placeholder = {
                                Text(
                                    when (inputType) {
                                        "Prefix" -> "e.g. +1800"
                                        "SipUri" -> "e.g. spam@domain.com"
                                        else -> "e.g. +919876543210"
                                    }
                                )
                            },
                            singleLine = true,
                            isError = isDuplicate,
                            supportingText = if (isDuplicate) {
                                { Text("This rule is already in the blocked list") }
                            } else null,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (inputType == "Anonymous" && isDuplicate) {
                        Text(
                            text = "Anonymous callers are already blocked",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    OutlinedTextField(
                        value = inputLabel,
                        onValueChange = { inputLabel = it },
                        label = { Text("Label / Reason (Optional)") },
                        placeholder = { Text("e.g. Telemarketer") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isDuplicate) {
                            Toast.makeText(
                                context,
                                "This rule is already in the blocked list",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else if (canBlock) {
                            viewModel.blockNumber(
                                effectivePattern,
                                inputLabel.trim().ifBlank { "Blocked" },
                                inputType
                            )
                            inputPattern = ""
                            inputLabel = ""
                            inputType = "Number"
                            showAddDialog = false
                        }
                    },
                    enabled = canBlock
                ) {
                    Text("Block")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text("Cancel")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }

    // M-16: unblocking asks first, in the same dialog style as the
    // contact-delete confirmation.
    itemToUnblock?.let { item ->
        AlertDialog(
            onDismissRequest = { itemToUnblock = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.Block,
                    contentDescription = null,
                    tint = RingivaCallRed,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = { Text("Unblock?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (item.blockType == "Anonymous") {
                        "Anonymous callers will be able to call you again."
                    } else {
                        "'${item.pattern}' will be able to call you again."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.unblock(item)
                        itemToUnblock = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Unblock")
                }
            },
            dismissButton = {
                TextButton(onClick = { itemToUnblock = null }) {
                    Text("Cancel")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }
}
