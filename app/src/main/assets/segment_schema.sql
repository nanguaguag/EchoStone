CREATE TABLE IF NOT EXISTS audio_segments (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    segment_uuid TEXT NOT NULL UNIQUE,
    relative_path TEXT NOT NULL,          -- e.g. "2026-12-12/003411_120_amb_0001.opus"
    storage_tier TEXT NOT NULL,           -- 'DE_STAGING' | 'CE_HOT'
    source_type TEXT NOT NULL,            -- 'amb' | 'call' | 'voip' | 'bt'
    start_epoch_ms INTEGER NOT NULL,
    duration_ms INTEGER NOT NULL,
    sample_rate_hz INTEGER NOT NULL,
    channels INTEGER NOT NULL,
    size_bytes INTEGER NOT NULL,
    sha256_hex TEXT,                      -- populated on segment close (optional V1, mandatory V2 TSA)
    peer_number_hash TEXT,                -- SHA-256 salted hash of call number (never log plaintext!)
    peer_display_redacted TEXT,           -- redacted/masked peer label & call direction ('IN'|'OUT')
    foreground_app_pkg TEXT,              -- context anchor: foreground package name
    bt_device_name TEXT,                  -- context anchor: active Bluetooth audio/SCO device
    wifi_ssid TEXT,                       -- context anchor: connected Wi-Fi SSID (hashed or user-opted)
    cell_id TEXT,                         -- context anchor: coarse cellular tower ID
    lat_e5 INTEGER,                       -- V4: local encrypted latitude * 1e5 (Sound Map)
    lon_e5 INTEGER,                       -- V4: local encrypted longitude * 1e5 (Sound Map)
    cold_archive_key TEXT,                -- V3: remote S3/WebDAV object key
    cold_byte_offset INTEGER,             -- V3: chunk byte offset for HTTP Range playback
    cold_byte_length INTEGER,             -- V3: chunk byte length for HTTP Range playback
    flags INTEGER NOT NULL DEFAULT 0,     -- bitmask: 1=media_suppressed, 2=pinned, 4=shredded, 8=ram_flashback
    asr_status INTEGER NOT NULL DEFAULT 0 -- 0=pending, 1=done, 2=skipped (used in V2)
);

CREATE INDEX IF NOT EXISTS idx_segments_start_ms ON audio_segments(start_epoch_ms);

CREATE INDEX IF NOT EXISTS idx_segments_tier ON audio_segments(storage_tier);

CREATE TABLE IF NOT EXISTS transcript_segments (
    id INTEGER PRIMARY KEY,
    segment_uuid TEXT NOT NULL REFERENCES audio_segments(segment_uuid) ON DELETE CASCADE,
    utterance_index INTEGER NOT NULL CHECK(utterance_index >= 0),
    start_offset_ms INTEGER NOT NULL CHECK(start_offset_ms >= 0),
    end_offset_ms INTEGER NOT NULL CHECK(end_offset_ms > start_offset_ms),
    speaker_label TEXT,
    emotion_tag TEXT,
    event_tags TEXT,
    text TEXT NOT NULL,
    UNIQUE(segment_uuid, utterance_index)
);

CREATE VIRTUAL TABLE IF NOT EXISTS transcript_fts USING fts5(text, tokenize='trigram');

CREATE TABLE IF NOT EXISTS cold_archives (
    object_key TEXT PRIMARY KEY NOT NULL,
    header BLOB NOT NULL CHECK(length(header)=72),
    object_size INTEGER NOT NULL CHECK(object_size>72),
    digest BLOB NOT NULL CHECK(length(digest)=32),
    verified INTEGER NOT NULL DEFAULT 0 CHECK(verified IN (0,1))
);

CREATE TABLE IF NOT EXISTS cold_entries (
    segment_uuid TEXT PRIMARY KEY NOT NULL REFERENCES audio_segments(segment_uuid) ON DELETE CASCADE,
    object_key TEXT NOT NULL REFERENCES cold_archives(object_key),
    plain_size INTEGER NOT NULL CHECK(plain_size>0),
    evicted INTEGER NOT NULL DEFAULT 0 CHECK(evicted IN (0,1))
);

CREATE TABLE IF NOT EXISTS cold_offsets (
    segment_uuid TEXT PRIMARY KEY NOT NULL REFERENCES cold_entries(segment_uuid) ON DELETE CASCADE,
    byte_offset INTEGER NOT NULL CHECK(byte_offset>=72),
    byte_length INTEGER NOT NULL CHECK(byte_length>24)
);

