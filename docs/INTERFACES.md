# EchoStone Module Contracts & Interfaces (`INTERFACES.md`)

> Binding boundary definitions across `:app`, `:native-audio-engine`, and `:xposed-module`.

---

## 1. `:app` ↔ `:native-audio-engine` (JNI & Native Memory Contract)

### 1.1 Kotlin Native Bridge (`com.melonhu.echovault.audio.nativeengine.NativeAudioEngine`)

```kotlin
package com.melonhu.echovault.audio.nativeengine

import java.nio.ByteBuffer

internal object NativeAudioEngine {
    external fun nativeCreate(
        sampleRateHz: Int,
        channels: Int,
        bitrateBps: Int,
        hpfCutoffHz: Float,
        energyThresholdDbfs: Float,
        preRollSeconds: Int,
        outputDir: String,
        sourceTag: String
    ): Long

    /**
     * Processes PCM16 interleaved samples stored in a DirectByteBuffer.
     * @param handle Opaque native pointer returned by nativeCreate.
     * @param pcmBuffer DirectByteBuffer holding little-endian int16_t PCM frames.
     * @param byteLength Valid byte count starting at offset 0 (must be divisible by 2 * channels).
     * @param timestampMs Wall-clock epoch milliseconds for the start of this chunk.
     * @return 0 on success, negative error code on failure.
     */
    external fun nativeProcessPcmDirect(
        handle: Long,
        pcmBuffer: ByteBuffer,
        byteLength: Int,
        timestampMs: Long
    ): Int

    /**
     * Flushes active segment (if recording) to disk and seals the OggOpus stream.
     */
    external fun nativeFlushSegment(handle: Long): Int

    /**
     * Updates runtime source/mode tag (e.g., "ambient", "call", "paused_media") without reallocating DSP.
     */
    external fun nativeSetMode(handle: Long, sourceTag: String, bitrateBps: Int): Int

    external fun nativePollCompletedSegment(handle: Long): NativeCompletedSegment?
    external fun nativeSetRamFlashbackMode(handle: Long, enabled: Boolean, maxRamBytes: Int): Int
    external fun nativeFreezeRamFlashback(handle: Long, outputDir: String, timestampMs: Long): String?
    external fun nativeGetStats(handle: Long): LongArray

    /**
     * Pins current processing thread to energy-efficient LITTLE cores when available.
     */
    external fun nativePinToLittleCores(): Boolean

    /**
     * Destroys native pipeline, flushes pending OggOpus trailer, and frees memory.
     */
    external fun nativeDestroy(handle: Long)
}
```

### 1.2 Memory Ownership & Real-Time Safety Rules
* **Worker Ownership**: A nonzero `jlong` owns one `AudioPipeline`. The owner serializes every use, drains completion events after PCM and flush, destroys once, and invalidates the Kotlin handle.
* **Completion Events**: The native FIFO holds 64 events. It stops opening disk segments when full until the worker polls. The DTO includes path, source tag, start epoch, duration, file bytes, sample rate, channels and flags. A RAM export generates a completion with flag 8. Stats order is processed, gated, encoded, encoded bytes and written segments.
* **Buffer Ownership**: Kotlin allocates and retains ownership of `DirectByteBuffer`; C++ reads `GetDirectBufferAddress()` synchronously within `nativeProcessPcmDirect()` and NEVER caches the raw pointer across calls.
* **Hot-Path Allocation Ban**: `AudioPipeline::process()` uses pre-allocated `RingBuffer`, fixed `20ms` (`320` samples/ch @ 16kHz) scratch frames, and pre-sized Opus output packets (`max 4000 bytes`).

---

## 2. Pure C++20 DSP Interfaces (`native-audio-engine/include/echovault/`)

```cpp
namespace echovault {

struct PipelineConfig {
    int sample_rate_hz = 16000;
    int channels = 1;            // 1 = ambient mono, 2 = VOICE_CALL stereo
    int frame_ms = 20;           // 320 samples/ch @ 16kHz
    int bitrate_bps = 24000;     // 16000..32000 VBR
    float hpf_cutoff_hz = 120.0f;
    float energy_threshold_dbfs = -42.0f;
    int pre_roll_seconds = 3;
    int hangover_ms = 1200;
    int max_segment_seconds = 300;
    ZcrBounds zcr_bounds{};     // enabled; 125–9000 crossings/s, checked per channel
    bool ram_flashback_only = false;
    std::size_t flashback_max_bytes = RamFlashbackRing::kDefaultBytes;
    uint32_t flashback_duration_ms = RamFlashbackRing::kDefaultDurationMs;
    std::string output_dir;
    std::string source_tag = "amb";
};

class IVadDetector {
public:
    virtual ~IVadDetector() = default;
    virtual bool is_speech(std::span<const int16_t> frame_pcm, int sample_rate_hz) noexcept = 0;
    virtual void reset() noexcept = 0;
};

class IOpusEncoder {
public:
    virtual ~IOpusEncoder() = default;
    virtual bool init(int sample_rate_hz, int channels, int bitrate_bps) = 0;
    virtual int encode_frame(std::span<const int16_t> pcm_frame,
                             std::span<uint8_t> out_packet) noexcept = 0;
    virtual bool set_bitrate(int bitrate_bps) noexcept = 0;
    virtual int lookahead_samples() const noexcept = 0;
};

} // namespace echovault
```

