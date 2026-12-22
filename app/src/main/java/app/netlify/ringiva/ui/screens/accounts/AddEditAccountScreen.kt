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
import androidx.compose.runtime.saveable.rememberSaveable
import app.netlify.ringiva.BuildConfig
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    var isAdvancedMode by rememberSaveable { mutableStateOf(false) }

    // Form fields
    var accountName by rememberSaveable { mutableStateOf(accountToEdit?.accountName ?: "") }
    var sipUsername by rememberSaveable { mutableStateOf(accountToEdit?.sipUsername ?: "") }
    var authUsername by rememberSaveable { mutableStateOf(accountToEdit?.authUsername ?: "") }
    val screenContext = LocalContext.current
    // FIX (1.1.25, M-26): unreadable stored password surfaces as an
    // error instead of a blank field Save would overwrite.
    val storedPassword = remember(accountToEdit?.id) {
        accountToEdit?.let { viewModel.storedPasswordResult(it) }
    }
    var password by remember { mutableStateOf(storedPassword?.getOrNull() ?: "") }
    val storedPasswordUnreadable = storedPassword?.isFailure == true
    var passwordVisible by remember { mutableStateOf(false) }
    var sipDomain by rememberSaveable { mutableStateOf(accountToEdit?.sipDomain ?: "") }
    var registrar by rememberSaveable { mutableStateOf(accountToEdit?.registrar ?: "") }
    var sipServer by rememberSaveable { mutableStateOf(accountToEdit?.sipServer ?: "") }
    var sipPort by rememberSaveable { mutableStateOf(accountToEdit?.sipPort?.toString() ?: "5060") }
    // FIX (1.1.17): outbound proxy is now a visible, editable field. Before
    // this fix no UI field wrote it, so a stale proxy could steer REGISTER
    // to a dead destination while being invisible and uneditable.
    var outboundProxy by rememberSaveable { mutableStateOf(accountToEdit?.outboundProxy ?: "") }
    var displayName by rememberSaveable { mutableStateOf(accountToEdit?.displayName ?: "") }
    var callerId by rememberSaveable { mutableStateOf(accountToEdit?.callerId ?: "") }
    var transport by rememberSaveable { mutableStateOf(accountToEdit?.transport ?: "UDP") }
    var isDefault by rememberSaveable { mutableStateOf(accountToEdit?.isDefault ?: false) }
    // FIX (1.1.19): per-account "Stay registered" switch (default ON).
    // Before this fix there was no such option and Save hardcoded
    // isEnabled = true; the saved account was never registered by the
    // save path at all.
    var stayRegistered by rememberSaveable { mutableStateOf(accountToEdit?.isEnabled ?: true) }

    // Advanced fields
    var regInterval by rememberSaveable { mutableStateOf(accountToEdit?.regInterval?.toString() ?: "3600") }
    var stunServer by rememberSaveable { mutableStateOf(accountToEdit?.stunServer ?: "stun.l.google.com:19302") }
    var rport by rememberSaveable { mutableStateOf(accountToEdit?.rport ?: true) }
    var keepAlive by rememberSaveable { mutableStateOf(accountToEdit?.keepAlive ?: true) }
    var dnsSrv by rememberSaveable { mutableStateOf(accountToEdit?.dnsSrv ?: true) }
    var userAgent by rememberSaveable { mutableStateOf(accountToEdit?.userAgent ?: "Ringiva/${BuildConfig.VERSION_NAME} (Android; Samim Mandal)") }
    // v1.1.26 (M-18): ICE/TURN/SRTP/IP-version are real, wired
    // settings now. Defaults keep every existing account identical:
    // ICE off, no TURN, SRTP off, IPv4.
    var iceEnabled by rememberSaveable { mutableStateOf(accountToEdit?.iceEnabled ?: false) }
    var turnServer by rememberSaveable { mutableStateOf(accountToEdit?.turnServer ?: "") }
    var turnUsername by rememberSaveable { mutableStateOf(accountToEdit?.turnUsername ?: "") }
    val storedTurnPassword = remember(accountToEdit?.id) {
        accountToEdit?.turnPasswordEncrypted?.takeIf { it.isNotBlank() }
            ?.let { KeystoreHelper.decryptResult(it).getOrNull() } ?: ""
    }
    var turnPassword by remember { mutableStateOf(storedTurnPassword) }
    var srtpMode by rememberSaveable { mutableStateOf(accountToEdit?.srtpMode ?: "Off") }
    var ipVersion by rememberSaveable { mutableStateOf(accountToEdit?.ipVersion ?: "IPv4") }

    val isTesting by viewModel.isTestingRegistration.collectAsState()
    val testReport by viewModel.testReport.collectAsState()
    var showReportDialog by remember { mutableStateOf(false) }

    // FIX (1.1.25, M-39/M-26): Save and Test build through ONE
    // construction (hidden fields preserved, honest validation);
    // encryption failure is reported, never a silent fallback.
    fun buildFormAccount(): SipAccountEntity? {
        val encrypted = KeystoreHelper.encryptResult(password).getOrElse {
            android.widget.Toast.makeText(
                screenContext,
                "Password could not be saved securely. Account not saved.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return null
        }
        val turnEncrypted = if (turnPassword.isBlank()) {
            ""
        } else {
            KeystoreHelper.encryptResult(turnPassword).getOrElse {
                android.widget.Toast.makeText(
                    screenContext,
                    "TURN password could not be saved securely. Account not saved.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return null
            }
        }
        return when (val result = viewModel.buildAccountForm(
            accountToEdit,
            app.netlify.ringiva.data.AccountFormPolicy.FormFields(
                accountName = accountName.ifBlank { "$sipUsername@$sipDomain" },
                sipUsername = sipUsername,
                authUsername = authUsername,
                passwordEncrypted = encrypted,
                sipDomain = sipDomain,
                registrar = registrar,
                sipServer = sipServer,
                outboundProxy = outboundProxy,
                sipPortText = sipPort,
                displayName = displayName,
                callerId = callerId,
                transport = transport,
                isDefault = isDefault,
                isEnabled = stayRegistered,
                regIntervalText = regInterval,
                stunServer = stunServer,
                rport = rport,
                keepAlive = keepAlive,
                dnsSrv = dnsSrv,
                userAgent = userAgent,
                iceEnabled = iceEnabled,
                turnServer = turnServer,
                turnUsername = turnUsername,
                turnPasswordEncrypted = turnEncrypted,
                srtpMode = srtpMode,
                ipVersion = ipVersion
            )
        )) {
            is app.netlify.ringiva.data.AccountFormPolicy.Result.Success -> result.account
            is app.netlify.ringiva.data.AccountFormPolicy.Result.Error -> {
                android.widget.Toast.makeText(
                    screenContext, result.message, android.widget.Toast.LENGTH_LONG
                ).show()
                null
            }
        }
    }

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
                label = { Text("Account Name") },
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
                    // Auth username follows the SIP username until
                    // the user types a different one by hand.
                    if (authUsername.isEmpty() || authUsername == sipUsername) {
                        authUsername = it
                    }
                    sipUsername = it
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
                isError = storedPasswordUnreadable && password.isBlank(),
                supportingText = if (storedPasswordUnreadable && password.isBlank()) {
                    { Text("Saved password could not be read. Enter it again to save.") }
                } else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sip_password_input")
            )

            // SIP Domain
            OutlinedTextField(
                value = sipDomain,
                onValueChange = {
                    // Server/registrar follow the domain until the
                    // user types a different value by hand.
                    if (sipServer.isEmpty() || sipServer == sipDomain) sipServer = it
                    if (registrar.isEmpty() || registrar == sipDomain) registrar = it
                    sipDomain = it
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
                    Text("SIP Keep-Alive Pings")
                    Switch(checked = keepAlive, onCheckedChange = { keepAlive = it })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("DNS SRV Record Lookup")
                    Switch(checked = dnsSrv, onCheckedChange = { dnsSrv = it })
                }

                // v1.1.26 (M-18): ICE opt-in. Off = direct media
                // exactly as before; on = ICE candidates (STUN server
                // above is used for srflx candidates from next app
                // start).
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("ICE (NAT Traversal)")
                    Switch(checked = iceEnabled, onCheckedChange = { iceEnabled = it })
                }

                OutlinedTextField(
                    value = turnServer,
                    onValueChange = { turnServer = it },
                    label = { Text("TURN Server (optional)") },
                    placeholder = { Text("e.g. turn.provider.com:3478 — leave empty for none") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = turnUsername,
                    onValueChange = { turnUsername = it },
                    label = { Text("TURN Username (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = turnPassword,
                    onValueChange = { turnPassword = it },
                    label = { Text("TURN Password (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("SRTP Media Encryption", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        listOf("Off", "Optional", "Mandatory").forEach { mode ->
                            FilterChip(
                                selected = srtpMode == mode,
                                onClick = { srtpMode = mode },
                                label = { Text(mode) }
                            )
                        }
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("IP Version", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        listOf("IPv4", "IPv6", "Dual").forEach { v ->
                            FilterChip(
                                selected = ipVersion == v,
                                onClick = { ipVersion = v },
                                label = { Text(v) }
                            )
                        }
                    }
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
                        val tempAcc = buildFormAccount() ?: return@OutlinedButton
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
                        val acc = buildFormAccount() ?: return@Button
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
