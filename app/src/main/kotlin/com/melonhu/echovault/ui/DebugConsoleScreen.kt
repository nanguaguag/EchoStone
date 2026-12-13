package com.melonhu.echovault.ui

import android.text.format.Formatter
import androidx.compose.ui.res.stringResource
import com.melonhu.echovault.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.StorageTier
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val segmentDate = DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DebugConsoleScreen(
    state: DiagnosticsUiState,
    onToggleGuardian: (Boolean) -> Unit,
    onToggleSpeakerAntiPollution: (Boolean) -> Unit,
    onToggleMinimalNotification: (Boolean) -> Unit,
    onToggleStealthMode: (Boolean) -> Unit,
    onRunNativeSmoke: () -> Unit,
    onRunRamFreeze: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onReview: () -> Unit,
    onDashcam: (Boolean) -> Unit,
    onFreeze: () -> Unit,
    onShred: () -> Unit,
    onRefresh: () -> Unit
) {
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                windowInsets = WindowInsets(0),
                actions = {
                    TextButton(onReview) { Text("SOS") }
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh diagnostics")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 24.dp)
        ) {
            item {
                CaptureControls(
                    state,
                    onToggleGuardian,
                    onToggleSpeakerAntiPollution,
                    onToggleMinimalNotification,
                    onToggleStealthMode
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("RAM only · up to 30 min", Modifier.weight(1f))
                            Switch(state.dashcam, onDashcam, enabled = state.pid > 0 && !state.serviceRunning)
                        }
                        Text("Stop Guardian to change mode. Saving exports the current RAM buffer.",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onFreeze, enabled = state.ramActive) {
                            Text("Save RAM audio")
                        }
                        TextButton(onClick = onShred) {
                            Text("Permanently delete last 15 min")
                        }
                    }
                }
            }
            item { NativeStats(state, onRunNativeSmoke, onRunRamFreeze) }
            item { StorageSummary(state) }
            items(state.vault.recentSegments, key = { it.segmentUuid }) { SegmentCard(it) }
            item { PrivilegeAudit(state, onRequestPermissions, onOpenUsageAccess) }
            if (state.events.isNotEmpty()) {
                item { Text("Runtime events", style = MaterialTheme.typography.titleMedium) }
                items(state.events, key = { it.id }) { event ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(event.timestampText, style = MaterialTheme.typography.labelMedium)
                            Text("${event.source} · ${event.message}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CaptureControls(
    state: DiagnosticsUiState,
    onToggleGuardian: (Boolean) -> Unit,
    onToggleSpeakerAntiPollution: (Boolean) -> Unit,
    onToggleMinimalNotification: (Boolean) -> Unit,
    onToggleStealthMode: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Ambient Guardian", style = MaterialTheme.typography.titleMedium)
                    Text(guardianStatusLabel(state), style = MaterialTheme.typography.headlineSmall)
                }
                Switch(
                    checked = state.serviceRunning || state.guardianArmed,
                    onCheckedChange = onToggleGuardian,
                    enabled = state.pid > 0,
                    modifier = Modifier.semantics { contentDescription = "Ambient Guardian" }
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.18f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Speaker anti-pollution", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(
                    checked = state.speakerAntiPollutionEnabled,
                    onCheckedChange = onToggleSpeakerAntiPollution,
                    modifier = Modifier.semantics { contentDescription = "Speaker anti-pollution" }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Minimal notification", style = MaterialTheme.typography.bodyMedium)
                    Text("IMPORTANCE_MIN · collapsed, silent, no badge", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = state.minimalNotification,
                    onCheckedChange = onToggleMinimalNotification,
                    enabled = state.pid > 0,
                    modifier = Modifier.semantics { contentDescription = "Minimal notification" }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Stealth mic indicator", style = MaterialTheme.typography.bodyMedium)
                    Text("Hide only EchoVault mic dot via LSPosed", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = state.stealthMode,
                    onCheckedChange = onToggleStealthMode,
                    enabled = state.pid > 0,
                    modifier = Modifier.semantics { contentDescription = "Stealth mic indicator" }
                )
            }
        }
    }
}