`AudioPipeline::stats()` exposes the start epoch and encoded duration in milliseconds for the active disk segment. `freeze_flashback(path)` is an explicit synchronous export on the pipeline's owner outside PCM ingestion. The RAM history remains available for subsequent exports until pipeline reinitialization or destruction.

---

## 3. Audio Segment Storage Layout & Naming Contract

### 3.1 File Paths & Naming
* **DE Staging (Pre-Unlock)**:
  `de_files/staging/<YYYYMMDD_HHmmss_SSS>_<source>_<seq>.opus`
* **CE Hot Vault (Unlocked, 30-day rolling)**:
  `ce_files/vault/audio/<YYYY-MM-DD>/<HHmmss_SSS>_<source>_<seq>.opus`

Where `<source>` is one of:
* `amb` — Ambient microphone
* `call` — Cellular `VOICE_CALL`
* `voip` — VoIP bypass (V3)
* `bt` — External Bluetooth mic (V3)

`StorageTierManager.requireCeAvailable()` guards all CE path lookups. `migrateDeStagingToCeIfUnlocked()` returns the destination files whose DE sources were removed, including matching copies published by an interrupted migration. Incomplete files stay in DE. CE names omit the date component already in the directory.

### 3.2 Container Format
* **V1**: Standard **RFC 7845 OggOpus** (`OpusHead` + `OpusTags` + audio Ogg pages, 20ms frames, `OPUS_APPLICATION_VOIP`, VBR + DTX).
* **V2/V3 Encryption Wrapper**: Local hot chunks encrypted via ARMv8-accelerated `AES-256-GCM` (`.opus.enc`); Cold storage uses chunked seekable encrypted daily archives supporting `HTTP Range` byte-offset decryption (dual security tiers: one-way X25519 `age` public key OR TEE/StrongBox-escrowed key).

---

## 4. Local Metadata Database Schema (V1 SQLite → V2 SQLCipher + FTS5)

> V1 creates plain SQLite in CE storage (`ce_files/vault/db/echovault.db`); V2 migrates cleanly to SQLCipher + FTS5 + `sqlite-vec` without altering core column names.

```sql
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
```

The APK ships the matching DDL as `segment_schema.sql`. `SegmentStore` uses inclusive start and exclusive end timestamps for range queries. Expiry queries return CE rows strictly older than the cutoff with both pinned and RAM flashback bits clear. The same predicate is rechecked inside the deletion transaction.

A finalized DE recording may carry an adjacent `<filename>.opus.meta`. The version 1 sidecar is an atomically published Java Properties file with a stable segment UUID, capture parameters, timestamps, flags and optional redacted metadata. Unlock migration publishes the audio, inserts or updates the UUID in SQLite, then removes the DE audio and sidecar. An interrupted publication can be retried without creating another row. Legacy DE audio without sidecar metadata still migrates.

Call metadata stores a locally salted SHA-256 hash of normalized telephone digits and a direction-only masked label. The per-install salt lives in DE app-private config so the call worker can use it before unlock. The audio filename and diagnostic events carry no peer identifier.

---

## 5. `:xposed-module` ↔ `:app` IPC Protocol

### 5.1 Provider Endpoint
* Authority: `${applicationId}.bridge` (`com.melonhu.echodebug.bridge`)
* Manifest flags: `android:exported="true"`, `android:directBootAware="true"`
* Access verification inside `EchoBridgeProvider.call()`:
  * `acquire_system_bridge`: Requires the kernel-reported caller app ID to be `Process.SYSTEM_UID` (1000) after removing its Android user offset. Each returned Binder transaction repeats the check.
  * `acquire_voip_sink` *(V3)*: Requires whitelisted VoIP package + broker verification.

### 5.2 AIDL Contract (`ISystemBridge.aidl`)

```aidl
package com.echovault.ipc;

interface ISystemBridge {
    /**
     * Health check from system_server Xposed hook.
     */
    oneway void onHookHeartbeat(int xposedApiVersion, long bootTimeMs);

    /**
     * Dispatched asynchronously off PhoneWindowManager.interceptKeyBeforeQueueing (V2).
     * V1 implements the receiver stub and structured event logging only.
     */
    oneway void onSilentSosTriggered(long triggerEpochMs, int pressCount);

    /**
     * Queries whether EchoVault is currently recording (for privacy indicator policy in V2).
     */
    boolean isGuardianActive();
}
```

