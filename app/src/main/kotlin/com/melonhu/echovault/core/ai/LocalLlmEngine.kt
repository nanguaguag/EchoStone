package com.melonhu.echovault.core.ai

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.os.UserManager
import android.system.Os
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

internal object LlmPolicy {
    const val MIN_RAM_BYTES = 7_500_000_000L

    fun hasSufficientRam(context: Context): Boolean = runCatching {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        info.totalMem >= MIN_RAM_BYTES
    }.getOrDefault(false)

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

    /** Explicit foreground user-triggered gate (e.g., post-class study notes, Exobrain RAG). */
    fun foregroundEligible(context: Context): Boolean {
        if (!AiBatchPolicy.interactiveForegroundEligible(context)) return false
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        return info.totalMem >= MIN_RAM_BYTES && !info.lowMemory
    }

    /** Auto-foreground pipeline gate: interactive + battery threshold + thermal + >= 7.5 GB RAM + !lowMemory. */
    fun foregroundAutoEligible(
        context: Context,
        settings: TranscriptionSettings = TranscriptionPrefs.load(context)
    ): Boolean {
        if (!AiBatchPolicy.foregroundAsrEligible(context, settings)) return false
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

    /** Human-readable reason when [manualEligible], [foregroundEligible], or [foregroundAutoEligible] denies LLM execution. */
    fun ineligibleReason(
        context: Context,
        requireInteractive: Boolean = false,
        settings: TranscriptionSettings? = null
    ): String? {
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (!unlocked) return "设备尚未解锁"
        val power = context.getSystemService(PowerManager::class.java) ?: return "无法读取电源状态"
        if (requireInteractive && !power.isInteractive) return "屏幕已熄灭"
        if (power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return "设备温度过高，已暂停"
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return "无法读取内存状态"
        if (info.totalMem < MIN_RAM_BYTES) return "设备总内存低于 7.5 GB，无法运行 Qwen 3B"
        if (info.lowMemory) return "系统内存紧张，已暂停"
        if (settings != null && !AiBatchPolicy.foregroundAsrEligible(context, settings)) {
            return "当前未充电且电量低于 ${settings.minBatteryPercentOnOpen}% 阈值"
        }
        return null
    }
}

internal object LocalLlmEngine {
    init { System.loadLibrary("echovault_llm") }
    private external fun generateBytes(path: String, prompt: ByteArray): ByteArray?
    private external fun generateBytesStreaming(path: String, prompt: ByteArray, listener: StreamListener?): ByteArray?
    private external fun cancelGenerate()
    private external fun releaseModel()

    internal fun interface StreamListener {
        fun onChunk(bytes: ByteArray)
    }

    private const val PREF_VERIFY_CACHE = "model_verify_cache"
    private const val SAMPLE_BYTES = 65536

    private data class CachedModel(val path: String, val key: String)

    @Volatile
    private var cachedModel: CachedModel? = null

    fun invalidateVerifyCache(context: Context) {
        cachedModel = null
        runCatching {
            context.getSharedPreferences(PREF_VERIFY_CACHE, Context.MODE_PRIVATE)
                .edit().remove(ModelManager.qwen.name).commit()
        }
    }

    internal fun computeFastFingerprint(file: File, expectedSha256: String): String {
        val inode = runCatching { Os.stat(file.path).st_ino }.getOrDefault(0L)
        val len = file.length()
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(SAMPLE_BYTES)
        RandomAccessFile(file, "r").use { raf ->
            val headCount = minOf(len, SAMPLE_BYTES.toLong()).toInt()
            if (headCount > 0) {
                raf.readFully(buf, 0, headCount)
                digest.update(buf, 0, headCount)
            }
            if (len > SAMPLE_BYTES.toLong()) {
                val tailCount = minOf(len - headCount, SAMPLE_BYTES.toLong()).toInt()
                if (tailCount > 0) {
                    raf.seek(len - tailCount)
                    raf.readFully(buf, 0, tailCount)
                    digest.update(buf, 0, tailCount)
                }
            }
        }
        val sampleHex = digest.digest().joinToString("") { "%02x".format(it) }
        return "$inode:$len:${file.lastModified()}:$sampleHex:$expectedSha256"
    }

    private fun verifiedModelPath(context: Context, manager: ModelManager): String {
        val candidate = File(manager.modelPath(ModelManager.qwen))
        if (candidate.isFile && candidate.length() == ModelManager.qwen.size) {
            val fastKey = computeFastFingerprint(candidate, ModelManager.qwen.sha256)
            val memCached = cachedModel
            if (memCached != null && memCached.path == candidate.path && memCached.key == fastKey) {
                return memCached.path
            }
            val prefs = context.getSharedPreferences(PREF_VERIFY_CACHE, Context.MODE_PRIVATE)
            if (prefs.getString(ModelManager.qwen.name, null) == fastKey) {
                cachedModel = CachedModel(candidate.path, fastKey)
                return candidate.path
            }
        }
        val verified = manager.verified(ModelManager.qwen)
        val newKey = computeFastFingerprint(verified, ModelManager.qwen.sha256)
        runCatching {
            context.getSharedPreferences(PREF_VERIFY_CACHE, Context.MODE_PRIVATE)
                .edit().putString(ModelManager.qwen.name, newKey).apply()
        }
        cachedModel = CachedModel(verified.path, newKey)
        return verified.path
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

    fun runForegroundStreaming(
        context: Context,
        manager: ModelManager,
        prompt: String,
        onToken: (String) -> Unit
    ): String {
        require(prompt.length in 1..2048 && LlmPolicy.foregroundEligible(context))
        val path = verifiedModelPath(context, manager)
        check(LlmPolicy.foregroundEligible(context))
        val listener = StreamListener { bytes ->
            if (bytes.isNotEmpty()) onToken(bytes.decodeToString())
        }
        return checkNotNull(generateBytesStreaming(path, prompt.encodeToByteArray(), listener)).decodeToString()
    }

    fun runForegroundAuto(
        context: Context,
        manager: ModelManager,
        prompt: String,
        settings: TranscriptionSettings
    ): String {
        require(prompt.length in 1..2048 && LlmPolicy.foregroundAutoEligible(context, settings))
        val path = verifiedModelPath(context, manager)
        check(LlmPolicy.foregroundAutoEligible(context, settings))
        return checkNotNull(generateBytes(path, prompt.encodeToByteArray())).decodeToString()
    }

    fun runManual(context: Context, manager: ModelManager, prompt: String): String {
        require(prompt.length in 1..2048 && LlmPolicy.manualEligible(context))
        val path = verifiedModelPath(context, manager)
        check(LlmPolicy.manualEligible(context))
        return checkNotNull(generateBytes(path, prompt.encodeToByteArray())).decodeToString()
    }

    fun cancel() {
        runCatching { cancelGenerate() }
    }

    fun release() {
        cachedModel = null
        runCatching { releaseModel() }
    }
}
