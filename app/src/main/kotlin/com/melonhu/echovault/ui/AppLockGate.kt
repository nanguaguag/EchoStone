package com.melonhu.echovault.ui

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.melonhu.echovault.crypto.DuressWipeManager
import com.melonhu.echovault.crypto.PinCheckResult
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AppLockGate(
    private val activity: FragmentActivity,
    private val enter: () -> Unit,
    private val closeStore: () -> Unit = {}
) {
    var ready by mutableStateOf(false)
        private set
    var open by mutableStateOf(false)
        private set
    var everUnlocked by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(false)
        private set
    var pinConfigured by mutableStateOf(false)
        private set
    var decoyMode by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    private var epoch = 0L
    private var activePrompt: BiometricPrompt? = null
    private var skipNextStopLock = false

    private fun preferences() = activity.run {
        StorageTierManager.create(this).requireCeAvailable()
        getSharedPreferences("vault_lock", 0)
    }

    /** Suppress locking across a single in-app SAF document picker or system settings transition. */
    fun suppressNextStopLock() {
        skipNextStopLock = true
    }

    fun onStop() {
        epoch++
        activePrompt?.cancelAuthentication()
        activePrompt = null
        if (skipNextStopLock) {
            skipNextStopLock = false
            return
        }
        if (enabled && !decoyMode) open = false
    }

    fun resume() {
        if (decoyMode || activePrompt != null) return
        val ticket = ++epoch
        activity.lifecycleScope.launch {
            val (lock, hasPin) = withContext(Dispatchers.IO) {
                val storage = StorageTierManager.create(activity)
                val lockEnabled = runCatching { preferences().getBoolean("enabled", false) }.getOrDefault(false)
                val pins = runCatching { DuressWipeManager(storage).isConfigured() }.getOrDefault(false)
                lockEnabled to pins
            }
            if (ticket != epoch) return@launch
            enabled = lock
            pinConfigured = hasPin
            ready = true
            if (!lock) {
                allow()
            } else if (!open) {
                val canBio = BiometricManager.from(activity)
                    .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                    BiometricManager.BIOMETRIC_SUCCESS
                if (canBio) authenticate(false)
                else if (!hasPin) message = "系统生物识别已移除，请先录入生物识别或重新配置访问口令"
            }
        }
    }

    private fun allow() {
        open = true
        everUnlocked = true
        message = ""
        enter()
    }

    fun refreshPinState() {
        activity.lifecycleScope.launch {
            pinConfigured = withContext(Dispatchers.IO) {
                runCatching { DuressWipeManager(StorageTierManager.create(activity)).isConfigured() }.getOrDefault(false)
            }
        }
    }

    fun submitPin(pin: String) {
        if (decoyMode) return
        val ticket = epoch
        activity.lifecycleScope.launch {
            val storage = StorageTierManager.create(activity)
            val manager = DuressWipeManager(storage)
            val result = withContext(Dispatchers.IO) { manager.verifyPin(pin) }
            if (ticket != epoch) return@launch
            when (result) {
                PinCheckResult.NORMAL -> allow()
                PinCheckResult.DURESS -> {
                    activePrompt?.cancelAuthentication()
                    activePrompt = null
                    message = ""
                    manager.executeDuressWipe(
                        context = activity.applicationContext,
                        closeMainStore = closeStore
                    )
                    decoyMode = true
                    open = true
                }
                PinCheckResult.INVALID -> message = "访问口令不正确"
                PinCheckResult.UNCONFIGURED -> message = "尚未配置访问口令"
            }
        }
    }

    fun authenticate(toggle: Boolean) {
        if (activePrompt != null || toggle != open) return
        val ticket = epoch
        val manager = BiometricManager.from(activity)
        if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
            if (toggle && enabled && !pinConfigured) {
                // Allow disabling lock if biometrics were removed by the OS to avoid permanent lockout.
                activity.lifecycleScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { preferences().edit().putBoolean("enabled", false).commit() }.getOrDefault(false)
                    }
                    if (ticket == epoch && saved) {
                        enabled = false
                        message = ""
                    }
                }
            } else {
                message = "请先在系统设置中录入可用的强生物识别信息，或使用访问口令"
            }
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (ticket == epoch) {
                    activePrompt = null
                    message = if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_USER_CANCELED
                    ) "" else "验证未完成"
                }
            }

            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (ticket != epoch) return
                activePrompt = null
                if (!toggle) {
                    allow()
                    return
                }
                val target = !enabled
                activity.lifecycleScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { preferences().edit().putBoolean("enabled", target).commit() }.getOrDefault(false)
                    }
                    if (ticket == epoch) {
                        if (saved) enabled = target
                        message = if (saved) "" else "无法保存应用锁设置"
                    }
                }
            }
        })
        activePrompt = prompt
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(if (!toggle) "解锁回响库" else if (enabled) "关闭应用锁" else "开启应用锁")
            .setNegativeButtonText(if (!toggle && pinConfigured) "使用口令" else "取消")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info)
    }
}
