package com.melonhu.echovault.sos

import com.melonhu.echovault.core.VerificationMetrics
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.melonhu.echovault.audio.CaptureContext
import com.melonhu.echovault.audio.SegmentPublisher
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine as Engine
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.ByteBuffer

internal interface SosTransportPort {
    fun queue(path: String)
}

internal object SosCoordinator : SosTransportPort {
    const val NOTIFICATION = 3103
    @Volatile private var saveStart = 0L
    private var app: Context? = null

    fun attach(context: Context) {
        app = context.applicationContext
    }

    val review = MutableStateFlow(false)
    val available = MutableStateFlow(false)
    val recording = MutableStateFlow(false)
    val queued = MutableStateFlow<List<String>>(emptyList())

    fun request(context: Context) {
        review.value = true
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = "help-review"
        manager.createNotificationChannel(NotificationChannel(channel, "SOS review", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, 42, Intent(context, SosActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(context.getString(com.melonhu.echovault.R.string.app_name) + " · 应急确认")
            .setContentText("请确认求助信息，当前尚未发送任何内容。")
            .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(120000).build()
        if (manager.areNotificationsEnabled()) runCatching { manager.notify(NOTIFICATION, notification) }
    }

    private var session: IBinder? = null
    private var death: IBinder.DeathRecipient? = null

    @Synchronized
    fun startReviewCapture(owner: IBinder) {
        if (!available.value || recording.value) return
        session?.let(::endReviewCapture)
        val recipient = IBinder.DeathRecipient { endReviewCapture(owner) }
        val linked = try {
            owner.linkToDeath(recipient, 0)
            true
        } catch (_: Exception) {
            false
        }
        if (!linked) return
        session = owner
        death = recipient
        begin()
    }

    @Synchronized
    fun endReviewCapture(owner: IBinder) {
        if (owner != session) return
        recording.value = false
        death?.let { runCatching { owner.unlinkToDeath(it, 0) } }
        session = null
        death = null
    }

    @Synchronized
    fun resetForDuress() {
        available.value = false
        recording.value = false
        review.value = false
        queued.value = emptyList()
        val activeSession = session
        val activeDeath = death
        if (activeSession != null && activeDeath != null) {
            runCatching { activeSession.unlinkToDeath(activeDeath, 0) }
        }
        session = null
        death = null
    }

    private fun begin() {
        if (available.value && !recording.value) {
            saveStart = VerificationMetrics.now()
            queued.value = emptyList()
            recording.value = true
        }
    }

    override fun queue(path: String) {
        if (queued.value.isEmpty()) {
            app?.let { VerificationMetrics.record(it, "sos_first_ms", VerificationMetrics.now() - saveStart) }
        }
        queued.value = (queued.value + path).takeLast(10)
    }
}

internal class SliceClock {
    var elapsed = 0L
        private set
    fun advance(ms: Long): Boolean {
        val previous = elapsed
        elapsed = (elapsed + ms).coerceAtMost(180000)
        return previous / 20000 != elapsed / 20000
    }
    val finished get() = elapsed >= 180000
}

/** An opt-in second RAM encoder fed only by already-authorized ambient bursts. */
internal class SosBuffer private constructor(
    private val handle: Long,
    private val publisher: SegmentPublisher
) : AutoCloseable {
    private var clock: SliceClock? = null

    fun feed(buffer: ByteBuffer, length: Int, timestamp: Long) {
        if (SosCoordinator.recording.value && clock == null) {
            export(timestamp)
            clock = SliceClock()
        } else if (!SosCoordinator.recording.value && clock != null) {
            clear()
        }
        if (Engine.nativeProcessPcmDirect(handle, buffer, length, timestamp) != 0) {
            clear()
            return
        }
        val active = clock ?: return
        val ms = length / 32L
        if (active.advance(ms)) export(timestamp + ms)
        if (active.finished) clear()
    }

    private fun export(epoch: Long) {
        Engine.nativeFreezeRamFlashback(handle, publisher.captureDir.path, epoch)
        val event = Engine.nativePollCompletedSegment(handle)
        if (event != null && publisher.publish(event, CaptureContext(), null)) {
            SosCoordinator.queue(publisher.relativeName(event.filePath))
        }
        Engine.nativeShredRecent(handle)
    }

    fun clear() {
        Engine.nativeShredRecent(handle)
        clock = null
        SosCoordinator.recording.value = false
    }

    override fun close() {
        SosCoordinator.available.value = false
        clear()
        Engine.nativeDestroy(handle)
    }

    companion object {
        fun open(publisher: SegmentPublisher): SosBuffer? {
            if (!publisher.prepare()) return null
            val h = Engine.nativeCreate(16000, 1, 24000, 120f, -42f, 0, publisher.captureDir.path, "sos")
            if (h == 0L) return null
            if (Engine.nativeSetRamFlashbackMode(h, true, 1024 * 1024) != 0) {
                Engine.nativeDestroy(h)
                return null
            }
            SosCoordinator.available.value = true
            return SosBuffer(h, publisher)
        }
    }
}
