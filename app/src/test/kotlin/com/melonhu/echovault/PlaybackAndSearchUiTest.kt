package com.melonhu.echovault

import com.melonhu.echovault.crypto.ChunkedAesGcmCipher
import com.melonhu.echovault.playback.EncryptedOpusPlayer
import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.ui.SearchFilters
import com.melonhu.echovault.ui.TimelineState
import com.melonhu.echovault.ui.debouncedSearch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec

class PlaybackAndSearchUiTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun seekAndNoPlaintextTemp() {
        val random = SecureRandom()
        val cipher = ChunkedAesGcmCipher(SecretKeySpec(ByteArray(32).also(random::nextBytes), "AES"))
        val bytes = ByteArray(140000).also(random::nextBytes)
        val file = temp.newFile("sample.opus.enc")
        file.outputStream().use { cipher.seal(bytes.inputStream(), bytes.size.toLong(), it) }
        EncryptedOpusPlayer.stream(file, { cipher }) {
            assertArrayEquals(bytes, it.readBytes())
            assertEquals(listOf(file), temp.root.listFiles()!!.toList())
        }
        assertEquals(46L, EncryptedOpusPlayer.skipPackets(16000))
        assertEquals(19744L, EncryptedOpusPlayer.samples(1234, 8000))
        assertEquals(16000L, EncryptedOpusPlayer.samples(1234, 1000))
        assertEquals(0L, EncryptedOpusPlayer.samples(-1234, 1000))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun filtersDebounceWithoutMutatingPriorState() = runTest {
        val initial = TimelineState()
        val filters = MutableStateFlow(initial.filters)
        val seen = mutableListOf<SearchFilters>()
        val job = backgroundScope.launch { filters.debouncedSearch().toList(seen) }
        advanceTimeBy(20)
        filters.value = SearchFilters(term = "会")
        advanceTimeBy(30)
        filters.value = SearchFilters("会议", "call", "HAPPY")
        advanceTimeBy(69)
        assertTrue(seen.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf(filters.value), seen)
        assertEquals("", initial.filters.term)
        job.cancel()
    }

    @Test
    fun pinAndClearPreservePriorState() {
        val row = SegmentRecord(relativePath = "2026-12-12/a.opus.enc", storageTier = StorageTier.CE_HOT_VAULT,
            sourceType = "amb", startEpochMs = 1000, durationMs = 300, sampleRateHz = 16000,
            channels = 1, sizeBytes = 500, id = 5)
        val old = TimelineState(selected = row, playing = true)
        val pinned = old.withFlags(5, SegmentRecord.FLAG_PINNED)
        assertEquals(0, old.selected?.flags)
        assertEquals(2, pinned.selected?.flags)
        assertFalse(pinned.clearedSelection().playing)
        assertNull(pinned.clearedSelection().selected)
    }
}
