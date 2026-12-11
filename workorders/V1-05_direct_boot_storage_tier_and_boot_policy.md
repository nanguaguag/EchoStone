# Work Order `V1-05`: Direct Boot Storage Boundary & Android 14–16 Boot Recovery

* **Status**: `TODO`
* **Module**: `:app` (`storage/`, `boot/`)
* **Depends On**: `V1-00`

---

## 1. Objective

Harden the DE vs. CE Direct Boot boundary (`StorageTierManager`), post-unlock atomic staging migration, DE-only configuration persistence, and Android 14–16 `ForegroundServiceStartNotAllowedException` boot recovery (`DirectBootReceiver`, `RecordingStartPolicy`, plus optional Quick Settings `TileService` for one-tap post-reboot arming).

## 2. Deliverables

1. **DE Configuration & Safety Hardening (`StorageTierManager.kt`)**:
   - Add `requireCeAvailable()` guard throwing `IllegalStateException` if CE paths are ever requested while `isUserUnlocked == false` (fail-fast protection against accidental CE reads during Direct Boot).
   - Ensure `migrateDeStagingToCeIfUnlocked()` skips incomplete/0-byte temp files safely and returns exact migrated file list (`List<File>`) so `V1-07`/`V1-06` can update `audio_segments.storage_tier` from `DE_STAGING` to `CE_HOT`.
2. **Android 14–16 Boot Policy & Quick Settings Tile (`RecordingStartPolicy.kt`, `boot/EchoGuardianTileService.kt`)**:
   - Extract testable pure decision logic `decideBootStartAction(sdkInt, guardianArmed, alreadyRunning)` into `RecordingStartPolicy`.
   - Add a lightweight `TileService` (`EchoGuardianTileService`, registered in `AndroidManifest.xml`, `directBootAware="false"` or safe DE read) allowing one-tap arm/disarm from Quick Settings when OS boot policy defers mic FGS.
3. **JVM Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/`)**:
   - Test `StorageTierManager` fail-fast guards, corrupted/empty file skip, and date-bucket placement (`YYYY-MM-DD`).
   - Test `RecordingStartPolicy.decideBootStartAction` across API 29..36 and armed/disarmed states.

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(app): harden Direct Boot DE/CE guards and Android 14+ boot recovery [V1-05]`
