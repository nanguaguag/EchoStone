package com.melonhu.echovault.audio

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal object CaptureControls {
    private val owners = mutableSetOf<Owner>()
    private val freeze = AtomicBoolean()

    @Volatile
    var ramActive = false
        private set

    fun preferences(context: Context) =
        context.createDeviceProtectedStorageContext().getSharedPreferences("dashcam", Context.MODE_PRIVATE)

    fun requestFreeze() {
        if (ramActive) freeze.set(true)
    }

    suspend fun shredActive() {
        val pending = synchronized(owners) {
            owners.map { owner ->
                owner.request.updateAndGet { it ?: CompletableDeferred() }!!
            }
        }
        withTimeout(5000) { pending.forEach { check(it.await()) } }
    }

    class Owner(private val ram: Boolean) {
        val request = AtomicReference<CompletableDeferred<Boolean>?>()

        init {
            synchronized(owners) {
                owners.add(this)
                if (ram) ramActive = true
            }
        }

        fun consumeFreeze() = ram && freeze.getAndSet(false)

        fun close() = synchronized(owners) {
            owners.remove(this)
            if (ram) {
                ramActive = false
                freeze.set(false)
            }
        }
    }
}
