package com.melonhu.echovault.core.ai

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.os.UserManager

internal data class TranscriptionSettings(
    val transcribeOnCharging: Boolean = true,
    val requireScreenOffWhenCharging: Boolean = false,
    val autoTranscribeOnOpen: Boolean = true,
    val minBatteryPercentOnOpen: Int = 20
)

internal object TranscriptionPrefs {
    private const val PREF_NAME = "transcription_prefs"
    private const val KEY_ON_CHARGING = "on_charging"
    private const val KEY_REQUIRE_SCREEN_OFF = "require_screen_off"
    private const val KEY_ON_OPEN = "on_open"
    private const val KEY_MIN_BATTERY = "min_battery"
    val batteryPresets = listOf(10, 20, 30, 50)

    fun load(context: Context): TranscriptionSettings = runCatching {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val minBat = prefs.getInt(KEY_MIN_BATTERY, 20).coerceIn(10, 80)
        TranscriptionSettings(
            transcribeOnCharging = prefs.getBoolean(KEY_ON_CHARGING, true),
            requireScreenOffWhenCharging = prefs.getBoolean(KEY_REQUIRE_SCREEN_OFF, false),
            autoTranscribeOnOpen = prefs.getBoolean(KEY_ON_OPEN, true),
            minBatteryPercentOnOpen = minBat
        )
    }.getOrDefault(TranscriptionSettings())

    fun save(context: Context, settings: TranscriptionSettings) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ON_CHARGING, settings.transcribeOnCharging)
            .putBoolean(KEY_REQUIRE_SCREEN_OFF, settings.requireScreenOffWhenCharging)
            .putBoolean(KEY_ON_OPEN, settings.autoTranscribeOnOpen)
            .putInt(KEY_MIN_BATTERY, settings.minBatteryPercentOnOpen.coerceIn(10, 80))
            .commit()
    }
}

internal object AiBatchPolicy {
    fun permits(
        unlocked: Boolean,
        charging: Boolean,
        plugged: Boolean,
        interactive: Boolean,
        thermal: Int,
        wifi: Boolean,
        ready: Boolean,
        requireScreenOff: Boolean = true,
        requireWifi: Boolean = true
    ) = unlocked && charging && plugged && (!requireScreenOff || !interactive) &&
        thermal in 0 until PowerManager.THERMAL_STATUS_SEVERE && (!requireWifi || wifi) && ready

    fun foregroundAsrPermits(
        unlocked: Boolean,
        interactive: Boolean,
        thermal: Int,
        lowMemory: Boolean,
        charging: Boolean,
        batteryPercent: Int,
        minBatteryPercent: Int
    ) = unlocked && interactive && thermal in 0 until PowerManager.THERMAL_STATUS_SEVERE &&
        !lowMemory && (charging || batteryPercent >= minBatteryPercent)

    /** Strict policy for remote cold-archive upload and unattended heavy jobs. */
    fun eligibleStrict(context: Context, requireWifi: Boolean = true): Boolean = runCatching {
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val wifi = if (requireWifi) {
            val network = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
            val caps = network.getNetworkCapabilities(network.activeNetwork) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } else true
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        permits(
            unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true,
            charging = context.getSystemService(BatteryManager::class.java)?.isCharging == true,
            plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            interactive = power.isInteractive,
            thermal = power.currentThermalStatus,
            wifi = wifi,
            ready = true,
            requireScreenOff = true,
            requireWifi = requireWifi
        )
    }.getOrDefault(false)

    /** Local charging transcription/indexing policy: no time-of-day or Wi-Fi restriction. */
    fun eligible(context: Context): Boolean = runCatching {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (!unlocked) return false
        val settings = TranscriptionPrefs.load(context)
        if (!settings.transcribeOnCharging) return false
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        permits(
            unlocked = true,
            charging = context.getSystemService(BatteryManager::class.java)?.isCharging == true,
            plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            interactive = power.isInteractive,
            thermal = power.currentThermalStatus,
            wifi = true,
            ready = true,
            requireScreenOff = settings.requireScreenOffWhenCharging,
            requireWifi = false
        )
    }.getOrDefault(false)

    /** Foreground app-open transcription gate (user-cancellable, thermal/RAM/battery protected). */
    fun foregroundAsrEligible(context: Context): Boolean = runCatching {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (!unlocked) return false
        val settings = TranscriptionPrefs.load(context)
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val percent = if (level >= 0) (level * 100) / scale else 0
        val charging = context.getSystemService(BatteryManager::class.java)?.isCharging == true
        foregroundAsrPermits(
            unlocked = true,
            interactive = power.isInteractive,
            thermal = power.currentThermalStatus,
            lowMemory = info.lowMemory,
            charging = charging,
            batteryPercent = percent,
            minBatteryPercent = settings.minBatteryPercentOnOpen
        )
    }.getOrDefault(false)

    fun manualBackgroundPermits(
        unlocked: Boolean,
        thermal: Int,
        lowMemory: Boolean
    ) = unlocked && thermal in 0 until PowerManager.THERMAL_STATUS_SEVERE && !lowMemory

    /** Explicit user-started manual batch gate: continues in background while preserving thermal & memory safety. */
    fun manualBackgroundEligible(context: Context): Boolean = runCatching {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (!unlocked) return false
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        manualBackgroundPermits(
            unlocked = true,
            thermal = power.currentThermalStatus,
            lowMemory = info.lowMemory
        )
    }.getOrDefault(false)

    suspend fun <T> batch(items: List<T>, allowed: () -> Boolean, process: suspend (T) -> Boolean): Boolean {
        for (item in items) {
            if (!allowed() || !process(item) || !allowed()) return false
        }
        return true
    }
}
