package com.melonhu.echovault.ui

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import com.melonhu.echovault.crypto.DuressWipeManager
import com.melonhu.echovault.crypto.PinCheckResult
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class StopLockSuppressor(
    private val ttlMs: Long = 5_000L,
    private val returnWindowMs: Long = 60_000L,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }
) {
    private var armedExpiresAtMs = 0L
    private var armedIsSaf = false
    private var externalStopAtMs: Long? = null
    private var externalIsSaf = false
    private var safCallbackReceived = false
    private var screenOffObserved = false

    fun suppress(isSaf: Boolean = false) {
        armedExpiresAtMs = clock() + ttlMs
        armedIsSaf = isSaf
    }

    fun clear() {
        armedExpiresAtMs = 0L
        armedIsSaf = false
        externalStopAtMs = null
        externalIsSaf = false
        safCallbackReceived = false
        screenOffObserved = false
    }

    fun notifyScreenOff() {
        if (externalStopAtMs != null) {
            screenOffObserved = true
        }
        if (armedExpiresAtMs != 0L) {
            armedExpiresAtMs = 0L
            armedIsSaf = false
        }
    }

    fun markSafCallback() {
        if (externalStopAtMs != null) {
            safCallbackReceived = true
        }
    }

    fun consume(): Boolean = consumeOnStop()

    fun consumeOnStop(): Boolean {
        val now = clock()
        val active = armedExpiresAtMs != 0L && now <= armedExpiresAtMs
        val isSaf = armedIsSaf
        armedExpiresAtMs = 0L
        armedIsSaf = false
        if (active) {
            externalStopAtMs = now
            externalIsSaf = isSaf
            safCallbackReceived = false
            screenOffObserved = false
            return true
        }
        externalStopAtMs = null
        externalIsSaf = false
        safCallbackReceived = false
        screenOffObserved = false
        return false
    }

    /**
     * Evaluates on resume whether a suppressed external-activity stop must now force relock.
     * Returns true if an external transition was active and either the screen/device locked or
     * the elapsed absence exceeded [returnWindowMs] without an explicit SAF callback.
     */
    fun evaluateRelockOnResume(deviceLocked: Boolean): Boolean {
        val stopAt = externalStopAtMs ?: return false
        val elapsed = clock() - stopAt
        val expired = elapsed < 0L || (elapsed > returnWindowMs && !(externalIsSaf && safCallbackReceived))
        val shouldRelock = deviceLocked || screenOffObserved || expired
        externalStopAtMs = null
        externalIsSaf = false
        safCallbackReceived = false
        screenOffObserved = false
        return shouldRelock
    }

    fun snapshotState(): LongArray = longArrayOf(
        armedExpiresAtMs,
        if (armedIsSaf) 1L else 0L,
        externalStopAtMs ?: -1L,
        if (externalIsSaf) 1L else 0L,
        if (safCallbackReceived) 1L else 0L,
        if (screenOffObserved) 1L else 0L
    )

    fun restoreState(state: LongArray) {
        if (state.size != 6) return
        armedExpiresAtMs = state[0]
        armedIsSaf = state[1] == 1L
        externalStopAtMs = state[2].takeIf { it >= 0L }
        externalIsSaf = state[3] == 1L
        safCallbackReceived = state[4] == 1L
        screenOffObserved = state[5] == 1L
    }
}

internal class AppLockRetentionViewModel : ViewModel() {
    var hasState: Boolean = false
    var open: Boolean = false
    var everUnlocked: Boolean = false
    var enabled: Boolean = false
    var pinConfigured: Boolean = false
    var ready: Boolean = false
    var disguiseEnabled: Boolean = false
    var suppressorState: LongArray = LongArray(0)

    fun save(gate: AppLockGate, disguised: Boolean) {
        hasState = true
        open = gate.open
        everUnlocked = gate.everUnlocked
        enabled = gate.enabled
        pinConfigured = gate.pinConfigured
        ready = gate.ready
        disguiseEnabled = disguised
        suppressorState = gate.snapshotSuppressorState()
    }

    fun clear() {
        hasState = false
        open = false
        everUnlocked = false
        disguiseEnabled = false
        suppressorState = LongArray(0)
    }
}

