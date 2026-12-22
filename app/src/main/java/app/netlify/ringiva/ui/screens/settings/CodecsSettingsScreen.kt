package app.netlify.ringiva.ui.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material3.*
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.sip.SipCodec
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodecsSettingsScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val codecs by viewModel.codecs.collectAsState()
    val context = LocalContext.current

    // M-08: until the engine answers, the ViewModel list is the static
    // catalogue — which includes Opus/AMR, codecs this build does not
    // contain. Never show those as toggles: filter to the codecs the
    // engine can really offer, in real priority order, and show an
    // honest loading state while only the placeholder list exists.
    val priorityOrder = listOf("g722", "pcma", "pcmu", "g729", "ilbc", "gsm")
    val engineCodecs = codecs
        .filter { it.id in priorityOrder }
        .sortedBy { priorityOrder.indexOf(it.id) }
    val isPlaceholderList = codecs.any { it.id == "opus" || it.id == "amr" }
    var loadTimedOut by remember { mutableStateOf(false) }
    LaunchedEffect(isPlaceholderList) {
        if (isPlaceholderList) {
            loadTimedOut = false
            delay(12_000)
            loadTimedOut = true
        } else {
            loadTimedOut = false
        }
    }
    val enabledCount = engineCodecs.count { it.isEnabled }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SIP Audio Codecs", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
            Text(
                text = "Codecs are listed in priority order — the first enabled codec is offered first. At least one codec must stay on.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            if (isPlaceholderList || engineCodecs.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (loadTimedOut) {
                        Text(
                            text = "Codecs unavailable",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "The SIP engine has not reported its codecs yet. Try again in a moment.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)
                        )
                        Button(
                            onClick = {
                                loadTimedOut = false
                                viewModel.refreshCodecsFromEngine()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Text("Try Again")
                        }
                    } else {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Loading codecs from the SIP engine...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 16.dp)
                        )
                    }
                }
            } else {
                val enabledIds = engineCodecs.filter { it.isEnabled }.map { it.id }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(engineCodecs, key = { it.id }) { codec ->
                        CodecCard(
                            codec = codec,
                            priorityPosition = if (codec.isEnabled) enabledIds.indexOf(codec.id) + 1 else null,
                            onToggle = {
                                if (codec.isEnabled && enabledCount <= 1) {
                                    Toast.makeText(
                                        context,
                                        "At least one codec must stay on",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    viewModel.toggleCodec(codec.id)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CodecCard(
    codec: SipCodec,
    priorityPosition: Int?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SteelBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // FIX 4: the codec row had no icon slot — a real Audiotrack
            // icon in the standard 40dp circle.
            SettingsIconCircle(icon = Icons.Default.Audiotrack)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = codec.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Text(
                            text = "${codec.clockRate} Hz",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = RingivaGreen,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Text(
                    text = (if (priorityPosition != null) "Priority $priorityPosition • " else "Off • ") +
                        "${codec.bitrateKbps} • RTP Payload ${codec.rtpPayloadType}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = codec.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    fontSize = 11.sp
                )
            }

            Switch(
                checked = codec.isEnabled,
                onCheckedChange = { onToggle() }
            )
        }
    }
}
