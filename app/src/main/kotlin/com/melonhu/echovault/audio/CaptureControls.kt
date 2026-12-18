package com.melonhu.echovault.audio

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal object CaptureControls {
    private val owners = mutableSetOf<Owner>()
    private val freeze = AtomicBoolean()
    private val freezeWaiters = mutableListOf<CompletableDeferred<Long>>()

    @Volatile
    var ramActive = false
        private set

    fun preferences(context: Context) =
        context.createDeviceProtectedStorageContext().getSharedPreferences("dashcam", Context.MODE_PRIVATE)

    fun requestFreeze() {
        if (ramActive) freeze.set(true)
    }

    /**
     * Triggers an immediate RAM flashback export on the active RAM owner and waits for
     * publication completion.
     * @return saved duration in ms (`> 0`), `0L` if buffer is empty, `-1L` if RAM capture
     * is inactive/paused, `-2L` if publishing failed, or `-3L` if timed out waiting for burst.
     */
    suspend fun freezeActive(timeoutMs: Long = 3_000L): Long {
        val waiter = synchronized(owners) {
            if (!ramActive || owners.none { it.ram }) return -1L
            freeze.set(true)
            CompletableDeferred<Long>().also { freezeWaiters.add(it) }
        }
        return withTimeoutOrNull(timeoutMs) { waiter.await() } ?: run {
            synchronized(owners) { freezeWaiters.remove(waiter) }
            -3L
        }
    }

    fun completeFreezeWaiters(result: Long) {
        val waiting = synchronized(owners) {
            if (freezeWaiters.isEmpty()) return
            freezeWaiters.toList().also { freezeWaiters.clear() }
        }
        waiting.forEach { it.complete(result) }
    }

    suspend fun shredActive(onSlowPending: (() -> Unit)? = null) {
        val pending = synchronized(owners) {
            owners.map { owner ->
                owner.request.updateAndGet { it ?: CompletableDeferred() }!!
            }
        }
        if (pending.isEmpty()) return
        if (onSlowPending == null) {
            withTimeout(5000) { pending.forEach { check(it.await()) } }
            return
        }
        val fastDone = withTimeoutOrNull(1500) {
            pending.forEach { check(it.await()) }
            true
        } ?: false
        if (!fastDone) {
            onSlowPending()
            withTimeout(3500) { pending.forEach { check(it.await()) } }
        }
    }

    class Owner(val ram: Boolean) {
        val request = AtomicReference<CompletableDeferred<Boolean>?>()

        init {
            synchronized(owners) {
                owners.add(this)
                if (ram) ramActive = true
            }
        }

        fun consumeFreeze() = ram && freeze.getAndSet(false)

        fun close() {
            val closedWaiters: List<CompletableDeferred<Long>>
            synchronized(owners) {
                owners.remove(this)
                if (ram && owners.none { it.ram }) {
                    ramActive = false
                    freeze.set(false)
                    closedWaiters = freezeWaiters.toList().also { freezeWaiters.clear() }
                } else {
                    closedWaiters = emptyList()
                }
            }
            closedWaiters.forEach { it.complete(-1L) }
        }
    }
}
