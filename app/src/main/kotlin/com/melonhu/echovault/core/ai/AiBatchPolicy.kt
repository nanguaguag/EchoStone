package com.melonhu.echovault.core.ai

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Bundle
import android.os.PowerManager
import android.os.UserManager
import kotlinx.coroutines.sync.Mutex

internal object OfflineAiPipelineLock {
    val mutex = Mutex()
}

internal data class TranscriptionSettings(
    val transcribeOnCharging: Boolean = true,
    val requireScreenOffWhenCharging: Boolean = false,
    val autoTranscribeOnOpen: Boolean = true,
    val minBatteryPercentOnOpen: Int = 20
) {
    fun putInto(bundle: Bundle): Bundle = bundle.apply {
        putBoolean(KEY_BUNDLE_PRESENT, true)
        putBoolean(KEY_BUNDLE_ON_CHARGING, transcribeOnCharging)
        putBoolean(KEY_BUNDLE_REQUIRE_SCREEN_OFF, requireScreenOffWhenCharging)
        putBoolean(KEY_BUNDLE_ON_OPEN, autoTranscribeOnOpen)
        putInt(KEY_BUNDLE_MIN_BATTERY, minBatteryPercentOnOpen.coerceIn(10, 80))
    }

    fun toBundle(): Bundle = putInto(Bundle())

    companion object {
        private const val KEY_BUNDLE_PRESENT = "cfg_present"
        private const val KEY_BUNDLE_ON_CHARGING = "cfg_on_charging"
        private const val KEY_BUNDLE_REQUIRE_SCREEN_OFF = "cfg_require_screen_off"
        private const val KEY_BUNDLE_ON_OPEN = "cfg_on_open"
        private const val KEY_BUNDLE_MIN_BATTERY = "cfg_min_battery"

        fun fromBundle(bundle: Bundle): TranscriptionSettings? {
            if (!bundle.getBoolean(KEY_BUNDLE_PRESENT, false)) return null
            return TranscriptionSettings(
                transcribeOnCharging = bundle.getBoolean(KEY_BUNDLE_ON_CHARGING, true),
                requireScreenOffWhenCharging = bundle.getBoolean(KEY_BUNDLE_REQUIRE_SCREEN_OFF, false),
                autoTranscribeOnOpen = bundle.getBoolean(KEY_BUNDLE_ON_OPEN, true),
                minBatteryPercentOnOpen = bundle.getInt(KEY_BUNDLE_MIN_BATTERY, 20).coerceIn(10, 80)
            )
        }
    }
}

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
        requireWifi: Boolean = true,
        lowMemory: Boolean = false
    ) = unlocked && charging && plugged && (!requireScreenOff || !interactive) &&
        thermal in 0 until PowerManager.THERMAL_STATUS_SEVERE && !lowMemory && (!requireWifi || wifi) && ready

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

    fun interactiveForegroundPermits(
        unlocked: Boolean,
        interactive: Boolean,
        thermal: Int,
        lowMemory: Boolean
    ) = unlocked && interactive && thermal in 0 until PowerManager.THERMAL_STATUS_SEVERE && !lowMemory

    /** Interactive foreground gate (Exobrain RAG, Classroom captions, embedQuery). */
    fun interactiveForegroundEligible(context: Context): Boolean = runCatching {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        val power = context.getSystemService(PowerManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        interactiveForegroundPermits(
            unlocked = unlocked,
            interactive = power.isInteractive,
            thermal = power.currentThermalStatus,
            lowMemory = info.lowMemory
        )
    }.getOrDefault(false)

    /** Strict policy for remote cold-archive upload and unattended heavy jobs. */
    fun eligibleStrict(context: Context, requireWifi: Boolean = true): Boolean = runCatching {
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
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
            requireWifi = requireWifi,
            lowMemory = info.lowMemory
        )
    }.getOrDefault(false)

    /** Local charging transcription/indexing policy: no time-of-day or Wi-Fi restriction. */
    fun eligible(context: Context, settings: TranscriptionSettings = TranscriptionPrefs.load(context)): Boolean = runCatching {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (!unlocked) return false
        if (!settings.transcribeOnCharging) return false
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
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
            requireWifi = false,
            lowMemory = info.lowMemory
        )
    }.getOrDefault(false)

    /** Foreground app-open transcription/pipeline gate (user-cancellable, thermal/RAM/battery protected). */
    fun foregroundAsrEligible(
        context: Context,
        settings: TranscriptionSettings = TranscriptionPrefs.load(context)
    ): Boolean = runCatching {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (!unlocked) return false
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

    fun thermalStatusLabel(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "正常"
        PowerManager.THERMAL_STATUS_LIGHT -> "轻度升温"
        PowerManager.THERMAL_STATUS_MODERATE -> "中度发热"
        PowerManager.THERMAL_STATUS_SEVERE -> "严重发热"
        PowerManager.THERMAL_STATUS_CRITICAL -> "临界过热"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "紧急过热"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "关机级过热"
        else -> "未知状态($status)"
    }

    internal fun formatManualDenyReason(
        unlocked: Boolean,
        thermal: Int,
        lowMemory: Boolean,
        availMemMb: Long
    ): String? = when {
        !unlocked -> "设备尚未解锁，无法访问加密数据"
        thermal < 0 || thermal >= PowerManager.THERMAL_STATUS_SEVERE ->
            "当前系统温控为「${thermalStatusLabel(thermal)}」(状态 $thermal)，为防过热已暂停"
        lowMemory -> "系统可用内存过低（剩余约 ${availMemMb.coerceAtLeast(0L)} MB），已暂停"
        else -> null
    }

    internal fun formatForegroundDenyReason(
        unlocked: Boolean,
        interactive: Boolean,
        thermal: Int,
        lowMemory: Boolean,
        availMemMb: Long,
        charging: Boolean,
        batteryPercent: Int,
        minBatteryPercent: Int
    ): String? = when {
        !unlocked -> "设备尚未解锁，无法访问加密数据"
        !interactive -> "应用已切至后台或息屏，前台处理已暂停"
        thermal < 0 || thermal >= PowerManager.THERMAL_STATUS_SEVERE ->
            "当前系统温控为「${thermalStatusLabel(thermal)}」(状态 $thermal)，为防过热已暂停"
        lowMemory -> "系统可用内存过低（剩余约 ${availMemMb.coerceAtLeast(0L)} MB），已暂停"
        !charging && batteryPercent < minBatteryPercent ->
            "当前电量 ${batteryPercent}% 低于设定阈值 ${minBatteryPercent}%（未充电），已暂停"
        else -> null
    }

    fun manualBackgroundDenyReason(context: Context): String? = runCatching {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (!unlocked) return "设备尚未解锁，无法访问加密数据"
        val power = context.getSystemService(PowerManager::class.java) ?: return "无法读取系统温控状态，已暂停"
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
            ?: return "无法读取系统内存状态，已暂停"
        formatManualDenyReason(
            unlocked = true,
            thermal = power.currentThermalStatus,
            lowMemory = info.lowMemory,
            availMemMb = info.availMem / (1024L * 1024L)
        )
    }.getOrElse { "读取设备运行状态异常，已暂停" }

    fun foregroundAsrDenyReason(
        context: Context,
        settings: TranscriptionSettings = TranscriptionPrefs.load(context)
    ): String? = runCatching {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (!unlocked) return "设备尚未解锁，无法访问加密数据"
        val power = context.getSystemService(PowerManager::class.java) ?: return "无法读取系统温控状态，已暂停"
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
            ?: return "无法读取系统内存状态，已暂停"
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val percent = if (level >= 0) (level * 100) / scale else 0
        val charging = context.getSystemService(BatteryManager::class.java)?.isCharging == true
        formatForegroundDenyReason(
            unlocked = true,
            interactive = power.isInteractive,
            thermal = power.currentThermalStatus,
            lowMemory = info.lowMemory,
            availMemMb = info.availMem / (1024L * 1024L),
            charging = charging,
            batteryPercent = percent,
            minBatteryPercent = settings.minBatteryPercentOnOpen
        )
    }.getOrElse { "读取设备运行状态异常，已暂停" }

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
