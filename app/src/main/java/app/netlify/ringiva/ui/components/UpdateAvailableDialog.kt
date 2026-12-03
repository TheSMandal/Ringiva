package app.netlify.ringiva.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.netlify.ringiva.ui.theme.RingivaGreen
import app.netlify.ringiva.ui.viewmodel.UpdateDownloadState
import app.netlify.ringiva.update.UpdatePrompt

/**
 * In-app updater popup (1.1.18) — layout exactly as the user approved
 * from the preview (2026-12-03): centered small dialog, download icon,
 * "New update available" title, green version line, "What's new" short
 * changelog box, Cancel (muted/ghost) + Update (green filled) buttons.
 *
 * THEME-ADAPTIVE (the approval's one condition): every colour comes
 * from the app's Material3 theme (colorScheme surface / onSurface /
 * onSurfaceVariant / surfaceVariant / outline) plus the app's own
 * RingivaGreen accent — NOTHING is hardcoded to the preview's dark
 * colours. Dark mode on -> the popup looks dark; light mode on -> it
 * looks light, automatically.
 *
 * Behaviour: exactly two options, Update and Cancel. Cancel only
 * dismisses this showing — the check runs again next launch, so the
 * popup comes back until the app is updated.
 */
@Composable
fun UpdateAvailableDialog(
    prompt: UpdatePrompt,
    downloadState: UpdateDownloadState,
    onUpdate: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val downloading = downloadState is UpdateDownloadState.Downloading
    val failed = downloadState is UpdateDownloadState.Failed
    val progress = (downloadState as? UpdateDownloadState.Downloading)?.progress
    val changelogLines = prompt.changelog.lines().filter { it.isNotBlank() }

    Dialog(onDismissRequest = { if (!downloading) onCancel() }) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 22.dp)
            ) {
                // Green download icon in a soft green circle.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(RingivaGreen.copy(alpha = 0.14f))
                ) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        tint = RingivaGreen,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Spacer(Modifier.height(12.dp))

                Text(
                    text = "New update available",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(4.dp))

                Text(
                    text = "Ringiva ${prompt.versionName}",
                    color = RingivaGreen,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )

                if (changelogLines.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Text(
                                text = "WHAT'S NEW",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.4.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            changelogLines.forEach { line ->
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    modifier = Modifier.padding(bottom = 6.dp)
                                ) {
                                    Text(
                                        text = "•",
                                        color = RingivaGreen,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = line,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        modifier = Modifier.padding(start = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (downloading) {
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = { progress ?: 0f },
                        color = RingivaGreen,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Downloading… " + ((progress ?: 0f) * 100).toInt() + "%",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                }

                if (failed) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Couldn't download. Check your connection and try again.",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text(
                            text = "Cancel",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Button(
                        onClick = onUpdate,
                        enabled = !downloading,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RingivaGreen,
                            contentColor = Color.White,
                            disabledContainerColor = RingivaGreen.copy(alpha = 0.5f),
                            disabledContentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text(
                            text = "Update",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
