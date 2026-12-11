package com.melonhu.echovault.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class DiagnosticEvent(
    val timestampText: String,
    val source: String,
    val message: String
)

/**
 * Process-local coordinator connecting services, receivers, and UI ViewModel.
 * Never logs raw PCM or unredacted PII.
 */
internal object EchoRuntimeCoordinator {

    private const val MAX_EVENTS = 50
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        .withZone(ZoneId.systemDefault())

    val arbitrator = AudioArbitrator()

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _ambientMicOpen = MutableStateFlow(false)
    val ambientMicOpen: StateFlow<Boolean> = _ambientMicOpen.asStateFlow()

    private val _nativeLoaded = MutableStateFlow(false)
    val nativeLoaded: StateFlow<Boolean> = _nativeLoaded.asStateFlow()

    private val _littleCoresPinned = MutableStateFlow<Boolean?>(null)
    val littleCoresPinned: StateFlow<Boolean?> = _littleCoresPinned.asStateFlow()

    private val _events = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
    val events: StateFlow<List<DiagnosticEvent>> = _events.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    fun setAmbientMicOpen(open: Boolean) {
        _ambientMicOpen.value = open
    }

    fun setNativeStatus(loaded: Boolean, littleCoresPinned: Boolean?) {
        _nativeLoaded.value = loaded
        _littleCoresPinned.value = littleCoresPinned
    }

    fun recordEvent(source: String, message: String) {
        val nowText = timeFormatter.format(Instant.now())
        val entry = DiagnosticEvent(nowText, source, message)
        _events.update { current -> (listOf(entry) + current).take(MAX_EVENTS) }
    }
}
