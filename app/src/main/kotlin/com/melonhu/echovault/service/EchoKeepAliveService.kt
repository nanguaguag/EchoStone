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
import com.melonhu.echovault.audio.CommunicationBackoff
import com.melonhu.echovault.audio.BluetoothMicRouter
import com.melonhu.echovault.audio.SceneAutomationEngine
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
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
    @Volatile private var source: PcmCaptureSource? = null
    @Volatile
    private var activeSink: NativeCaptureSink? = null
    private lateinit var router: BluetoothMicRouter
    private lateinit var foregroundTracker: ForegroundPackageTracker

    @Volatile private var foregroundReady = false

    override fun onCreate() {
        super.onCreate()
        EchoVaultApp.ensureNotificationChannels(this)
        if (com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped() ||
            com.melonhu.echovault.crypto.DuressWipeManager.isDuressDecoyActive(this)
        ) {
            stopSelf()
            return
        }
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
        foregroundReady = true

        foregroundTracker = ForegroundPackageTracker(this)
        val activeMode = EchoRuntimeCoordinator.arbitrator.activeMode
        router = BluetoothMicRouter(
            requireNotNull(getSystemService(AudioManager::class.java)), SceneAutomationEngine(this), foregroundTracker
        )
        activeOwner = this
        EchoBridgeProvider.guardianActiveFlag = true
        EchoRuntimeCoordinator.setServiceRunning(true)
        EchoRuntimeCoordinator.arbitrator.updateSignals {
            it.copy(
                guardianEnabled = true,
                privacyMuted = true,
                speakerAntiPollutionEnabled = RecordingStartPolicy.isSpeakerAntiPollutionInDePrefs(this)
            )
        }

        modeJob = serviceScope.launch {
            activeMode.collect { mode ->
                if (mode != CaptureSourceMode.AMBIENT_GUARDIAN) source?.interruptRead()
            }
        }
        policyJob = serviceScope.launch { monitorAudioPolicy() }
        captureJob = serviceScope.launch(audioDispatcher) { captureAmbient() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundReady) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_NOTIFICATION -> {
                if (EchoRuntimeCoordinator.serviceRunning.value) {
                    EchoVaultApp.ensureNotificationChannels(this)
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    if (!RecordingStartPolicy.tryStartForeground(::promoteToForeground)) {
                        foregroundReady = false
                        EchoRuntimeCoordinator.recordEvent("Service", "Notification refresh failed; stopping service")
                        stopSelf()
                        return START_NOT_STICKY
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (activeOwner === this) {
            activeOwner = null
            EchoBridgeProvider.guardianActiveFlag = false
            EchoRuntimeCoordinator.setServiceRunning(false)
            EchoRuntimeCoordinator.setAmbientSourceTag("amb")
            EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(guardianEnabled = false) }
        }
        val cap = captureJob
        val mode = modeJob
        val pol = policyJob
        cap?.cancel()
        mode?.cancel()
        pol?.cancel()
        source?.interruptRead()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(3_000L) {
                    cap?.join()
                    pol?.join()
                }
            } finally {
                runCatching { audioDispatcher.close() }
                serviceScope.cancel()
            }
        }
        EchoRuntimeCoordinator.recordEvent("Service", "EchoKeepAliveService stopped")
        super.onDestroy()
    }

    private suspend fun stopCaptureAndAwait(timeoutMs: Long): Boolean {
        val cap = captureJob
        val mode = modeJob
        val pol = policyJob
        cap?.cancel()
        mode?.cancel()
        pol?.cancel()
        source?.interruptRead()
        val jobDone = withTimeoutOrNull(timeoutMs) {
            cap?.join()
            pol?.join()
            true
        } ?: false
        val mutexFree = withTimeoutOrNull(timeoutMs) {
            EchoRuntimeCoordinator.ambientCaptureMutex.withLock { true }
        } ?: false
        return jobDone && mutexFree
    }

    private suspend fun monitorAudioPolicy() {
        val audio = getSystemService(AudioManager::class.java) ?: return
        val callbacks = HandlerThread("EchoVault-AudioPolicy").apply { start() }
        val handler = Handler(callbacks.looper)
        val arbitrator = EchoRuntimeCoordinator.arbitrator
        try {
            supervisorScope {
                launch {
                    try {
                        router.monitor(
                            handler,
                            arbitrator,
                            interrupt = { source?.interruptRead() },
                            onSceneUpdated = { scene -> activeSink?.updateScene(scene) }
                        )
                    } catch (_: SecurityException) {
                        EchoRuntimeCoordinator.recordEvent("Policy", "Scene/Bluetooth routing monitor unavailable")
                    }
                }
                launch {
                    try {
                        CommunicationBackoff(audio, handler, arbitrator).monitor()
                    } catch (_: SecurityException) {
                        EchoRuntimeCoordinator.recordEvent("Policy", "Communication mode monitor unavailable")
                    }
                }
                launch {
                    try {
                        MicConcurrencyMonitor(audio, handler, arbitrator).monitor()
                    } catch (_: SecurityException) {
                        EchoRuntimeCoordinator.recordEvent("Policy", "Mic concurrency monitor unavailable")
                    }
                }
                launch {
                    try {
                        MediaPollutionMonitor(this@EchoKeepAliveService, audio, handler, arbitrator, foregroundTracker).monitor()
                    } catch (_: SecurityException) {
                        EchoRuntimeCoordinator.recordEvent("Policy", "Media pollution monitor unavailable")
                    }
                }
            }
        } finally {
            callbacks.quitSafely()
        }
    }

    private suspend fun captureAmbient() =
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
                val plan = router.plan
                EchoRuntimeCoordinator.setAmbientSourceTag(plan.tag)
                val revision = RecordingStartPolicy.sourceRevision
                val useHotword = storage.currentTier() == StorageTier.CE_HOT_VAULT &&
                    RecordingStartPolicy.allowHotword(this)
                val microphone = AndroidMicCaptureSource.ambient(this, useHotword)
                source = microphone
                microphone.preferred = plan.input
                val result = try {
                    SegmentIndex.open(this, storage).use { index ->
                        val paths = storage.ensureActiveTierDirectories()
                        val publisher = SegmentPublisher(storage, paths, index, plan.tag, plan.scene.sleep)
                        val sink = NativeCaptureSink.open(
                            SAMPLE_RATE_HZ, CHANNELS, plan.tag, publisher, contextAnchors,
                            ramOnly = CaptureControls.preferences(this).getBoolean("enabled", false),
                            scene = plan.scene
                        )
                        sink?.use {
                            activeSink = it
                            try {
                                if (paths.tier == StorageTier.CE_HOT_VAULT &&
                                    EchoBridgeProvider.sosPreferences(this).getBoolean("enabled", false)
                                ) {
                                    it.sos = SosBuffer.open(SegmentPublisher(storage, paths, index, "sos"))
                                }
                                if (paths.tier == StorageTier.CE_HOT_VAULT) {
                                    val livePhrase = createDeviceProtectedStorageContext()
                                        .getSharedPreferences("live_kws", 0).getString("phrase", "").orEmpty().trim()
                                    if (livePhrase.isNotEmpty()) {
                                        val openResult = com.melonhu.echovault.audio.SherpaLiveKwsBackend.tryOpenDetailed(
                                            storage, livePhrase
                                        )
                                        if (openResult.backend != null) {
                                            it.kws = com.melonhu.echovault.audio.KwsTriggerDetector(livePhrase, openResult.backend)
                                            EchoRuntimeCoordinator.setLiveKwsStatus(true, null)
                                        } else {
                                            val err = openResult.error ?: "灵感唤醒引擎启动失败"
                                            EchoRuntimeCoordinator.setLiveKwsStatus(false, err)
                                            EchoRuntimeCoordinator.recordEvent("KWS", err)
                                        }
                                    } else {
                                        EchoRuntimeCoordinator.setLiveKwsStatus(false, null)
                                    }
                                } else {
                                    EchoRuntimeCoordinator.setLiveKwsStatus(false, null)
                                }
                                loop.capture(
                                    microphone, it,
                                    shouldCapture = {
                                        val latest = router.plan
                                        coroutine.isActive && activeMode.value == ambientMode &&
                                            revision == RecordingStartPolicy.sourceRevision &&
                                            storage.currentTier() == paths.tier &&
                                            !latest.scene.muted && latest.input?.id == plan.input?.id
                                    },
                                    onMicrophoneOpen = EchoRuntimeCoordinator::setAmbientMicOpen
                                )
                            } finally {
                                activeSink = null
                            }
                        } ?: CaptureResult.PROCESS_FAILED
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    EchoRuntimeCoordinator.recordEvent(
                        "Capture",
                        "Ambient capture error (${error.javaClass.simpleName})"
                    )
                    CaptureResult.PROCESS_FAILED
                } finally {
                    source = null
                }
                if (plan.input != null && result == CaptureResult.OPEN_FAILED) router.reject(plan.input)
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
        val hide = RecordingStartPolicy.isHideNotificationInDePrefs(this)
        val channelId = EchoVaultApp.guardianChannelId(minimal)
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_qs_echostone)
            .setContentTitle(getString(R.string.guardian_notification_title))
            .setContentText(getString(R.string.guardian_notification_text))
            .addAction(0, getString(R.string.guardian_notification_shred), PendingIntent.getBroadcast(
                this, 1, Intent(this, ShredReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            ))
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pending)
            .apply {
                if (hide) {
                    addExtras(android.os.Bundle().apply {
                        putBoolean(EchoVaultApp.EXTRA_HIDE_GUARDIAN_NOTIFICATION, true)
                    })
                }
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
        @Volatile private var activeOwner: EchoKeepAliveService? = null
        val ACTION_STOP = "${BuildConfig.APPLICATION_ID}.action.STOP_GUARDIAN"
        val ACTION_REFRESH_NOTIFICATION = "${BuildConfig.APPLICATION_ID}.action.REFRESH_NOTIFICATION"

        internal fun notifyScenesUpdated() {
            val owner = activeOwner ?: return
            if (owner::router.isInitialized) owner.router.notifyScenesUpdated()
        }

        internal fun interruptActiveCapture() {
            activeOwner?.source?.interruptRead()
        }

        suspend fun stopAndAwaitForDuress(context: android.content.Context, timeoutMs: Long = 3_000L): Boolean {
            val owner = activeOwner
            runCatching { context.stopService(Intent(context, EchoKeepAliveService::class.java)) }
            val ownerStopped = if (owner != null) {
                owner.stopCaptureAndAwait(timeoutMs)
            } else {
                withTimeoutOrNull(timeoutMs) {
                    EchoRuntimeCoordinator.ambientCaptureMutex.withLock { true }
                } ?: false
            }
            return ownerStopped
        }
    }
}