@Composable
private fun NativeStats(state: DiagnosticsUiState, onOpusWrite: () -> Unit, onRamFreeze: () -> Unit) {
    val context = LocalContext.current
    DiagnosticCard("Native DSP") {
        val stats = state.nativeMetrics
        LabelValue("JNI", if (state.nativeLoaded) "Ready" else "Standby")
        LabelValue("Processed frames", stats.framesProcessed.toString())
        LabelValue("Gated frames", stats.framesGated.toString())
        LabelValue("Encoded frames", stats.framesEncoded.toString())
        LabelValue("Encoded audio", Formatter.formatFileSize(context, stats.bytesEncoded))
        LabelValue("Segments sealed", stats.segmentsWritten.toString())
        HorizontalDivider()
        FilledTonalButton(
            onClick = onOpusWrite,
            enabled = !state.nativeCheckRunning,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Test Opus write") }
        FilledTonalButton(
            onClick = onRamFreeze,
            enabled = !state.nativeCheckRunning,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Test RAM freeze") }
        if (state.nativeCheckRunning) {
            Text("Running native check", style = MaterialTheme.typography.bodyMedium)
        } else {
            state.nativeCheckResult?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun StorageSummary(state: DiagnosticsUiState) {
    val context = LocalContext.current
    val vault = state.vault
    val unlocked = state.privileges.storageTier == StorageTier.CE_HOT_VAULT
    DiagnosticCard(if (unlocked) "Audio vault" else "Device staging") {
        if (vault.available) {
            LabelValue("Segments", vault.segments.toString())
            LabelValue("Audio size", Formatter.formatFileSize(context, vault.bytes))
            if (vault.recentSegments.isEmpty()) {
                Text(if (unlocked) "No indexed segments yet" else "The index opens after unlock")
            }
        } else {
            Text("Vault metrics unavailable")
        }
    }
}

@Composable
private fun SegmentCard(segment: SegmentRecord) {
    val source = when (segment.sourceType) {
        "amb" -> "Ambient"
        "call" -> "Cellular call"
        else -> segment.sourceType
    }
    val time = segmentDate.format(Instant.ofEpochMilli(segment.startEpochMs))
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("$source · $time", style = MaterialTheme.typography.titleMedium)
            LabelValue("Duration", durationLabel(segment.durationMs))
            segment.peerDisplayRedacted?.let { LabelValue("Peer", it) }
            segment.foregroundAppPkg?.let { LabelValue("Foreground app", it) }
            segment.btDeviceName?.let { LabelValue("Bluetooth", it) }
            segment.wifiSsid?.let { LabelValue("Wi-Fi", it) }
            segment.cellId?.let { LabelValue("Cell", it) }
        }
    }
}

@Composable
private fun PrivilegeAudit(state: DiagnosticsUiState, requestPermissions: () -> Unit, usageAccess: () -> Unit) {
    val privileges = state.privileges
    DiagnosticCard("Privilege audit") {
        LabelValue("Install", if (privileges.systemInstall) "System app" else "User app")
        LabelValue("Microphone", grantLabel(privileges.recordAudioGranted))
        LabelValue("Call audio output", grantLabel(privileges.captureAudioOutputGranted))
        LabelValue("Telecom control", grantLabel(privileges.controlInCallGranted))
        LabelValue("Background FGS boot", grantLabel(privileges.privilegedBgFgsGranted))
        LabelValue("Notifications", grantLabel(privileges.notificationsGranted))
        LabelValue("Usage access", grantLabel(privileges.usageAccessGranted))
        LabelValue("LITTLE cores", when (state.littleCoresPinned) {
            true -> "Pinned"
            false -> "Default affinity"
            null -> "Idle"
        })
        LabelValue("Guardian PID", state.pid.takeIf { it > 0 }?.toString() ?: "Disconnected")
        LabelValue("Ambient microphone", if (state.mic) "Open" else "Closed")
        LabelValue("Doze exemption", if (state.dozeExempt) "Granted" else "Default")
        LabelValue("System hook", state.bridgeApiVersion?.let { "API $it" } ?: "Awaiting heartbeat")
        if (!privileges.recordAudioGranted || !privileges.notificationsGranted) {
            TextButton(onClick = requestPermissions) { Text("Grant runtime permissions") }
        }
        if (!privileges.usageAccessGranted) {
            TextButton(onClick = usageAccess) { Text("Open usage access settings") }
        }
    }
}

@Composable
private fun DiagnosticCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun LabelValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

private fun grantLabel(granted: Boolean) = if (granted) "Granted" else "Unavailable"

private fun durationLabel(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    return when {
        seconds >= 60 -> "${seconds / 60}m ${seconds % 60}s"
        seconds > 0 -> "${seconds}s"
        else -> "${milliseconds}ms"
    }
}

private fun guardianStatusLabel(state: DiagnosticsUiState): String = when {
    state.serviceRunning -> modeLabel(state.activeMode)
    state.guardianArmed && !state.privileges.recordAudioGranted -> "Armed · Microphone required"
    state.guardianArmed -> "Armed · Service stopped"
    else -> modeLabel(state.activeMode)
}

private fun modeLabel(mode: CaptureSourceMode): String = when (mode) {
    CaptureSourceMode.IDLE -> "Idle"
    CaptureSourceMode.AMBIENT_GUARDIAN -> "Capturing ambient audio"
    CaptureSourceMode.MEDIA_PLAYBACK_SUPPRESSED -> "Paused for speaker media"
    CaptureSourceMode.EXTERNAL_APP_BACKOFF -> "Yielding to another app"
    CaptureSourceMode.VOIP_BYPASS -> "VoIP active"
    CaptureSourceMode.CELLULAR_VOICE_CALL -> "Cellular call active"
}
