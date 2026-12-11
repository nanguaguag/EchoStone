package com.melonhu.echovault.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.melonhu.echovault.EchoVaultApp
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine
import com.melonhu.echovault.ipc.EchoBridgeProvider
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Direct-Boot-aware ForegroundService managing native acoustic pipeline lifecycle off main thread.
 */
class EchoKeepAliveService : Service() {

    private val audioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "EchoVault-AudioWorker").apply { isDaemon = true }
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + audioExecutor.asCoroutineDispatcher())

    @Volatile
    private var nativeHandle: Long = 0L

    override fun onCreate() {
        super.onCreate()
        EchoVaultApp.ensureNotificationChannels(this)
        promoteToForeground()

        EchoRuntimeCoordinator.setServiceRunning(true)
        EchoBridgeProvider.guardianActiveFlag = true
        EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(guardianEnabled = true) }

        serviceScope.launch {
            initializeNativePipelineSkeleton()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        EchoBridgeProvider.guardianActiveFlag = false
        EchoRuntimeCoordinator.setServiceRunning(false)
        EchoRuntimeCoordinator.arbitrator.updateSignals { it.copy(guardianEnabled = false) }

        val handleToRelease = nativeHandle
        nativeHandle = 0L
        if (handleToRelease != 0L) {
            // Release off main thread cleanly before shutting down scope.
            audioExecutor.execute {
                NativeAudioEngine.nativeDestroy(handleToRelease)
            }
        }
        serviceScope.cancel()
        audioExecutor.shutdown()
        EchoRuntimeCoordinator.recordEvent("Service", "EchoKeepAliveService stopped")
        super.onDestroy()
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
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, EchoVaultApp.CHANNEL_GUARDIAN)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("EchoVault Guardian Active")
            .setContentText("Acoustic pipeline armed (V1 skeleton)")
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun initializeNativePipelineSkeleton() {
        val loaded = NativeAudioEngine.ensureLoaded()
        if (!loaded) {
            EchoRuntimeCoordinator.setNativeStatus(false, null)
            EchoRuntimeCoordinator.recordEvent(
                "Native",
                "JNI load failed: ${NativeAudioEngine.lastLoadError() ?: "unknown"}"
            )
            return
        }

        val pinned = NativeAudioEngine.nativePinToLittleCores()
        val storage = StorageTierManager.create(this).ensureActiveTierDirectories()
        val handle = NativeAudioEngine.nativeCreate(
            sampleRateHz = 16000,
            channels = 1,
            bitrateBps = 24000,
            hpfCutoffHz = 120.0f,
            energyThresholdDbfs = -42.0f,
            preRollSeconds = 3,
            outputDir = storage.audioOutputDir.absolutePath,
            sourceTag = "amb"
        )
        nativeHandle = handle
        EchoRuntimeCoordinator.setNativeStatus(handle != 0L, pinned)
        EchoRuntimeCoordinator.recordEvent(
            "Native",
            "Pipeline ready (handle=${handle != 0L}, littleCorePinned=$pinned, tier=${storage.tier})"
        )
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.melonhu.echovault.action.STOP_GUARDIAN"

        fun stop(context: Context) {
            val intent = Intent(context, EchoKeepAliveService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
