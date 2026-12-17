package com.melonhu.echovault.core.ai

import android.content.Context
import com.melonhu.echovault.audio.OpusStream
import com.melonhu.echovault.audio.nativeengine.NativeAudioEngine as Codec
import com.melonhu.echovault.crypto.atomicWrite
import com.melonhu.echovault.storage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun maskWindow(samples: FloatArray, count: Int, offset: Int, plan: String) {
    for (i in 0 until count) if (plan[(offset + i) / 64000] == '0') samples[i] = 0f
}

internal fun replacementPath(old: String) = old.removeSuffix(".opus.enc") + ".private.opus.enc"

// The SQL row selects the live ciphertext even if the process died between rename and commit.
internal fun recoverReplacement(root: File, journal: File, indexed: (String) -> Boolean) {
    if (!journal.exists()) return
    val old = journal.readText()
    require(old.endsWith(".opus.enc") && old.split('/').size == 2)
    val next = replacementPath(old)
    for (name in listOf(old, next)) {
        val file = File(root, name)
        require(file.canonicalFile.parentFile?.parentFile == root.canonicalFile)
        if (!indexed(name)) RecentAudioShredder.wipe(file)
    }
    Files.delete(journal.toPath())
}

internal class AudioPrivacyRedactor(
    context: Context, private val storage: StorageTierManager,
    private val store: SqlcipherSegmentStore, private val engine: SenseVoiceAsrEngine
) {
    private val prefs = context.getSharedPreferences("speaker", 0)
    private val root = storage.ceAudioRoot()
    private val journal = File(storage.ceDatabaseDir(), "privacy.pending")
    private fun recover() = recoverReplacement(root, journal) { store.uuidForPath(it) != null }

    suspend fun run(allowed: () -> Boolean) {
        storage.withPublicationLock { recover() }
        val task = currentCoroutineContext()
        fun active(): Boolean {
            task.ensureActive()
            return prefs.getBoolean("redactUnenrolledAudio", false) && allowed()
        }
        if (!active() || store.speakers.list().isEmpty()) return
        var after = 0L
        while (active()) {
            val rows = store.privacyCandidates(after)
            if (rows.isEmpty()) return
            for (row in rows) {
                after = row.id
                if (!active()) return
                val original = File(root, row.relativePath)
                if (!original.isFile || original.length() != row.sizeBytes ||
                    original.canonicalFile.parentFile?.parentFile != root.canonicalFile) continue
                val profiles = store.speakers.list()
                if (profiles.isEmpty()) return
                val options = store.speakers.options(true, profiles)
                val plan = try {
                    engine.privateWindows(original, options)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: CorruptAudioException) {
                    continue
                } catch (_: javax.crypto.AEADBadTagException) {
                    continue
                } catch (_: IllegalArgumentException) {
                    continue
                } catch (_: IllegalStateException) {
                    continue
                }
                if (plan.isEmpty() || !plan.all { it == '0' || it == '1' }) continue
                if ('0' !in plan) {
                    if (active()) {
                        storage.withPublicationLock {
                            if (active()) store.markPrivacyReviewed(row, profiles)
                        }
                    }
                    continue
                }
                if (!active()) continue
                val sealed = Files.createTempFile(original.parentFile!!.toPath(), ".privacy-", ".part").toFile()
                try {
                    val bytes = try {
                        encode(original, plan, ::active)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: IllegalArgumentException) {
                        continue
                    } catch (_: IllegalStateException) {
                        continue
                    }
                    try {
                        check(active())
                        val cipher = storage.keys().audio
                        atomicWrite(sealed) { cipher.seal(bytes.inputStream(), bytes.size.toLong(), it) }
                    } finally {
                        bytes.fill(0)
                    }
                    storage.withPublicationLock {
                        if (!active() || !original.isFile || original.length() != row.sizeBytes) return@withPublicationLock
                        val path = replacementPath(row.relativePath)
                        val next = File(root, path)
                        check(!next.exists())
                        atomicWrite(journal) { it.write(row.relativePath.toByteArray()) }
                        try {
                            store.commitPrivacy(row, path, sealed.length(), profiles) {
                                check(active())
                                Files.move(sealed.toPath(), next.toPath(), StandardCopyOption.ATOMIC_MOVE)
                                check(active())
                            }
                        } finally {
                            recover()
                        }
                    }
                } finally {
                    Files.deleteIfExists(sealed.toPath())
                }
            }
        }
    }

    private fun encode(file: File, plan: String, active: () -> Boolean): ByteArray {
        check(Codec.ensureLoaded() && active())
        val frame = ShortArray(320)
        val handle = Codec.nativePrivacyCreate()
        check(handle != 0L)
        var offset = 0
        var used = 0
        try {
            RandomAccessFile(file, "r").use { fd ->
                storage.keys().audio.open(fd).use { input ->
                    OpusStream.decode(input) { pcm, count ->
                        if (offset % 32000 < 320) check(active())
                        maskWindow(pcm, count, offset, plan)
                        for (i in 0 until count) {
                            frame[used++] = (pcm[i].coerceIn(-1f, 1f) * 32767).toInt().toShort()
                            if (used == 320) {
                                check(Codec.nativePrivacyFrame(handle, frame))
                                used = 0
                            }
                        }
                        offset += count
                    }
                }
            }
            check(active() && (offset + 63999) / 64000 == plan.length)
            if (used > 0) {
                frame.fill(0, used)
                check(Codec.nativePrivacyFrame(handle, frame))
            }
            return checkNotNull(Codec.nativePrivacyFinish(handle))
        } finally {
            frame.fill(0)
            Codec.nativePrivacyDestroy(handle)
        }
    }
}
