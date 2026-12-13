package com.melonhu.echovault.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.melonhu.echovault.BuildConfig
import com.melonhu.echovault.EchoVaultApp
import com.melonhu.echovault.R
import com.melonhu.echovault.audio.AndroidMicCaptureSource
import com.melonhu.echovault.audio.CaptureResult
import com.melonhu.echovault.audio.CaptureControls
import com.melonhu.echovault.storage.ShredReceiver
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.audio.ContextAnchorProvider
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.audio.ForegroundPackageTracker
import com.melonhu.echovault.audio.MediaPollutionMonitor
import com.melonhu.echovault.audio.MicConcurrencyMonitor
import com.melonhu.echovault.audio.NativeCaptureSink
import com.melonhu.echovault.audio.PcmCaptureLoop
import com.melonhu.echovault.audio.PcmCaptureSource
import com.melonhu.echovault.audio.SegmentPublisher
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import com.melonhu.echovault.boot.RecordingStartPolicy
import com.melonhu.echovault.ipc.EchoBridgeProvider
import com.melonhu.echovault.storage.SegmentIndex
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.sos.SosBuffer
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.Executors

/** Direct-Boot-aware foreground service for ambient capture. */
class EchoKeepAliveService : Service() {
    private val audioDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "EchoVault-AudioWorker").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var modeJob: Job? = null
    private var policyJob: Job? = null
    private var captureJob: Job? = null
    private var source: PcmCaptureSource? = null
    private lateinit var foregroundTracker: ForegroundPackageTracker

    override fun onCreate() {
        super.onCreate()
        EchoVaultApp.ensureNotificationChannels(this)
        if (!RecordingStartPolicy.tryStartForeground(::promoteToForeground)) {
            EchoRuntimeCoordinator.recordEvent("Service", "Microphone foreground service unavailable")
            serviceScope.launch {
                try {
                    if (RecordingStartPolicy.isGuardianArmedInDePrefs(applicationContext)) {
                        RecordingStartPolicy.postBootArmingPrompt(applicationContext)
                    }
                } finally {
                    stopSelf()
                }
            }
            return
        }

        foregroundTracker = ForegroundPackageTracker(this)
        val activeMode = EchoRuntimeCoordinator.arbitrator.activeMode
        val microphone = AndroidMicCaptureSource.ambient(this)
        source = microphone
        EchoRuntimeCoordinator.setServiceRunning(true)
        EchoBridgeProvider.guardianActiveFlag = true
        EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(guardianEnabled = true) }

        modeJob = serviceScope.launch {
            activeMode.collect { mode ->
                if (mode != CaptureSourceMode.AMBIENT_GUARDIAN) microphone.interruptRead()
            }
        }
        policyJob = serviceScope.launch { monitorAudioPolicy() }
        captureJob = serviceScope.launch(audioDispatcher) { captureAmbient(microphone) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_NOTIFICATION -> {
                if (EchoRuntimeCoordinator.serviceRunning.value) {
                    EchoVaultApp.ensureNotificationChannels(this)
                    RecordingStartPolicy.tryStartForeground(::promoteToForeground)
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        EchoBridgeProvider.guardianActiveFlag = false
        EchoRuntimeCoordinator.setServiceRunning(false)
        EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(guardianEnabled = false) }
        captureJob?.cancel()
        modeJob?.cancel()
        policyJob?.cancel()
        serviceScope.launch {
            try {
                source?.interruptRead()
                captureJob?.join()
                policyJob?.join()
            } finally {
                audioDispatcher.close()
                serviceScope.cancel()
            }
        }
        EchoRuntimeCoordinator.recordEvent("Service", "EchoKeepAliveService stopped")
        super.onDestroy()
    }

    private suspend fun monitorAudioPolicy() = coroutineScope {
        val audio = getSystemService(AudioManager::class.java) ?: return@coroutineScope
        val callbacks = HandlerThread("EchoVault-AudioPolicy").apply { start() }
        val handler = Handler(callbacks.looper)
        val arbitrator = EchoRuntimeCoordinator.arbitrator
        try {
            coroutineScope {
                launch { MicConcurrencyMonitor(audio, handler, arbitrator).monitor() }
                launch { MediaPollutionMonitor(this@EchoKeepAliveService, audio, handler, arbitrator, foregroundTracker).monitor() }
            }
        } catch (_: SecurityException) {
            EchoRuntimeCoordinator.recordEvent("Policy", "Audio policy monitoring unavailable")
        } finally {
            callbacks.quitSafely()
        }
        Unit
    }

    private suspend fun captureAmbient(microphone: PcmCaptureSource) =
        EchoRuntimeCoordinator.ambientCaptureMutex.withLock {
            val storage = StorageTierManager.create(this)
            val contextAnchors = ContextAnchorProvider(this) {
                foregroundTracker.current().also(EchoRuntimeCoordinator::setForegroundPackage)
            }
            val loop = PcmCaptureLoop(SAMPLE_RATE_HZ, CHANNELS)
            val ambientMode = CaptureSourceMode.AMBIENT_GUARDIAN
            val activeMode = EchoRuntimeCoordinator.arbitrator.activeMode
            val coroutine = currentCoroutineContext()
            val loaded = NativeAudioEngine.ensureLoaded()
            val pinned = loaded && NativeAudioEngine.nativePinToLittleCores()
            EchoRuntimeCoordinator.setNativeStatus(loaded, pinned)
            if (!loaded) {
                EchoRuntimeCoordinator.recordEvent("Native", "Audio engine unavailable")
                return@withLock
            }
            var retryMs = 1000L
            while (coroutine.isActive) {
                activeMode.first { it == ambientMode }
                val result = try {
                    SegmentIndex.open(this, storage).use { index ->
                        val paths = storage.ensureActiveTierDirectories()
                        val publisher = SegmentPublisher(storage, paths, index, SOURCE_TAG)
                        val sink = NativeCaptureSink.open(
                            SAMPLE_RATE_HZ, CHANNELS, SOURCE_TAG, publisher, contextAnchors,
                            ramOnly = CaptureControls.preferences(this).getBoolean("enabled", false)
                        )
                        sink?.use {
                            if (paths.tier == StorageTier.CE_HOT_VAULT &&
                                EchoBridgeProvider.sosPreferences(this).getBoolean("enabled", false)
                            ) {
                                it.sos = SosBuffer.open(SegmentPublisher(storage, paths, index, "sos"))
                            }
                            loop.capture(
                                microphone, it,
                                shouldCapture = {
                                    coroutine.isActive && activeMode.value == ambientMode &&
                                        storage.currentTier() == paths.tier
                                },
                                onMicrophoneOpen = EchoRuntimeCoordinator::setAmbientMicOpen
                            )
                        } ?: CaptureResult.PROCESS_FAILED
                    }
                } catch (_: IOException) {
                    CaptureResult.PROCESS_FAILED
                }
                if (result == CaptureResult.YIELDED) {
                    retryMs = 1000L
                } else {
                    EchoRuntimeCoordinator.recordEvent("Capture", "Ambient capture retry (${result.name})")
                    withTimeoutOrNull(retryMs) { activeMode.first { it != ambientMode } }
                    retryMs = (retryMs * 2).coerceAtMost(30000L)
                }
            }
        }

    private fun promoteToForeground() {
        val notification = buildForegroundNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun buildForegroundNotification(): Notification {
        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val minimal = RecordingStartPolicy.isMinimalNotificationInDePrefs(this)
        val channelId = EchoVaultApp.guardianChannelId(minimal)
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.guardian_notification_title))
            .setContentText(getString(R.string.guardian_notification_text))
            .addAction(0, "Delete last 15 min", PendingIntent.getBroadcast(
                this, 1, Intent(this, ShredReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE
            ))
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pending)
            .apply {
                if (minimal) {
                    setPriority(NotificationCompat.PRIORITY_MIN)
                    setShowWhen(false)
                    setVisibility(NotificationCompat.VISIBILITY_SECRET)
                } else {
                    setPriority(NotificationCompat.PRIORITY_LOW)
                }
            }
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val SAMPLE_RATE_HZ = 16000
        private const val CHANNELS = 1
        private const val SOURCE_TAG = "amb"
        val ACTION_STOP = "${BuildConfig.APPLICATION_ID}.action.STOP_GUARDIAN"
        val ACTION_REFRESH_NOTIFICATION = "${BuildConfig.APPLICATION_ID}.action.REFRESH_NOTIFICATION"
    }
}
