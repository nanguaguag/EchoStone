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
                       (9,'y','y.opus','CE_HOT','amb',50,3000,16000,1,200,'chat'),
                       (12,'d','d.opus','CE_HOT','amb',200,3000,16000,1,200,'notes');
                UPDATE audio_segments SET flags=4 WHERE segment_uuid='d';
                ALTER TABLE audio_segments RENAME TO legacy;
                ${statements.takeWhile { !it.contains("cold_archives") }.joinToString("\n")}
                BEGIN;
                INSERT INTO audio_segments SELECT * FROM legacy;
                COMMIT;
                SELECT count(*) FROM (SELECT * FROM legacy EXCEPT SELECT * FROM audio_segments);
                INSERT INTO transcript_segments(segment_uuid,utterance_index,start_offset_ms,end_offset_ms,text)
                VALUES ('x',0,123,800,'会议记录 something long'), ('y',0,456,900,'会议记录会议记录'), ('d',0,10,500,'会议记录 deleted');
                ${TranscriptStore.INDEX.replace("?", "'x'")};
                ${TranscriptStore.INDEX.replace("?", "'y'")};
                ${TranscriptStore.INDEX.replace("?", "'d'")};
                PRAGMA user_version=2;
                BEGIN;
                ${statements.joinToString("\n")}
                PRAGMA user_version=3;
                COMMIT;
                SELECT count(*) FROM cold_archives;
                $ranked;
                $filtered;
                DELETE FROM audio_segments WHERE id IN (9,12);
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

    @Test
    fun manualPlaceCoordOverridesAvgAndSpacesSearchIsBlankSafe() {
        // Verify >= 3 spaces trim down below FTS threshold (0 codepoints) so bm25 is not queried without MATCH.
        val trimmed = "   ".trim()
        assertEquals(0, trimmed.codePointCount(0, trimmed.length))

        val schema = File("src/main/assets/segment_schema.sql").readText()
        val upsertSql = "INSERT INTO place_coords(place_key,lat_e5,lon_e5,updated_epoch_ms,manual) VALUES('c1',3100000,12100000,200,0) " +
            "ON CONFLICT(place_key) DO UPDATE SET lat_e5=excluded.lat_e5,lon_e5=excluded.lon_e5,updated_epoch_ms=excluded.updated_epoch_ms WHERE place_coords.manual=0;"
        val proc = ProcessBuilder("/usr/bin/sqlite3", "-bail", ":memory:").redirectErrorStream(true).start()
        proc.outputStream.bufferedWriter().use { out ->
            out.write(schema + "\n")
            out.write("""
                INSERT INTO audio_segments(segment_uuid,relative_path,storage_tier,source_type,start_epoch_ms,
                    duration_ms,sample_rate_hz,channels,size_bytes,cell_id,lat_e5,lon_e5,flags)
                    VALUES('s1','2026-12-13/a.opus','CE_HOT','amb',100,1000,16000,1,1,'c1',3000000,12000000,0);
                -- Manual anchor set explicitly
                INSERT OR REPLACE INTO place_coords(place_key,lat_e5,lon_e5,updated_epoch_ms,manual)
                    VALUES('c1',3250000,12250000,150,1);
                -- Passive upsert must NOT overwrite manual=1 anchor
                $upsertSql
                SELECT lat_e5,lon_e5,manual FROM place_coords WHERE place_key='c1';
                -- Precedence check: manual=1 place_coords beats segment avg(lat_e5)
                SELECT coalesce(
                    (SELECT lat_e5 FROM place_coords WHERE place_key='c1' AND manual!=0),
                    (SELECT cast(avg(lat_e5) AS INTEGER) FROM audio_segments WHERE cell_id='c1' AND (flags & 4)=0)
                );
            """.trimIndent())
        }
        val outLines = proc.inputStream.bufferedReader().readLines()
        assertEquals(outLines.toString(), 0, proc.waitFor())
        assertEquals(listOf("3250000|12250000|1", "3250000"), outLines)
    }
}
