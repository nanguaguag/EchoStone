# Work Order `V3-02`: S3 & WebDAV Cold Backup Sync (`ColdBackupPort`) & `HTTP Range` Streaming Playback

* **Status**: `TODO`
* **Modules**: `:app` (`core/sync/`, `core/ports/`, `playback/`, `storage/`)
* **Depends On**: `V3-01`

---

## 1. Objective

Implement `ColdBackupPort` for S3-compatible object storage (Cloudflare R2, Backblaze B2, Aliyun OSS) and WebDAV (Synology/fnOS NAS, Nextcloud, Alist) with `Charging + Unmetered Wi-Fi + Unlocked` scheduling, plus `HTTP Range` on-demand chunk streaming inside `EncryptedOpusPlayer`.

---

## 2. Deliverables

1. **Verified Lightweight HTTP / S3 SigV4 & WebDAV Client (`core/sync/`, `gradle/libs.versions.toml`)**:
   - Declare verified `OkHttp` (or minimal HTTP stack) in `gradle/libs.versions.toml` — avoid bloated full cloud SDKs that blow past the `< 30 MB` per-ABI APK budget.
   - Implement AWS Signature Version 4 (`PutObject`, `HeadObject`, `GetObject` with `Range: bytes=start-end`) and WebDAV (`MKCOL`, `PUT`, `HEAD`, `GET` with `Range`).
   - Store endpoint URLs and credentials strictly in Keystore-encrypted CE config (`ce_files/vault/`), never in plain SharedPreferences or Logcat; obfuscate remote object keys via salted SHA-256 (`YYYY/<salted_hash>.agebin`).
2. **Nightly Cold Archiver Worker (`core/sync/ColdArchiveWorker.kt`, `core/ports/ColdBackupPort`)**:
   - Implement `ColdBackupPort.archiveDay(dateIso)` and schedule `ColdArchiveWorker` via `WorkManager` (`RequiresCharging + NetworkType.UNMETERED + DeviceIdle`).
   - Fail-safe upload commit order: pack daily Day 31+ archive (`V3-01`) -> upload -> verify remote `HEAD` byte length / ETag -> atomically record `cold_archive_key`, `cold_byte_offset`, `cold_byte_length` in SQLCipher -> **only then** securely delete local `.opus.enc` payload. Never delete local audio if upload or verification fails.
3. **On-Demand `HTTP Range` Playback (`playback/EncryptedOpusPlayer.kt`)**:
   - Extend `EncryptedOpusPlayer` so segments without a local `.opus.enc` file but with `cold_archive_key` stream only the required encrypted chunk(s) over `HTTP Range` (`bytes=...`), decrypt in memory (using Tier 1 temporary mnemonic/QR session or Tier 2 biometric TEE unwrap), and feed `OpusStream` -> `AudioTrack` with **zero plaintext or archive temp files on disk**.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/ColdBackupSyncTest.kt`)**:
   - Test S3 SigV4 canonical request signing against known test vectors.
   - Use local loopback `ServerSocket` / `MockWebServer` to test WebDAV/S3 upload, `HEAD` verification, failed-upload local file preservation, and `HTTP Range` single-segment streaming playback.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
python3 scripts/verify_v2_apks.py
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(sync,playback): implement S3/WebDAV cold backup and HTTP Range streaming playback [V3-02]`
