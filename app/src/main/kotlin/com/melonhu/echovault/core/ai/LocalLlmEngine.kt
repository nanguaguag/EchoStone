package com.melonhu.echovault.core.ai

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import java.io.File

internal object LlmPolicy {
    const val MIN_RAM_BYTES = 7_500_000_000L

    fun permits(batch: Boolean, screenOffOrIdle: Boolean, total: Long, low: Boolean) =
        batch && screenOffOrIdle && total >= MIN_RAM_BYTES && !low

    /**
     * Unattended batch gate: charging + screen off + unlocked + non-severe thermal
     * + >= 8 GB class RAM + no lowMemory signal.
     */
    fun eligible(context: Context): Boolean {
        if (!AiBatchPolicy.eligibleStrict(context, requireWifi = false)) return false
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        val screenOff = context.getSystemService(PowerManager::class.java)?.isInteractive == false
        return permits(true, screenOff, info.totalMem, info.lowMemory)
    }

    /** Explicit foreground user-triggered gate (e.g., post-class study notes). */
    fun foregroundEligible(context: Context): Boolean {
        val power = context.getSystemService(PowerManager::class.java) ?: return false
        if (!power.isInteractive || power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return false
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        return info.totalMem >= MIN_RAM_BYTES && !info.lowMemory
    }

    /** Explicit user-triggered manual digest gate (continues in background; keeps RAM/thermal/memory protection). */
    fun manualEligible(context: Context): Boolean {
        if (!AiBatchPolicy.manualBackgroundEligible(context)) return false
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        return info.totalMem >= MIN_RAM_BYTES && !info.lowMemory
    }
}

internal object LocalLlmEngine {
    init { System.loadLibrary("echovault_llm") }
    private external fun generateBytes(path: String, prompt: ByteArray): ByteArray?
    private external fun releaseModel()

    @Volatile
    private var verifiedPath: String? = null

    private fun verifiedModelPath(manager: ModelManager): String {
        val cached = verifiedPath
        if (cached != null && File(cached).isFile) return cached
        return manager.verified(ModelManager.qwen).path.also { verifiedPath = it }
    }

    fun run(context: Context, manager: ModelManager, prompt: String): String {
        require(prompt.length in 1..2048 && LlmPolicy.eligible(context))
        val path = verifiedModelPath(manager)
        check(LlmPolicy.eligible(context))
        return checkNotNull(generateBytes(path, prompt.encodeToByteArray())).decodeToString()
    }

    fun runForeground(context: Context, manager: ModelManager, prompt: String): String {
        require(prompt.length in 1..2048 && LlmPolicy.foregroundEligible(context))
        val path = verifiedModelPath(manager)
        check(LlmPolicy.foregroundEligible(context))
        return checkNotNull(generateBytes(path, prompt.encodeToByteArray())).decodeToString()
    }

    fun runManual(context: Context, manager: ModelManager, prompt: String): String {
        require(prompt.length in 1..2048 && LlmPolicy.manualEligible(context))
        val path = verifiedModelPath(manager)
        check(LlmPolicy.manualEligible(context))
        return checkNotNull(generateBytes(path, prompt.encodeToByteArray())).decodeToString()
    }

    fun release() {
        verifiedPath = null
        runCatching { releaseModel() }
    }
}
