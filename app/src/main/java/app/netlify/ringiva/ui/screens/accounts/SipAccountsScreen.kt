package app.netlify.ringiva.ui.screens.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import app.netlify.ringiva.data.entity.SipAccountEntity
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.components.SipRegistrationBadge
import app.netlify.ringiva.ui.components.RingivaLogo
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SipAccountsScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    onAddNewAccount: () -> Unit,
    onEditAccount: (SipAccountEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val accounts by viewModel.accounts.collectAsState()
    val isTesting by viewModel.isTestingRegistration.collectAsState()
    val testReport by viewModel.testReport.collectAsState()
    var showTestDialog by remember { mutableStateOf(false) }
    var accountToDelete by remember { mutableStateOf<SipAccountEntity?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SIP Accounts", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onAddNewAccount) {
                        Icon(Icons.Default.Add, contentDescription = "Add Account", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddNewAccount,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White,
                modifier = Modifier.testTag("add_sip_account_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Account")
            }
        },
        modifier = modifier.fillMaxSize()
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            if (accounts.isEmpty()) {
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
                            text = "No SIP Accounts Configured",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Add your SIP PBX or VoIP service provider credentials to make and receive calls.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onAddNewAccount,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Text("Configure SIP Account")
                        }
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(accounts, key = { it.id }) { account ->
                        AccountItemCard(
                            account = account,
                            onEdit = { onEditAccount(account) },
                            onToggleEnabled = { enabled ->
                                viewModel.setAccountEnabled(account, enabled)
                            },
                            onSetDefault = { viewModel.setDefaultAccount(account) },
                            onTest = {
                                showTestDialog = true
                                viewModel.testAccountRegistration(account)
                            },
                            onDelete = { accountToDelete = account }
                        )
                    }
                }
            }
        }
    }

    // M-16: deleting an account asks first, in the same dialog
    // style as the contact-delete confirmation.
    accountToDelete?.let { account ->
        AlertDialog(
            onDismissRequest = { accountToDelete = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = { Text("Delete SIP Account?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "'${account.accountName}' will be deleted and unregistered. " +
                        "You will need its password to add it again. This action cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteAccount(account)
                        accountToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("Delete Permanently", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { accountToDelete = null }) {
                    Text("Cancel")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }

    if (showTestDialog) {
        TestRegistrationDialog(
            isLoading = isTesting,
            report = testReport,
            onDismiss = {
                showTestDialog = false
                viewModel.clearTestReport()
            }
        )
    }
}

@Composable
fun AccountItemCard(
    account: SipAccountEntity,
    onEdit: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onSetDefault: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SteelBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onEdit() }
            .testTag("sip_account_card_${account.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // FIX 4: the account row had no icon slot — a real
                    // VpnKey icon in the standard 40dp circle.
                    SettingsIconCircle(icon = Icons.Default.VpnKey)
                    Text(
                        text = account.accountName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (account.isDefault) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = RingivaGreen.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = "DEFAULT",
                                color = RingivaGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                // A switched-off account always reads "Disabled",
                // even if an old build left a stale status in the
                // row (v1.1.27; the toggle also persists the status).
                SipRegistrationBadge(
                    status = if (account.isEnabled) account.status
                        else "Disabled"
                )
            }

            // Connection Details
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "${account.sipUsername}@${account.sipDomain}:${account.sipPort} (${account.transport})",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (account.callerId.isNotBlank()) {
                    Text(
                        text = "Caller ID: ${account.callerId}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (account.isEnabled && account.lastError != null) {
                    Text(
                        text = "Last error: ${account.lastError}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 11.sp
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

            // Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onTest,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Test", fontSize = 12.sp)
                    }

                    if (!account.isDefault) {
                        TextButton(
                            onClick = onSetDefault,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("Set Default", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                // Per-account ON/OFF (v1.1.27): the same Material
                // Switch as the edit screen's "Stay registered",
                // bound to the same isEnabled field. OFF unregisters
                // at once (no incoming calls on this account); ON
                // registers again. The account itself is kept.
                Switch(
                    checked = account.isEnabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag(
                        "account_enabled_switch_${account.id}"
                    )
                )

                Row {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit", modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}