---

## 6. V2 / V3 Kotlin Abstract Placeholder Ports (In V1 `:app`)

V1 includes interfaces ONLY (with no-op / stub DI bindings) so V1 compiles cleanly with zero heavy AI/crypto/sync dependencies:

```kotlin
package com.melonhu.echovault.core.ports

interface AsrEnginePort {
    suspend fun transcribeSegment(opusFilePath: String): Result<Unit>
}

interface LlmSummarizerPort {
    suspend fun summarizeDay(dateIso: String): Result<String>
}

interface HotVaultCryptoPort {
    suspend fun sealDeSegment(plainPath: String, sealedPath: String): Result<Unit>
}

interface ColdBackupPort {
    suspend fun archiveDay(dateIso: String): Result<Unit>
}
```

### V2-01 audio envelope

New publications append `.enc` to the V1 filename. Legacy `.opus` remains readable.
CE uses big-endian EVC/01, u32 chunk size 65536, u64 plaintext length and 16 random bytes.
Each chunk stores a random 12-byte nonce, AES-256-GCM ciphertext and 16-byte tag.
AAD is the full 32-byte header plus the zero-based u32 chunk index.
Seek authenticates the requested chunk. The caller owns the RandomAccessFile.
DE prepends EVD/01, u32 SPKI length, ephemeral P-256 SPKI and 32-byte salt.
HKDF-SHA256 derives the segment key from ECDH with info `EchoDebug-DE-v1` followed by SPKI.
Migration authenticates all chunks, atomically publishes fresh CE ciphertext, indexes CE byte length
and removes the DE source after success. Interrupted retries compare authenticated contents.

### V2-02 encrypted index

CE `vault/db/vault.db` is SQLCipher schema v2. The independent 32-byte database password
is wrapped in `db.key` through the CE chunk cipher. The schema asset separates whole
statements by blank lines. All connections require foreign keys. Segment UUID deletion
cascades to utterances and DAO operations update the trigram index in the same transaction.
TranscriptStore replaces one segment's utterances atomically. Offsets are milliseconds
relative to segment start. Search returns at most 100 matches with optional foreground
package equality. Three or more code points use a bound literal FTS5 phrase ordered by
BM25, shorter queries use a substring scan. Neither path logs query text.

### V2-03 external VAD

`nativeInstallSilero(handle: Long, model: ByteArray): Boolean` runs once on the capture owner
before PCM ingestion. Accept only mono ambient 16 kHz and exact SHA-256
`f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31`
from CE `ce_files/models/silero_vad.onnx` (2204103 bytes). The Kotlin verifier authenticates
the same bytes sent to JNI. C++ copies the 16 kHz tensors at installation. No retained JNI
references. L2 candidates accumulate into 512-sample windows with 64 samples of context.
Start at probability >= 0.50, sustain at >= 0.35. Reset hidden state, cell and context on
segment close or flush. Locked, absent, different or invalid weights leave the RMS/ZCR gate active.

### V2-04 privacy controls

* `nativeShredRecent(handle: Long): Int` returns 0 on successful reset. The capture owner
  discards its current burst, resets Opus history, wipes rings and scratch, aborts and
  removes open audio without emitting an event. The I/O worker waits for acknowledgments
  before taking the publication lock. A timeout is reported as incomplete deletion.
* The interval [now − 900000, now] includes both endpoints and deletes entire intersecting
  segments, including pinned and RAM exports. The entire active RAM history is discarded.
  Staging without metadata falls back to modification time. DB and FTS changes are transactional.
* AIDL appends `oneway void onRamFlashbackTriggered(long triggerEpochMs)`. Only the system
  UID can request export. Double volume-down uses event time within 400 ms without repeats.
  The hook never consumes the key. IPC runs on a separate thread. Only an active opt-in
  RAM session accepts export. The owner uses its local clock on the next PCM burst.

### V2-05 local inference

The app calls IAiInference.transcribe with a read-only pipe on an I/O dispatcher.
The :ai service decodes complete EchoVault Ogg packets through a single-owner libopus
decoder (16 kHz, stereo averaged, pre-skip applied). JNI create/decode/destroy handles
are never shared. Inference processes 20-second blocks. Start is the first reported
timestamp or block start, end is block end. These are approximate utterance boundaries.
JSON carries start/end in ms, text, language, emotion and events. An empty response
indicates failure. Results are inserted transactionally by the app, never logged.
ModelManager.install accepts a local stream for each pinned model or vocabulary.
Source: csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17 (model.int8.onnx
and tokens.txt) and the V2-03 Silero graph, stored under CE ce_files/models only.

