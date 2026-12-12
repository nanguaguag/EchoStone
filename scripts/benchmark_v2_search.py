#!/usr/bin/env python3
"""Host-only synthetic FTS5 benchmark, with no user database or audio access."""
from pathlib import Path
import statistics
import subprocess

schema = (Path(__file__).resolve().parents[1] / "app/src/main/assets/segment_schema.sql").read_text()
query = """
SELECT t.start_offset_ms FROM transcript_fts JOIN transcript_segments t ON t.id=transcript_fts.rowid
JOIN audio_segments a ON a.segment_uuid=t.segment_uuid
WHERE transcript_fts MATCH '"会议记录"' AND a.foreground_app_pkg='test'
ORDER BY bm25(transcript_fts),a.start_epoch_ms DESC LIMIT 100;
"""
setup = """
PRAGMA foreign_keys=ON;
INSERT INTO audio_segments(segment_uuid,relative_path,storage_tier,source_type,start_epoch_ms,
 duration_ms,sample_rate_hz,channels,size_bytes,foreground_app_pkg)
VALUES ('fixture','fixture.opus.enc','CE_HOT','amb',1000,20000000,16000,1,100,'test');
WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<10000)
INSERT INTO transcript_segments(segment_uuid,utterance_index,start_offset_ms,end_offset_ms,text)
SELECT 'fixture',i,i*1000,i*1000+900,CASE WHEN i%5=0 THEN '会议记录 test' ELSE '背景声音 sample' END FROM n;
INSERT INTO transcript_fts(rowid,text) SELECT id,text FROM transcript_segments;
.timer on
"""
result = subprocess.run(["/usr/bin/sqlite3", "-bail", ":memory:"], input=schema + setup + query * 31,
                        capture_output=True, text=True, check=True)
lines = (result.stdout + result.stderr).splitlines()
times = [float(line.split()[3]) * 1000 for line in lines if line.startswith("Run Time: real ")]
if len(times) != 31 or sum(line.isdigit() for line in lines) != 3100:
    raise SystemExit("Unexpected SQLite result or timing format")
warm = sorted(times[1:])
print(f"HOST SQLite FTS5 10000 rows, 30 warm runs, median {statistics.median(warm):.3f} ms, p95 {warm[28]:.3f} ms")
