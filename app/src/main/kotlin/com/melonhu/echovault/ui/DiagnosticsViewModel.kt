package com.melonhu.echovault.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.audio.DiagnosticEvent
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import com.melonhu.echovault.boot.RecordingStartPolicy
import com.melonhu.echovault.service.EchoKeepAliveService
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class PrivilegeSnapshot(
    val recordAudioGranted: Boolean = false,
    val captureAudioOutputGranted: Boolean = false,
    val controlInCallGranted: Boolean = false,
    val notificationsGranted: Boolean = true,
    val storageTier: StorageTier = StorageTier.DE_STAGING
)

data class DiagnosticsUiState(
    val serviceRunning: Boolean = false,
    val activeMode: CaptureSourceMode = CaptureSourceMode.IDLE,
    val speakerAntiPollutionEnabled: Boolean = true,
    val nativeLoaded: Boolean = false,
    val littleCoresPinned: Boolean? = null,
    val privileges: PrivilegeSnapshot = PrivilegeSnapshot(),
    val events: List<DiagnosticEvent> = emptyList()
)

class DiagnosticsViewModel(application: Application) : AndroidViewModel(application) {

    private val privilegeFlow = MutableStateFlow(PrivilegeSnapshot())

    val uiState: StateFlow<DiagnosticsUiState> = combine(
        EchoRuntimeCoordinator.serviceRunning,
        EchoRuntimeCoordinator.arbitrator.activeMode,
        EchoRuntimeCoordinator.arbitrator.signals,
        EchoRuntimeCoordinator.nativeLoaded,
        EchoRuntimeCoordinator.littleCoresPinned,
        EchoRuntimeCoordinator.events,
        privilegeFlow
    ) { values ->
        val running = values[0] as Boolean
        val mode = values[1] as CaptureSourceMode
        val signals = values[2] as com.melonhu.echovault.audio.ArbitrationSignals
        val nativeOk = values[3] as Boolean
        val pinned = values[4] as Boolean?
        @Suppress("UNCHECKED_CAST")
        val events = values[5] as List<DiagnosticEvent>
        val privs = values[6] as PrivilegeSnapshot

        DiagnosticsUiState(
            serviceRunning = running,
            activeMode = mode,
            speakerAntiPollutionEnabled = signals.speakerAntiPollutionEnabled,
            nativeLoaded = nativeOk,
            littleCoresPinned = pinned,
            privileges = privs,
            events = events
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DiagnosticsUiState()
    )

    init {
        refreshDiagnostics()
    }

    fun refreshDiagnostics() {
        viewModelScope.launch(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            val tier = StorageTierManager.create(ctx).currentTier()
            val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                hasPermission(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                true
            }
            privilegeFlow.value = PrivilegeSnapshot(
                recordAudioGranted = hasPermission(Manifest.permission.RECORD_AUDIO),
                captureAudioOutputGranted = hasPermission("android.permission.CAPTURE_AUDIO_OUTPUT"),
                controlInCallGranted = hasPermission("android.permission.CONTROL_INCALL_EXPERIENCE"),
                notificationsGranted = notifGranted,
                storageTier = tier
            )
        }
    }

    fun setGuardianEnabled(enabled: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            RecordingStartPolicy.setGuardianArmedInDePrefs(ctx, enabled)
            if (enabled) {
                val started = RecordingStartPolicy.startGuardian(ctx)
                EchoRuntimeCoordinator.recordEvent(
                    "UI", if (started) "Guardian service start requested" else "Guardian start unavailable"
                )
            } else {
                ctx.stopService(Intent(ctx, EchoKeepAliveService::class.java))
                EchoRuntimeCoordinator.recordEvent("UI", "Guardian service stop requested")
            }
        }
    }

    fun setSpeakerAntiPollution(enabled: Boolean) {
        EchoRuntimeCoordinator.arbitrator.updateSignals {
            it.copy(speakerAntiPollutionEnabled = enabled)
        }
        EchoRuntimeCoordinator.recordEvent("Arbiter", "Speaker anti-pollution=$enabled")
    }

    fun runNativeSmokeCheck() {
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = NativeAudioEngine.ensureLoaded()
            if (!loaded) {
                EchoRuntimeCoordinator.setNativeStatus(false, null)
                EchoRuntimeCoordinator.recordEvent(
                    "Smoke",
                    "Native lib unavailable: ${NativeAudioEngine.lastLoadError() ?: "unknown"}"
                )
                return@launch
            }

            val storage = StorageTierManager.create(getApplication()).ensureActiveTierDirectories()
            val pinned = NativeAudioEngine.nativePinToLittleCores()
            val handle = NativeAudioEngine.nativeCreate(
                sampleRateHz = 16000,
                channels = 1,
                bitrateBps = 24000,
                hpfCutoffHz = 120.0f,
                energyThresholdDbfs = -42.0f,
                preRollSeconds = 1,
                outputDir = storage.audioOutputDir.absolutePath,
                sourceTag = "smoke"
            )
            if (handle == 0L) {
                EchoRuntimeCoordinator.setNativeStatus(false, pinned)
                EchoRuntimeCoordinator.recordEvent("Smoke", "nativeCreate returned 0")
                return@launch
            }

            val bytes = 320 * 2
            val buffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val rc = NativeAudioEngine.nativeProcessPcmDirect(
                handle = handle,
                pcmBuffer = buffer,
                byteLength = bytes,
                timestampMs = System.currentTimeMillis()
            )
            NativeAudioEngine.nativeDestroy(handle)

            EchoRuntimeCoordinator.setNativeStatus(true, pinned)
            EchoRuntimeCoordinator.recordEvent(
                "Smoke",
                "JNI round-trip OK (rc=$rc, littleCorePinned=$pinned)"
            )
        }
    }

    private fun hasPermission(permission: String): Boolean {
        val ctx = getApplication<Application>()
        return ContextCompat.checkSelfPermission(ctx, permission) ==
            PackageManager.PERMISSION_GRANTED
    }
}
