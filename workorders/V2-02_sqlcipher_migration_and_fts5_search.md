# Work Order `V2-02`: `SQLCipher` Encrypted Database & `FTS5` Transcript/Search Schema

* **Status**: `TODO`
* **Modules**: `:app` (`storage/`, `crypto/`, `gradle/libs.versions.toml`)
* **Depends On**: `V2-01`

---

## 1. Objective

Migrate the V1 plaintext SQLite metadata index (`ce_files/vault/db/echovault.db`) to `SQLCipher` with `FTS5` full-text search and millisecond transcript utterance indexing (`< 100ms` search target), preserving all existing V1 `audio_segments` rows and checking 16KB ELF alignment on all bundled native libraries.

---

## 2. Deliverables

1. **Verified Dependency & 16KB Native Alignment (`gradle/libs.versions.toml`, `app/build.gradle.kts`)**:
   - Verify the exact latest Maven Central coordinates and versions of `net.zetetic:sqlcipher-android` (and `androidx.sqlite:sqlite` if needed) via Gradle resolution before committing — **never guess coordinates**.
   - Verify via `llvm-readelf -lW` that `libsqlcipher.so` in both `arm64-v8a` and `x86_64` has `0x4000` (16KB) `LOAD` alignment.
   - Keep `:xposed-module` completely isolated (`kotlin-stdlib` + `annotations` only).
2. **Database Key & Idempotent V1→V2 Migration (`storage/VaultDatabaseKeyProvider.kt`, `storage/SqlcipherSegmentStore.kt`)**:
   - Wrap a 32-byte random database passphrase via CE/Keystore-protected storage (`requireCeAvailable()` enforced).
   - On first unlocked open when legacy plaintext `echovault.db` exists: export/rekey atomically into a temp encrypted DB (`sqlcipher_export` or transactional copy + row-count verification), `fsync`, atomic rename, and secure unlink of the plaintext DB.
3. **`transcript_segments` & `FTS5` Search Store (`app/src/main/assets/segment_schema.sql`, `storage/TranscriptStore.kt`)**:
   - Add `transcript_segments` (`id`, `segment_uuid`, `utterance_index`, `start_offset_ms`, `end_offset_ms`, `speaker_label`, `emotion_tag`, `event_tags`, `text`) and `FTS5` virtual table `transcript_fts` (supporting CJK/mixed-language trigram or unicode61/custom tokenizer cleanly + sync triggers/DAO updates).
   - Implement `TranscriptStore` (`insertUtterances`, `searchTranscripts`, `utterancesForSegment`, `deleteBySegmentUuids`) with strict parameterized queries and no plaintext transcript logging in Logcat.
4. **Tests (`app/src/test/kotlin/com/melonhu/echovault/TranscriptSearchContractTest.kt`)**:
   - Contract tests for V1->V2 migration row preservation, `FTS5` query ranking + millisecond timestamp offset retrieval, context-anchor filtering, and cascading cleanup on segment deletion.
   - Host `sqlite3` check verifying `segment_schema.sql` DDL + `FTS5` syntax cleanly.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon
"$ANDROID_HOME/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf" -lW app/build/intermediates/merged_native_libs/debug/mergeDebugNativeLibs/out/lib/arm64-v8a/libsqlcipher.so | grep -E 'LOAD|Align'
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(storage): migrate segment DB to SQLCipher and add FTS5 transcript store [V2-02]`
