package com.melonhu.echovault.core.ai

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.os.UserManager

internal object AiBatchPolicy {
    fun permits(
        unlocked: Boolean,
        charging: Boolean,
        plugged: Boolean,
        interactive: Boolean,
        thermal: Int,
        wifi: Boolean,
        ready: Boolean
    ) = unlocked && charging && plugged && !interactive && thermal in 0 until PowerManager.THERMAL_STATUS_SEVERE &&
        wifi && ready

    fun eligible(context: Context): Boolean = runCatching {
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val network = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
        val caps = network.getNetworkCapabilities(network.activeNetwork) ?: return false
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        permits(
            context.getSystemService(UserManager::class.java)?.isUserUnlocked == true,
            context.getSystemService(BatteryManager::class.java)?.isCharging == true,
            (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            power.isInteractive, power.currentThermalStatus,
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED), true
        )
    }.getOrDefault(false)

    suspend fun <T> batch(items: List<T>, allowed: () -> Boolean, process: suspend (T) -> Boolean): Boolean {
        for (item in items) {
            if (!allowed() || !process(item) || !allowed()) return false
        }
        return true
    }
}
