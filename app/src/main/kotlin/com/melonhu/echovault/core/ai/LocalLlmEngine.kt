package com.melonhu.echovault.core.ai

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager

internal object LlmPolicy {
    fun permits(batch: Boolean, idle: Boolean, total: Long, low: Boolean) =
        batch && idle && total >= 7_500_000_000L && !low

    fun eligible(context: Context): Boolean {
        if (!AiBatchPolicy.eligible(context)) return false
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        val idle = context.getSystemService(PowerManager::class.java)?.isDeviceIdleMode == true
        return permits(true, idle, info.totalMem, info.lowMemory)
    }
}

internal object LocalLlmEngine {
    init { System.loadLibrary("echovault_llm") }
    private external fun generateBytes(path: String, prompt: ByteArray): ByteArray?

    fun run(context: Context, manager: ModelManager, prompt: String): String {
        require(prompt.length in 1..2048 && LlmPolicy.eligible(context))
        val file = manager.verified(ModelManager.qwen)
        check(LlmPolicy.eligible(context))
        return checkNotNull(generateBytes(file.path, prompt.encodeToByteArray())).decodeToString()
    }
}
