package com.echovault.xposed

import com.melonhu.echovault.xposed.BuildConfig

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.echovault.ipc.ISystemBridge
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/** Acquires the kernel-UID-verified Binder on a dedicated process-local worker. */
internal object IpcBridgeClient {
    private const val AUTHORITY = BuildConfig.BRIDGE_AUTHORITY
    private const val METHOD_ACQUIRE_SYSTEM_BRIDGE = "acquire_system_bridge"
    private const val EXTRA_BINDER = "binder"
    private val retryDelaysSeconds = longArrayOf(1L, 2L, 4L, 8L, 15L, 30L)
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "EchoVault-Xposed-Bridge").apply { isDaemon = true }
    }

    private val pendingSos = AtomicBoolean()
    private val pendingFreeze = AtomicBoolean()
    @Volatile private var systemContext: Context? = null
    private val dispatcher = Thread({
        while (true) {
            LockSupport.park()
            val sos = pendingSos.getAndSet(false)
            val freeze = pendingFreeze.getAndSet(false)
            if (!sos && !freeze) continue
            try {
                val bridge = systemContext?.let(::acquireBridge) ?: continue
                if (sos && bridge.isSosShortcutEnabled) bridge.onSilentSosTriggered(System.currentTimeMillis(), 5)
                if (freeze && bridge.isGuardianActive) bridge.onRamFlashbackTriggered(System.currentTimeMillis())
            } catch (_: LinkageError) {
                continue
            } catch (_: Exception) {
                // Optional shortcut. The user can still export from the foreground UI.
            }
        }
    }, "EchoDebug-Shortcut").apply { isDaemon = true }

    fun startShortcuts() = dispatcher.start()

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

    private fun sendHeartbeat(apiVersion: Int, context: () -> Context?, attempt: Int) {
        try {
            systemContext = context()
            val bridge = systemContext?.let(::acquireBridge)
            if (bridge != null) {
                val bootEpoch = System.currentTimeMillis() - SystemClock.elapsedRealtime()
                bridge.onHookHeartbeat(apiVersion, bootEpoch)
                return
            }
        } catch (_: LinkageError) {
            return
        } catch (_: Exception) {
            // The provider can be unavailable while Android is still starting services.
        }
        val delaySeconds = nextRetryDelaySeconds(attempt, retryDelaysSeconds) ?: return
        worker.schedule({ sendHeartbeat(apiVersion, context, attempt + 1) }, delaySeconds, TimeUnit.SECONDS)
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
