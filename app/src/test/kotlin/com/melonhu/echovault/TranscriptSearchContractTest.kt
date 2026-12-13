package com.melonhu.echovault

import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.TranscriptStore
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class TranscriptSearchContractTest {
    @Test
    fun legacyRowsRankingOffsetsContextAndCascade() {
        val schema = File("src/main/assets/segment_schema.sql").readText()
        val statements = SqlcipherSegmentStore.schemaStatements(schema)
        val ranked = TranscriptStore.searchSql(true, false).replace("?", "'\"会议记录\"'")
        val filtered = TranscriptStore.searchSql(true, true)
            .replaceFirst("?", "'\"会议记录\"'").replaceFirst("?", "'notes'")
        val short = TranscriptStore.searchSql(false, false).replace("?", "'会议'")
        val process = ProcessBuilder("/usr/bin/sqlite3", "-bail", ":memory:").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { out ->
            out.write("""
                PRAGMA foreign_keys=ON;
                ${statements.first()}
                INSERT INTO audio_segments(id,segment_uuid,relative_path,storage_tier,source_type,
                    start_epoch_ms,duration_ms,sample_rate_hz,channels,size_bytes,foreground_app_pkg)
                VALUES (5,'x','x.opus','CE_HOT','amb',100,3000,16000,1,200,'notes'),
                       (9,'y','y.opus','CE_HOT','amb',50,3000,16000,1,200,'chat');
                ALTER TABLE audio_segments RENAME TO legacy;
                ${statements.takeWhile { !it.contains("cold_archives") }.joinToString("\n")}
                BEGIN;
                INSERT INTO audio_segments SELECT * FROM legacy;
                COMMIT;
                SELECT count(*) FROM (SELECT * FROM legacy EXCEPT SELECT * FROM audio_segments);
                INSERT INTO transcript_segments(segment_uuid,utterance_index,start_offset_ms,end_offset_ms,text)
                VALUES ('x',0,123,800,'会议记录 something long'), ('y',0,456,900,'会议记录会议记录');
                ${TranscriptStore.INDEX.replace("?", "'x'")};
                ${TranscriptStore.INDEX.replace("?", "'y'")};
                PRAGMA user_version=2;
                BEGIN;
                ${statements.joinToString("\n")}
                PRAGMA user_version=3;
                COMMIT;
                SELECT count(*) FROM cold_archives;
                $ranked;
                $filtered;
                DELETE FROM audio_segments WHERE id=9;
                ${TranscriptStore.PRUNE};
                $short;
                SELECT count(*) FROM transcript_fts;
                DELETE FROM transcript_segments WHERE segment_uuid='x';
                ${TranscriptStore.PRUNE};
                INSERT INTO transcript_segments(segment_uuid,utterance_index,start_offset_ms,end_offset_ms,text)
                VALUES ('x',0,123,800,'changed');
                ${TranscriptStore.INDEX.replace("?", "'x'")};
                $ranked;
            """.trimIndent())
        }
        val output = process.inputStream.bufferedReader().readLines()
        assertEquals(output.toString(), 0, process.waitFor())
        assertEquals(listOf("0", "0", "y|0|456", "x|0|123", "x|0|123", "x|0|123", "1"),
            output.map { it.split('|').take(3).joinToString("|") })
        assertEquals("\"ab\"\"cd\"", TranscriptStore.quotePhrase("ab\"cd"))
    }
}
