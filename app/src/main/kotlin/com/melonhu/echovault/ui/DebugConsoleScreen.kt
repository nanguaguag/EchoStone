package com.melonhu.echovault.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.audio.DiagnosticEvent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugConsoleScreen(
    state: DiagnosticsUiState,
    onToggleGuardian: (Boolean) -> Unit,
    onToggleSpeakerAntiPollution: (Boolean) -> Unit,
    onRunNativeSmoke: () -> Unit,
    onRequestPermissions: () -> Unit,
    onRefresh: () -> Unit
) {
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "EchoVault",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "V1 Acoustic Core Shell",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh diagnostics"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(4.dp))
                GuardianControlCard(
                    state = state,
                    onToggleGuardian = onToggleGuardian,
                    onRunNativeSmoke = onRunNativeSmoke
                )
            }

            item {
                PrivilegeDiagnosticsCard(
                    state = state,
                    onRequestPermissions = onRequestPermissions
                )
            }

            item {
                PolicyAndFuturePortsCard(
                    state = state,
                    onToggleSpeakerAntiPollution = onToggleSpeakerAntiPollution
                )
            }

            item {
                Text(
                    text = "Redacted Event Feed",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (state.events.isEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No runtime events recorded yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(state.events) { event ->
                    EventRow(event = event)
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun GuardianControlCard(
    state: DiagnosticsUiState,
    onToggleGuardian: (Boolean) -> Unit,
    onRunNativeSmoke: () -> Unit
) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "24h Acoustic Guardian",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Mode: ${modeLabel(state.activeMode)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = state.serviceRunning,
                    onCheckedChange = onToggleGuardian
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = {},
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.GraphicEq,
                            contentDescription = null
                        )
                    },
                    label = {
                        Text(
                            text = if (state.nativeLoaded) "JNI Ready" else "JNI Standby",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                )
                AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            text = "Tier: ${state.privileges.storageTier.name}",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                )
            }

            FilledTonalButton(
                onClick = onRunNativeSmoke,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Run C++20 JNI Smoke Test")
            }
        }
    }
}

@Composable
private fun PrivilegeDiagnosticsCard(
    state: DiagnosticsUiState,
    onRequestPermissions: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "Privileges & Native Status",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            StatusLine("RECORD_AUDIO", state.privileges.recordAudioGranted)
            StatusLine("CAPTURE_AUDIO_OUTPUT (priv-app)", state.privileges.captureAudioOutputGranted)
            StatusLine("CONTROL_INCALL_EXPERIENCE", state.privileges.controlInCallGranted)
            StatusLine("POST_NOTIFICATIONS", state.privileges.notificationsGranted)
            StatusLine("LITTLE Core Affinity", state.littleCoresPinned == true)

            if (!state.privileges.recordAudioGranted || !state.privileges.notificationsGranted) {
                Spacer(modifier = Modifier.height(4.dp))
                FilledTonalButton(
                    onClick = onRequestPermissions,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Mic,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Text("Grant Runtime Permissions")
                }
            }
        }
    }
}

@Composable
private fun PolicyAndFuturePortsCard(
    state: DiagnosticsUiState,
    onToggleSpeakerAntiPollution: (Boolean) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Speaker Anti-Pollution",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Pause ambient capture when speaker media plays without headset",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = state.speakerAntiPollutionEnabled,
                    onCheckedChange = onToggleSpeakerAntiPollution
                )
            }

            HorizontalDivider()

            Text(
                text = "V2/V3 Ports (Interface-Only in V1): SenseVoice ASR, Silero VAD, SQLCipher, age Cold Backup",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StatusLine(label: String, ok: Boolean) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = if (ok) "GRANTED" else "PENDING",
            style = MaterialTheme.typography.labelMedium,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun EventRow(event: DiagnosticEvent) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.small,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = event.timestampText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "[${event.source}] ${event.message}",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

private fun modeLabel(mode: CaptureSourceMode): String = when (mode) {
    CaptureSourceMode.IDLE -> "Idle"
    CaptureSourceMode.AMBIENT_GUARDIAN -> "Ambient Guardian"
    CaptureSourceMode.MEDIA_PLAYBACK_SUPPRESSED -> "Paused (Speaker Media)"
    CaptureSourceMode.EXTERNAL_APP_BACKOFF -> "Yielded (External Mic)"
    CaptureSourceMode.VOIP_BYPASS -> "VoIP Bypass (V3)"
    CaptureSourceMode.CELLULAR_VOICE_CALL -> "Cellular VOICE_CALL"
}
