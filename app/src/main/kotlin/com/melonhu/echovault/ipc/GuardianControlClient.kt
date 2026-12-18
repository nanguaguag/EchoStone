package com.melonhu.echovault.ipc

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.audio.DiagnosticEvent
import com.melonhu.echovault.audio.NativeCaptureMetrics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class GuardianSnapshot(
    val pid: Int = 0,
    val armed: Boolean = false,
    val running: Boolean = false,
    val mode: CaptureSourceMode = CaptureSourceMode.IDLE,
    val mic: Boolean = false,
    val ambientTag: String = "amb",
    val foreground: String? = null,
    val speaker: Boolean = true,
    val loaded: Boolean = false,
    val pinned: Boolean? = null,
    val bridge: Int? = null,
    val systemUiHook: Boolean = false,
    val voipHook: Boolean = false,
    val metrics: NativeCaptureMetrics = NativeCaptureMetrics(),
    val events: List<DiagnosticEvent> = emptyList(),
    val ramEnabled: Boolean = false,
    val ramActive: Boolean = false,
    val sosEnabled: Boolean = false,
    val available: Boolean = false,
    val recording: Boolean = false,
    val review: Boolean = false,
    val voipActive: Boolean = false,
    val queued: List<String> = emptyList(),
    val minimalNotification: Boolean = true,
    val hideNotification: Boolean = false,
    val preferHotword: Boolean = false,
    val stealthMode: Boolean = false,
    val liveKwsActive: Boolean = false,
    val liveKwsError: String? = null
) {
    companion object {
        fun decode(mode: String?, stats: LongArray?, events: Array<String>?) = GuardianSnapshot(
            mode = CaptureSourceMode.entries.firstOrNull { it.name == mode } ?: CaptureSourceMode.IDLE,
            metrics = stats?.takeIf { it.size == 5 }?.let {
                NativeCaptureMetrics(it[0], it[1], it[2], it[3], it[4])
            } ?: NativeCaptureMetrics(),
            events = events.orEmpty().asList().chunked(4).mapNotNull { fields ->
                val id = fields.first().toLongOrNull() ?: return@mapNotNull null
                if (fields.size == 4) DiagnosticEvent(fields[1], fields[2], fields[3], id) else null
            }
        )

        fun from(b: Bundle) = decode(b.getString("mode"), b.getLongArray("metrics"), b.getStringArray("events")).copy(
            pid = b.getInt("pid"), armed = b.getBoolean("armed"), running = b.getBoolean("running"),
            mic = b.getBoolean("mic"), ambientTag = b.getString("ambientTag") ?: "amb", foreground = b.getString("foreground"), speaker = b.getBoolean("speaker"),
            loaded = b.getBoolean("native"), pinned = if (b.containsKey("pinned")) b.getBoolean("pinned") else null,
            bridge = b.getInt("bridge").takeIf { it > 0 },
            systemUiHook = b.getBoolean("systemUiHook", false),
            voipHook = b.getBoolean("voipHook", false),
            ramEnabled = b.getBoolean("ramEnabled"),
            ramActive = b.getBoolean("ramActive"), sosEnabled = b.getBoolean("sosEnabled"),
            available = b.getBoolean("available"), recording = b.getBoolean("recording"),
            review = b.getBoolean("review"), voipActive = b.getBoolean("voipActive"),
            queued = b.getStringArray("queue").orEmpty().toList(),
            minimalNotification = b.getBoolean("minimalNotification", true),
            hideNotification = b.getBoolean("hideNotification", false),
            preferHotword = b.getBoolean("preferHotword"),
            stealthMode = b.getBoolean("stealthMode", false),
            liveKwsActive = b.getBoolean("liveKwsActive", false),
            liveKwsError = b.getString("liveKwsError")
        )
    }
}

internal class GuardianControlClient(context: Context) {
    private val app = context.applicationContext

    // Retry acquisition only. A disconnected command may already have taken effect.
    private suspend fun <T> bound(action: suspend (IGuardianControl) -> T): T? {
        repeat(2) {
            val ready = CompletableDeferred<IGuardianControl?>()
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    ready.complete(IGuardianControl.Stub.asInterface(binder))
                }
                override fun onServiceDisconnected(name: ComponentName) { ready.complete(null) }
                override fun onBindingDied(name: ComponentName) { ready.complete(null) }
                override fun onNullBinding(name: ComponentName) { ready.complete(null) }
            }
            try {
                val intent = Intent(app, GuardianControlService::class.java)
                if (app.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                    val remote = withTimeoutOrNull(2000) { ready.await() }
                    if (remote != null) return action(remote)
                }
            } catch (_: RemoteException) {
                return null
            } catch (_: SecurityException) {
                return null
            } finally {
                runCatching { app.unbindService(connection) }
            }
            delay(200)
        }
        return null
    }

    suspend fun <T> call(action: (IGuardianControl) -> T): T? = withContext(Dispatchers.IO) { bound { action(it) } }

    suspend fun holdSosSession() = withContext(Dispatchers.IO) {
        bound { remote ->
            val token = android.os.Binder()
            try {
                remote.beginSosRecording(token)
                while (remote.asBinder().isBinderAlive && remote.snapshot().getBoolean("recording")) delay(500)
            } finally {
                remote.stopSosRecording(token)
            }
        }
    }

    fun snapshots() = flow {
        while (true) {
            bound { remote ->
                while (remote.asBinder().isBinderAlive) {
                    emit(GuardianSnapshot.from(remote.snapshot()))
                    delay(500)
                }
            }
            emit(GuardianSnapshot())
            delay(1000)
        }
    }.flowOn(Dispatchers.IO)
}
