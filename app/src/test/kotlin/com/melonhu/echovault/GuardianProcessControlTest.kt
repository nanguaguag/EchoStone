package com.melonhu.echovault

import com.melonhu.echovault.audio.CaptureSourceMode
import com.melonhu.echovault.boot.BootStartAction
import com.melonhu.echovault.boot.RecordingStartPolicy
import com.melonhu.echovault.ipc.GuardianSnapshot
import com.melonhu.echovault.storage.RecentAudioShredder
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class GuardianProcessControlTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun snapshotRoundTripFieldsAndTruncatedFrame() {
        val snapshot = GuardianSnapshot.decode("AMBIENT_GUARDIAN", longArrayOf(1, 2, 3, 4, 5),
            arrayOf("42", "12:00", "Storage", "Stored", "43"))
        assertEquals(CaptureSourceMode.AMBIENT_GUARDIAN, snapshot.mode)
        assertEquals(42L, snapshot.events.single().id)
        assertEquals(4L, snapshot.metrics.bytesEncoded)
        assertFalse(snapshot.liveKwsActive)
        assertNull(snapshot.liveKwsError)
        assertEquals(GuardianSnapshot(), GuardianSnapshot.decode("future", longArrayOf(1), null))
    }

    @Test fun requirePositiveOwnerAcknowledgementBeforePurge() = runTest {
        val trace = mutableListOf<String>()
        for (reply in listOf(false, null, true)) {
            val result = runCatching {
                RecentAudioShredder.afterReset({ trace.add("reset"); reply }) { trace.add("purge") }
            }
            assertEquals(reply == true, result.isSuccess)
        }
        assertEquals(listOf("reset", "reset", "reset", "purge"), trace)
    }

    @Test fun bootRespectsDisarmAndVisiblePrompt() {
        for (api in 29..36) {
            assertEquals(BootStartAction.SKIP, RecordingStartPolicy.decideBootStartAction(api, false, false))
            assertEquals(BootStartAction.SKIP, RecordingStartPolicy.decideBootStartAction(api, true, true))
            if (api >= 34) {
                assertEquals(BootStartAction.PROMPT, RecordingStartPolicy.decideBootStartAction(api, true, false))
            }
        }
    }

    @Test fun databaseTimeoutContract() {
        assertEquals("PRAGMA busy_timeout=5000", SqlcipherSegmentStore.BUSY_TIMEOUT)
    }

    @Test fun nestedPublicationExcludesAnotherJvmAndReleasesOnFailureWithoutCe() {
        val root = temp.newFolder()
        val storage = StorageTierManager(root, { error("CE access") }, { false })
        val file = File(root, "de_files/config/.vault.lock")
        fun probe(): String {
            val classpath = listOf(LockProbe::class.java, Unit::class.java).joinToString(File.pathSeparator) {
                File(requireNotNull(it.protectionDomain).codeSource.location.toURI()).path
            }
            val child = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path,
                "-cp", classpath, LockProbe::class.java.name, file.path).start()
            try {
                assertTrue(child.waitFor(10, TimeUnit.SECONDS))
                assertEquals(child.errorStream.bufferedReader().readText(), 0, child.exitValue())
                return child.inputStream.bufferedReader().readText().trim()
            } finally {
                child.destroy()
            }
        }
        assertThrows(IllegalStateException::class.java) {
            storage.withPublicationLock {
                storage.withPublicationLock { assertEquals("busy", probe()) }
                error("interrupted publication")
            }
        }
        assertEquals("free", probe())
    }
}

internal object LockProbe {
    @JvmStatic fun main(args: Array<String>) {
        java.io.RandomAccessFile(args.single(), "rw").use { file ->
            file.channel.tryLock().use { println(if (it == null) "busy" else "free") }
        }
    }
}