### V2-06 nightly policy

The owner reads at most 32 pending CE rows at a time, excluding mask 5 (suppressed or
shredded). Success updates transcripts, FTS and status 1 in one transaction. Missing or
invalid-sized files, detected tag failures and unexpected EOF can be skipped with status 2.
Other failures leave rows pending. IAiInference.cancelBatch is a one-way cancellation
signal to the private inference process. The caller always releases its binding.

### V2-07 visible help request

The existing onSilentSosTriggered method name remains for wire compatibility only.
It raises a pending, cancellable review request and never sends data. The added
isSosShortcutEnabled() is UID-checked and read on the shortcut worker. DE preference
sos/enabled defaults to false. Five distinct non-repeat power downs in a rolling
2500 ms window wake the worker. The input callback never changes an event or result.

### V2-08 user-confirmed SOS

SOS audio needs an opted-in, active CE ambient owner. A separate compressed RAM ring
tagged sos retains up to 120 seconds. Explicit save queues that history locally followed
by up to nine 20-second encrypted exports. The queue references vault paths only.
Stopping drops a partial slice. The user can share text alone or explicitly include
the listed audio files. The non-exported provider streams Ogg through random URI grants
valid for five minutes. No plaintext playback or share files are created.

### V2-09 search and playback

The home timeline pages chronologically in batches of 50 visible hits via `timelinePage()`
(advancing raw SQL offsets across `minTokens`-filtered batches for infinite scroll, while
exempting `FLAG_RAM_FLASHBACK` segments from `minTokens` pruning so explicit RAM flashback saves
always remain visible), while
`timeline()` retains its 100-match cap for bounded callers, with SQL-bound
source, emotion and app/Bluetooth filters. Starts use millisecond offsets. Player seek
scans authenticated pages, skips complete 20 ms packets before an 80 ms warm-up, then
discards samples at 16 per ms. The mono float AudioTrack streams without plaintext files.
Call bubbles alternate by turn, without speaker identification. Model links open the
official source externally. Local file selection routes through the pinned import verifier.

### V2-10 debug measurements

CE preferences `v2_metrics` contain only latest numeric observations. All times use elapsed
realtime. `search_ms` excludes UI debounce and requires at least three Unicode code points.
`sos_first_ms` starts at confirmed save and ends at the first local queue entry.
`asr_audio_ms` and `asr_wall_ms` are written together when a nonempty batch drains.
`shred_completed` is 1 on completion and 0 on error. Absence means unmeasured.
The separate debug-only `vault_probe` file holds elapsed start, pass status and synthetic
query timings in microseconds. The probe accepts no external paths, data or SQL.

### V2-11 app-private control

`com.melonhu.echovault.ipc.IGuardianControl` binds explicitly to the non-exported
Direct Boot aware control service. Each transaction requires the same Android UID.
The client waits up to two seconds per binding attempt, retries acquisition once and
always unbinds. Commands are never replayed after a transport failure. Synchronous
calls run on I/O workers. The binding timeout does not interrupt in-flight Binder calls.

* `snapshot()` returns a Bundle every 500 ms while observed. pid 0 means disconnected.
  Fields are pid, armed, running, mode, mic, foreground, speaker, native, optional pinned
  and bridge, metrics (five native counters in JNI order), events (id, time, source,
  message), ramEnabled, ramActive, sosEnabled, available, recording, review, `voipActive`,
  queue (up to ten relative vault paths), `minimalNotification`, `hideNotification`, `stealthMode`, `systemUiHook`, and `voipHook`. No audio
  bytes or transcript text cross this channel.
* `setArmed` persists the DE setting and stops on disable. A visible UI starts the
  service after successful opt-in. `setSpeakerAntiPollution`, `setRamMode`,
  `requestRamFreeze`, `freezeRamFlashback()` (awaits active RAM export publication and returns saved duration ms or error code), `setSosEnabled`, `setMinimalNotification` (live-refreshes FGS
  notification channel `echovault_guardian_minimal` vs `echovault_guardian`),
  `setHideNotification` (live-refreshes guardian FGS notifications for `system_server` suppression),
  `setStealthMode`, `stopAndWipeForDuress()`, `setVoipHookPackages(String[])`,
  `getVoipHookPackages()`, `setLiveKwsPhrase(String)`, `acquireClassroomMic(IBinder)` / `releaseClassroomMic(IBinder)` (Binder death-recipient lease), and `notifyScenesUpdated()`
  target the guardian owner.
* `ISystemBridge.aidl` appends UID-1000-verified `isAntiKillProtected()`,
  `isStealthModeEnabled()`, and `isHideNotificationEnabled()`. `EchoBridgeProvider` also exposes `query_stealth_state`
  for kernel-verified `UID 1000` or system-signed `com.android.systemui` callers,
  returning `stealth_enabled` and `guardian_active` without exposing SOS/control Binders.
