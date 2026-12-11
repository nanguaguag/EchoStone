package com.melonhu.echovault.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

internal data class CaptureContext(
    val foregroundAppPkg: String? = null,
    val btDeviceName: String? = null,
    val wifiSsid: String? = null,
    val cellId: String? = null
)

/** Samples lightweight context on the capture worker when a segment is finalized. */
internal class ContextAnchorProvider(
    context: Context,
    private val foregroundPackage: () -> String? = { null }
) {
    private val audio = context.getSystemService(AudioManager::class.java)

    fun snapshot(): CaptureContext {
        val bluetooth = try {
            audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { device ->
                device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }?.productName?.toString()
        } catch (_: SecurityException) {
            null
        }
        return CaptureContext(foregroundAppPkg = foregroundPackage(), btDeviceName = bluetooth)
    }
}
