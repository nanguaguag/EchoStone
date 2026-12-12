package com.melonhu.echovault.audio

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Process
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

internal class MediaPollutionMonitor(
    context: Context,
    private val audio: AudioManager,
    private val handler: Handler,
    private val arbitrator: AudioArbitrator,
    private val foreground: ForegroundPackageTracker = ForegroundPackageTracker(context)
) {

    suspend fun monitor() {
        val changed = Channel<Unit>(Channel.CONFLATED)
        val playback = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
                changed.trySend(Unit)
            }
        }
        val devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                changed.trySend(Unit)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                changed.trySend(Unit)
            }
        }

        audio.registerAudioPlaybackCallback(playback, handler)
        try {
            audio.registerAudioDeviceCallback(devices, handler)
            try {
                while (currentCoroutineContext().isActive) {
                    val music = audio.isMusicActive
                    val headset = music && audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.isHeadset() }
                    val packageName = foreground.current()
                    EchoRuntimeCoordinator.setForegroundPackage(packageName)
                    val suppressed = shouldSuppressForSpeakerMedia(music, headset, packageName)
                    arbitrator.updateSignals { it.copy(speakerMediaPlaying = suppressed) }
                    if (music) withTimeoutOrNull(FOREGROUND_REFRESH_MS) { changed.receive() } else changed.receive()
                }
            } finally {
                audio.unregisterAudioDeviceCallback(devices)
            }
        } finally {
            audio.unregisterAudioPlaybackCallback(playback)
            EchoRuntimeCoordinator.setForegroundPackage(null)
            arbitrator.updateSignals { it.copy(speakerMediaPlaying = false) }
            changed.close()
        }
    }

    private fun AudioDeviceInfo.isHeadset(): Boolean = when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_USB_HEADSET -> true
        else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }

    companion object {
        private const val FOREGROUND_REFRESH_MS = 2000L
    }
}

internal val meetingPackages = setOf(
    "com.tencent.wemeet.app", "us.zoom.videomeetings", "com.ss.android.lark", "com.microsoft.teams",
    "com.ss.android.lark.kami", "com.google.android.apps.meetings"
)

internal fun shouldSuppressForSpeakerMedia(musicActive: Boolean, hasHeadsetOutput: Boolean, foregroundPkg: String?) =
    musicActive && !hasHeadsetOutput && foregroundPkg !in meetingPackages

internal data class ForegroundActivityState(
    val packageName: String? = null,
    val className: String? = null
)

internal fun reduceForegroundActivity(
    state: ForegroundActivityState,
    eventType: Int,
    packageName: String?,
    className: String?
): ForegroundActivityState = when (eventType) {
    UsageEvents.Event.ACTIVITY_RESUMED -> ForegroundActivityState(packageName, className)
    UsageEvents.Event.ACTIVITY_PAUSED -> {
        val matchesCurrent = packageName == state.packageName &&
            (state.className == null || className == null || className == state.className)
        if (matchesCurrent) ForegroundActivityState() else state
    }
    else -> state
}

/** Usage access is optional. Unknown foreground apps follow the conservative speaker policy. */
internal class ForegroundPackageTracker(context: Context) {
    private val storage = StorageTierManager.create(context)
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val appOps = context.getSystemService(AppOpsManager::class.java)
    private val appPackage = context.packageName
    private var lastQueryMs = 0L
    private var state = ForegroundActivityState()

    @Synchronized
    fun current(): String? {
        if (storage.currentTier() != StorageTier.CE_HOT_VAULT ||
            appOps?.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), appPackage) !=
            AppOpsManager.MODE_ALLOWED
        ) {
            state = ForegroundActivityState()
            lastQueryMs = 0L
            return null
        }
        return try {
            val now = System.currentTimeMillis()
            val earliest = (now - INITIAL_LOOKBACK_MS).coerceAtLeast(0)
            val from = lastQueryMs.takeIf { it in earliest..now } ?: earliest
            val events = usage?.queryEvents(from, now) ?: return null
            val event = UsageEvents.Event()
            while (events.getNextEvent(event)) {
                state = reduceForegroundActivity(state, event.eventType, event.packageName, event.className)
            }
            lastQueryMs = now
            state.packageName
        } catch (_: SecurityException) {
            null
        }
    }

    companion object {
        private const val INITIAL_LOOKBACK_MS = 300_000L
    }
}
