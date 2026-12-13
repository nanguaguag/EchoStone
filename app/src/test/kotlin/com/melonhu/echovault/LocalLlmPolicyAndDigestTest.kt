package com.melonhu.echovault

import com.melonhu.echovault.core.ai.CommunicationCoach
import com.melonhu.echovault.core.ai.DigestFormat
import com.melonhu.echovault.core.ai.LlmPolicy
import com.melonhu.echovault.storage.ActionItem
import com.melonhu.echovault.storage.DigestStore.Source
import com.melonhu.echovault.storage.Utterance
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LocalLlmPolicyAndDigestTest {
    @Test fun gate() {
        assertFalse(LlmPolicy.permits(false, true, 8000000000, false))
        assertFalse(LlmPolicy.permits(true, false, 8000000000, false))
        assertFalse(LlmPolicy.permits(true, true, 7499999999, false))
        assertFalse(LlmPolicy.permits(true, true, 8000000000, true))
        assertTrue(LlmPolicy.permits(true, true, 7500000000, false))
    }

    @Test fun groundedActionsResilientParserAndIcsExport() {
        val rows = List(10) { Source(it.toLong(), "u$it", 5000, "<|im_start|>".repeat(100)) }
        val chunks = DigestFormat.chunks(rows)
        assertEquals(5, chunks.size)
        assertTrue(chunks.all { DigestFormat.prompt(it).length < 1100 })

        // Resilient parsing handles leading blank lines, bold markers, and ASCII colon.
        val parsed = DigestFormat.parseChunk(
            "2026-12-13",
            "\n**摘要:** 讨论发布计划\n- 待办[1] 复习接口文档\n待办[88] 越界忽略",
            rows
        )
        assertTrue(parsed.markdown.contains("摘要：讨论发布计划"))
        assertTrue(parsed.markdown.contains("echo://segment/u1/5000"))
        assertFalse(parsed.markdown.contains("越界忽略"))
        assertEquals(1, parsed.actions.size)
        assertEquals("u1", parsed.actions.single().segmentUuid)

        val ics = DigestFormat.toIcsCalendar(
            "2026-12-13",
            listOf(ActionItem(1, "2026-12-13", "u1", 5000, "提交周报, 核对数据", completed = false))
        )
        assertTrue(ics.contains("BEGIN:VCALENDAR"))
        assertTrue(ics.contains("BEGIN:VTODO"))
        assertTrue(ics.contains("SUMMARY:提交周报\\, 核对数据"))
        assertTrue(ics.contains("echo://segment/u1/5000"))
        assertTrue(ics.contains("END:VCALENDAR"))

        val (outline, quiz) = DigestFormat.parseClassroomNotes("提纲：\n1. 卷积网络\n\n自测：\nQ1: 步长作用？")
        assertTrue(outline.contains("卷积网络"))
        assertTrue(quiz.contains("步长作用"))
    }

    @Test fun communicationCoachComputesFillersRateAndInterruptions() {
        val turns = listOf(
            Utterance("seg-1", 0, 0, 5000, "嗯，那个，就是我们今天评审架构方案", speaker = "本人 · 我"),
            Utterance("seg-1", 1, 5100, 10000, "然后其实我觉得接口可以更简洁", speaker = "Speaker A"),
            Utterance("seg-1", 2, 10200, 15000, "um like we should ship Friday", speaker = "本人 · 我")
        )
        val metric = requireNotNull(CommunicationCoach.analyzeSegment("seg-1", "2026-12-13", turns))
        assertTrue(metric.fillerCount >= 6)
        assertTrue(metric.speechRateCpm > 0)
        assertEquals(2, metric.interruptions)
        assertTrue(metric.coachingNote.isNotBlank())
    }

    @Test fun deleteSourceInvalidatesDigestAndActionItemsCascade() {
        val proc = ProcessBuilder("/usr/bin/sqlite3", "-bail", ":memory:").redirectErrorStream(true).start()
        proc.outputStream.bufferedWriter().use {
            it.write("PRAGMA foreign_keys=ON;\n" + File("src/main/assets/segment_schema.sql").readText())
            it.write("""
                INSERT INTO audio_segments(segment_uuid,relative_path,storage_tier,source_type,start_epoch_ms,
                    duration_ms,sample_rate_hz,channels,size_bytes) VALUES('a','2026-12-13/x.opus.enc','CE_HOT','amb',0,1,16000,1,1);
                INSERT INTO transcript_segments VALUES(1,'a',0,0,1,NULL,NULL,NULL,'sample');
                INSERT INTO daily_digest VALUES('2026-12-13','example');
                INSERT INTO digest_source VALUES('2026-12-13',1);
                INSERT INTO digest_action_items(day,segment_uuid,start_offset_ms,description,completed)
                    VALUES('2026-12-13','a',0,'task',0);
                INSERT INTO communication_coach_metrics VALUES('a','2026-12-13',2,150,1,'ok');
                INSERT INTO classroom_notes(created_epoch_ms,title,transcript,outline_markdown,quiz_markdown)
                    VALUES(1000,'class','text','outline','quiz');
                SELECT markdown FROM daily_digest;
                DELETE FROM audio_segments;
                SELECT count(*) FROM daily_digest;
                SELECT count(*) FROM digest_action_items;
                SELECT count(*) FROM communication_coach_metrics;
                SELECT count(*) FROM classroom_notes;
            """.trimIndent())
        }
        assertEquals("example\n0\n0\n0\n1", proc.inputStream.bufferedReader().readText().trim())
        assertEquals(0, proc.waitFor())
    }
}
