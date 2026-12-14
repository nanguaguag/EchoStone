package com.melonhu.echovault

import com.melonhu.echovault.storage.SegmentRecord
import com.melonhu.echovault.storage.StorageTier
import com.melonhu.echovault.ui.*
import org.junit.Assert.*
import org.junit.Test

class V3UiStateTest {
    @Test fun constrainedSearchAndFilters() {
        val state = TimelineState(filters = SearchFilters("例子"))
        assertTrue(state.filters.related)
        assertFalse(state.filters.copy(hybrid = false).related)
        assertFalse(state.filters.copy(speaker = "甲", cell = "区域").related)
        assertFalse(state.filters.copy(inspirationOnly = true).related)
        assertFalse(state.filters.copy(pinnedOnly = true).related)
        assertTrue(state.filters.copy(pinnedOnly = true).pinnedOnly)
        assertNull(state.filters.cell)

        val record = SegmentRecord(
            id = 1,
            segmentUuid = "seg-1",
            relativePath = "2026-12-13/120000_000_voip_0001.opus.enc",
            storageTier = StorageTier.CE_HOT_VAULT,
            sourceType = "voip",
            startEpochMs = 1000L,
            durationMs = 5000L,
            sampleRateHz = 16000,
            channels = 1,
            sizeBytes = 1024L,
            coldArchiveKey = "2026/abc.agebin"
        )
        val opened = state.copy(selected = record, selectedNeedsColdUnlock = true, playing = true)
        val cleared = opened.clearedSelection()
        assertFalse(cleared.playing)
        assertFalse(cleared.selectedNeedsColdUnlock)
        assertNull(cleared.selected)
    }

    @Test fun speakersLabelsAndDosimeter() {
        assertTrue(selfBubble("本人 · 甲"))
        assertFalse(selfBubble(null))
        assertFalse(selfBubble("甲"))
        assertEquals("网络通话", sourceDisplayLabel("voip"))
        assertEquals("蓝牙", sourceDisplayLabel("bt"))
        assertEquals("蜂窝通话", sourceDisplayLabel("call"))
        assertEquals("冲突/生气", emotionDisplayLabel("ANGRY"))
        assertEquals(0f, dosimeterFraction(0L), 0.001f)
        assertEquals(0.5f, dosimeterFraction(1_800_000L), 0.001f)
        assertEquals(1f, dosimeterFraction(7_200_000L), 0.001f)
    }

    @Test fun recoveryInputAndOfflineQrMatrix() {
        assertTrue(runCatching { recoveryWords("缺少恢复词") }.isFailure)
        val words = "abandon ".repeat(23) + "art"
        assertEquals(24, recoveryWords(words).size)

        val qr = OfflineQrMatrix.encode(words)
        assertTrue(qr.size in 21..57)
        assertEquals(qr.size, qr[0].size)
        // Top-left finder pattern 7x7 outer border must be dark.
        for (i in 0..6) {
            assertTrue(qr[0][i])
            assertTrue(qr[6][i])
            assertTrue(qr[i][0])
            assertTrue(qr[i][6])
        }
    }
}
