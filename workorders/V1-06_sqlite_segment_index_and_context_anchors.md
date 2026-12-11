# Work Order `V1-06`: V1 SQLite `audio_segments` Store & Context Anchor Persistence

* **Status**: `TODO`
* **Module**: `:app` (`storage/`)
* **Depends On**: `V1-05`

---

## 1. Objective

Implement the V1 local segment metadata repository matching `docs/INTERFACES.md` (`audio_segments` schema with cellular call redacted peer metadata + full-dimensional context anchors: `foreground_app_pkg`, `bt_device_name`, `wifi_ssid`, `cell_id`) using built-in Android `SQLiteOpenHelper` (zero heavy Room/SQLCipher/ORM dependencies in V1).

## 2. Deliverables

1. **Domain Model & Store Interface (`storage/SegmentRecord.kt`, `storage/SegmentStore.kt`)**:
   - Define `SegmentRecord` covering every column in `docs/INTERFACES.md`: `segmentUuid`, `relativePath`, `storageTier`, `sourceType`, `startEpochMs`, `durationMs`, `sampleRateHz`, `channels`, `sizeBytes`, `sha256Hex`, `peerNumberHash`, `peerDisplayRedacted`, `foregroundAppPkg`, `btDeviceName`, `wifiSsid`, `cellId`, `coldArchiveKey`, `coldByteOffset`, `coldByteLength`, `flags`, `asrStatus`.
   - Define `SegmentStore` interface (`insert`, `markTierMigrated`, `queryRange`, `queryExpired`, `deleteByIds`, `recentSegments`, `countByTier`) so JVM tests can verify repositories cleanly without ORM bloat.
2. **SQLite Implementation (`storage/SqliteSegmentStore.kt`)**:
   - Implement `SQLiteOpenHelper` stored strictly in **CE storage** (`ce_files/vault/db/echovault.db`), guarded by `StorageTierManager.currentTier() == CE_HOT_VAULT` (if locked during Direct Boot, queue lightweight DE sidecar `.meta` or defer DB insertion until `USER_UNLOCKED` migration!).
   - **IMPORTANT**: Handle pre-unlock DE segments cleanly! Write a tiny JSON/key-value `.meta` sidecar alongside `de_files/staging/*.opus` when locked, and ingest `.meta` into SQLite during `USER_UNLOCKED` migration!
3. **Tests (`app/src/test/kotlin/com/melonhu/echovault/SegmentStoreContractTest.kt`)**:
   - Verify `InMemorySegmentStore` contract tests, DE `.meta` sidecar serialization/deserialization, SHA-256 peer number hashing utility (verifying raw phone number never appears in hash or redacted display!), and exact DDL syntax validation against `docs/INTERFACES.md`.
   - Note: Only add Robolectric if needed AND verified on Maven Central; prefer clean `SegmentStore` + sidecar JVM tests + optional `sqlite3` CLI DDL check on host (`sqlite3 :memory: < schema.sql`)!

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md` (if DE sidecar format added), `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(storage): add SQLite SegmentStore, DE sidecar metadata, and context anchors [V1-06]`