* `shredActiveCapture` waits up to 5000 ms for native owners. Failure or disconnect
  prevents the UI from starting file deletion. The guardian notification path calls
  the same owner directly. A successful reset clears the SOS queue.
* `beginSosRecording(owner)` and `stopSosRecording(owner)` use a Binder token.
  `clearSosReview` acknowledges the visible review. Sharing still requires confirmation.
* `de_files/config/.vault.lock` serializes publication across tiers. The sibling
  `.keys.lock` guards key setup and CE database `.open.lock` serializes first import.
  SQLCipher verifies `PRAGMA busy_timeout=5000` on open.
* Main writes debug observations to v2_metrics. Guardian writes SOS and notification
  deletion results to guardian_metrics to avoid cross-process SharedPreferences writes.

### V3-01 EVCOLD01

All integers are big endian. Header = ASCII EVCOLD01, ephemeral X25519 public key and
recipient public key (32 bytes each in X25519 wire order). Records contain a 16-byte
UUID, u64 plaintext size, then contiguous 65536-byte plaintext blocks encrypted separately
with ChaCha20-Poly1305 and a 16-byte tag each. Only the last block may be shorter.
HKDF-SHA256 uses the X25519 shared secret, header salt and info = 24-byte record prefix
followed by u64 absolute record offset. Derive 32 bytes. Nonce = eight zero bytes plus
u32 zero-based block index. AAD = header || info || nonce. Never reuse the ephemeral key.