internal class AppLockGate(
    private val activity: FragmentActivity,
    private val enter: () -> Unit,
    private val closeStore: suspend () -> Unit = {},
    private val onForcedRelock: () -> Unit = {}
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
    var submittingPin by mutableStateOf(false)
        private set
    var pendingPinToggle by mutableStateOf(false)
        private set
    var togglePinError by mutableStateOf("")
        private set
    var togglePinBusy by mutableStateOf(false)
        private set

    private var epoch = 0L
    private var activePrompt: BiometricPrompt? = null
    private val stopSuppressor = StopLockSuppressor()
    private var screenOffRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                stopSuppressor.notifyScreenOff()
                if (enabled && !decoyMode) {
                    epoch++
                    activePrompt?.cancelAuthentication()
                    activePrompt = null
                    open = false
                    onForcedRelock()
                }
            }
        }
    }

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                if (!screenOffRegistered) {
                    runCatching {
                        ContextCompat.registerReceiver(
                            activity,
                            screenOffReceiver,
                            IntentFilter(Intent.ACTION_SCREEN_OFF),
                            ContextCompat.RECEIVER_NOT_EXPORTED
                        )
                        screenOffRegistered = true
                    }
                }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                if (screenOffRegistered) {
                    runCatching { activity.unregisterReceiver(screenOffReceiver) }
                    screenOffRegistered = false
                }
            }
        })
    }

    private fun preferences() = activity.run {
        StorageTierManager.create(this).requireCeAvailable()
        getSharedPreferences("vault_lock", 0)
    }

    private fun isDeviceLocked(): Boolean =
        activity.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true

    fun canStrongBiometric(): Boolean =
        BiometricManager.from(activity)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS

    /** Suppress locking across a single short external Settings / browser / Activity transition. */
    fun suppressNextStopLock() = stopSuppressor.suppress(isSaf = false)

    /** Suppress locking across a SAF document picker or permission dialog (requires callback if >60s). */
    fun suppressNextStopLockForSaf() = stopSuppressor.suppress(isSaf = true)

    fun markSafCallback() = stopSuppressor.markSafCallback()

    fun clearSuppressedStopLock() = stopSuppressor.clear()

    internal fun snapshotSuppressorState(): LongArray = stopSuppressor.snapshotState()

    internal fun restoreFromConfigChange(retention: AppLockRetentionViewModel) {
        if (!retention.hasState || decoyMode) return
        ready = retention.ready
        enabled = retention.enabled
        pinConfigured = retention.pinConfigured
        everUnlocked = retention.everUnlocked
        open = retention.open
        stopSuppressor.restoreState(retention.suppressorState)
    }

    fun evaluateExternalReturnOnResume(): Boolean {
        val relock = stopSuppressor.evaluateRelockOnResume(isDeviceLocked())
        if (relock) {
            epoch++
            activePrompt?.cancelAuthentication()
            activePrompt = null
            if (enabled && !decoyMode) {
                open = false
            }
            onForcedRelock()
        }
        return relock
    }

    fun lockForDisguise() {
        epoch++
        activePrompt?.cancelAuthentication()
        activePrompt = null
        stopSuppressor.clear()
        pendingPinToggle = false
        togglePinError = ""
        if (!decoyMode) open = false
    }

    fun activateDuressDecoy() {
        epoch++
        activePrompt?.cancelAuthentication()
        activePrompt = null
        stopSuppressor.clear()
        pendingPinToggle = false
        togglePinError = ""
        message = ""
        decoyMode = true
        open = true
    }

    fun onStop(): Boolean {
        epoch++
        activePrompt?.cancelAuthentication()
        activePrompt = null
        if (stopSuppressor.consumeOnStop()) return true
        if (enabled && !decoyMode) open = false
        return false
    }

    fun resume() {
        if (decoyMode) return
        evaluateExternalReturnOnResume()
        if (activePrompt != null) return
        val ticket = ++epoch
        activity.lifecycleScope.launch {
            val (lock, hasPin) = withContext(Dispatchers.IO) {
                val storage = StorageTierManager.create(activity)
                // Fail closed if CE lock preference cannot be read.
                val lockEnabled = runCatching { preferences().getBoolean("enabled", false) }.getOrDefault(true)
                val pins = runCatching { DuressWipeManager(storage).isConfigured() }.getOrDefault(false)
                lockEnabled to pins
            }
            if (ticket != epoch || decoyMode) return@launch
            enabled = lock
            pinConfigured = hasPin
            ready = true
            if (!lock) {
                allow()
            } else if (!open) {
                if (canStrongBiometric()) authenticate(false)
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
        if (decoyMode || submittingPin) return
        submittingPin = true
        val ticket = epoch
        activity.lifecycleScope.launch {
            try {
                val storage = StorageTierManager.create(activity)
                val manager = DuressWipeManager(storage)
                val result = withContext(Dispatchers.IO + NonCancellable) { manager.verifyPin(pin) }
                if (result == PinCheckResult.DURESS) {
                    withContext(NonCancellable) {
                        withContext(Dispatchers.Main.immediate) {
                            activePrompt?.cancelAuthentication()
                            activePrompt = null
                            message = ""
                        }
                        val wiped = manager.executeDuressWipe(
                            context = activity.applicationContext,
                            closeMainStore = closeStore
                        )
                        if (!wiped) {
                            android.util.Log.w("EchoVaultSecurity", "Duress wipe reported incomplete cleanup")
                        }
                        withContext(Dispatchers.Main.immediate) {
                            decoyMode = true
                            open = true
                        }
                    }
                    return@launch
                }
                if (ticket != epoch) return@launch
                when (result) {
                    PinCheckResult.NORMAL -> allow()
                    PinCheckResult.INVALID -> message = "访问口令不正确"
                    PinCheckResult.UNCONFIGURED -> message = "尚未配置访问口令"
                    PinCheckResult.DURESS -> Unit
                }
            } finally {
                submittingPin = false
            }
        }
    }

    fun requestToggle() {
        if (activePrompt != null || pendingPinToggle || togglePinBusy) return
        if (canStrongBiometric()) {
            authenticate(true)
            return
        }
        if (pinConfigured) {
            togglePinError = ""
            pendingPinToggle = true
            return
        }
        val ticket = epoch
        if (enabled) {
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
            message = "请先在系统设置中录入强生物识别信息，或在下方设置双口令"
        }
    }

    fun cancelPinToggle() {
        pendingPinToggle = false
        togglePinError = ""
    }

    fun submitTogglePin(pin: String) {
        if (!pendingPinToggle || togglePinBusy || decoyMode) return
        togglePinBusy = true
        togglePinError = ""
        val target = !enabled
        val ticket = epoch
        activity.lifecycleScope.launch {
            try {
                val storage = StorageTierManager.create(activity)
                val manager = DuressWipeManager(storage)
                val result = withContext(Dispatchers.IO + NonCancellable) { manager.verifyPin(pin) }
                if (result == PinCheckResult.DURESS) {
                    withContext(NonCancellable) {
                        withContext(Dispatchers.Main.immediate) {
                            pendingPinToggle = false
                            togglePinError = ""
                            message = ""
                        }
                        manager.executeDuressWipe(
                            context = activity.applicationContext,
                            closeMainStore = closeStore
                        )
                        withContext(Dispatchers.Main.immediate) {
                            decoyMode = true
                            open = true
                        }
                    }
                    return@launch
                }
                if (ticket != epoch) return@launch
                when (result) {
                    PinCheckResult.NORMAL -> {
                        val saved = withContext(Dispatchers.IO) {
                            runCatching { preferences().edit().putBoolean("enabled", target).commit() }.getOrDefault(false)
                        }
                        if (ticket == epoch) {
                            if (saved) {
                                enabled = target
                                pendingPinToggle = false
                                togglePinError = ""
                                message = ""
                            } else {
                                togglePinError = "无法保存应用锁设置"
                            }
                        }
                    }
                    PinCheckResult.INVALID -> togglePinError = "请输入正确的正常解锁口令"
                    PinCheckResult.UNCONFIGURED -> {
                        pinConfigured = false
                        pendingPinToggle = false
                        message = "尚未配置访问口令"
                    }
                    PinCheckResult.DURESS -> Unit
                }
            } finally {
                togglePinBusy = false
            }
        }
    }

    fun authenticate(toggle: Boolean) {
        if (toggle) {
            if (!canStrongBiometric()) {
                requestToggle()
                return
            }
        }
        if (activePrompt != null || toggle != open) return
        val ticket = epoch
        if (!canStrongBiometric()) {
            message = "请先在系统设置中录入可用的强生物识别信息，或使用访问口令"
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
            .setTitle(if (!toggle) "解锁回响之石" else if (enabled) "关闭应用锁" else "开启应用锁")
            .setNegativeButtonText(if (!toggle && pinConfigured) "使用口令" else "取消")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info)
    }
}
