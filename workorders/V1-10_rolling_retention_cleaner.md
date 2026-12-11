# Work Order `V1-10`: `WorkManager` 30-Day Rolling `RetentionCleanerWorker`

* **Status**: `TODO`
* **Module**: `:app` (`storage/`)
* **Depends On**: `V1-06`

---

## 1. Objective

Schedule and harden the 30-day rolling hot-vault retention cleaner (`RetentionCleanerWorker`) using `WorkManager` (`PeriodicWorkRequest` every 24h) so expired `.opus` payloads and SQLite rows are pruned reliably while preserving pinned (`flags & 2`) and RAM-flashback-locked segments.

## 2. Deliverables

1. **Periodic Scheduler & Cleaner (`storage/RetentionCleaner.kt`, `EchoVaultApp.kt`)**:
   - Add `RetentionCleanerScheduler.scheduleDaily(context)` using `ExistingPeriodicWorkPolicy.KEEP`.
   - Update `RetentionCleanerWorker.doWork()`:
     - Require `CE_HOT_VAULT` unlocked state (return `Result.retry()` if locked).
     - Query `SegmentStore.queryExpired(cutoffEpochMs)` excluding pinned segments (`(flags & FLAG_PINNED) == 0`).
     - Delete `.opus` files + empty parent `YYYY-MM-DD/` date directories + matching `SegmentStore` DB rows atomically, plus orphan `.opus` cleanup via `pruneExpiredAudioFiles()`.
2. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/RetentionCleanerTest.kt`)**:
   - Test mocked clock pruning: expired unpinned files & DB rows deleted, empty day dir cleaned, pinned (`flags & 2`) files & rows strictly preserved even if older than 30 days, recent (`<= 30 days`) preserved.

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(storage): wire WorkManager 30-day rolling RetentionCleaner with pin preservation [V1-10]`
