package app.netlify.ringiva.ui.screens.dnd

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.ringiva.ui.components.SettingsIconCircle
import app.netlify.ringiva.ui.viewmodel.RingivaViewModel
import androidx.compose.foundation.BorderStroke
import app.netlify.ringiva.ui.theme.SteelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DndSettingsScreen(
    viewModel: RingivaViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dndConfig by viewModel.dndConfig.collectAsState()
    var currentConfig by remember(dndConfig) { mutableStateOf(dndConfig) }
    // Which time the picker is editing: true = start, false = end.
    var pickingStart by remember { mutableStateOf<Boolean?>(null) }

    fun applyConfig(updated: app.netlify.ringiva.data.preferences.DndConfig) {
        currentConfig = updated
        viewModel.preferences.updateDndConfig(updated)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Do Not Disturb (DND)", fontWeight = FontWeight.Bold) },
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Master Toggle Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // FIX 4: the master toggle's bare icon is wrapped
                        // in the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.DoNotDisturbOn)
                        Column {
                            Text(
                                text = "Do Not Disturb Mode",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = when {
                                !currentConfig.isEnabled -> "Calls will ring normally"
                                currentConfig.rejectCalls -> "DND is on — calls are rejected as busy"
                                !currentConfig.silenceRingtone && !currentConfig.silenceVibration ->
                                    "DND is on — calls still ring and vibrate, but no pop-up is shown"
                                currentConfig.scheduled -> "DND is on — silencing follows the schedule below"
                                else -> "DND is actively silencing calls"
                            },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Switch(
                        checked = currentConfig.isEnabled,
                        onCheckedChange = {
                            val updated = currentConfig.copy(isEnabled = it)
                            currentConfig = updated
                            viewModel.preferences.updateDndConfig(updated)
                        }
                    )
                }
            }

            // Schedule (M-10): the engine already honours
            // scheduled/start/end incl. overnight windows; this card
            // is the missing control, in the same row style.
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Schedule",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsIconCircle(icon = Icons.Default.Schedule)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Use Schedule", fontSize = 14.sp)
                            Text(
                                "Silence only between the start and end times. Applies only while Do Not Disturb is on.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = currentConfig.scheduled,
                            onCheckedChange = { applyConfig(currentConfig.copy(scheduled = it)) }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { pickingStart = true },
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsIconCircle(icon = Icons.Default.Schedule)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Start Time", fontSize = 14.sp)
                            Text(
                                formatDndTime(currentConfig.startHour, currentConfig.startMinute),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { pickingStart = false },
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsIconCircle(icon = Icons.Default.Schedule)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("End Time", fontSize = 14.sp)
                            Text(
                                formatDndTime(currentConfig.endHour, currentConfig.endMinute),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text(
                        text = when {
                            currentConfig.startHour == currentConfig.endHour &&
                                currentConfig.startMinute == currentConfig.endMinute ->
                                "Start and end are the same — DND stays on all day."
                            (currentConfig.startHour * 60 + currentConfig.startMinute) >
                                (currentConfig.endHour * 60 + currentConfig.endMinute) ->
                                "Overnight schedule: silences from ${formatDndTime(currentConfig.startHour, currentConfig.startMinute)} until ${formatDndTime(currentConfig.endHour, currentConfig.endMinute)} next morning."
                            else ->
                                "Silences from ${formatDndTime(currentConfig.startHour, currentConfig.startMinute)} to ${formatDndTime(currentConfig.endHour, currentConfig.endMinute)}."
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Exceptions & Rule Configs
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, SteelBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Behavior & Silence Options",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // FIX 4: this row had no icon slot — VolumeOff in
                        // the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.VolumeOff)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Silence Ringtone", fontSize = 14.sp)
                            Text("Mutes audible ringer while DND is active", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = currentConfig.silenceRingtone,
                            onCheckedChange = {
                                val updated = currentConfig.copy(silenceRingtone = it)
                                currentConfig = updated
                                viewModel.preferences.updateDndConfig(updated)
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // FIX 4: this row had no icon slot — Vibration in
                        // the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.Vibration)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Silence Vibration", fontSize = 14.sp)
                            Text("Suppresses haptic motor when incoming calls arrive", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = currentConfig.silenceVibration,
                            onCheckedChange = {
                                val updated = currentConfig.copy(silenceVibration = it)
                                currentConfig = updated
                                viewModel.preferences.updateDndConfig(updated)
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // FIX 4: this row had no icon slot — Star in the
                        // standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.Star)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Allow Favorite Contacts", fontSize = 14.sp)
                            Text("Calls from starred contacts bypass DND silence", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = currentConfig.allowFavorites,
                            onCheckedChange = {
                                val updated = currentConfig.copy(allowFavorites = it)
                                currentConfig = updated
                                viewModel.preferences.updateDndConfig(updated)
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // FIX 4: this row had no icon slot — CallEnd in
                        // the standard 40dp circle.
                        SettingsIconCircle(icon = Icons.Default.CallEnd)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Directly Reject (Busy Here 486)", fontSize = 14.sp)
                            Text("Off: calls arrive silently like the phone's DND — no ring, no pop-up, unanswered shows as Missed. On: caller hears busy.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = currentConfig.rejectCalls,
                            onCheckedChange = {
                                val updated = currentConfig.copy(rejectCalls = it)
                                currentConfig = updated
                                viewModel.preferences.updateDndConfig(updated)
                            }
                        )
                    }
                }
            }
        }
    }

    // Start/end time picker, in the app's existing dialog style.
    pickingStart?.let { isStart ->
        val timeState = rememberTimePickerState(
            initialHour = if (isStart) currentConfig.startHour else currentConfig.endHour,
            initialMinute = if (isStart) currentConfig.startMinute else currentConfig.endMinute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { pickingStart = null },
            title = {
                Text(
                    text = if (isStart) "DND Start Time" else "DND End Time",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                TimePicker(state = timeState)
            },
            confirmButton = {
                Button(
                    onClick = {
                        applyConfig(
                            if (isStart) {
                                currentConfig.copy(
                                    startHour = timeState.hour,
                                    startMinute = timeState.minute
                                )
                            } else {
                                currentConfig.copy(
                                    endHour = timeState.hour,
                                    endMinute = timeState.minute
                                )
                            }
                        )
                        pickingStart = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Set")
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingStart = null }) {
                    Text("Cancel")
                }
            },
            shape = RoundedCornerShape(16.dp)
        )
    }
}

private fun formatDndTime(hour: Int, minute: Int): String {
    val h12 = when {
        hour == 0 -> 12
        hour > 12 -> hour - 12
        else -> hour
    }
    val amPm = if (hour < 12) "AM" else "PM"
    return String.format("%d:%02d %s", h12, minute, amPm)
}