English [BIP-39](https://bips.dev/39/) uses 256 entropy bits and 8 checksum bits.
[Word list](https://github.com/bitcoin/bips/blob/master/bip-0039/english.txt) SHA-256
2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda.
Compute the standard seed with empty BIP-39 passphrase. Without an additional password
use HKDF-SHA256(seed, zero32, ASCII EVCOLD01-X25519). With a password use Argon2id v19
on NFKD UTF-8, seed as salt, 65536 KiB, t=3, p=1. Both return 32 X25519 private bytes.
CE vault/cold.pub holds the raw recipient. Optional cold.wrap contains a 12-byte IV and
AES-GCM sealed secret with 16-byte tag and recipient AAD. Authenticate the prepared
cipher through BiometricPrompt before finishing the operation. Managed runtime copies
of mnemonic strings cannot be reliably zeroed.

Run node scripts/read_cold_archive.mjs ARCHIVE UUID with words on stdin line one and
optional password on line two (requires crypto.argon2Sync for password mode). Pipe stdout
to an audio decoder. Verify the archive digest first. The JVM cross-check uses Node 22+.

Schema v3 creates cold_archives and cold_entries idempotently under the database open
lock. Object key, header, ciphertext size and SHA-256 identify each staged archive.
audio_segments offsets cover the record including its prefix and tags. cold_entries
retains the plaintext length and eviction state. Only verified=1 permits eviction.

### V3-02 remote transport

Schema v4 separates pending cold_offsets from published audio_segments offsets. V2 and V3
upgrade by replaying idempotent DDL. cold_entries links UUIDs to staged objects. Object
names use YYYY/SHA256(random32 || ISO date).agebin. PUT and HEAD must agree on a nonempty
strong ETag and HEAD length must equal the local length. Local digest is checked during
upload. This cannot establish remote durability. Failure leaves a retryable CE ciphertext
and the original hot payloads. Retention performs its normal transactional rename and
unlink after verification. Flash-level erasure cannot be guaranteed.

cold.config in CE vault uses the hardware-wrapped hot cipher. Four writeUTF strings
hold HTTPS base, account, password and region. Empty region selects WebDAV Basic with
MKCOL. Otherwise use S3 SigV4 with a bucket endpoint and permanent credentials.
No redirects, URL parameters, multipart uploads or temporary session tokens. Providers
without matching PUT/HEAD tags fail closed. IAiInference.syncCold accepts the sealed
descriptor and a Bundle with base/user/password/region/key/size/digest.

HTTP 206, exact Content-Range and Content-Length are mandatory. Fetch the record prefix
once and authenticate each requested block before decoding. Time seek still scans Ogg
pages within that one segment. Timeline recovery and escrow methods accept one playback
authorization and clear the temporary key on completion. Settings and prompts belong to V3-10.

### V3-03 timestamp API, App Lock, disguise & duress wipe

SQLCipher v5 adds evidence_proofs with UUID cascade. sha256_hex stores SHA-256 of the
sealed CE bytes. The RFC 3161 imprint is SHA-256 of the concatenated binary SHA-256
digests of ciphertext and authenticated Ogg, in that order. prepare saves and returns a DER
TimeStampReq with random 160-bit nonce. accept (offline) and submitOnline (explicit user HTTPS
POST) verify granted status, nonce, algorithm, imprint, certificate validity at generation time,
timestamping EKU and CMS signature.

Explicit export writes a ZIP containing record.opus.enc, optional record.opus (only on explicit
user opt-in), record.tsq, record.tsr, audio.sha256, sealed.sha256, imprint.sha256 and manifest.txt.
LauncherDisguiseManager toggles LauncherDefaultAlias (回响之石) vs LauncherDisguiseAlias (备忘录,
`@mipmap/ic_launcher_memo`). When disguised, MainActivity renders `MemoDisguiseScreen` (`MemoStore`
atomic JSON notes/checklists) and enters the main vault only on long-pressing the bottom-right `+`
FAB (with an upfront confirmation dialog when enabling disguise).
DuressWipeManager stores salted Argon2id normal/duress PIN hashes in de_files/config/pin.v1
(zero plaintext PINs) and executes 3-process CE/DE key, DB, and audio teardown via
IGuardianControl.stopAndWipeForDuress() (also pausing `ManualAiBatchService`) before entering an
empty Memo decoy (`decoyOnly = true`).

### V3-04 VoipAudioHook & IVoipStreamSink IPC

IVoipStreamSink.aidl exposes isPackageEnabled, onVoipCallStateChanged, and acquireAudioPipe
(returning a ParcelFileDescriptor pipe write-end, zero Unix sockets). EchoBridgeProvider.call
("acquire_voip_sink") verifies caller UID via PackageManager.getPackagesForUid against
DE `voip_hooks` (automatically synced from `XposedService.getScope()` via `LsposedServiceBridge`,
excluding reserved system packages and own package), re-verifying on every Binder transaction.
`:xposed-module` targets modern `libxposed` API 102 (`io.github.libxposed:api:102.0.0`, compileOnly,
packaged with `META-INF/xposed/{module.prop,java_init.list,scope.list}`, runtime deps strictly
`kotlin-stdlib` + `annotations`). `VoipAudioHook` hooks `AudioAttributes.Builder.setAllowedCapturePolicy`,
`AudioTrack`, and `AudioRecord` inside scoped user apps using `NonBlockingPcmRing` drained on a
background pipe worker. `VoipCaptureReceiver` in `:guardian` raises `VOIP_BYPASS` (priority #2, distinct
from `CommunicationBackoff`'s `communicationModeActive -> EXTERNAL_APP_BACKOFF`), uses `linkToDeath`
cleanup, and streams PCM into `NativeCaptureSink("voip")`.

### V3-05 scene rules

DE config/scenes is atomically replaced by the UI. It contains a 32-byte random salt,
three booleans (Bluetooth preference, automatic presets, economy), followed by optional
private SSID, classroom SSID and accessory SHA-256(salt || trimmed UTF-8 name), each
with a presence boolean. Scene rule files store only salted network/device hashes; opt-in Sound Map
passive coordinates live separately in encrypted SQLCipher Schema v11 (see V4-01). Existing usage access
provides the meeting allowlist. Missing SSID with configured privacy rule mutes ambient.
Privacy precedes meeting 32000, charging screen-off 22:00–07:00 sleep (-48 dBFS,
flag 16), economy 16000 and default 24000. BT labels require a confirmed input route.

### V3-06 speaker attribution

SQLCipher v6 replays DDL from v2–5. speaker_profiles holds at most 64 labels with
big-endian normalized float32 embeddings, role, update time and sample count.
enrollment_queue cascades from the chosen segment. Repeated enrollment averages the
normalized sample with the previous centroid weighted by sample count. Completed
profiles are independent of the source recording.

IAiInference.transcribe adds a Bundle containing profiles and knownOnly. Enrollment
sets enroll=true and returns one bounded vector. ASR returns speaker in each JSON row.
With [CAM++](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models)
3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx (28281165 bytes, SHA-256
53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b) use 4–10 s valley-split windows,
energy-trimmed embeddings, minimum 0.5 s for inference attribution (`>= 1.0 s` for enrollment),
cosine 0.48 for enrolled (with 0.05 separation margin below 0.56) and 0.46 for segment-local
running-centroid clusters with two-pass `assignAll()` cluster-to-profile reconciliation. Enrollment
supports long-press `[startMs, endMs]` turn windows (`>= 1 s`) and foreground extraction when
`AiBatchPolicy.foregroundAsrEligible` holds, plus in-place `relabel=true` speaker re-attribution
without re-running ASR. `SpeakerProfileStore.setSelf(label, isSelf)` atomically switches the `"我"`
(`self`) role and rewrites historical `"本人 · ..."` / `"已授权 · ..."` labels; `SqlcipherSegmentStore`
exposes `boundSegmentCountsBySpeaker()`, `segmentsForSpeaker(label)`, and
`unbindSpeakerFromSegment(uuid, label)` for `VoiceprintManagerSubpage`. Only positive self matches
(`本人 · ...`) appear on the right; authorized third-party voices (`已授权 · ...`) remain left-aligned. Overlap, short turns and similar voices can lead to errors.
The optional known-only filter drops unmatched windows before ASR. It cannot guarantee removal of
overlapping voices or hot audio.

### V3-07 acoustic events & live KWS

SQLCipher v10 extends health_events with bruxism and updates daily_health_metrics to aggregate
snore, cough, sneeze, gaps, bruxism, and exposure_ms. NightlyAiBatchWorker paginates pendingHealth,
skips corrupt segments, and applies a 22:00–07:00 nocturnal fallback alongside FLAG_SLEEP.
AudioHealthTagger estimates window SPL dB (94 dB nominal 0 dBFS reference) for >85 dB exposure_ms
and returns a 7-element telemetry array [snore, cough, sneeze, gaps, bruxism, exposureMs, flags].
Opt-in live KWS (KwsTriggerDetector + SherpaLiveKwsBackend) runs with a pre-allocated float scratch
buffer on NativeCaptureSink PCM bursts (no second AudioRecord), resets on shred_recent/close, and
sets FLAG_INSPIRATION|FLAG_PINNED on segment completion.

### V3-08

Schema 8 utterance_vec stores 512 little-endian floats per transcript row with cascading
delete. IAiInference.embed handles power-gated batching (up to 32 inputs); IAiInference.embedManual handles
explicit user-started background batching (unlocked + thermal < SEVERE + !lowMemory);
IAiInference.embedQuery handles foreground single-query interactive semantic search (UID + screen-on
+ thermal gated). Fuse up to 100 hits per list with RRF k=60. Sound map filters existing cell IDs by
time.
### V3-09

Schema v10 adds digest_action_items (persistent todos with cascade delete),
communication_coach_metrics (filler count, speech rate CPM, interruptions, coaching note), and
classroom_notes (persisted transcript, outline, quiz). IAiInference.generate (unattended: charging
+ screen-off + unlocked + >=7.5 GB RAM + !lowMemory), IAiInference.generateManual (explicit
user-started background digest: unlocked + thermal < SEVERE + >=7.5 GB RAM + !lowMemory),
generateForeground (explicit user classroom outline/quiz: interactive + non-severe thermal +
>=7.5 GB RAM), and generateForegroundStreaming (plus IAiStreamCallback token streaming) share a
session-cached llama.cpp model with repetition penalty, freed by finishGenerate()/onDestroy().
IAiInference.prepareCaptions() pre-warms the session-cached SenseVoice recognizer for classroom
live captions (`caption()` accepts 1600..160000 PCM samples and tail-pads short endings).
ModelManager.verified() caches head+tail 64 KiB sample fingerprints in `.verified.cache` for fast
runtime verification while keeping full SHA-256 verification on import and explicit Models checks.
Classroom mode yields `:guardian` mic via `IGuardianControl.acquireClassroomMic(owner)` / `releaseClassroomMic(owner)`.
`IAiInference.transcribe` additionally accepts `manual = true` in its options `Bundle` for explicit
background runs managed by `ManualAiBatchService`. `MagiskModuleExporter.exportToDownloads(context)`
packages `assets/magisk_template/` + `applicationInfo.sourceDir` into `MediaStore.Downloads` as
`EchoStone-magisk-<versionName>.zip`.

### V3-10 UI

One adaptive Material 3 scaffold (NavigationBar on phone, NavigationRail on >=600dp) switches
between timeline, briefing/health, vault/security, models, and console. Includes Conflict Radar,
inspiration chips, voiceprint avatars, waveform bar, persisted todos with Markdown/ICS export,
>85 dB dosimeter gauge, pure-Kotlin BIP-39 QR code, App Lock/Disguise/Duress/VoIP controls, and
MIUI/HyperOS keep-alive & ApplicationExitInfo diagnostics.

### V4-01

The existing DE scenes file accepts EOF after legacy fields or a map boolean, byte count
and UTF cell keys, then byte count and UTF weekly slots (ISO weekday HH:mm-HH:mm, max 32 each).
The 15 s scene monitor requires unlock, coarse, fine and background location. Map storage
also requires explicit enablement and stealth off. Segment close accepts CE snapshots under 20 s.
Keys are w/c plus the first 16 SHA-256 bytes in hex over install salt and kind-prefixed UTF-8
SSID or MCC-MNC-area-(CID >> 8). Schema v11 adds optional encrypted local `lat_e5`/`lon_e5`
(passive/last-known coordinates, zero active GPS polling) to `audio_segments` plus `place_coords`
so the built-in interactive `SoundMapScreen` plots only real geo-tagged footprints (legacy hashed
cell/Wi-Fi entries without coordinates are omitted from map markers), with local-cached OpenStreetMap
street tiles enabled by default (`DEFAULT_SOUND_MAP_STREET_TILES = true`), default zoom `17f` (~74 m
scale), and smooth transition to `FullScreenSoundMapSubpage` (`AppRoute.SoundMapFullScreen`). SQL
filters `[from, until)`, excludes flag 4, newest 100. Map ranges are rolling 1, 7, 30 days or
all-time. Host tests exercise the predicate in SQLite.

### V4-02

PipelineConfig.enable_fvad gates 16 kHz mono 320-sample WebRTC processing (enabled by JNI).
The existing nativeSetMode selects buffered RMS AGC at 32000 bps for amb/bt only, target
-18 dBFS, gain up to +16 dB. Flashback bypasses both stages. IGuardianControl.setPreferHotword
stores prefer_hotword_source in DE (default false). Guardian snapshot exposes preferHotword.
Requires CE, notifications enabled, minimal and stealth off, privileged grant. The next ambient
open tries HOTWORD, VOICE_RECOGNITION, MIC in order. A policy change restarts capture.

### V4-03

IAiInference.generateForeground(prompt, requestId) reserves 0 for classroom notes.
cancelForeground(id) aborts only matching nonzero generation by ending the isolated AI process.
Polling rechecks RAM and thermal gates. Pause, stop and dismissal cancel the request.
finishGenerate releases the model on completion. Foreground embeddings now use the same gate.
RRF includes matching digest source IDs. Filter by speaker, source and time, retain five distinct
140-character excerpts, two previous turns and a 1400-character total prompt. Citation numbers
must point to the original UUID and offset. No session persistence.

### V4-04

redactUnenrolledAudio defaults off. Require enrolled profiles and AiBatchPolicy throughout.
Skip protected, shredded, hashed, evidenced, already redacted and archived rows. Reject changed
profiles at commit. FLAG_REDACTED is 64 because 32 is inspiration. Native privacy handles
accept 320 mono samples per frame and return bounded Ogg bytes, then require destroy.
Seal to synced CE temp. Under publication lock update path, flags, size and mono 16 kHz metadata
in SQLCipher, atomically rename the new ciphertext before commit, then remove the superseded file.
A CE privacy.pending marker lets the next redaction pass discard the unindexed version after a crash.
Host SQLite and filesystem tests simulate rollback and both commit points.

### V4-05

Only a user tap requests calendar permissions. Write selected summaries as all-day events on
the briefing date in a writable LOCAL calendar. Use CUSTOM_APP_URI echovault-todo-UUID-offset
and package/calendar for upsert, with echo://segment/UUID/offset note. Persist local external
storage tree grants for latest-day Markdown on demand and at nightly digest completion. Require
EchoVault frontmatter before overwrite. Stopping leaves existing plaintext files intact.
Heatmap uses segment start hour from 22 to 06 grouped by wake date, not individual event times.
Three or more angry tags in one day receive a visual marker.

### V4-06

Decode CE or legacy audio on IO. A full recovered cold playback supplies bins after decode,
otherwise display uniform bars. Wipe the 32-entry access-order cache on duress.
Downloads enforce HTTPS and an origin allowlist at each redirect, one active transfer, optional
unmetered Wi-Fi and validated Range continuation. Pause retains the partial file. Cancel deletes
it. Verify length and SHA-256 before atomic replacement. Manual imports use .import.part.
Five KWS assets share the pinned wenetspeech-3.3M-2024-01-01 tar.bz2 from the k2-fsa
sherpa-onnx kws-models release. Only exact named members are imported. For the optional
archive test place that release file at app/build/fixtures/kws.tar.bz2.
The local HTTP ServerSocket tests exercise transfer only, never production URL selection.

### V4-07

Readiness is derived from DiagnosticsUiState on the UI thread. IO refresh samples Bluetooth,
background AppOps and external file sizes. Model hashes are checked on the Models tab.
System framework heartbeat does not establish System UI or VoIP readiness. Separate runtime
signals from kernel-verified `com.android.systemui` (`query_stealth_state`) and whitelisted VoIP
callers (`acquire_voip_sink`) report `systemUiHook` and `voipHook` independently. The map selection
key remains a local opaque filter for RAG and timeline queries. Heavy workflows (`SceneRules`,
`Evidence`, `DeveloperDiagnostics`, `ExobrainRag`, `DigestDetail`, `Classroom`, `SoundMapFullScreen`,
`VoiceprintManager`) use full-screen push subpages rather than long bottom sheets.
