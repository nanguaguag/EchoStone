package com.melonhu.echovault.core.ai

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.os.UserManager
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

    /** Human-readable reason when [manualEligible] or [foregroundEligible] denies LLM execution. */
    fun ineligibleReason(context: Context, requireInteractive: Boolean = false): String? {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (!unlocked) return "设备尚未解锁"
        val power = context.getSystemService(PowerManager::class.java) ?: return "无法读取电源状态"
        if (requireInteractive && !power.isInteractive) return "屏幕已熄灭"
        if (power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return "设备温度过高，已暂停"
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return "无法读取内存状态"
        if (info.totalMem < MIN_RAM_BYTES) return "设备总内存低于 7.5 GB，无法运行 Qwen 3B"
        if (info.lowMemory) return "系统内存紧张，已暂停"
        return null
    }
}

internal object LocalLlmEngine {
    init { System.loadLibrary("echovault_llm") }
    private external fun generateBytes(path: String, prompt: ByteArray): ByteArray?
    private external fun releaseModel()

    @Volatile
    private var verifiedPath: String? = null

    private fun verifiedModelPath(context: Context, manager: ModelManager): String {
        val cached = verifiedPath
        if (cached != null && File(cached).isFile) return cached
        val candidate = File(manager.modelPath(ModelManager.qwen))
        if (candidate.isFile && candidate.length() == ModelManager.qwen.size) {
            val prefs = context.getSharedPreferences("model_verify_cache", Context.MODE_PRIVATE)
            val savedKey = prefs.getString(ModelManager.qwen.name, null)
            val currentKey = "${candidate.length()}:${candidate.lastModified()}:${ModelManager.qwen.sha256}"
            if (savedKey == currentKey) {
                verifiedPath = candidate.path
                return candidate.path
            }
        }
        val verified = manager.verified(ModelManager.qwen)
        val newKey = "${verified.length()}:${verified.lastModified()}:${ModelManager.qwen.sha256}"
        runCatching {
            context.getSharedPreferences("model_verify_cache", Context.MODE_PRIVATE)
                .edit().putString(ModelManager.qwen.name, newKey).apply()
        }
        return verified.path.also { verifiedPath = it }
    }

    fun run(context: Context, manager: ModelManager, prompt: String): String {
        require(prompt.length in 1..2048 && LlmPolicy.eligible(context))
        val path = verifiedModelPath(context, manager)
        check(LlmPolicy.eligible(context))
        return checkNotNull(generateBytes(path, prompt.encodeToByteArray())).decodeToString()
    }

    fun runForeground(context: Context, manager: ModelManager, prompt: String): String {
        require(prompt.length in 1..2048 && LlmPolicy.foregroundEligible(context))
        val path = verifiedModelPath(context, manager)
        check(LlmPolicy.foregroundEligible(context))
        return checkNotNull(generateBytes(path, prompt.encodeToByteArray())).decodeToString()
    }

    fun runManual(context: Context, manager: ModelManager, prompt: String): String {
        require(prompt.length in 1..2048 && LlmPolicy.manualEligible(context))
        val path = verifiedModelPath(context, manager)
        check(LlmPolicy.manualEligible(context))
        return checkNotNull(generateBytes(path, prompt.encodeToByteArray())).decodeToString()
    }

    fun release() {
        verifiedPath = null
        runCatching { releaseModel() }
    }
}
