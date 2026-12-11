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
    cold_archive_key TEXT,                -- V3: remote S3/WebDAV object key
    cold_byte_offset INTEGER,             -- V3: chunk byte offset for HTTP Range playback
    cold_byte_length INTEGER,             -- V3: chunk byte length for HTTP Range playback
    flags INTEGER NOT NULL DEFAULT 0,     -- bitmask: 1=media_suppressed, 2=pinned, 4=shredded, 8=ram_flashback
    asr_status INTEGER NOT NULL DEFAULT 0 -- 0=pending, 1=done, 2=skipped (used in V2)
);

CREATE INDEX IF NOT EXISTS idx_segments_start_ms ON audio_segments(start_epoch_ms);
CREATE INDEX IF NOT EXISTS idx_segments_tier ON audio_segments(storage_tier);
