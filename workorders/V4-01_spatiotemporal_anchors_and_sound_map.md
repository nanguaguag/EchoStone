# Work Order `V4-01`: Spatiotemporal Context Anchors (`wifi_ssid`, `cell_id`, `geofence`) & Sound Map View

* **Status**: `DONE` (host, PENDING_DEVICE / PENDING_PRIV_DEVICE)
* **Modules**: `:app` (`audio/`, `storage/`, `ui/`, `AndroidManifest.xml`), `docs/`
* **Depends On**: `V3-10`

---

## 1. Objective

Close the context-anchor and spatial-memory gap where `SegmentRecord.wifiSsid`, `SegmentRecord.cellId`, and `SqlcipherSegmentStore.soundMap()` already exist in schema `v10`, yet `ContextAnchorProvider.snapshot()` currently populates only `foregroundAppPkg` and `btDeviceName` (leaving `wifiSsid` and `cellId` always `null`) and the UI exposes only flat `cell_id` filter chips. Also extend `SceneAutomationEngine` with passive coarse geofence privacy zones and local calendar/timetable classroom detection.

---

## 2. Deliverables

1. **Privacy-Safe `wifi_ssid` & Coarse `cell_id` Sampling (`audio/ContextAnchorProvider.kt`)**:
   - Guard all lookups behind runtime permissions (`ACCESS_COARSE_LOCATION` / `ACCESS_FINE_LOCATION` / `ACCESS_BACKGROUND_LOCATION`) and `StorageTier.CE_HOT_VAULT` (never query or persist PII network/cell identifiers into plaintext logs).
   - Sample connected Wi-Fi SSID (default hashed/salted via per-install DE salt or optional user-opted display label for known rules in `SceneAutomationEngine`; omit `<unknown ssid>`).
   - Sample coarse serving cell bucket (`MCC-MNC-LAC/TAC-CID` via `TelephonyManager` `allCellInfo` / `serviceState`, normalized and truncated/salted into a stable coarse `cell_id` bucket string without GPS coordinates) so `SqlcipherSegmentStore.soundMap(cell, fromMs, untilMs)` and `facets(false)` populate deterministically.
   - Preserve zero blocking I/O on the audio capture hot path (cache or refresh on worker/context snapshot only on segment close, throttled e.g. `>= 10s`).
2. **Coarse Geofence Blacklist & Timetable Classroom Trigger (`audio/SceneAutomationEngine.kt`, `ui/SceneSettings.kt`)**:
   - Add optional coarse geofence privacy rule (`cell_id` set or coarse `LocationManager` passive network/last-known radius check, zero continuous GPS wakeups) to trigger `Scene(muted = true)` inside blacklisted locations.
   - Add optional read-only Android local calendar (`CalendarContract.Events` with explicit `READ_CALENDAR` grant) or user-defined weekly class schedule entries so classroom mode (`32000 bps`) activates automatically during scheduled classes without requiring Wi-Fi SSID matching.
3. **Spatiotemporal Sound Map UI (`ui/SoundMapScreen.kt`, `ui/MemoryScreen.kt`, `ui/TimelineViewModel.kt`)**:
   - Upgrade the raw `声纹地图 · 区域 N` chip into an interactive Material 3 **声音地图 / 时空足迹** sheet or sub-view grouping `audio_segments` by coarse `cell_id` / `wifi_ssid` bucket and date range, allowing users to name/alias places locally in encrypted SQLCipher or jump straight to segments recorded at a specific place/time.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/ContextAnchorAndSoundMapTest.kt`)**:
   - Verify salted Wi-Fi/cell bucket normalization, missing-permission graceful `null` fallback, geofence/schedule precedence (`Privacy > Classroom > Sleep > Economy > Default`), `SqlcipherSegmentStore.soundMap()` range filtering, and zero PII/SSID/cell leaks in diagnostic events.

---

## 3. Acceptance & Verification Commands

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip || true
```
*(If building EchoDebug standalone, run `python3 scripts/verify_v2_apks.py`; if building production Magisk ZIP with `-PechoInstallId=com.melonhu.echovault`, verify with `--module`.)*

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(audio,storage,ui): populate wifi/cell anchors, geofence/schedule rules, and sound map view [V4-01]`
