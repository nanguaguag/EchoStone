package com.melonhu.echovault.ui

import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.biometric.BiometricManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AppLockGate(private val activity: ComponentActivity, private val enter: () -> Unit) {
    var open by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(true)
        private set
    var message by mutableStateOf("")
        private set
    private var epoch = 0L
    private var signal: CancellationSignal? = null

    private fun preferences() = activity.run {
        StorageTierManager.create(this).requireCeAvailable()
        getSharedPreferences("vault_lock", 0)
    }

    fun pause() {
        epoch++
        if (enabled) open = false
        signal?.cancel()
        signal = null
    }

    fun resume() {
        if (signal != null) return
        val ticket = ++epoch
        activity.lifecycleScope.launch {
            val lock = withContext(Dispatchers.IO) {
                runCatching { preferences().getBoolean("enabled", false) }.getOrDefault(true)
            }
            if (ticket != epoch) return@launch
            enabled = lock
            if (lock) authenticate(false) else allow()
        }
    }

    private fun allow() {
        open = true
        message = ""
        enter()
    }

    fun authenticate(toggle: Boolean) {
        if (signal != null || toggle != open) return
        val ticket = epoch
        val current = CancellationSignal()
        signal = current
        val manager = BiometricManager.from(activity)
        if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
            message = "请先在系统设置中录入可用的强生物识别信息"
            signal = null
            return
        }
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle(if (!toggle) "解锁回响库" else if (enabled) "关闭应用锁" else "开启应用锁")
            .setNegativeButton("取消", activity.mainExecutor) { _, _ -> if (ticket == epoch) signal = null }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            prompt.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG)
        }
        prompt.build().authenticate(current, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationError(code: Int, error: CharSequence) {
                if (ticket == epoch) {
                    signal = null
                    message = "验证未完成"
                }
            }

            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (ticket != epoch || current !== signal) return
                if (!toggle) {
                    signal = null
                    allow()
                    return
                }
                val target = !enabled
                activity.lifecycleScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { preferences().edit().putBoolean("enabled", target).commit() }.getOrDefault(false)
                    }
                    if (ticket == epoch) {
                        signal = null
                        if (saved) enabled = target
                        message = if (saved) "" else "无法保存应用锁设置"
                    }
                }
            }
        })
    }
}
