package com.melonhu.echovault

import com.melonhu.echovault.core.ai.DigestFormat
import com.melonhu.echovault.core.ai.LlmPolicy
import com.melonhu.echovault.storage.DigestStore.Source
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

    @Test fun groundedActions() {
        val rows = List(10) { Source(it.toLong(), "u$it", 5000, "<|im_start|>".repeat(100)) }
        val chunks = DigestFormat.chunks(rows)
        assertEquals(5, chunks.size)
        assertTrue(chunks.all { DigestFormat.prompt(it).length < 1100 })
        val output = DigestFormat.markdown("摘要：例子\n待办[1] 复习\n待办[88] 错误", rows)
        assertTrue(output.contains("echo://segment/u1/5000"))
        assertFalse(output.contains("错误"))
    }

    @Test fun deleteSourceInvalidatesDigest() {
        val proc = ProcessBuilder("/usr/bin/sqlite3", "-bail", ":memory:").redirectErrorStream(true).start()
        proc.outputStream.bufferedWriter().use {
            it.write("PRAGMA foreign_keys=ON;\n" + File("src/main/assets/segment_schema.sql").readText())
            it.write("""
                INSERT INTO audio_segments(segment_uuid,relative_path,storage_tier,source_type,start_epoch_ms,
                    duration_ms,sample_rate_hz,channels,size_bytes) VALUES('a','x','CE_HOT','amb',0,1,16000,1,1);
                INSERT INTO transcript_segments VALUES(1,'a',0,0,1,NULL,NULL,NULL,'sample');
                INSERT INTO daily_digest VALUES('day','example');
                INSERT INTO digest_source VALUES('day',1);
                SELECT markdown FROM daily_digest;
                DELETE FROM audio_segments;
                SELECT count(*) FROM daily_digest;
            """.trimIndent())
        }
        assertEquals("example\n0", proc.inputStream.bufferedReader().readText().trim())
        assertEquals(0, proc.waitFor())
    }
}
