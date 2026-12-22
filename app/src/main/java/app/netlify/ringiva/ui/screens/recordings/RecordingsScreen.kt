package app.netlify.ringiva.ui.screens.recordings

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.netlify.ringiva.data.entity.CallRecordingEntity
import app.netlify.ringiva.ui.components.RingivaLogo
import app.netlify.ringiva.ui.theme.RingivaCallRed
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingsScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val recordings by viewModel.recordings.collectAsState()
    val context = LocalContext.current

    // Real pause/resume (M-36): the player is kept while paused, so
    // Play resumes from the same position instead of restarting.
    var currentPlayingId by remember { mutableStateOf<Long?>(null) }
    var isPaused by remember { mutableStateOf(false) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var recordingToDelete by remember { mutableStateOf<CallRecordingEntity?>(null) }
    val scope = rememberCoroutineScope()

    fun stopPlayer() {
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        mediaPlayer?.release()
        mediaPlayer = null
        currentPlayingId = null
        isPaused = false
    }

    DisposableEffect(Unit) {
        onDispose {
            mediaPlayer?.release()
            mediaPlayer = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Call Recordings", fontWeight = FontWeight.Bold) },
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
            if (recordings.isEmpty()) {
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
                            text = "No Call Recordings",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Record a call with the Record button during a call. Recordings you make will appear here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(recordings, key = { it.id }) { rec ->
                        val isCurrent = currentPlayingId == rec.id
                        RecordingCard(
                            recording = rec,
                            isPlaying = isCurrent && !isPaused,
                            onPlayPause = {
                                when {
                                    isCurrent && !isPaused -> {
                                        try {
                                            mediaPlayer?.pause()
                                            isPaused = true
                                        } catch (_: Exception) {
                                            stopPlayer()
                                            Toast.makeText(
                                                context,
                                                "Could not pause this recording",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                    isCurrent && isPaused -> {
                                        try {
                                            mediaPlayer?.start()
                                            isPaused = false
                                        } catch (_: Exception) {
                                            stopPlayer()
                                            Toast.makeText(
                                                context,
                                                "Could not play this recording",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                    else -> {
                                        stopPlayer()
                                        if (!File(rec.filePath).exists()) {
                                            Toast.makeText(
                                                context,
                                                "Recording file is missing",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            try {
                                                val player = MediaPlayer().apply {
                                                    setDataSource(rec.filePath)
                                                    setOnCompletionListener {
                                                        currentPlayingId = null
                                                        isPaused = false
                                                    }
                                                    setOnErrorListener { _, _, _ ->
                                                        stopPlayer()
                                                        Toast.makeText(
                                                            context,
                                                            "Could not play this recording",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                        true
                                                    }
                                                    prepare()
                                                    start()
                                                }
                                                mediaPlayer = player
                                                currentPlayingId = rec.id
                                                isPaused = false
                                            } catch (_: Exception) {
                                                stopPlayer()
                                                Toast.makeText(
                                                    context,
                                                    "Could not play this recording",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    }
                                }
                            },
                            onDelete = { recordingToDelete = rec },
                            onShare = {
                                val file = File(rec.filePath)
                                if (!file.exists()) {
                                    Toast.makeText(
                                        context,
                                        "Recording file is missing",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    try {
                                        val uri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            file
                                        )
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "audio/*"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(
                                            Intent.createChooser(shareIntent, "Share Recording")
                                        )
                                    } catch (_: Exception) {
                                        Toast.makeText(
                                            context,
                                            "Could not share this recording",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
    // M-16: deleting a recording asks first, in the same dialog
    // style as the contact-delete confirmation. The file delete runs
    // off the main thread and its real result is reported (M-36).
    recordingToDelete?.let { rec ->
        AlertDialog(
            onDismissRequest = { recordingToDelete = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = RingivaCallRed,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = { Text("Delete Recording?", fontWeight = FontWeight.Bold) },
            text = {
                Text("This recording will be permanently deleted. This action cannot be undone.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        recordingToDelete = null
                        if (currentPlayingId == rec.id) stopPlayer()
                        scope.launch {
                            val fileDeleted = withContext(Dispatchers.IO) {
                                val file = File(rec.filePath)
                                !file.exists() || file.delete()
                            }
                            if (fileDeleted) {
                                viewModel.deleteRecording(rec)
                                Toast.makeText(
                                    context,
                                    "Recording deleted",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    "Could not delete the recording file",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RingivaCallRed)
                ) {
                    Text("Delete Permanently", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { recordingToDelete = null }) {
                    Text("Cancel")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }
}

@Composable
fun RecordingCard(
    recording: CallRecordingEntity,
    isPlaying: Boolean,
    onPlayPause: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dateStr = remember(recording.timestamp) {
        SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault()).format(Date(recording.timestamp))
    }
    val durStr = remember(recording.durationMs) {
        val durSec = recording.durationMs / 1000
        String.format("%02d:%02d", durSec / 60, durSec % 60)
    }
    // Sweep (Fix 4): a recording's stored caller name may be a raw SIP
    // URI (recorded before the storage fix). Sanitise at display time:
    // unsaved -> only the +91 number once; saved -> name + number.
    val display = remember(recording) {
        app.netlify.ringiva.data.SipUriUtils.historyDisplay(recording.callerName, recording.callerNumber)
    }

    Card(
        shape = RoundedCornerShape(12.dp),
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
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                IconButton(
                    onClick = onPlayPause,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (isPlaying) RingivaCallRed else RingivaGreen)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = Color.White
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = display.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (display.number.isNotBlank()) {
                            "${display.number} • $durStr • $dateStr"
                        } else {
                            "$durStr • $dateStr"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = recordingMetaLine(recording),
                        style = MaterialTheme.typography.bodySmall,
                        color = RingivaGreen,
                        fontSize = 11.sp
                    )
                }
            }

            Row {
                IconButton(onClick = onShare) {
                    Icon(Icons.Default.Share, contentDescription = "Share", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/**
 * Third card line. Older recordings stored the generic direction
 * "Call" and account "Ringiva SIP" for every recording — those are
 * placeholders, not facts, so they are not shown as if measured.
 * Real direction/account values (when the engine records them) and
 * the real file size are shown instead.
 */
private fun recordingMetaLine(recording: CallRecordingEntity): String {
    val parts = mutableListOf<String>()
    if (recording.direction == "Incoming" || recording.direction == "Outgoing") {
        parts += recording.direction
    }
    if (recording.sipAccount.isNotBlank() && recording.sipAccount != "Ringiva SIP") {
        parts += recording.sipAccount
    }
    if (parts.isEmpty()) parts += "Call recording"
    if (recording.fileSize > 0) {
        val kb = recording.fileSize / 1024.0
        parts += if (kb >= 1024) String.format("%.1f MB", kb / 1024) else String.format("%.0f KB", kb)
    }
    return parts.joinToString(" • ")
}
