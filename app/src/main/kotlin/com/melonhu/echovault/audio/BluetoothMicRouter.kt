package com.melonhu.echovault.audio

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

internal data class MicPlan(val scene: Scene, val input: AudioDeviceInfo? = null) {
    val tag get() = if (input == null) "amb" else "bt"
}

internal class BluetoothMicRouter(
    private val audio: AudioManager,
    private val scenes: SceneAutomationEngine,
    private val foreground: ForegroundPackageTracker
) {
    @Volatile var plan = MicPlan(Scene(muted = true))
        private set
    @Volatile private var rejected: Int? = null
    private val changed = Channel<Unit>(Channel.CONFLATED)

    fun reject(device: AudioDeviceInfo) {
        rejected = device.id
        changed.trySend(Unit)
    }

    suspend fun monitor(
        handler: Handler,
        arbiter: AudioArbitrator,
        interrupt: () -> Unit,
        onSceneUpdated: (Scene) -> Unit = {}
    ) {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                changed.trySend(Unit)
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (removedDevices.any { it.id == rejected }) rejected = null
                changed.trySend(Unit)
            }
        }
        audio.registerAudioDeviceCallback(callback, handler)
        try {
            while (currentCoroutineContext().isActive) {
                val next = try {
                    val rules = scenes.load()
                    val btInputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).filter {
                        accepts(true, it.isSource, it.type)
                    }
                    val btAccessory = btInputs.firstOrNull()
                    val btPreferred = btInputs.firstOrNull { it.id != rejected }
                    val scene = scenes.sample(rules, btAccessory?.productName?.toString(),
                        if (rules.automatic) foreground.current() else null)
                    MicPlan(scene, btPreferred?.takeIf { rules.bluetooth })
                } catch (_: Exception) {
                    MicPlan(Scene(muted = true))
                }
                val previous = plan
                plan = next
                arbiter.updateSignals { it.copy(privacyMuted = next.scene.muted) }
                val routeChanged = previous.input?.id != next.input?.id || previous.scene.muted != next.scene.muted
                if (routeChanged) {
                    interrupt()
                } else if (previous.scene != next.scene) {
                    onSceneUpdated(next.scene)
                }
                withTimeoutOrNull(15000) { changed.receive() }
            }
        } finally {
            audio.unregisterAudioDeviceCallback(callback)
        }
    }

    companion object {
        fun accepts(enabled: Boolean, input: Boolean, type: Int) = enabled && input &&
            (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
    }
}
