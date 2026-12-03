package app.netlify.ringiva.ui.screens.accounts

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.data.entity.SipAccountEntity
import app.netlify.ringiva.data.security.KeystoreHelper
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditAccountScreen(
    accountToEdit: SipAccountEntity?,
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isAdvancedMode by remember { mutableStateOf(false) }

    // Form fields
    var accountName by remember { mutableStateOf(accountToEdit?.accountName ?: "") }
    var sipUsername by remember { mutableStateOf(accountToEdit?.sipUsername ?: "") }
    var authUsername by remember { mutableStateOf(accountToEdit?.authUsername ?: "") }
    var password by remember { mutableStateOf(if (accountToEdit != null) KeystoreHelper.decrypt(accountToEdit.passwordEncrypted) else "") }
    var passwordVisible by remember { mutableStateOf(false) }
    var sipDomain by remember { mutableStateOf(accountToEdit?.sipDomain ?: "") }
    var registrar by remember { mutableStateOf(accountToEdit?.registrar ?: "") }
    var sipServer by remember { mutableStateOf(accountToEdit?.sipServer ?: "") }
    var sipPort by remember { mutableStateOf(accountToEdit?.sipPort?.toString() ?: "5060") }
    // FIX (1.1.17): outbound proxy is now a visible, editable field. Before
    // this fix no UI field wrote it, so a stale proxy could steer REGISTER
    // to a dead destination while being invisible and uneditable.
    var outboundProxy by remember { mutableStateOf(accountToEdit?.outboundProxy ?: "") }
    var displayName by remember { mutableStateOf(accountToEdit?.displayName ?: "") }
    var callerId by remember { mutableStateOf(accountToEdit?.callerId ?: "") }
    var transport by remember { mutableStateOf(accountToEdit?.transport ?: "UDP") }
    var isDefault by remember { mutableStateOf(accountToEdit?.isDefault ?: false) }
    // FIX (1.1.19): per-account "Stay registered" switch (default ON).
    // Before this fix there was no such option and Save hardcoded
    // isEnabled = true; the saved account was never registered by the
    // save path at all.
    var stayRegistered by remember { mutableStateOf(accountToEdit?.isEnabled ?: true) }

    // Advanced fields
    var regInterval by remember { mutableStateOf(accountToEdit?.regInterval?.toString() ?: "3600") }
    var stunServer by remember { mutableStateOf(accountToEdit?.stunServer ?: "stun.l.google.com:19302") }
    var rport by remember { mutableStateOf(accountToEdit?.rport ?: true) }
    var keepAlive by remember { mutableStateOf(accountToEdit?.keepAlive ?: true) }
    var dnsSrv by remember { mutableStateOf(accountToEdit?.dnsSrv ?: true) }
    var userAgent by remember { mutableStateOf(accountToEdit?.userAgent ?: "Ringiva/1.0 (Android; Samim Mandal)") }

    val isTesting by viewModel.isTestingRegistration.collectAsState()
    val testReport by viewModel.testReport.collectAsState()
    var showReportDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (accountToEdit == null) "New SIP Account" else "Edit SIP Account",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { isAdvancedMode = !isAdvancedMode }
                    ) {
                        Text(if (isAdvancedMode) "Basic" else "Advanced", color = MaterialTheme.colorScheme.primary)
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
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(Modifier.height(4.dp))

            // Primary Account Name
            OutlinedTextField(
                value = accountName,
                onValueChange = { accountName = it },
                label = { Text("Account Name *") },
                placeholder = { Text("e.g. My VoIP Provider / Office PBX") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("account_name_input")
            )

            // SIP Username
            OutlinedTextField(
                value = sipUsername,
                onValueChange = {
                    sipUsername = it
                    if (authUsername.isEmpty()) authUsername = it
                },
                label = { Text("SIP Username / Extension *") },
                placeholder = { Text("e.g. 1001 or alice") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sip_username_input")
            )

            // Auth Username
            OutlinedTextField(
                value = authUsername,
                onValueChange = { authUsername = it },
                label = { Text("Authentication Username") },
                placeholder = { Text("Usually same as SIP username") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Password
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("SIP Password / Secret *") },
                singleLine = true,
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle Password"
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sip_password_input")
            )

            // SIP Domain
            OutlinedTextField(
                value = sipDomain,
                onValueChange = {
                    sipDomain = it
                    if (sipServer.isEmpty()) sipServer = it
                    if (registrar.isEmpty()) registrar = it
                },
                label = { Text("SIP Domain / Realm *") },
                placeholder = { Text("e.g. sip.provider.com or 192.168.1.100") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sip_domain_input")
            )

            // SIP Server / Registrar
            OutlinedTextField(
                value = sipServer,
                onValueChange = { sipServer = it },
                label = { Text("SIP Server / Host") },
                placeholder = { Text("e.g. pbx.company.com") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Port & Transport Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = sipPort,
                    onValueChange = { sipPort = it },
                    label = { Text("Port") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )

                // Transport Selector Chips
                Column(modifier = Modifier.weight(2f)) {
                    Text("Transport", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        listOf("UDP", "TCP", "TLS").forEach { t ->
                            FilterChip(
                                selected = transport == t,
                                onClick = { transport = t },
                                label = { Text(t, fontSize = 12.sp) }
                            )
                        }
                    }
                }
            }

            // Display Name & Caller ID
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Display Name") },
                placeholder = { Text("e.g. Samim Mandal") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = callerId,
                onValueChange = { callerId = it },
                label = { Text("Outbound Caller ID (CLI)") },
                placeholder = { Text("e.g. +15550192831") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Make Default Account Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Set as Default Account")
                Switch(checked = isDefault, onCheckedChange = { isDefault = it })
            }

            // FIX (1.1.19): "Stay registered" toggle. When ON (default),
            // this account is registered the moment it is saved and stays
            // registered automatically — app open or not, foreground or
            // background. When OFF, it is never auto-registered (manual
            // Test Registration only) and any live registration is
            // removed on save.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Stay registered")
                    Text(
                        "Keep this account registered automatically, even in the background",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = stayRegistered,
                    onCheckedChange = { stayRegistered = it },
                    modifier = Modifier.testTag("stay_registered_switch")
                )
            }

            // ADVANCED MODE OPTIONS
            if (isAdvancedMode) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    text = "Advanced SIP & NAT Parameters",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                OutlinedTextField(
                    value = regInterval,
                    onValueChange = { regInterval = it },
                    label = { Text("Registration Expiry (Seconds)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = stunServer,
                    onValueChange = { stunServer = it },
                    label = { Text("STUN Server (NAT Traversal)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // FIX (1.1.17): outbound proxy, surfaced. Empty means
                // "no proxy — register directly to the SIP server".
                OutlinedTextField(
                    value = outboundProxy,
                    onValueChange = { outboundProxy = it },
                    label = { Text("Outbound Proxy (optional)") },
                    placeholder = { Text("e.g. proxy.provider.com:5060 — leave empty for none") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = userAgent,
                    onValueChange = { userAgent = it },
                    label = { Text("Custom User-Agent Header") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Enable rport (RFC 3581)")
                    Switch(checked = rport, onCheckedChange = { rport = it })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("SIP Keep-Alive Pings (OPTIONS)")
                    Switch(checked = keepAlive, onCheckedChange = { keepAlive = it })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("DNS SRV Record Lookup")
                    Switch(checked = dnsSrv, onCheckedChange = { dnsSrv = it })
                }
            }

            Spacer(Modifier.height(8.dp))

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Test Registration Button
                OutlinedButton(
                    onClick = {
                        val tempAcc = SipAccountEntity(
                            id = accountToEdit?.id ?: 0L,
                            accountName = accountName.ifBlank { "Test SIP" },
                            sipUsername = sipUsername,
                            authUsername = authUsername.ifBlank { sipUsername },
                            passwordEncrypted = KeystoreHelper.encrypt(password),
                            sipDomain = sipDomain,
                            registrar = registrar.ifBlank { sipDomain },
                            sipServer = sipServer.ifBlank { sipDomain },
                            outboundProxy = outboundProxy,
                            sipPort = sipPort.toIntOrNull() ?: 5060,
                            transport = transport,
                            regExpiry = regInterval.toIntOrNull() ?: 3600,
                            stunServer = stunServer,
                            rport = rport,
                            keepAlive = keepAlive,
                            userAgent = userAgent
                        )
                        showReportDialog = true
                        viewModel.testAccountRegistration(tempAcc, password)
                    },
                    modifier = Modifier.weight(1f),
                    enabled = sipUsername.isNotBlank() && sipDomain.isNotBlank() && password.isNotBlank()
                ) {
                    Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Test Registration")
                }

                // Save Button
                Button(
                    onClick = {
                        val acc = SipAccountEntity(
                            id = accountToEdit?.id ?: 0L,
                            accountName = accountName.ifBlank { "$sipUsername@$sipDomain" },
                            sipUsername = sipUsername,
                            authUsername = authUsername.ifBlank { sipUsername },
                            passwordEncrypted = KeystoreHelper.encrypt(password),
                            sipDomain = sipDomain,
                            registrar = registrar.ifBlank { sipDomain },
                            sipServer = sipServer.ifBlank { sipDomain },
                            outboundProxy = outboundProxy,
                            sipPort = sipPort.toIntOrNull() ?: 5060,
                            displayName = displayName,
                            callerId = callerId,
                            transport = transport,
                            isDefault = isDefault,
                            isEnabled = stayRegistered,
                            regInterval = regInterval.toIntOrNull() ?: 3600,
                            regExpiry = regInterval.toIntOrNull() ?: 3600,
                            stunServer = stunServer,
                            rport = rport,
                            keepAlive = keepAlive,
                            dnsSrv = dnsSrv,
                            userAgent = userAgent
                        )
                        viewModel.saveAccount(acc)
                        onBack()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("save_account_button"),
                    enabled = sipUsername.isNotBlank() && sipDomain.isNotBlank() && password.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Save Account")
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showReportDialog) {
        TestRegistrationDialog(
            isLoading = isTesting,
            report = testReport,
            onDismiss = {
                showReportDialog = false
                viewModel.clearTestReport()
            }
        )
    }
}
