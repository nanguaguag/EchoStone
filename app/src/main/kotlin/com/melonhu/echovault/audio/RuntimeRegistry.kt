package com.melonhu.echovault.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong

data class DiagnosticEvent(
    val timestampText: String,
    val source: String,
    val message: String,
    val id: Long = 0L
)

internal data class NativeCaptureMetrics(
    val framesProcessed: Long = 0,
    val framesGated: Long = 0,
    val framesEncoded: Long = 0,
    val bytesEncoded: Long = 0,
    val segmentsWritten: Long = 0
) {
    fun accumulate(current: LongArray, previous: LongArray): NativeCaptureMetrics = copy(
        framesProcessed = framesProcessed + (current[0] - previous[0]),
        framesGated = framesGated + (current[1] - previous[1]),
        framesEncoded = framesEncoded + (current[2] - previous[2]),
        bytesEncoded = bytesEncoded + (current[3] - previous[3]),
        segmentsWritten = segmentsWritten + (current[4] - previous[4])
    )
}

/**
 * Process-local coordinator connecting services, receivers, and the private control Binder.
 * Never logs raw PCM or unredacted PII.
 */
internal object EchoRuntimeCoordinator {

    private const val MAX_EVENTS = 50
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        .withZone(ZoneId.systemDefault())
    private val nextEventId = AtomicLong(1L)

    val arbitrator = AudioArbitrator()
    val ambientCaptureMutex = Mutex()

    private val _guardianArmed = MutableStateFlow(false)
    val guardianArmed: StateFlow<Boolean> = _guardianArmed.asStateFlow()

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _ambientMicOpen = MutableStateFlow(false)
    val ambientMicOpen: StateFlow<Boolean> = _ambientMicOpen.asStateFlow()

    private val _ambientSourceTag = MutableStateFlow("amb")
    val ambientSourceTag: StateFlow<String> = _ambientSourceTag.asStateFlow()

    private val _foregroundPackage = MutableStateFlow<String?>(null)
    val foregroundPackage: StateFlow<String?> = _foregroundPackage.asStateFlow()

    private val recordingSessions = MutableStateFlow<List<Int>>(emptyList())

    private val _nativeLoaded = MutableStateFlow(false)
    val nativeLoaded: StateFlow<Boolean> = _nativeLoaded.asStateFlow()

    private val _littleCoresPinned = MutableStateFlow<Boolean?>(null)
    val littleCoresPinned: StateFlow<Boolean?> = _littleCoresPinned.asStateFlow()

    private val _bridgeApiVersion = MutableStateFlow<Int?>(null)
    val bridgeApiVersion: StateFlow<Int?> = _bridgeApiVersion.asStateFlow()

    private val _systemUiHookSeen = MutableStateFlow(false)
    val systemUiHookSeen: StateFlow<Boolean> = _systemUiHookSeen.asStateFlow()

    private val _voipHookSeen = MutableStateFlow(false)
    val voipHookSeen: StateFlow<Boolean> = _voipHookSeen.asStateFlow()

    private val _liveKwsActive = MutableStateFlow(false)
    val liveKwsActive: StateFlow<Boolean> = _liveKwsActive.asStateFlow()

    private val _liveKwsError = MutableStateFlow<String?>(null)
    val liveKwsError: StateFlow<String?> = _liveKwsError.asStateFlow()

    private val _captureMetrics = MutableStateFlow(NativeCaptureMetrics())
    val captureMetrics: StateFlow<NativeCaptureMetrics> = _captureMetrics.asStateFlow()

    private val _events = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
    val events: StateFlow<List<DiagnosticEvent>> = _events.asStateFlow()

    fun setGuardianArmed(armed: Boolean) {
        _guardianArmed.value = armed
    }

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    fun setAmbientMicOpen(open: Boolean) {
        _ambientMicOpen.value = open
    }

    fun setAmbientSourceTag(tag: String) {
        _ambientSourceTag.value = if (tag == "bt") "bt" else "amb"
    }

    fun setForegroundPackage(packageName: String?) {
        _foregroundPackage.value = packageName
    }

    fun rememberRecordingSession(sessionId: Int) {
        if (sessionId > 0) recordingSessions.update { (listOf(sessionId) + it.filterNot { id -> id == sessionId }).take(64) }
    }

    fun ownsRecordingSession(sessionId: Int): Boolean = sessionId in recordingSessions.value

    fun noteBridgeHeartbeat(apiVersion: Int) {
        _bridgeApiVersion.value = apiVersion
        recordEvent("Bridge", "System hook heartbeat received")
    }

    fun noteSystemUiHookSeen() {
        if (_systemUiHookSeen.compareAndSet(expect = false, update = true)) {
            recordEvent("Bridge", "SystemUI hook connected")
        }
    }

    fun noteVoipHookSeen(pkg: String) {
        if (_voipHookSeen.compareAndSet(expect = false, update = true)) {
            recordEvent("Bridge", "VoIP hook connected ($pkg)")
        }
    }

    fun recordNativeDelta(current: LongArray, previous: LongArray) {
        _captureMetrics.update { it.accumulate(current, previous) }
    }

    fun setNativeStatus(loaded: Boolean, littleCoresPinned: Boolean?) {
        _nativeLoaded.value = loaded
        _littleCoresPinned.value = littleCoresPinned
    }

    fun setLiveKwsStatus(active: Boolean, error: String?) {
        _liveKwsActive.value = active
        _liveKwsError.value = error
    }

    fun recordEvent(source: String, message: String) {
        val nowText = timeFormatter.format(Instant.now())
        val entry = DiagnosticEvent(nowText, source, message, id = nextEventId.getAndIncrement())
        _events.update { current -> (listOf(entry) + current).take(MAX_EVENTS) }
    }

    fun resetForDuress() {
        _guardianArmed.value = false
        _serviceRunning.value = false
        _ambientMicOpen.value = false
        _ambientSourceTag.value = "amb"
        _foregroundPackage.value = null
        _liveKwsActive.value = false
        _liveKwsError.value = null
        recordingSessions.value = emptyList()
        _captureMetrics.value = NativeCaptureMetrics()
        _events.value = emptyList()
        arbitrator.updateSignals { ArbitrationSignals() }
    }
}
