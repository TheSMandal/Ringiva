package app.netlify.ringiva.ui.screens.settings

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.audio.BUILTIN_RINGTONES
import app.netlify.ringiva.audio.RingtonePlayer
import app.netlify.ringiva.audio.builtinRingtoneUri
import app.netlify.ringiva.audio.copyCustomRingtone
import app.netlify.ringiva.audio.resolveRingtoneUri
import app.netlify.ringiva.audio.ringtoneDisplayName
import app.netlify.ringiva.audio.ringtoneSourceLabel
import app.netlify.ringiva.data.preferences.RingtoneConfig
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.theme.SteelBorder
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RingtoneSettingsScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val config by viewModel.preferences.ringtoneConfig.collectAsState()
    val scope = rememberCoroutineScope()

    // Preview player — separate from the service's player; no vibration
    // while previewing, and stopped when this screen goes away.
    val previewPlayer = remember { RingtonePlayer(context.applicationContext) }
    var previewingKey by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        onDispose { previewPlayer.stopRinging() }
    }

    fun select(
        source: String,
        builtinId: String = config.builtinId,
        phoneUri: String? = config.phoneUri,
        customName: String? = config.customName,
        customPath: String? = config.customPath
    ) {
        viewModel.updateRingtoneConfig(
            RingtoneConfig(
                source = source,
                builtinId = builtinId,
                phoneUri = phoneUri,
                customName = customName,
                customPath = customPath
            )
        )
    }

    fun playPreview(key: String, uri: Uri?) {
        if (uri == null) return
        if (previewingKey == key) {
            previewPlayer.stopRinging()
            previewingKey = null
        } else {
            // The player reports WHY nothing is heard instead of
            // failing silently (v1.1.9): a muted ring volume or
            // silent mode gets a one-line hint; a broken file gets
            // a plain failure toast. Only mark it previewing when
            // playback actually started.
            when (previewPlayer.startRinging(uri.toString(), withVibration = false)) {
                null -> previewingKey = key
                RingtonePlayer.PlayError.VOLUME_MUTED, RingtonePlayer.PlayError.SILENT_MODE ->
                    Toast.makeText(
                        context,
                        "Ring volume is off — raise the ring volume to hear the preview",
                        Toast.LENGTH_LONG
                    ).show()
                else ->
                    Toast.makeText(context, "Could not play this ringtone", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Phone's system ringtone picker — the phone's own default sounds.
    // SHOW_SILENT lets the user pick Silent from the same picker.
    val phonePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val picked: Uri? = result.data?.let { intent ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(
                    RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java
                )
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
        }
        when {
            picked == null -> select("silent")
            picked == RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE) ->
                select("default")
            else -> select("phone", phoneUri = picked.toString())
        }
    }

    fun launchPhonePicker() {
        val existing = when (config.source) {
            "phone" -> config.phoneUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
            else -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        }
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Choose incoming call sound")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            existing?.let { putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, it) }
        }
        phonePickerLauncher.launch(intent)
    }

    // Custom audio file — picked from the phone, then copied into the
    // app's own storage so it keeps playing after a reboot (a bare
    // picker URI would break once its permission lapses).
    var copyingCustom by remember { mutableStateOf(false) }
    val customPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        copyingCustom = true
        scope.launch {
            val copied = copyCustomRingtone(context, uri)
            copyingCustom = false
            if (copied != null) {
                select("custom", customName = copied.first, customPath = copied.second)
            } else {
                Toast.makeText(
                    context,
                    "Could not use this audio file as a ringtone",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ringtone", fontWeight = FontWeight.Bold) },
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
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SettingsIconCircle(icon = Icons.Default.MusicNote)
                    Column {
                        Text(
                            text = "Incoming Call Sound",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Choose what plays when a call comes in — a built-in tone, one of your phone's sounds, or your own audio file.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Current selection — always shows the sound's name and
            // which source it came from, with a Play/preview control.
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SettingsIconCircle(icon = Icons.Default.PlayCircleFilled)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ringtoneDisplayName(context, config),
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "Source: ${ringtoneSourceLabel(config.source)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val currentUri = resolveRingtoneUri(context, config)
                    if (currentUri != null) {
                        val key = "current"
                        IconButton(onClick = { playPreview(key, currentUri) }) {
                            Icon(
                                imageVector = if (previewingKey == key) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = if (previewingKey == key) "Stop preview" else "Play preview",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Phone default + system picker
            SectionHeader("PHONE'S DEFAULT SOUNDS")
            RingtoneOptionCard(
                title = "Phone default ringtone",
                subtitle = "The same sound your phone uses for normal calls",
                icon = Icons.Default.PhoneAndroid,
                selected = config.source == "default",
                previewUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                previewKey = "default",
                previewingKey = previewingKey,
                onPreview = ::playPreview,
                onSelect = { select("default") }
            )
            RingtoneOptionCard(
                title = "Choose from phone sounds…",
                subtitle = if (config.source == "phone") {
                    "Picked: ${ringtoneDisplayName(context, config)}"
                } else {
                    "Open your phone's ringtone list and pick one"
                },
                icon = Icons.Default.LibraryMusic,
                selected = config.source == "phone",
                previewUri = if (config.source == "phone") {
                    config.phoneUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
                } else null,
                previewKey = "phone",
                previewingKey = previewingKey,
                onPreview = ::playPreview,
                onSelect = { launchPhonePicker() }
            )

            // Built-in ringtones
            SectionHeader("BUILT-IN RINGTONES")
            BUILTIN_RINGTONES.forEach { tone ->
                val uri = builtinRingtoneUri(context, tone.id)
                RingtoneOptionCard(
                    title = tone.name,
                    subtitle = "Built into Ringiva",
                    icon = Icons.Default.MusicNote,
                    selected = config.source == "builtin" && config.builtinId == tone.id,
                    previewUri = uri,
                    previewKey = "builtin:${tone.id}",
                    previewingKey = previewingKey,
                    onPreview = ::playPreview,
                    onSelect = { select("builtin", builtinId = tone.id) }
                )
            }

            // Custom ringtone
            SectionHeader("CUSTOM RINGTONE")
            RingtoneOptionCard(
                title = if (copyingCustom) "Copying file…" else "Choose an audio file…",
                subtitle = if (config.source == "custom") {
                    "Your file: ${config.customName ?: "Custom ringtone"} — saved in the app, plays after reboot"
                } else {
                    "Pick any audio file from your phone as your ringtone"
                },
                icon = Icons.Default.AudioFile,
                selected = config.source == "custom",
                previewUri = if (config.source == "custom") resolveRingtoneUri(context, config) else null,
                previewKey = "custom",
                previewingKey = previewingKey,
                onPreview = ::playPreview,
                onSelect = { customPickerLauncher.launch(arrayOf("audio/*")) }
            )
            if (config.source == "custom" && config.customPath != null) {
                OutlinedButton(
                    onClick = {
                        // Delete the copied file too — clearing only
                        // the preference left it orphaned (m-01).
                        val pathToDelete = config.customPath
                        select("default", customName = null, customPath = null)
                        if (pathToDelete != null) {
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) {
                                    val file = File(pathToDelete)
                                    !file.exists() || file.delete()
                                }
                                if (!deleted) {
                                    Toast.makeText(
                                        context,
                                        "Custom ringtone removed, but its file could not be deleted",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Remove custom ringtone")
                }
            }

            // Silent
            SectionHeader("SILENT")
            RingtoneOptionCard(
                title = "Silent",
                subtitle = "No sound when a call comes in (the phone still vibrates)",
                icon = Icons.Default.VolumeOff,
                selected = config.source == "silent",
                previewUri = null,
                previewKey = "silent",
                previewingKey = previewingKey,
                onPreview = ::playPreview,
                onSelect = { select("silent") }
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp)
    )
}

@Composable
private fun RingtoneOptionCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    previewUri: Uri?,
    previewKey: String,
    previewingKey: String?,
    onPreview: (String, Uri?) -> Unit,
    onSelect: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, SteelBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSelect() }
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsIconCircle(icon = icon)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (previewUri != null) {
                IconButton(onClick = { onPreview(previewKey, previewUri) }) {
                    Icon(
                        imageVector = if (previewingKey == previewKey) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = if (previewingKey == previewKey) "Stop preview" else "Play preview",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            RadioButton(
                selected = selected,
                onClick = onSelect
            )
        }
    }
}
