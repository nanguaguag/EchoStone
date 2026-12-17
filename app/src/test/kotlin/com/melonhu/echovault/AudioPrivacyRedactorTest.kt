package com.melonhu.echovault

import com.melonhu.echovault.core.ai.*
import com.melonhu.echovault.storage.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AudioPrivacyRedactorTest {
    @Test fun partialWindow() {
        val pcm = FloatArray(4) { 1f }
        maskWindow(pcm, 4, 63998, "10")
        assertArrayEquals(floatArrayOf(1f, 1f, 0f, 0f), pcm, 0f)
        maskWindow(pcm, 2, 64000, "10")
        assertTrue(pcm.all { it == 0f })
    }

    @Test fun recoverEitherCommitPoint() {
        val root = Files.createTempDirectory("privacy").toFile()
        try {
            val journal = File(root, "pending")
            val original = "day/a.opus.enc"
            val paths = listOf(original, replacementPath(original))
            for (live in paths) {
                for (path in paths) File(root, path).apply { parentFile!!.mkdirs(); writeText(path) }
                journal.writeText(original)
                recoverReplacement(root, journal) { it == live }
                assertEquals(listOf(live), paths.filter { File(root, it).exists() })
                assertFalse(journal.exists())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun protectedAndRollback() {
        val proc = ProcessBuilder("/usr/bin/sqlite3", "-bail", ":memory:").redirectErrorStream(true).start()
        val update = "UPDATE audio_segments SET size_bytes=24, flags=flags|64 WHERE $PRIVACY_FILTER;"
        proc.outputStream.bufferedWriter().use {
            it.write(File("src/main/assets/segment_schema.sql").readText())
            it.write("""
                INSERT INTO audio_segments(segment_uuid,relative_path,storage_tier,source_type,start_epoch_ms,
                    duration_ms,sample_rate_hz,channels,size_bytes,flags)
                    SELECT value,value||'.opus.enc','CE_HOT','amb',0,1000,16000,1,10,
                    CASE value WHEN 'p' THEN 2 WHEN 's' THEN 4 ELSE 0 END FROM json_each('["p","s","a","t","h","c"]');
                UPDATE audio_segments SET sha256_hex='digest' WHERE segment_uuid='h';
                INSERT INTO evidence_proofs VALUES('t',zeroblob(32),zeroblob(32),x'00',NULL);
                INSERT INTO cold_entries(segment_uuid,object_key,plain_size,evicted) VALUES('c','archive',10,1);
                BEGIN;
                $update
                ROLLBACK;
                SELECT sum(size_bytes) FROM audio_segments;
                BEGIN;
                $update
                COMMIT;
                SELECT segment_uuid,flags,size_bytes FROM audio_segments WHERE size_bytes!=10;
                SELECT count(*) FROM audio_segments WHERE $PRIVACY_FILTER AND segment_uuid='a';
            """.trimIndent())
        }
        assertEquals("60\na|${SegmentRecord.FLAG_REDACTED}|24\n0", proc.inputStream.bufferedReader().readText().trim())
        assertEquals(0, proc.waitFor())
    }
}