CREATE TABLE IF NOT EXISTS evidence_proofs (
    segment_uuid TEXT PRIMARY KEY NOT NULL REFERENCES audio_segments(segment_uuid) ON DELETE CASCADE,
    audio_digest BLOB NOT NULL CHECK(length(audio_digest)=32),
    imprint BLOB NOT NULL CHECK(length(imprint)=32),
    request BLOB,
    response BLOB
);

CREATE TABLE IF NOT EXISTS speaker_profiles (
    id INTEGER PRIMARY KEY,
    label TEXT UNIQUE NOT NULL,
    role TEXT NOT NULL CHECK(role IN ('self','other')),
    embedding_blob BLOB NOT NULL,
    updated_epoch_ms INTEGER NOT NULL,
    enrolled_sample_count INTEGER NOT NULL CHECK(enrolled_sample_count>0)
);

CREATE TABLE IF NOT EXISTS enrollment_queue (
    segment_uuid TEXT PRIMARY KEY NOT NULL REFERENCES audio_segments(segment_uuid) ON DELETE CASCADE,
    label TEXT NOT NULL,
    self INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS health_events (
    segment_uuid TEXT PRIMARY KEY NOT NULL REFERENCES audio_segments(segment_uuid) ON DELETE CASCADE,
    snore INTEGER NOT NULL,
    cough INTEGER NOT NULL,
    sneeze INTEGER NOT NULL,
    gaps INTEGER NOT NULL,
    bruxism INTEGER NOT NULL DEFAULT 0,
    exposure_ms INTEGER
);

CREATE VIEW IF NOT EXISTS daily_health_metrics AS
SELECT substr(relative_path,1,10) AS day,
       sum(snore) AS snore,
       sum(cough) AS cough,
       sum(sneeze) AS sneeze,
       sum(gaps) AS gaps,
       sum(bruxism) AS bruxism,
       coalesce(sum(exposure_ms), 0) AS exposure_ms
FROM health_events JOIN audio_segments USING(segment_uuid) WHERE (flags & 4)=0 GROUP BY day;

CREATE TABLE IF NOT EXISTS utterance_vec (
    utterance_id INTEGER PRIMARY KEY REFERENCES transcript_segments(id) ON DELETE CASCADE,
    embedding BLOB NOT NULL CHECK(length(embedding)=2048)
);

CREATE INDEX IF NOT EXISTS idx_cell_time ON audio_segments(cell_id,start_epoch_ms);

CREATE TABLE IF NOT EXISTS daily_digest (
    day TEXT PRIMARY KEY,
    markdown TEXT NOT NULL,
    updated_epoch_ms INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS digest_source (
    day TEXT NOT NULL REFERENCES daily_digest(day) ON DELETE CASCADE,
    utterance INTEGER NOT NULL REFERENCES transcript_segments(id) ON DELETE CASCADE,
    PRIMARY KEY(day,utterance)
);

CREATE TRIGGER IF NOT EXISTS invalidate_digest BEFORE DELETE ON transcript_segments
BEGIN
    DELETE FROM daily_digest WHERE day IN (SELECT day FROM digest_source WHERE utterance=OLD.id);
END;

CREATE TABLE IF NOT EXISTS digest_action_items (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    day TEXT NOT NULL REFERENCES daily_digest(day) ON DELETE CASCADE,
    segment_uuid TEXT NOT NULL REFERENCES audio_segments(segment_uuid) ON DELETE CASCADE,
    start_offset_ms INTEGER NOT NULL CHECK(start_offset_ms >= 0),
    description TEXT NOT NULL,
    completed INTEGER NOT NULL DEFAULT 0 CHECK(completed IN (0,1))
);

CREATE TABLE IF NOT EXISTS communication_coach_metrics (
    segment_uuid TEXT PRIMARY KEY NOT NULL REFERENCES audio_segments(segment_uuid) ON DELETE CASCADE,
    day TEXT NOT NULL,
    filler_count INTEGER NOT NULL DEFAULT 0,
    speech_rate_cpm INTEGER NOT NULL DEFAULT 0,
    interruptions INTEGER NOT NULL DEFAULT 0,
    coaching_note TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS classroom_notes (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    created_epoch_ms INTEGER NOT NULL,
    title TEXT NOT NULL,
    transcript TEXT NOT NULL,
    outline_markdown TEXT NOT NULL DEFAULT '',
    quiz_markdown TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS place_coords (
    place_key TEXT PRIMARY KEY NOT NULL,
    lat_e5 INTEGER NOT NULL,
    lon_e5 INTEGER NOT NULL,
    updated_epoch_ms INTEGER NOT NULL,
    manual INTEGER NOT NULL DEFAULT 0
);
