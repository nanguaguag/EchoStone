package com.melonhu.echovault.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import com.melonhu.echovault.boot.RecordingStartPolicy
import com.melonhu.echovault.storage.StorageTier

internal data class CaptureContext(
    val foregroundAppPkg: String? = null,
    val btDeviceName: String? = null,
    val wifiSsid: String? = null,
    val cellId: String? = null,
    val latE5: Int? = null,
    val lonE5: Int? = null
) {
    override fun toString() = "CaptureContext(redacted)"
}

/** Samples lightweight context on the capture worker when a segment is finalized. */
internal class ContextAnchorProvider(
    private val context: Context,
    private val foregroundPackage: () -> String? = { null }
) {
    private val audio = context.getSystemService(AudioManager::class.java)

    private val sampler = PlaceSampler(context)

    companion object {
        @Volatile private var latest = 0L to Place()
        fun update(place: Place) { latest = SystemClock.elapsedRealtime() to place }
    }

    fun snapshot(tier: StorageTier): CaptureContext {
        val bluetooth = try {
            audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { device ->
                device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }?.productName?.toString()
        } catch (_: SecurityException) {
            null
        }
        val (time, place) = latest
        val use = tier == StorageTier.CE_HOT_VAULT && SystemClock.elapsedRealtime() - time < 20000 &&
            sampler.allowed() && !RecordingStartPolicy.isStealthModeInDePrefs(context)
        return CaptureContext(
            foregroundPackage(),
            bluetooth,
            if (use) place.wifi else null,
            if (use) place.cell else null,
            if (use) place.latE5 else null,
            if (use) place.lonE5 else null
        )
    }
}
