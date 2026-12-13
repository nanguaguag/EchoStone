package com.melonhu.echovault

import com.melonhu.echovault.ui.*
import org.junit.Assert.*
import org.junit.Test

class V3UiStateTest {
    @Test fun constrainedSearchNeverBroadens() {
        val state = TimelineState(filters = SearchFilters("例子"))
        assertTrue(state.filters.related)
        assertFalse(state.filters.copy(hybrid = false).related)
        assertFalse(state.filters.copy(speaker = "甲", cell = "区域").related)
        assertNull(state.filters.cell)
        assertFalse(state.copy(playing = true).clearedSelection().playing)
    }

    @Test fun speakers() {
        assertTrue(selfBubble("本人 · 甲"))
        assertFalse(selfBubble(null))
        assertFalse(selfBubble("甲"))
    }

    @Test fun recoveryInput() {
        assertTrue(runCatching { recoveryWords("缺少恢复词") }.isFailure)
        assertEquals(24, recoveryWords("  sample  ".repeat(24)).size)
    }
}
