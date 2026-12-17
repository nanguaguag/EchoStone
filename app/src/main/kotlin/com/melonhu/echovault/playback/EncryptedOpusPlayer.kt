package com.melonhu.echovault.playback

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.melonhu.echovault.audio.OpusStream
import com.melonhu.echovault.crypto.ChunkedAesGcmCipher
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

internal object EncryptedOpusPlayer {
    fun samples(ms: Long, duration: Long) = ms.coerceIn(0, duration) * 16

    // Retain four 20 ms packets of decoder warm-up before the requested sample.
    fun skipPackets(samples: Long) = (samples / 320 - 4).coerceAtLeast(0)

    fun stream(file: File, cipher: () -> ChunkedAesGcmCipher, consume: (InputStream) -> Unit) {
        if (file.name.endsWith(".opus.enc")) {
            RandomAccessFile(file, "r").use { fd -> cipher().open(fd).use(consume) }
        } else {
            require(file.name.endsWith(".opus"))
            file.inputStream().use(consume)
        }
    }

    suspend fun play(storage: StorageTierManager, row: SegmentRecord, offsetMs: Long,
                     cold: ColdPlayback? = null, envelope: (FloatArray) -> Unit = {},
                     position: (Long) -> Unit) =
        withContext(Dispatchers.IO) {
            val root = storage.ceAudioRoot().canonicalFile
            val file = File(root, row.relativePath).canonicalFile
            require(file.parentFile?.parentFile == root)
            val context = currentCoroutineContext()
            val format = AudioFormat.Builder().setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(16000).build()
            val minBuf = AudioTrack.getMinBufferSize(
                16000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT
            ).coerceAtLeast(0)
            val bufBytes = maxOf(16000, minBuf)
            val track = AudioTrack.Builder().setAudioFormat(format)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setBufferSizeInBytes(bufBytes).setTransferMode(AudioTrack.MODE_STREAM).build()
            try {
                check(track.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack initialization failed" }
                var skip = samples(offsetMs, row.durationMs)
                val fastForward = skipPackets(skip)
                skip -= fastForward * 320
                var written = 0L
                track.play()
                val bins = if (cold != null && fastForward == 0L) RmsBins(row.durationMs) else null
                fun decode(audio: InputStream) {
                    OpusStream.decode(audio, fastForward) { frame, count ->
                        context.ensureActive()
                        bins?.append(frame, count)
                        var start = minOf(skip, count.toLong()).toInt()
                        skip -= start
                        while (start < count) {
                            context.ensureActive()
                            val n = track.write(frame, start, count - start, AudioTrack.WRITE_BLOCKING)
                            check(n > 0)
                            written += n
                            start += n
                        }
                        if (written > 0) {
                            val head = track.playbackHeadPosition.toLong() and 0xffffffffL
                            position(offsetMs + head / 16L)
                        }
                    }
                }
                if (file.isFile) stream(file, { storage.keys().audio }, ::decode)
                else requireNotNull(cold).open(row).use(::decode)
                bins?.let { envelope(it.finish()) }
                val drainSteps = ((bufBytes / 64L + 300L) / 10L).toInt().coerceIn(50, 300)
                for (i in 0 until drainSteps) {
                    context.ensureActive()
                    val head = track.playbackHeadPosition.toLong() and 0xffffffffL
                    if (head >= written) break
                    delay(10)
                }
            } finally {
                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    runCatching { track.pause(); track.flush() }
                }
                runCatching { track.release() }
            }
        }
}
