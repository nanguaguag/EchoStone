package com.melonhu.echovault

import com.melonhu.echovault.core.ai.*
import com.melonhu.echovault.storage.*
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class CalendarAndAnalyticsTest {
    private val date = LocalDate.of(2026, 12, 12)
    private val todo = ActionItem(1, date.toString(), UUID.randomUUID().toString(), 20, "task\n---\n![x](link)")

    @Test fun stableEvent() {
        val event = TodoEvent(todo)
        assertEquals("echovault-todo-${todo.segmentUuid}-20", event.key)
        assertEquals(event.key, TodoEvent(todo.copy(description = "updated")).key)
        assertEquals("echo://segment/${todo.segmentUuid}/20", event.note)
        assertFalse(event.title.contains('\n'))
    }

    @Test fun escapedNote() {
        val md = VaultNote.render(todo.day, "<script>\n---\n## v1.2-note ![x](y)", listOf(todo), emptyList(), null)
        assertTrue(md.startsWith("---\ndate: 2026-12-12\nsource: EchoVault\n---\n"))
        assertTrue(md.contains("- [ ] task"))
        assertTrue(md.contains("## v1.2-note"))
        assertEquals(2, md.lines().count { it == "---" })
        assertFalse(md.contains("![") || md.contains("<script>"))
        assertTrue(runCatching { VaultNote.render("bad\n---", "", emptyList(), emptyList(), null) }.isFailure)
    }

    @Test fun overnightAndDailyBuckets() {
        val history = AcousticHistory(date)
        fun at(hour: Int) = date.atStartOfDay(ZoneId.systemDefault()).plusHours(hour.toLong()).toInstant().toEpochMilli()
        history.sleep(at(-2), 3)
        history.sleep(at(6), 2)
        history.sleep(at(7), 42)
        assertEquals(5, history.nights.last().sum())
        assertEquals(3, history.nights.last()[0])
        history.emotion(at(-1), "HAPPY")
        history.emotion(at(0), "ANGRY")
        assertEquals(1, history.emotions[12][1])
        assertEquals(1, history.emotions.last()[0])
    }
}
