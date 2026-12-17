package com.melonhu.echovault.audio

import android.content.Context
import android.media.MediaRecorder
import android.telecom.Call
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import com.melonhu.echovault.service.CallMetadataExtractor
import com.melonhu.echovault.storage.SegmentIndex
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.Executors

internal class CallCaptureTarget(val details: Call.Details, val recordingAllowed: Boolean)
internal data class CallPcmFormat(val sampleRateHz: Int, val channels: Int)

private val callFormats = listOf(16000, 48000, 8000).flatMap { rate ->
    listOf(CallPcmFormat(rate, 2), CallPcmFormat(rate, 1))
}

internal fun openCallFormat(source: PcmCaptureSource, shouldCapture: () -> Boolean): CallPcmFormat? =
    callFormats.firstOrNull { format ->
        shouldCapture() && source.open(
            format.sampleRateHz, format.channels, format.sampleRateHz * format.channels * Short.SIZE_BYTES / 2
        )
    }

/** Serializes VOICE_CALL capture on a worker independent of ambient and Telecom callbacks. */
internal class VoiceCallRecorder(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "EchoVault-CallWorker").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val microphone = AndroidMicCaptureSource(intArrayOf(MediaRecorder.AudioSource.VOICE_CALL))
    private val targets = MutableStateFlow<CallCaptureTarget?>(null)
    private val lock = Any()

    @Volatile
    private var capturing: CallCaptureTarget? = null
    private val capturingState = MutableStateFlow(false)

    private val interrupter = scope.launch {
        targets.collect {
            val running = capturing
            if (running != null && running !== targets.value) microphone.interruptRead()
        }
    }

    private val worker = scope.launch(audioDispatcher) {
        while (isActive) {
            try {
                val next = targets.first { it != null } ?: continue
                if (next.recordingAllowed) record(next)
                if (targets.value === next) targets.first { it !== next }
                releaseCallPriorityWhenIdle()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                EchoRuntimeCoordinator.recordEvent("InCall", "Call worker error (${error.javaClass.simpleName})")
                delay(1000L)
            }
        }
    }

    fun select(target: CallCaptureTarget?) {
        synchronized(lock) {
            if (target != null) {
                EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(cellularCallActive = true) }
            }
            targets.value = target
            if (target == null && capturing == null) releaseCallPriorityWhenIdle()
        }
    }

    fun requestStopForDuress() {
        select(null)
        microphone.interruptRead()
    }

    suspend fun awaitIdle(timeoutMs: Long = 1_500L): Boolean {
        microphone.interruptRead()
        return withTimeoutOrNull(timeoutMs) {
            capturingState.first { !it }
            true
        } ?: false
    }

    fun close() {
        select(null)
        worker.cancel()
        interrupter.cancel()
        scope.launch {
            try {
                microphone.interruptRead()
                worker.join()
                releaseCallPriorityWhenIdle()
            } finally {
                audioDispatcher.close()
                scope.cancel()
            }
        }
    }

    private fun releaseCallPriorityWhenIdle() {
        synchronized(lock) {
            if (targets.value == null && capturing == null) {
                EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(cellularCallActive = false) }
            }
        }
    }

    private suspend fun record(target: CallCaptureTarget) {
        val job = currentCoroutineContext()
        val storage = StorageTierManager.create(context)
        val foregroundTracker = ForegroundPackageTracker(context)
        val anchors = ContextAnchorProvider(context) { foregroundTracker.current() }
        val active = { job.isActive && targets.value === target }
        if (!NativeAudioEngine.ensureLoaded()) {
            EchoRuntimeCoordinator.recordEvent("InCall", "Audio engine unavailable")
            return
        }
        NativeAudioEngine.nativePinToLittleCores()
        capturing = target
        capturingState.value = true
        try {
            while (active()) {
                if (withTimeoutOrNull(500L) { EchoRuntimeCoordinator.ambientMicOpen.first { !it } } == null) {
                    EchoRuntimeCoordinator.recordEvent("InCall", "Waiting for ambient microphone release")
                    continue
                }
                if (!active()) break
                var format: CallPcmFormat? = null
                repeat(5) { attempt ->
                    if (!active()) return@repeat
                    format = openCallFormat(microphone, active)
                    if (format != null) return@repeat
                    if (attempt < 4) delay(500L)
                }
                val resolvedFormat = format
                if (resolvedFormat == null) {
                    if (active()) EchoRuntimeCoordinator.recordEvent("InCall", "VOICE_CALL source unavailable")
                    break
                }
                val result = try {
                    val paths = storage.ensureActiveTierDirectories()
                    val peer = try {
                        CallMetadataExtractor.extract(target.details, paths.configDir)
                    } catch (_: IOException) {
                        EchoRuntimeCoordinator.recordEvent("InCall", "Peer metadata unavailable")
                        null
                    }
                    SegmentIndex.open(context, storage).use { index ->
                        val publisher = SegmentPublisher(storage, paths, index, "call")
                        val sink = NativeCaptureSink.open(
                            resolvedFormat.sampleRateHz, resolvedFormat.channels, "call", publisher, anchors, peer
                        )
                        sink?.use {
                            EchoRuntimeCoordinator.recordEvent("InCall", "VOICE_CALL started channels=${resolvedFormat.channels}")
                            PcmCaptureLoop(resolvedFormat.sampleRateHz, resolvedFormat.channels).capture(
                                microphone, it,
                                shouldCapture = { active() && storage.currentTier() == paths.tier },
                                alreadyOpen = true
                            )
                        } ?: CaptureResult.PROCESS_FAILED
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    EchoRuntimeCoordinator.recordEvent("InCall", "VOICE_CALL error (${error.javaClass.simpleName})")
                    CaptureResult.PROCESS_FAILED
                } finally {
                    microphone.close()
                }
                if (active() && result != CaptureResult.YIELDED) {
                    EchoRuntimeCoordinator.recordEvent("InCall", "VOICE_CALL retry (${result.name})")
                    delay(750L)
                }
            }
        } finally {
            capturing = null
            capturingState.value = false
            releaseCallPriorityWhenIdle()
        }
    }
}
