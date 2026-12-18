package com.melonhu.echovault.service

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.InCallService
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.melonhu.echovault.EchoVaultApp
import com.melonhu.echovault.R
import com.melonhu.echovault.audio.CallCaptureTarget
import com.melonhu.echovault.audio.EchoRuntimeCoordinator
import com.melonhu.echovault.audio.VoiceCallRecorder
import com.melonhu.echovault.boot.RecordingStartPolicy
import com.melonhu.echovault.ui.MainActivity

/** Telecom-bound Direct Boot recorder. Peer identity is processed only by the call worker. */
class EchoInCallService : InCallService() {
    private val callbacks = linkedMapOf<Call, Call.Callback>()
    private lateinit var recorder: VoiceCallRecorder
    private var selected: Call? = null
    private var foreground = false

    override fun onCreate() {
        super.onCreate()
        recorder = VoiceCallRecorder(this)
        activeInstance = this
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        if (callbacks.containsKey(call)) return
        val callback = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) {
                reconcile()
            }
        }
        callbacks[call] = callback
        call.registerCallback(callback)
        reconcile()
    }

    override fun onCallRemoved(call: Call) {
        callbacks.remove(call)?.let(call::unregisterCallback)
        reconcile()
        super.onCallRemoved(call)
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        callbacks.forEach { (call, callback) -> call.unregisterCallback(callback) }
        callbacks.clear()
        recorder.close()
        clearForeground()
        super.onDestroy()
    }

    private fun reconcile() {
        val active = selectActiveCall(selected, callbacks.keys) { call -> call.stateForRecording() == Call.STATE_ACTIVE }
        if (active === selected) return
        selected = active
        if (active == null) {
            recorder.select(null)
            clearForeground()
            EchoRuntimeCoordinator.recordEvent("InCall", "Cellular recording ended")
            return
        }

        val allowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission("android.permission.CAPTURE_AUDIO_OUTPUT") == PackageManager.PERMISSION_GRANTED
        if (allowed && !foreground) foreground = RecordingStartPolicy.tryStartForeground(::showForeground)
        if (!foreground) EchoRuntimeCoordinator.recordEvent("InCall", "VOICE_CALL permissions or foreground unavailable")
        recorder.select(CallCaptureTarget(active.details, recordingAllowed = foreground))
    }

    private fun showForeground() {
        EchoVaultApp.ensureNotificationChannels(this)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val minimal = RecordingStartPolicy.isMinimalNotificationInDePrefs(this)
        val hide = RecordingStartPolicy.isHideNotificationInDePrefs(this)
        val notification = NotificationCompat.Builder(this, EchoVaultApp.guardianChannelId(minimal))
            .setContentTitle(getString(R.string.call_recording_notification))
            .setSmallIcon(R.drawable.ic_qs_echostone)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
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
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        ServiceCompat.startForeground(this, CALL_NOTIFICATION_ID, notification, type)
    }

    private fun clearForeground() {
        if (foreground) stopForeground(STOP_FOREGROUND_REMOVE)
        foreground = false
    }

    private fun Call.stateForRecording(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        details.state
    } else {
        @Suppress("DEPRECATION")
        state
    }

    companion object {
        private const val CALL_NOTIFICATION_ID = 1002
        @Volatile private var activeInstance: EchoInCallService? = null

        fun refreshNotification() {
            val svc = activeInstance ?: return
            Handler(Looper.getMainLooper()).post {
                if (svc.foreground) {
                    svc.clearForeground()
                    svc.foreground = RecordingStartPolicy.tryStartForeground(svc::showForeground)
                }
            }
        }

        fun stopForDuress(): Boolean {
            val svc = activeInstance ?: return true
            val mainHandler = Handler(Looper.getMainLooper())
            if (Looper.myLooper() == Looper.getMainLooper()) {
                svc.selected = null
                runCatching { svc.recorder.requestStopForDuress() }
                runCatching { svc.clearForeground() }
                return !svc.recorder.let { false }
            }
            val latch = java.util.concurrent.CountDownLatch(1)
            mainHandler.post {
                try {
                    svc.selected = null
                    runCatching { svc.recorder.requestStopForDuress() }
                    runCatching { svc.clearForeground() }
                } finally {
                    latch.countDown()
                }
            }
            runCatching { latch.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS) }
            return kotlinx.coroutines.runBlocking { svc.recorder.awaitIdle(1500L) }
        }
    }
}

/** Keep the same foreground call during updates, then choose another active call if one remains. */
internal fun <T> selectActiveCall(current: T?, calls: Collection<T>, active: (T) -> Boolean): T? =
    current?.takeIf { it in calls && active(it) } ?: calls.firstOrNull(active)
