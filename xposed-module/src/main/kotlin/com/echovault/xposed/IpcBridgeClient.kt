package com.echovault.xposed

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import com.echovault.ipc.ISystemBridge
import com.melonhu.echovault.xposed.BuildConfig
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/**
 * Acquires the kernel-UID-verified Binder on a dedicated process-local worker.
 * Caches anti-kill and stealth policy asynchronously so hot-path hooks never block on IPC.
 */
internal object IpcBridgeClient {
    private const val AUTHORITY = BuildConfig.BRIDGE_AUTHORITY
    private const val METHOD_ACQUIRE_SYSTEM_BRIDGE = "acquire_system_bridge"
    private const val METHOD_QUERY_STEALTH_STATE = "query_stealth_state"
    private const val EXTRA_BINDER = "binder"
    private const val EXTRA_STEALTH_ENABLED = "stealth_enabled"
    private const val EXTRA_GUARDIAN_ACTIVE = "guardian_active"
    private const val REFRESH_MIN_INTERVAL_MS = 1500L
    private const val POLL_INTERVAL_SECONDS = 5L
    private val retryDelaysSeconds = longArrayOf(1L, 2L, 4L, 8L, 15L, 30L)

    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "EchoVault-Xposed-Bridge").apply { isDaemon = true }
    }

    private val pendingSos = AtomicBoolean()
    private val pendingFreeze = AtomicBoolean()
    private val systemPollingStarted = AtomicBoolean()
    private val systemUiPollingStarted = AtomicBoolean()

    @Volatile private var systemContext: Context? = null
    @Volatile private var systemUiContext: Context? = null
    @Volatile private var cachedBridge: ISystemBridge? = null
    @Volatile private var cachedAntiKillProtected: Boolean = false
    @Volatile private var cachedStealthMode: Boolean = false
    @Volatile private var cachedGuardianActive: Boolean = false
    @Volatile private var lastRefreshUptimeMs: Long = 0L

    private val dispatcher = Thread({
        while (true) {
            LockSupport.park()
            val sos = pendingSos.getAndSet(false)
            val freeze = pendingFreeze.getAndSet(false)
            if (!sos && !freeze) continue
            try {
                val bridge = getOrAcquireBridge() ?: continue
                if (sos && bridge.isSosShortcutEnabled) bridge.onSilentSosTriggered(System.currentTimeMillis(), 5)
                if (freeze && bridge.isGuardianActive) bridge.onRamFlashbackTriggered(System.currentTimeMillis())
            } catch (_: LinkageError) {
                continue
            } catch (_: Exception) {
                cachedBridge = null
                // Optional shortcut. The user can still export from the foreground UI.
            }
        }
    }, "EchoDebug-Shortcut").apply { isDaemon = true }

    fun startShortcuts() = dispatcher.start()

    fun isAntiKillProtectedCached(): Boolean = cachedAntiKillProtected

    fun isStealthModeCached(): Boolean = cachedStealthMode

    fun isGuardianActiveCached(): Boolean = cachedGuardianActive

    fun requestSosReview() {
        pendingSos.set(true)
        LockSupport.unpark(dispatcher)
    }

    fun requestFreeze() {
        pendingFreeze.set(true)
        LockSupport.unpark(dispatcher)
    }

    fun sendHeartbeatAsync(apiVersion: Int, context: () -> Context?) {
        sendHeartbeatAsync(worker) { sendHeartbeat(apiVersion, context, attempt = 0) }
    }

    fun refreshSystemPolicyAsync() {
        val now = SystemClock.uptimeMillis()
        if (now - lastRefreshUptimeMs < REFRESH_MIN_INTERVAL_MS) return
        lastRefreshUptimeMs = now
        worker.execute { refreshSystemPolicy() }
    }

    fun attachSystemUiContext(context: Context) {
        systemUiContext = context.applicationContext ?: context
        if (systemUiPollingStarted.compareAndSet(false, true)) {
            worker.execute { querySystemUiStealth(attempt = 0) }
            worker.scheduleWithFixedDelay(
                {
                    if (isInteractive(systemUiContext)) {
                        querySystemUiStealthOnce()
                    }
                },
                POLL_INTERVAL_SECONDS,
                POLL_INTERVAL_SECONDS,
                TimeUnit.SECONDS
            )
        }
    }

    fun refreshSystemUiStealthAsync() {
        val now = SystemClock.uptimeMillis()
        if (now - lastRefreshUptimeMs < REFRESH_MIN_INTERVAL_MS) return
        lastRefreshUptimeMs = now
        worker.execute { querySystemUiStealthOnce() }
    }

    private fun sendHeartbeat(apiVersion: Int, context: () -> Context?, attempt: Int) {
        try {
            systemContext = context()
            val bridge = systemContext?.let(::acquireBridge)
            if (bridge != null) {
                cachedBridge = bridge
                val bootEpoch = System.currentTimeMillis() - SystemClock.elapsedRealtime()
                bridge.onHookHeartbeat(apiVersion, bootEpoch)
                updateSystemPolicyFromBridge(bridge)
                startSystemPolicyPolling()
                return
            }
        } catch (_: LinkageError) {
            return
        } catch (_: Exception) {
            cachedBridge = null
            // The provider can be unavailable while Android is still starting services.
        }
        val delaySeconds = nextRetryDelaySeconds(attempt, retryDelaysSeconds) ?: return
        worker.schedule({ sendHeartbeat(apiVersion, context, attempt + 1) }, delaySeconds, TimeUnit.SECONDS)
    }

    private fun startSystemPolicyPolling() {
        if (!systemPollingStarted.compareAndSet(false, true)) return
        worker.scheduleWithFixedDelay(
            {
                if (isInteractive(systemContext)) {
                    refreshSystemPolicy()
                }
            },
            POLL_INTERVAL_SECONDS,
            POLL_INTERVAL_SECONDS,
            TimeUnit.SECONDS
        )
    }

    private fun refreshSystemPolicy() {
        try {
            val bridge = getOrAcquireBridge() ?: return
            updateSystemPolicyFromBridge(bridge)
        } catch (_: LinkageError) {
            // Incompatible runtime; keep cached state untouched.
        } catch (_: Exception) {
            cachedBridge = null
        }
    }

    private fun updateSystemPolicyFromBridge(bridge: ISystemBridge) {
        cachedAntiKillProtected = bridge.isAntiKillProtected
        cachedStealthMode = bridge.isStealthModeEnabled
        cachedGuardianActive = bridge.isGuardianActive
    }

    private fun querySystemUiStealth(attempt: Int) {
        if (querySystemUiStealthOnce()) return
        val delaySeconds = nextRetryDelaySeconds(attempt, retryDelaysSeconds) ?: return
        worker.schedule({ querySystemUiStealth(attempt + 1) }, delaySeconds, TimeUnit.SECONDS)
    }

    private fun querySystemUiStealthOnce(): Boolean {
        val ctx = systemUiContext ?: return false
        return try {
            val uri = Uri.parse("content://$AUTHORITY")
            val reply = ctx.contentResolver.call(uri, METHOD_QUERY_STEALTH_STATE, null, null) ?: return false
            cachedStealthMode = reply.getBoolean(EXTRA_STEALTH_ENABLED, false)
            cachedGuardianActive = reply.getBoolean(EXTRA_GUARDIAN_ACTIVE, false)
            true
        } catch (_: LinkageError) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun isInteractive(context: Context?): Boolean {
        val pm = context?.getSystemService(PowerManager::class.java) ?: return true
        return try {
            pm.isInteractive
        } catch (_: RuntimeException) {
            true
        }
    }

    private fun getOrAcquireBridge(): ISystemBridge? {
        val existing = cachedBridge
        if (existing != null && runCatching { existing.asBinder().isBinderAlive }.getOrDefault(false)) {
            return existing
        }
        val fresh = systemContext?.let(::acquireBridge)
        cachedBridge = fresh
        return fresh
    }

    private fun acquireBridge(context: Context): ISystemBridge? {
        val uri = Uri.parse("content://$AUTHORITY")
        val reply = context.contentResolver.call(uri, METHOD_ACQUIRE_SYSTEM_BRIDGE, null, null)
        return ISystemBridge.Stub.asInterface(reply?.getBinder(EXTRA_BINDER))
    }
}

internal fun nextRetryDelaySeconds(attempt: Int, schedule: LongArray): Long? =
    schedule.getOrNull(attempt)

internal fun sendHeartbeatAsync(executor: Executor, send: () -> Unit) {
    executor.execute(send)
}
