# EchoStone Session Handoff & Progress Log (`PROGRESS.md`)

---

## Current Status

### Fix Foreground AI Polling CPU Drain & SQLCipher Re-Keying · 2026-12-28

1. **Root Cause 1 — Foreground 5s polling stayed alive after pause ([TimelineViewModel.kt](../app/src/main/kotlin/com/melonhu/echovault/ui/TimelineViewModel.kt))**:
   - Added `shouldPollForegroundAi(autoTranscribeOnOpen, userPausedThisSession, duressClosed)` and thread-safe `watcherLock` + `cancelForegroundWatcher()`.
   - `pauseAi()`, `updateTranscriptionSettings` (when `autoTranscribeOnOpen == false`), `pauseOnBackground()`, `closeStoreForDuress()`, and `onCleared()` now cancel `foregroundWatcherJob`.
   - `maybeStartForegroundAsr()` performs one initial `ManualAiCoordinator.refresh(app)` and exits without entering the 5s loop when paused or disabled; inside the loop, it also checks `shouldPollForegroundAi(...)` **before** calling `refresh()`.
   - Re-enabling `autoTranscribeOnOpen` via `updateTranscriptionSettings` calls `maybeStartForegroundAsr()` to resume watching.
2. **Root Cause 2 — `ManualAiCoordinator.refresh()` opened/keyed/closed SQLCipher every call ([ManualAiBatchService.kt](../app/src/main/kotlin/com/melonhu/echovault/core/ai/ManualAiBatchService.kt))**:
   - Added optional `store: SqlcipherSegmentStore? = null` to `ManualAiCoordinator.refresh(...)`, and passed the existing `store` from all 8 call sites inside `executeOfflinePipeline`.
   - Added `Mutex`-guarded cached `countsStore` (`readCountsWithCachedStore`) reused across refreshes when `store == null`, keyed by canonical `ceDatabaseDir`, evicted on errors, and closed on `stopForDuress()` (awaited before wipe), `pauseAutoForeground()` (async sequence-guarded when not in `MANUAL_BACKGROUND`), and `ManualAiBatchService` `ACTION_PAUSE`/`finishRun`.
3. **Tests & Verification**:
   - Added `foregroundAiPollingStopsWhenPausedOrDisabled` in [V4UiStateTest.kt](../app/src/test/kotlin/com/melonhu/echovault/V4UiStateTest.kt).
   - `JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home ./gradlew :app:testDebugUnitTest :app:assembleDebug --stacktrace` → `BUILD SUCCESSFUL in 19s` (`app-arm64-v8a-debug.apk` `21M`, `app-x86_64-debug.apk` `23M`).
   - On-device logcat verification (`Database keying operation returned:0` cadence & CPU drop while paused/foreground) remains to be verified on the user's device.

### `v1.0.1` Release Preparation (`versionCode = 6`, `versionName = "1.0.1"`) · 2026-12-18

1. **Version & Manifest Bumps**:
   - Updated [app/build.gradle.kts](../app/build.gradle.kts) (`versionCode = 6`, `versionName = "1.0.1"`), [magisk-module/module.prop](../magisk-module/module.prop) (`version=v1.0.1`, `versionCode=6`), and [scripts/verify_v4_device.sh](../scripts/verify_v4_device.sh) (`EchoVault-magisk-1.0.1.zip`).
   - Added normalized GitHub Release Notes [docs/release-notes/v1.0.1.md](release-notes/v1.0.1.md) and prepended entry to [docs/release-notes/README.md](release-notes/README.md).
2. **Pre-Release Verification Gates (`task-581`)**:
   - `bash scripts/verify_v4_device.sh`:
     - `1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.10 sec` (`100% tests passed out of 1`)
     - Gradle unit tests + `lintDebug` + debug APKs built (`BUILD SUCCESSFUL`) + `PASS Xposed runtime`
     - `EchoDebug`: `PASS arm64-v8a 21708499 bytes, 8 libraries, signature, identity, ZIP and Xposed`; `PASS x86_64 23597587 bytes, 8 libraries, signature, identity, ZIP and Xposed`
     - `EchoVault` Debug Magisk (`arm64-v8a`): `PASS arm64-v8a 21713755 bytes, 8 libraries, signature, identity, ZIP and Xposed`; `PASS module 34424199 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)`
   - Release R8 Magisk build & audit (`-PechoInstallId=com.melonhu.echovault -PechoMagiskVariant=release -PechoMagiskAbi=arm64-v8a :app:packageMagiskModule`):
     - `BUILD SUCCESSFUL`
     - `PASS arm64-v8a 16321379 bytes, 8 libraries, signature, identity, ZIP and Xposed`
     - `PASS module 29125168 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)`

### Morphing Polygon Loader, 52-Week Source Heatmap & Home Multi-Utterance Preview Fix · 2026-12-18

1. **M3 Expressive Morphing Polygon Loader (`VaultComponents.kt`, `Briefing.kt`, `Stats30dCharts.kt`)**:
   - Note: Compose BOM `2025.12.00` (`material3` 1.4.0) keeps `ExperimentalMaterial3ExpressiveApi` internal and excludes `material3.LoadingIndicator`. Implemented native Compose `Canvas` `MorphingPolygonIndicator` (`VaultExpressivePolygonLoader` + `VaultCompactPolygonLoader`) in [VaultComponents.kt](app/src/main/kotlin/com/melonhu/echovault/ui/components/VaultComponents.kt) smoothly morphing across 6 organic polygon forms while rotating.
   - Replaced skeleton loaders inside `ThirtyDayStatsSubpage` ([Stats30dCharts.kt](app/src/main/kotlin/com/melonhu/echovault/ui/Stats30dCharts.kt)), `HealthAndCoachingSubpage` ([Briefing.kt](app/src/main/kotlin/com/melonhu/echovault/ui/Briefing.kt)), and both overview cards with `VaultExpressivePolygonLoader` / `VaultCompactPolygonLoader`.
2. **52-Week Multi-Source Activity Heatmap (`SqlcipherSegmentStore.kt`, `Stats30dCharts.kt`)**:
   - Added `HeatmapDayCell` and 52-week aligned calendar grid aggregation (`heatmapColumns`, `heatmapMaxDurationMsPerDay`, `heatmapMaxCountPerDay`, `heatmapTopSources`) inside `thirtyDayAudioStats` / `computeThirtyDayAudioStats` in [SqlcipherSegmentStore.kt](app/src/main/kotlin/com/melonhu/echovault/storage/SqlcipherSegmentStore.kt), preserving strict 30-day scoping on `days`/`hours`.
   - Added interactive `MultiWeekHeatmapSection` + `HeatmapCellBox` in [Stats30dCharts.kt](app/src/main/kotlin/com/melonhu/echovault/ui/Stats30dCharts.kt) (7-row × 52-week grid auto-scrolled to the latest week, proportional source bands scaled by duration/count mode intensity, tap-to-inspect detail card, and source legend).
   - Added unit coverage in [UiDesignSystemTest.kt](app/src/test/kotlin/com/melonhu/echovault/UiDesignSystemTest.kt) (`thirtyDayStatsComputesDurationStreaksAndPeakHour`).
3. **Home `"The."` Preview Root Cause & Fix (`SqlcipherSegmentStore.kt`)**:
   - Verified `TranscriptTextMetrics.count("The.") == 1` (punctuation excluded); `"The."` appeared under `minTokens = 2` either because a `FLAG_RAM_FLASHBACK` segment is intentionally exempt (`(flags & FLAG_RAM_FLASHBACK) == 0`) or because `browsingAll` evaluated `minTokens` against `full_text` (`group_concat(ts.text, ' ')`, e.g. `utterance_index = 0` `"The."` + subsequent utterance `>= 1` word) while `displayText` rendered `snippet` (`utterance_index = 0`) alone.
   - Updated `timelinePage` in [SqlcipherSegmentStore.kt](app/src/main/kotlin/com/melonhu/echovault/storage/SqlcipherSegmentStore.kt) so `browsingAll` cards render `fullText.trim().ifBlank { snippet }.take(200)` and expanded [UiDesignSystemTest.kt](app/src/test/kotlin/com/melonhu/echovault/UiDesignSystemTest.kt).
4. **Verification**:
   - `bash scripts/verify_v4_device.sh`:
     - `1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.10 sec` (`100% tests passed out of 1`)
     - Gradle unit tests + lint + debug APKs built (`BUILD SUCCESSFUL`) + `PASS Xposed runtime`
     - `EchoDebug`: `PASS arm64-v8a 21707995 bytes, 8 libraries, signature, identity, ZIP and Xposed`; `PASS x86_64 23597083 bytes, 8 libraries, signature, identity, ZIP and Xposed`
     - `EchoVault` Magisk module (`arm64-v8a`): `PASS arm64-v8a 21713751 bytes, 8 libraries, signature, identity, ZIP and Xposed`; `PASS module 34424235 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)`
   - Device deploy: Wireless ADB `192.168.31.180:5554` was offline (`device not found` / `Connection refused`), so APK install onto the phone awaits ADB reconnection (`scratch/EchoVault-install.apk` updated).

### Full-Screen Skeleton & Spinner Cleanup, Combined Badge, 30-Day Stats, Theme Settings & KWS Pinyin Fix · 2026-12-18

1. **Full-Height Home Loading Skeleton & Automatic Pull-to-Refresh Spinner Removal**:
   - Expanded `EchoHome` `"loading"` skeleton in [MemoryScreen.kt](app/src/main/kotlin/com/melonhu/echovault/ui/MemoryScreen.kt) to 1 timeline header card + 6 clipped segment skeleton cards filling the viewport.
   - Separated user pull-to-refresh from automatic entry refreshes (`TimelineViewModel.refresh(userInitiated: Boolean = true)` and `Briefing.reload(userInitiated: Boolean = false)`), eliminating the redundant top spinning `PullToRefreshBox` circle on initial entry and tab switches across Home and Briefing while preserving manual pull-to-refresh.
2. **Combined GitHub Releases Downloads Badge**:
   - Added [.github/workflows/downloads-badge.yml](.github/workflows/downloads-badge.yml) to query releases from both `nanguaguag/EchoStone` and `Xposed-Modules-Repo/com.melonhu.echovault` (observed live API counts: `7` + `112` = `119`) and publish Shields Endpoint JSON (`downloads.json`) onto an orphan `badges` branch.
   - Updated [README.md](README.md) downloads badge to `https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/nanguaguag/EchoStone/badges/downloads.json`.
3. **Thermal Status 3 Root-Cause Confirmation (`192.168.31.180:5554`)**:
   - Verified via `adb shell dumpsys thermalservice`: live `ThermalHAL 2.0` reports `CPU=72.853°C / SKIN=30.597°C / BATTERY=28.3°C` (`mStatus=0`), while Android `ThermalService` `Cached temperatures` remains frozen at stale `CPU=85.668°C / SKIN=51.233°C (mStatus=3)` because vendor ThermalHAL did not fire a recovery `notifyThrottling` callback after cooling (`thermal < SEVERE` gate strictly kept intact).
4. **Insights 30-Day Statistics Module (`Stats30dCharts.kt`)**:
   - Added `SqlcipherSegmentStore.thirtyDayAudioStats` and pure `computeThirtyDayAudioStats` in [SqlcipherSegmentStore.kt](app/src/main/kotlin/com/melonhu/echovault/storage/SqlcipherSegmentStore.kt) aggregating 30-day rolling segment duration, segment count, transcribed word counts, 24-hour distribution, streaks, and source breakdown (`amb`/`call`/`voip`/`bt`/`sos`) without schema changes.
   - Created [Stats30dCharts.kt](app/src/main/kotlin/com/melonhu/echovault/ui/Stats30dCharts.kt) (`Stats30dOverviewCard` + `ThirtyDayStatsSubpage` with animated hero card, 2x2 metrics grid, interactive `Canvas` stacked bar charts with tap/horizontal drag inspection, duration/count switch, and 24-hour distribution) and wired `BriefingRoute.STATS_30D` in [Briefing.kt](app/src/main/kotlin/com/melonhu/echovault/ui/Briefing.kt).
5. **Theme, Monet, Preset Accent Colors & Briefing Module Settings**:
   - Created [AppearancePrefs.kt](app/src/main/kotlin/com/melonhu/echovault/ui/theme/AppearancePrefs.kt) (`VaultThemeMode`, `VaultAccentColor`, `BriefingModule`, mutually exclusive Monet vs custom accent selection, module visibility & ordering persisted in `echo_appearance_prefs` with reactive `StateFlow`) and expanded [Theme.kt](app/src/main/kotlin/com/melonhu/echovault/ui/theme/Theme.kt) with 6 curated light/dark M3 color schemes + automatic system bar contrast syncing.
   - Wired [MainActivity.kt](app/src/main/kotlin/com/melonhu/echovault/ui/MainActivity.kt), [SosActivity.kt](app/src/main/kotlin/com/melonhu/echovault/sos/SosActivity.kt), [Briefing.kt](app/src/main/kotlin/com/melonhu/echovault/ui/Briefing.kt), and `SettingsRoute.APPEARANCE` (`AppearanceSettingsSubpage`) in [SettingsHub.kt](app/src/main/kotlin/com/melonhu/echovault/ui/SettingsHub.kt).
6. **Chinese Custom Wake Word `ppinyin` Fix (`KwsTriggerDetector.kt`)**:
   - Root cause: `sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01` `tokens.txt` contains 227 tokens (`ppinyin` initials & toned finals, English A–Z, zero raw CJK characters), and upstream `keywords.txt` only lists 8 built-in wake words, causing `"记个想法"`/`"记个灵感"` character lookups to fail.
   - Updated `SherpaLiveKwsBackend.encodeCustomKeywords` in [KwsTriggerDetector.kt](app/src/main/kotlin/com/melonhu/echovault/audio/KwsTriggerDetector.kt) to encode Chinese phrases via `android.icu.text.Transliterator("Han-Latin")` + NFC normalization + `ppinyin` initial/final matching against `tokens.txt`.
   - Added unit tests in [HealthRadarAndKwsTest.kt](app/src/test/kotlin/com/melonhu/echovault/HealthRadarAndKwsTest.kt) and [UiDesignSystemTest.kt](app/src/test/kotlin/com/melonhu/echovault/UiDesignSystemTest.kt).
7. **Verification**:
   - `bash scripts/verify_v4_device.sh`:
     - `1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.10 sec` (`100% tests passed out of 1`)
     - Gradle unit tests + lint + debug APKs built (`BUILD SUCCESSFUL`) + `PASS Xposed runtime`
     - `EchoDebug`: `PASS arm64-v8a 21683903 bytes, 8 libraries, signature, identity, ZIP and Xposed`; `PASS x86_64 23572995 bytes, 8 libraries, signature, identity, ZIP and Xposed`
     - `EchoVault` Magisk module (`arm64-v8a`): `PASS arm64-v8a 21691107 bytes, 8 libraries, signature, identity, ZIP and Xposed`; `PASS module 34401802 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)`
   - Device deploy & inspect (`192.168.31.180:5554`):
     - `adb -s 192.168.31.180:5554 install -r EchoVault.apk` -> `Success`
     - `bash scripts/verify_v4_device.sh --inspect 192.168.31.180:5554` -> `PASS installed APK matches audited module`, `Observed system package`, `Observed Doze exemption`, `Observed RUN_IN_BACKGROUND allow`, `Observed RUN_ANY_IN_BACKGROUND allow` (`PENDING_DEVICE functional checks and PENDING_PRIV_DEVICE scope checks require separate evidence`).

### Diagnostic AI Guard Reasons, MD3 Expressive Loaders, Briefing Cards & Home Scroll Preservation · 2026-12-18

1. **Specific AI Batch Guard Error Messages**:
   - Diagnosed `"设备电量、温度或内存受限，已暂停"` on `192.168.31.180:5554`: `adb shell dumpsys thermalservice` reported `Thermal Status: 3` (`THERMAL_STATUS_SEVERE`) even when battery was 100% and HAL live temperature was 33°C; `thermal < SEVERE` remains strictly enforced per `AGENTS.md` §2.3.
   - Added `thermalStatusLabel`, `formatManualDenyReason`, `formatForegroundDenyReason`, `manualBackgroundDenyReason`, and `foregroundAsrDenyReason` in `AiBatchPolicy.kt`, and updated `ManualAiBatchService.kt` (`executeOfflinePipeline`) to surface exact pinpointed reasons (e.g., `严重发热 (状态 3)`, `系统内存紧张`, `电量过低 (< X%)`, `设备未解锁`) and highlighted guard banners in `AiPipelineStatusSheet` (`MemoryScreen.kt`) with `BadgeTone.Warning`.
   - Added unit coverage in `NightlyAiSchedulerTest.kt` (`diagnosticDenyReasonsPinpointExactGuardCondition`).
2. **MD3 Expressive Loading Animations & Eliminating Empty-State Flashes**:
   - Added `VaultAcousticLoader` (5-bar MD3 Expressive acoustic wave loader) and `VaultSkeletonLines` in `VaultComponents.kt`, plus optional `onClick` support on `TonalSectionCard`.
   - Eliminated abrupt empty-to-chart/content flashes with `AnimatedContent` loading skeletons across `Briefing.kt` (`initialLoading` for 每日简报、声学与沟通健康概览及 `HealthAndCoachingSubpage`), `MemoryScreen.kt` (`TimelineState.initialLoaded` / `detailLoading` in `EchoHome` and `Conversation`), `Classroom.kt` (`notesLoading` for 历史课堂笔记), `VoiceprintManagerScreen.kt` (`loading`), and `SoundMapScreen.kt` (`!initialized` bottom sheet).
   - Updated `UiDesignSystemTest.kt` to verify `TimelineState.initialLoaded` and `detailLoading` semantics.
3. **Briefing Card Icons & Direct Clickability (`Briefing.kt`)**:
   - Replaced shared `Icons.Outlined.GraphicEq` with distinct `Icons.Outlined.School` for `课堂实时笔记` and `Icons.Outlined.MonitorHeart` for `声学与沟通健康`.
   - Removed the `"开始记录"` button and redundant bottom `TextButton`; made both cards directly clickable (`onClick`) with `Icons.AutoMirrored.Outlined.KeyboardArrowRight` chevrons.
4. **Home Timeline Scroll Position Preservation (`MemoryScreen.kt`)**:
   - Hoisted `homeListState` (`rememberLazyListState()`) and `homeLastFilters` above `AnimatedContent(navigator.current)` so entering a segment (`Conversation`) and returning to `EchoHome` preserves the scroll offset, while changing filter/search criteria still resets scroll to index `0`.
5. **Verification**:
   - `bash scripts/verify_v4_device.sh`:
     - `1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.10 sec` (`100% tests passed out of 1`)
     - Gradle unit tests + APKs built (`BUILD SUCCESSFUL`) + `PASS Xposed runtime`
     - `EchoDebug`: `PASS arm64-v8a 21552047 bytes, 8 libraries, signature, identity, ZIP and Xposed`; `PASS x86_64 23441139 bytes, 8 libraries, signature, identity, ZIP and Xposed`
     - `EchoVault` Magisk module (`arm64-v8a`): `PASS arm64-v8a 21557631 bytes, 8 libraries, signature, identity, ZIP and Xposed`; `PASS module 34269465 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)`
   - Device deploy & inspect (`192.168.31.180:5554`):
     - `adb -s 192.168.31.180:5554 install -r EchoVault.apk` -> `Success`
     - `bash scripts/verify_v4_device.sh --inspect 192.168.31.180:5554` -> `PASS installed APK matches audited module`, `Observed system package`, `Observed guardian process`, `Observed Doze exemption`, `Observed RUN_IN_BACKGROUND allow`, `Observed RUN_ANY_IN_BACKGROUND allow` (`PENDING_DEVICE functional checks and PENDING_PRIV_DEVICE scope checks require separate evidence`).

### Notification Shredder, Vector Icon, Hide-Notification Option & RAM Flashback Fixes · 2026-12-18

1. **Notification `"删除近 15 分钟"` Reliability, Speed & Timeline Sync (`RecentAudioShredder.kt`, `SqlcipherSegmentStore.kt`, `CaptureControls.kt`, `ShredReceiver.kt`, `EchoKeepAliveService.kt`, `TimelineViewModel.kt`, `MainActivity.kt`)**:
   - Replaced full-vault `queryRange(0, now + 1)` and full-tree `walkTopDown()` (which scanned 2,321+ files across historical days and risked timing out `ShredReceiver`'s `goAsync()` window) with SQL-bounded `queryOverlappingForShred()`, `pathsInTierSince()`, and date-directory pruning (`[windowStart - 1d, now + 1d]`) in `RecentAudioShredder`.
   - Added 1.5s slow-read interruption fallback in `CaptureControls.shredActive`, `FLAG_UPDATE_CURRENT` on the notification `PendingIntent`, completion Toast + redacted log in `ShredReceiver`, `!=` change detection (not `>` growth-only) in `TimelineViewModel.maybeStartForegroundAsr()`, and `timeline.refresh()` on `MainActivity.onResume()`.
2. **Notification & Quick Settings Vector Icon (`drawable/ic_qs_echostone.xml`)**:
   - Replaced the padded 96×96 greyscale `drawable-nodpi/ic_qs_echostone.png` with a crisp `24dp` monochrome `#FFFFFFFF` VectorDrawable (`ic_qs_echostone.xml`) matching the EchoStone pebble & ripple silhouette.
3. **Hide Guardian Notification Setting (`ISystemBridge.aidl`, `AntiKillPolicy.kt`, `IpcBridgeClient.kt`, `SystemServerHook.kt`, `RecordingStartPolicy.kt`, `EchoBridgeProvider.kt`, `EchoKeepAliveService.kt`, `EchoInCallService.kt`, `IGuardianControl.aidl`, `GuardianControlService.kt`, `GuardianControlClient.kt`, `DiagnosticsViewModel.kt`, `DebugConsoleScreen.kt`, `SettingsHub.kt`, `MainActivity.kt`)**:
   - Added `"隐藏守护通知"` (`hideNotification` DE pref, default `false`) wired across `:app` and `:xposed-module`, live-refreshing `EchoKeepAliveService`/`EchoInCallService` via `stopForeground(STOP_FOREGROUND_REMOVE)` + `startForeground()` without restarting capture, while `SystemServerHook` suppresses only `echovault_guardian` / `echovault_guardian_minimal` notifications in `NotificationManagerService.enqueueNotificationInternal` (never suppressing `echovault_boot_prompt`, `echovault_ai_progress`, SOS, or third-party apps).
4. **30-Min RAM Flashback Feedback & Home Visibility (`CaptureControls.kt`, `NativeCaptureSink.kt`, `IGuardianControl.aidl`, `GuardianControlService.kt`, `DiagnosticsViewModel.kt`, `SqlcipherSegmentStore.kt`, `MemoryScreen.kt`, `DebugConsoleScreen.kt`)**:
   - Exempted `FLAG_RAM_FLASHBACK` segments from `minTokens` pruning in `SqlcipherSegmentStore.timelinePage()` so explicit `"保存内存回溯"` saves remain visible on Home even when quiet/short after ASR.
   - Added synchronous-awaiting `IGuardianControl.freezeRamFlashback()` returning exact duration ms / empty / inactive / error codes, surfaced `FreezeEvent` status banners on `EchoHome` & `DebugConsoleScreen`, triggered immediate `vm.refresh()`, and added `"内存回溯"` badge to `SegmentTimelineCard`.
5. **Verification**:
   - Added regression tests in `AntiKillPolicyTest.kt`, `RecentAudioShredderTest.kt`, and `UiDesignSystemTest.kt`.
   - `bash scripts/verify_v4_device.sh` (`task-215`):
     - `1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.10 sec (ECHOVAULT_HAS_OPUS=1)`
     - `:xposed-module:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:lintDebug`, `PASS Xposed runtime`
     - `PASS arm64-v8a 21520495 bytes`, `PASS x86_64 23409587 bytes`, `PASS arm64-v8a 21524927 bytes` (`com.melonhu.echovault`), `PASS module 34236748 bytes` (`+8` pre-extracted libs)
   - Device install & inspect (`192.168.31.180:5554`): `adb install -r` -> `Success`, `bash scripts/verify_v4_device.sh --inspect 192.168.31.180:5554` -> `PASS installed APK matches audited module` (requires device reboot for updated `SystemServerHook` inside `system_server` to reload).

---

### GitHub Actions CI/CD, Release Skill, README Banner & `v1.0.0` Release Prep · 2026-12-18

1. **GitHub Actions Workflows (`.github/workflows/`)**:
   - Added [android-build.yml](../.github/workflows/android-build.yml) (submodules recursive, JDK 21, NDK `28.2.13676358` + CMake `3.22.1`, Debug/Release APKs + production `com.melonhu.echovault` Magisk ZIP artifacts).
   - Added [android-test.yml](../.github/workflows/android-test.yml) (Magisk `sh -n`, Host C++20 `ctest`, Xposed runtime classpath purity check, `:xposed-module:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:lintDebug`, test/lint report artifacts).
   - Added [tag-release.yml](../.github/workflows/tag-release.yml) (tag/dispatch trigger, full host/unit/lint verification gate, keystore secret decoding, signed `com.melonhu.echovault` `arm64-v8a`/`x86_64` Release APKs + Release Magisk ZIP, `verify_v2_apks.py --module` audit, `docs/release-notes/<TAG>.md` body resolution, GitHub Release publish, and optional `Xposed-Modules-Repo/com.melonhu.echovault` metadata sync (`README.md`, `SUMMARY`, `SOURCE_URL`, `appIcon/ic_launcher.png`) + Release publish when `XPOSED_REPO_TOKEN` is set).
2. **Release Skill & User README (`.agents/skills/release/SKILL.md`, `README.md`)**:
   - Added [SKILL.md](../.agents/skills/release/SKILL.md) standardizing pre-release collection, version/Magisk manifest bumps, release notes format, C++20/Gradle/Xposed/APK verification gates, and signed tag push flow.
   - Updated [README.md](../README.md) with centered app icon, title, and shields.io badges (LSPosed, Release, Downloads, License, Telegram `t.me/echostone_group`).
3. **`v1.0.0` Release Preparation (`versionCode = 5`, `versionName = "1.0.0"`)**:
   - Updated [app/build.gradle.kts](../app/build.gradle.kts), [magisk-module/module.prop](../magisk-module/module.prop), and [scripts/verify_v4_device.sh](../scripts/verify_v4_device.sh) to `1.0.0` (`versionCode = 5`).
   - Added [docs/release-notes/v1.0.0.md](release-notes/v1.0.0.md) and [docs/release-notes/README.md](release-notes/README.md).
4. **Verification**:
   - `bash scripts/verify_v4_device.sh` (`task-86`):
     - `1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.09 sec (ECHOVAULT_HAS_OPUS=1)`
     - `:xposed-module:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:lintDebug`, `PASS Xposed runtime`
     - `PASS arm64-v8a 21505984 bytes`, `PASS x86_64 23395072 bytes`, `PASS module 34229319 bytes` (`+8` pre-extracted libs)
   - Release R8 build + audit (`task-91`):
     - `./gradlew -PechoInstallId=com.melonhu.echovault -PechoMagiskVariant=release -PechoMagiskAbi=arm64-v8a :app:assembleRelease :app:packageMagiskModule --no-daemon` -> `BUILD SUCCESSFUL`
     - `python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-1.0.0.zip --abi arm64-v8a` -> `PASS arm64-v8a 16259163 bytes, 8 libraries, signature, identity, ZIP and Xposed`, `PASS module 29063306 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)`
5. **Next Focus**:
   - Configure GitHub Actions repository secrets (`SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`, optional `XPOSED_REPO_TOKEN`) on `nanguaguag/EchoStone`, then push `main` and `v1.0.0` tag (`git push origin main --follow-tags`) to trigger signed Release build & publication.

---

### UI Copy Conciseness, Home Infinite Scroll & User README · 2026-12-18

1. **App-Wide UI Copy Simplification (`ui/` & `sos/`)**:
   - Condensed verbose explanatory subtitles, parenthetical instructions, help dialogs, and status banners across `Classroom.kt`, `Briefing.kt`, `BriefingSync.kt`, `MemoryScreen.kt`, `DebugConsoleScreen.kt`, `SettingsHub.kt`, `VaultSettings.kt`, `SceneSettings.kt`, `VoiceprintManagerScreen.kt`, `ReadinessChecklist.kt`, `OnboardingFlow.kt`, `SoundMapScreen.kt`, `EvidenceActions.kt`, `HealthAnalyticsCharts.kt`, `DeveloperDiagnosticsSheet.kt`, and `SosActivity.kt` while keeping all safety/action semantics and `UiDesignSystemTest` / `V4UiStateTest` contracts intact.
2. **Home Timeline Infinite Scroll (`SqlcipherSegmentStore.kt`, `TimelineViewModel.kt`, `MemoryScreen.kt`, `UiDesignSystemTest.kt`)**:
   - Extracted `buildTimelineSql()` and added `SqlcipherSegmentStore.timelinePage(..., rawOffset, pageSize = 50)` advancing raw cursor offsets across `minTokens`-filtered batches and returning `TimelinePage(items, nextRawOffset, hasMore)`.
   - Added `hasMore`, `loadingMore`, `HOME_PAGE_SIZE = 50`, and deduplicating `loadMore()` to `TimelineViewModel` while preserving loaded scroll depth across live refreshes.
   - Wired `rememberLazyListState()` + near-bottom `snapshotFlow` auto-loading and loading/end-of-list footer in `MemoryScreen.kt`.
3. **User-Facing `README.md`**:
   - Added root [README.md](../README.md) introducing EchoStone features, installation/usage steps, privacy/encryption guarantees, and power/thermal safeguards for end users.
4. **Verification (`bash scripts/verify_v4_device.sh`, `task-603`, + on-device `23078RKD5C` / `192.168.31.180:5554`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.09 sec (ECHOVAULT_HAS_OPUS=1)
   :xposed-module:testDebugUnitTest + :app:testDebugUnitTest PASS
   PASS Xposed runtime
   PASS arm64-v8a 21505728 bytes / 21517280 bytes (-PechoInstallId=com.melonhu.echovault), 8 libraries, signature, identity, ZIP and Xposed
   PASS x86_64 23394816 bytes, 8 libraries, signature, identity, ZIP and Xposed
   PASS module 34228824 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)
   --inspect 192.168.31.180:5554:
   PASS installed APK matches audited module
   On-device verification (23078RKD5C):
   - Home infinite scroll traversed past 100 items cleanly (`12 月 18 日 00:08` -> `12 月 16 日 12:49`) with 0 AndroidRuntime errors
   - Classroom UI shows concise copy (`实时字幕与全堂课提炼`, `已加密保存 2 份`)
   ```

### Post-Audit Fixes & Classroom M3 Redesign · 2026-12-17

1. **Verified Audit Batch 1–6 Completion & Root-Caused ASR Skip / Slowdown (`ManualAiBatchService.kt`, `AiInferenceService.kt`, `SenseVoiceAsrEngine.kt`, `ModelManager.kt`, `SpeakerDiarization.kt`, `AudioHealthTagger.kt`, `NightlyAiBatchWorker.kt`, `TimelineViewModel.kt`)**:
   - Confirmed prior commits `c046e85` (Batch 1) through `22d5e2f` (Batch 6) and `pruneMissingLocalSegments()` lock safety.
   - **ASR Early Skip, `coerceIn` Crash & False Completion**: Fixed `ManualAiBatchService.kt` where 3 consecutive failures broke out of `ASR` straight into `HEALTH` without marking `asrInterrupted`, falsely reporting `"离线处理已完成"` and causing re-entry auto-retry. Also fixed the real-device root cause behind the 206 stuck segments in `AiInferenceService.recognize()`: CTC timestamps (`first`/`lastTokenEnd`) could exceed `chunkEnd` (especially with tail padding), causing `.coerceIn(min, max)` to throw `IllegalArgumentException` (`"transcribe failed: IllegalArgumentException"`); clamped `chunkStartMs`/`chunkEnd`/`first`/`begin`/`end` monotonically, logged `className:lineNumber` on failures, removed `stopSelf()` from `AiInferenceService.transcribe()` `finally`, and restricted `onTrimMemory()` inference abort to `TRIM_MEMORY_RUNNING_CRITICAL`, `>= TRIM_MEMORY_COMPLETE`, or `isSystemLowMemory()`.
   - **Throughput & Model Startup Optimization**: Added persistent fast fingerprint caching (`.verified.cache`: inode + size + mtime + head/tail 64 KiB SHA-256 + expected SHA-256) in `ModelManager.verified(asset, forceFull = false)` (full SHA-256 preserved on import/delete and manual Models checks via `forceFull = true`); cached `OfflineRecognizer` (`live` with ITN), `SpeakerEmbeddingExtractor`, `AudioTagging`, and `KeywordSpotter` per `:ai` session instead of recreating per segment; bumped ONNX thread heuristic via `ModelManager.optimalOnnxThreads()` (`<= 4` threads); added `SenseVoiceAsrEngine.withBatchSession` to hold one bound `IAiInference` session across `ManualAiBatchService` / `NightlyAiBatchWorker` runs; added real-time `frames/s` (`50 * audioMs / wallMs`) and `RTF` telemetry to `ASR` and `HEALTH` stage notes.
2. **Classroom Live Notes Fixes, Streaming Qwen 3B & M3 Expressive UI Redesign (`IAiStreamCallback.aidl`, `IAiInference.aidl`, `llm.cpp`, `proguard-rules.pro`, `LocalLlmEngine.kt`, `DailyDigestWorker.kt`, `DigestStore.kt`, `Briefing.kt`, `Classroom.kt`, unit tests)**:
   - **Dark Theme Fix**: Replaced bare `Column(Modifier.background(...))` with Material 3 `Surface(color = background, contentColor = onBackground)` on `BriefingRoute.CLASSROOM`, `DigestDetailSubpage`, and `HealthAndCoachingSubpage` in `Briefing.kt`.
   - **Continuous Captions & Full-Lecture Memory**: Added `prepareCaptions()`, valley-aware silence splitting (`2.5s–6.0s`, `180ms` quiet run + `SpeechChunker.findSplit`) with tail zero-padding (`SpeechChunker.padTail` in `AiInferenceService.caption()`), capacity-16 `Channel` + drop banner + live RMS meter in `Classroom.kt`, and multi-chunk lecture summarization (`DigestFormat.splitClassroomTranscript` + `classroomChunkSummaryPrompt`, up to 4 chunks across the full lecture instead of 1,500-char prefix truncation).
   - **Streaming Qwen 3B Output**: Added `IAiStreamCallback.aidl`, `IAiInference.generateForegroundStreaming()`, UTF-8-safe incremental token callback in `jni/llm.cpp` (`generateBytesStreaming`), `LocalLlmEngine.StreamListener` + `proguard-rules.pro` keep rule, and `streamLlmForeground()` in `Classroom.kt`.
   - **Note Deletion, Plain-Text Visibility & UI Redesign**: Transactional `DigestStore.deleteClassroomNote()`, `withResilientStore` delete + confirmation + `deletingIds` busy guard in `ClassroomScreen`, segmented viewer (`提纲` / `自测` / `字幕原文`) with one-tap copy, Markdown `.md` SAF export, supplemental 3B generation, and full Material 3 Expressive redesign (`ClassroomScreen` + backwards-compatible `Classroom()`).
3. **Verification (`bash scripts/verify_v4_device.sh`, `task-460`, + real device `23078RKD5C` / `192.168.31.180:5554` Android 13 SDK 33 `arm64-v8a`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.09 sec (ECHOVAULT_HAS_OPUS=1)
   :xposed-module:testDebugUnitTest + :app:testDebugUnitTest PASS
   PASS Xposed runtime
   PASS arm64-v8a 21500528 bytes / 21505648 bytes (-PechoInstallId=com.melonhu.echovault), 8 libraries, signature, identity, ZIP and Xposed
   PASS x86_64 23389620 bytes, 8 libraries, signature, identity, ZIP and Xposed
   PASS module 34217033 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)
   --inspect 192.168.31.180:5554:
   PASS installed APK matches audited module
   Observed system package / Observed guardian process / Observed Doze exemption
   Observed RUN_IN_BACKGROUND allow / Observed RUN_ANY_IN_BACKGROUND allow
   On-device runtime (23078RKD5C, Night mode: yes):
   - ASR recovered past all stuck segments: 2010/2216 -> 2187/2216 (still running, 0 IllegalArgumentException)
   - Measured live ASR throughput on device UI: 173-231 帧/秒 (3.5x-4.6x)
   - Classroom Dark Mode UI: 2633-char transcript tab verified, live caption start/stop + save plain note + delete confirmation + return to 1 saved note verified
   ```

### Batch 6: Native C++20 DSP / JNI Hardening, Edge Leaks & Dead-Code Cleanup · 2026-12-17

1. **C++20 DSP & JNI Hardening (`audio_pipeline.hpp`, `audio_pipeline.cpp`, `energy_gate.hpp`, `segment_file.hpp`, `segment_file.cpp`, `jni_bridge.cpp`, `llm.cpp`, `vec_distance.c`, `NativeAudioEngine.kt`, `NativeCaptureSink.kt`, `LocalLlmEngine.kt`, `OpusStream.kt`, `SenseVoiceAsrEngine.kt`, `AiInferenceService.kt`)**:
   - Hardened `AudioPipeline` (`src/audio_pipeline.cpp`): `break` immediately on pre-roll write failures (skipping live split encode), applied `SoftAgc` chronologically across pre-roll frames before the live frame to eliminate first-frame loudness jumps, preserved `base_flashback_duration_ms_` so `"sos"` only temporarily caps flashback to 120s without permanently locking non-SOS modes, zero-overwrote unpolled completed files in `shred_recent_and_reset()` via `SegmentFile::wipe_and_remove()`, added runtime sleep `-48 dBFS` / `-42 dBFS` threshold switching (`set_energy_threshold()` -> `NativeAudioEngine.nativeSetEnergyThreshold()` -> `NativeCaptureSink`), and removed dead `old_bitrate`.
   - Added `EINTR` retry loop on `::fsync()` in `platform/segment_file.cpp` and shared `overwrite_fd()` / `wipe_and_remove()` (`O_NOFOLLOW`).
   - Hardened `jni/llm.cpp`: added cooperative `std::atomic<bool>` / `std::atomic<uint64_t>` cancellation (`LocalLlmEngine.cancel()` -> `cancelGenerate()` checked in `AiInferenceService.abortInference()` and `cancelForeground()`), released `ReleaseStringUTFChars` immediately after copying model path before running `generate()`, hardened `utf8_safe_len()` and invoked it after the 320-token loop to prevent dangling UTF-8 lead/continuation bytes, and verified non-null `vocab` + `penalties`/`greedy` samplers before `llama_sampler_chain_add`.
   - Guarded `vec_distance.c` `echo_cosine()` with `!left || !right || dimensions == 0` and `!isfinite(norm_a) || !isfinite(norm_b)` ahead of threshold comparisons.
   - Fixed `SenseVoiceAsrEngine` `createReliablePipe()` cancellation-window FD leak (closing `read`/`write` in `finally`), added `onBindingDied`/`onNullBinding`, cached and reused `TextEmbeddingEngine` in `AiInferenceService` (released in `onTrimMemory`/`onDestroy` and reset on error), added early stop + `checkAllowed()` during `enroll` (`OpusStream.decode(..., shouldContinue)`), and bounded chunk end timestamps in `recognize()`.
2. **Edge Leaks, Crypto/IPC Hardening & Dead-Code Cleanup (`CalendarTodoSync.kt`, `BriefingSync.kt`, `CommunicationCoach.kt`, `TimelineViewModel.kt`, `VaultSettings.kt`, `ChunkedAesGcmCipher.kt`, `HotVaultKeyManager.kt`, `DeSealingEnvelope.kt`, `EchoBridgeProvider.kt`, `ShredReceiver.kt`, `DebugConsoleScreen.kt`, `SettingsHub.kt`, `scripts/verify_v4_device.sh`)**:
   - Disambiguated multi-todo keys sharing the same `(segmentUuid, startOffsetMs)` in `CalendarTodoSync.buildEvents()`, guarded `CommunicationCoach.analyzeSegment()` against cross-segment boundaries and `"未识别"` placeholder speakers, closed `TimelineViewModel` database store safely after cancelling & joining active playback/detail/watcher/download tasks on `Dispatchers.IO`, and added active/cancellation guards in `EscrowButton`.
   - Made `ChunkedAesGcmCipher.Reader` fail with `IOException` after `close()` while wiping temp decrypt buffers, zeroed temporary key/envelope byte arrays in `HotVaultKeyManager` and `DeSealingEnvelope`, normalized multi-user AppID (`appIdForUid`) in `EchoBridgeProvider.allowsVoipCaller()`, and bounded `ShredReceiver.goAsync()` with an 8s timeout.
   - Removed dead parameters from `DebugConsoleScreen` / `SettingsHub` and unused `ForegroundAsrProgress` / `foregroundAsr` from `TimelineViewModel`, and updated `scripts/verify_v4_device.sh` to respect caller-provided `JAVA_HOME`.
3. **Final Verification (`bash scripts/verify_v4_device.sh`, `task-1087`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
   app [139, 0, 0, 0]
   xposed-module [21, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21432112 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 23321776 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21435760 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 34145337 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)
   PENDING_DEVICE no device accessed during host checks
   ```

Status — All 6 remediation & refactoring batches (`Batch 1`–`Batch 6`) completed and host-verified cleanly. Ready for optional real-device deployment & inspection via `bash scripts/verify_v4_device.sh --inspect <SERIAL>`.

---

### Batch 5: Sound Map Performance, Core UI Polish, Insights, Memo, Evidence, Custody & SOS · 2026-12-17

1. **Sound Map `SlippyTileCache` & `BuiltInSoundMapCanvas` (`SoundMapScreen.kt`, `TimelineViewModel.kt`, `PlaceSampler.kt`)**:
   - Preserved `DEFAULT_SOUND_MAP_STREET_TILES = true` and `DEFAULT_SOUND_MAP_ZOOM = 17f` (ADR-025), synced `PlaceSampler` docstrings, and wrapped `anchorPlaceToCurrentLocation()` in `runCatching`.
   - Added discrete `TileGridWindow` loading keys + 120 ms debounce, out-of-viewport tile pruning in `loadedTiles`, `ConcurrentHashMap` in-flight request deduplication, `Semaphore(4)` HTTP concurrency cap, bounded streaming reads (`<= 512 KB`), corrupt tile self-healing delete + atomic temp-file writes, and 20 MB disk LRU eviction (`SlippyTileCache.selectLruEvictions`).
   - Added legacy/non-geo filter chips in `FullScreenSoundMapSubpage`, preserved selection & camera pan position across background refreshes, surfaced DB load errors, and hoisted dashed trajectory `PathEffect` outside `Canvas`.
2. **Voiceprints, Onboarding, Settings, Navigation & Timeline UX (`VoiceprintManagerScreen.kt`, `TimelineViewModel.kt`, `MemoryScreen.kt`, `OnboardingFlow.kt`, `SettingsHub.kt`, `ReadinessChecklist.kt`, `DebugConsoleScreen.kt`, `VaultSettings.kt`, `AboutScreen.kt`, `VaultComponents.kt`, `DiagnosticsViewModel.kt`, `ModelDownloadManager.kt`, `MainActivity.kt`, `SqlcipherSegmentStore.kt`)**:
   - Added `TimelineState.totalSegments` + `SqlcipherSegmentStore.visibleSegmentCount()` so `EchoHome` avoids falsely reporting `"还没有录音记忆"` when recordings are hidden by default `minTokens = 2` (offering `"显示全部录音"`), corrected `hybrid` chip display when filters bypass vector search, auto-cleared stale `filters.speaker`, refreshed open `Conversation` turns/frames cleanly (with `lastConversationRow` across exit transition and expanded `"失败"`/`"不足"` banner matching), added `onDismiss` to `InlineStatusBanner`, and refreshed timeline/AI pipeline after `enroll()`.
   - Added `perAsset` Mutex locking + active connection `disconnect()` on pause/cancel (`ModelDownloadManager` + `TimelineViewModel`), lightweight `refreshModelPresence()` for `SettingsHub` navigation (deferring full SHA-256 to `verifyModelsOnFirstOpen()` / manual refresh), `busy` guards & error surfacing in `VoiceprintManagerScreen`, full-row accessible `SettingSwitchRow.toggleable()`, license text reset in `AboutScreen`, duplicate `VoiceSettings` load removal, `IllegalStateException`/`GeneralSecurityException` guards in `DiagnosticsViewModel.refreshVault()`, and `clearPins()` error handling.
   - Added `SetupTarget.VOIP_SCOPE` in `ReadinessChecklist` (keeping clicks on `SYSTEM` screen pointing to `VoipScopeStatusCard` and skipping duplicate ZIP export when already installed), reciprocal `preferHotword` / `notificationsGranted` blocker hints in `DebugConsoleScreen`, and `OnboardingFlow` `BackHandler`, preserved `ramModeChoice` on skip/serialized `completeOnboarding()`, cellular download override, IPC error banner, and permanent permission denial detection opening App Settings.
3. **Insights, Classroom, Evidence, Memo, Cold Key Custody & Playback/SOS (`Briefing.kt`, `BriefingSync.kt`, `MarkdownVaultSync.kt`, `DigestStore.kt`, `Classroom.kt`, `EvidenceActions.kt`, `EvidenceAnchorManager.kt`, `ColdKeyCustody.kt`, `MemoDisguiseScreen.kt`, `EncryptedOpusPlayer.kt`, `SosActivity.kt`, `SosContextCollector.kt`, `SosShareProvider.kt`)**:
   - Fixed `Briefing` manual `DIGEST` trigger button, removed outdated `+ Wi-Fi` claim, isolated per-item rollback in `toggleAction()`, cleared stale errors on `reload()`, decoupled first Obsidian folder bind in `BriefingSync`, and added 7-day backfill sync (`MarkdownVaultSync.syncRecent` + `DigestStore.recentDigests`).
   - Raised `Classroom` history notes limit to `10` with scrollable detail dialog and clean cancellation status reset on `ON_PAUSE`.
   - Added `busy` lock & disabled online TSA submission when `hasResponse == true` in `EvidenceActions`; verified digests before writing SAF streams in `EvidenceAnchorManager.export()` and persisted DB TSQ/TSR only after `submitOnline()` verification passes; enabled `ColdKeyCustody` hardware keystore recovery/re-wrap (`assertHardwareBacked`, `clearEscrow()` + `"解除托管"` UI); upgraded `MemoStore` with lock serialization, unique `.tmp` atomic writes, `.bak` corrupt-recovery, application-scoped writes, and debounced editor auto-save; wrapped `EncryptedOpusPlayer` `AudioTrack.STATE_INITIALIZED` inside `try/finally` with `minBuf`-based drain wait; updated `SosActivity` `NetworkCallback` (`onCapabilitiesChanged` + `runOnUiThread`), `SosContextCollector` multi-provider location + `(flags & 4)=0`, and `SosShareProvider` `projection`/`OpenableColumns.SIZE`.
4. **Verification (`bash scripts/verify_v4_device.sh`, `task-935`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
   app [136, 0, 0, 0]
   xposed-module [21, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21425888 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 23315500 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21429204 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 34139737 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)
   PENDING_DEVICE no device accessed during host checks
   ```

Next focus — Batch 6: Native C++20 DSP / JNI hardening, edge resource leaks & dead code cleanup, external `JAVA_HOME` respect in `scripts/verify_v4_device.sh`, and final full verification.

---

### Batch 4: `:guardian` Capture Resilience, Single-Point Config Sync & `libxposed` 102 Refactor · 2026-12-17

1. **`:guardian` Capture Loop Resilience & Single-Point Config Sync (`EchoKeepAliveService.kt`, `VoiceCallRecorder.kt`, `GuardianControlService.kt`, `IGuardianControl.aidl`, `RecordingStartPolicy.kt`, `SceneSettings.kt`, `LsposedServiceBridge.kt`, `EchoBridgeProvider.kt`, `KwsTriggerDetector.kt`, `AudioHealthTagger.kt`, `Classroom.kt`, `RuntimeRegistry.kt`, `GuardianControlClient.kt`, `DiagnosticsViewModel.kt`, `TimelineViewModel.kt`, `SettingsHub.kt`, `MemoryScreen.kt`)**:
   - Hardened `EchoKeepAliveService.captureAmbient()` and `VoiceCallRecorder.record()`/`worker` to rethrow `CancellationException` before catching general `Exception`s, logging redacted class names and retrying cleanly instead of silently terminating; added `5x 500ms` retries in `VoiceCallRecorder` when `openCallFormat() == null` at call setup.
   - Persisted `speakerAntiPollutionEnabled` in DE prefs (`RecordingStartPolicy`) and restored on `:guardian` startup; added `IGuardianControl.notifyScenesUpdated()` wired through `SceneRulesSubpage` and `BluetoothMicRouter.notifyScenesUpdated()`, plus `interruptActiveCapture()` on config changes; eliminated main-process direct DE `voip_hooks` writes in `LsposedServiceBridge` in favor of `:guardian` `setVoipHookPackages()`.
   - Surfaced live KWS open errors and activation state (`liveKwsActive` / `liveKwsError`) across `SherpaLiveKwsBackend.tryOpenDetailed`, `GuardianSnapshot`, and `ModelsSection`; cleared KWS phrase on KWS model asset deletion in `TimelineViewModel.models()`; isolated `AudioHealthTagger` KWS `encodeCustomKeywords()` / `createStream()` / `drainKws()` inside `runCatching` so invalid phrases never crash CED tagging.
   - Fixed `Classroom` & `GuardianControlService` mic lease: linked death recipient before unlinking old token, removed orphan `setClassroomMicActive()`, verified `acquireClassroomMic()` return value and `AudioRecord.STATE_INITIALIZED`, and `cancelAndJoin()`ed the capture reader before releasing the lease.
2. **`libxposed` API 102 `VoipAudioHook`, `VoipCaptureReceiver`, `HookEntry`, `SystemServerHook` & `XposedReflect`**:
   - Added `ReentrancyDepth` (`ThreadLocal<Int>`) guards on `AudioTrack.write` and `AudioRecord.read` to prevent delegated 3-arg/4-arg overloads from duplicating frames or clobbering `ByteBuffer` positions; implemented zero-allocation `AlignedVoipFrameMixer` (20 ms frame pairing with 60 ms single-side holdoff + flush) in `runPipeLoop` to eliminate 1.5x–2x stretch, and switched idle polling to indefinite `LockSupport.park()` until `wakeWorker()`.
   - Enforced `param.isFirstPackage` in `HookEntry.onPackageReady` and exact `$packageName:` prefix matching in `VoipAudioHook.shouldHookProcess`.
   - Fixed `VoipCaptureReceiver.acquireAudioPipe()` to stop and `join(500)` any previous worker BEFORE spawning the new `.capture-voip` worker (and recorded native/sink init failures); fixed `SystemServerHook.safeReturnForReturnType` to return `ArrayList<Any>()` for `ArrayList`, prioritized `TARGET_PACKAGE` across all args in `extractTargetIdentity()`, read `appDiedLocked` PID before `chain.proceed()`, and rethrew `VirtualMachineError` across all `XposedReflect` helpers (including unwrapped `InvocationTargetException`).
3. **Verification (`bash scripts/verify_v4_device.sh`, `task-619`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.09 sec (ECHOVAULT_HAS_OPUS=1)
   app [133, 0, 0, 0]
   xposed-module [21, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21358260 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 23247872 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21365212 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 34075353 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)
   PENDING_DEVICE no device accessed during host checks
   ```

Next focus — Batch 5: Sound Map tile cache & performance, VoiceprintManager, OnboardingFlow, SettingsHub, Insights, Classroom, Evidence, Memo, ColdKeyCustody, EncryptedOpusPlayer, and SOS end-to-end polish.

---

### Batch 3: Magisk Privileged Native-Lib Packaging & SQLCipher Locks/Query Integrity · 2026-12-17

1. **Magisk `/system/priv-app` Native-Lib Pre-Extraction & Packaging Security (`app/build.gradle.kts`, `magisk-module/customize.sh`, `MagiskModuleExporter.kt`, `scripts/verify_v2_apks.py`)**:
   - Added `prepareMagiskNativeLibs` in `app/build.gradle.kts` and pre-extraction support in `MagiskModuleExporter` so compressed (`extractNativeLibs=true` / `useLegacyPackaging=true`) APK `lib/<abi>/*.so` binaries are unpacked into `system/priv-app/EchoVault/lib/arm64/` (or `x86_64`) inside the Magisk module ZIP, validated and `0755`-permissioned by `customize.sh` to prevent clean-flash `UnsatisfiedLinkError`.
   - Removed duplicate `assets.srcDir` in `app/build.gradle.kts`, enabled `isShrinkResources = true` on `release`, added optional `-PechoMagiskVariant=release` non-`debuggable` Magisk module packaging (with safe keystore fallback & ComposeMapping API 37 ASM guard, verified `16,197,967 B` release APK / `29,002,090 B` release module ZIP), and replaced hardcoded `build-tools/36.0.0` with dynamic resolution.
   - Enforced production `applicationId == "com.melonhu.echovault"` in `MagiskModuleExporter.exportToDownloads()` and queried back actual saved MediaStore `DISPLAY_NAME`.
   - Updated `scripts/verify_v2_apks.py` to auto-detect host platform/`llvm-readelf` & build-tools and verify priv-app native library parity plus permissions/sysconfig XMLs inside `--module` ZIPs.
2. **SQLCipher Concurrency & Query Integrity (`SqlcipherSegmentStore.kt`, `segment_schema.sql`, `SpeakerProfileStore.kt`, `TranscriptStore.kt`, `TimelineViewModel.kt`)**:
   - Wrapped `pruneMissingLocalSegments()` inside `storage.withPublicationLock` and re-verified `relative_path` & disk absence inside the deletion transaction before pruning rows.
   - Upgraded SQLCipher schema to v13 (`place_coords.manual INTEGER NOT NULL DEFAULT 0`) so explicit manual anchors (`savePlaceCoord`) take precedence over historical segment `avg(lat_e5)`, while `insert()` only upserts `place_coords` on new rows (`row != -1L`) `WHERE place_coords.manual=0`.
   - Trimmed `term` in `timeline()` before computing FTS5 codepoint length (preventing `>= 3` whitespace FTS5 `bm25` `SQLiteException`), applied `minTokens` consistently in `related()` + `TimelineViewModel`, and added `(flags & 4)=0` soft-delete guards to `facets(true)`, `conflictUuids()`, `anchors()`, and `TranscriptStore.searchSql()`.
   - Rejected reserved speaker prefixes (`"本人 · "`, `"已授权 · "`) in `SpeakerProfileStore.validateLabel()`, demoted existing `self` profiles when `enroll()` creates a new `self`, and cleaned bare speaker labels alongside `"本人 · $label"` in `setSelf(false)`.
3. **Verification (`bash scripts/verify_v4_device.sh`, `task-457` & `-PechoMagiskVariant=release`, `task-453`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
   app [132, 0, 0, 0]
   xposed-module [17, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21349220 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 23238832 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21352072 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 34061852 bytes (+8 pre-extracted libs in system/priv-app/EchoVault/lib/arm64/)
   Release check (-PechoMagiskVariant=release): arm64-v8a 16197967 bytes, module 29002090 bytes PASS
   PENDING_DEVICE no device accessed during host checks
   ```

Next focus — Batch 4: `:guardian` capture resilience, single-point config sync, and `libxposed` 102 VoIP/SystemServer refactor.

---

### Batch 2: Offline AI Pipeline State Machine, Cross-Process Policy & Hardware Gates (`ADR-025`) · 2026-12-17

1. **Cross-Process Policy Single Source of Truth & `ACTION_SCREEN_ON` Guard (`AiBatchPolicy.kt`, `AiInferenceService.kt`, `IAiInference.aidl`, `LocalLlmEngine.kt`, `SenseVoiceAsrEngine.kt`)**:
   - Carried `TranscriptionSettings` (`transcribeOnCharging`, `requireScreenOffWhenCharging`, `minBatteryPercentOnOpen`) and `submittedAtMs`/`requestId` across Binder via `options` `Bundle` (`embedConfigured`, `generateConfigured`, `transcribe`), eliminating stale `:ai` cross-process `MODE_PRIVATE` `SharedPreferences` reads.
   - Restricted `AiInferenceService.powerChanged` `ACTION_SCREEN_ON` aborts strictly to tasks requiring screen-off (`syncCold`, `generate`, or `requireScreenOffWhenCharging == true`), stopping spurious aborts when charging with screen on; also checked `requiresCharging` on `ACTION_POWER_DISCONNECTED`.
   - Enforced `Binder.getCallingUid() == Process.myUid()` first on every Binder method (closing input PFD on failure), added `UserManager.isUserUnlocked`, `thermal < SEVERE`, `!lowMemory`, and `:ai` process checks to `caption()`/`eligible()`/`eligibleStrict()`/`foregroundEligible()`/`embedQuery()`, and passed unified `foreground = !manualBackground, manual = manualBackground` across `HEALTH`, `VECTOR`, and `DIGEST` stages.
2. **Offline AI Mutual Exclusion, Cancellation & Anti-Spin Cooldown (`OfflineAiPipelineLock`, `NightlyAiBatchWorker.kt`, `ManualAiBatchService.kt`, `TimelineViewModel.kt`, `AiInferenceService.kt`)**:
   - Serialized `NightlyAiBatchWorker`, `AUTO_FOREGROUND`, and `MANUAL_BACKGROUND` via `OfflineAiPipelineLock.mutex` and removed duplicate `"charging-asr-now"` work enqueueing; added `DuressWipeManager.isDuressTripped()` early guard and handled `ForegroundServiceStartNotAllowedException`/`SecurityException` in `ManualAiBatchService.start()`.
   - Fixed `@Synchronized` Binder queue cancellation loss via monotonic `cancelGeneration` + `cancelledIds` and moved `LocalLlmEngine.release()` into `synchronized(binder)` inside `onTrimMemory()`.
   - Fixed `ManualAiCoordinator.autoJob` / `ManualAiBatchService.activeJob` lifecycle races, premature `stopSelf()`, `ACTION_PAUSE` self-cancellation of `refresh()`, startup `runMode` window, `CancellationException` propagation, and added per-session stage block/cooldown tracking (`hasUnblockedAutoWork()`, cleared on settings/model changes or manual start) to eliminate infinite 5s auto-pipeline restarts when e.g. Qwen 3B is installed on `< 7.5 GB` RAM.
3. **Diarization, Digest Schema v12 & Redactor Hardening (`SpeakerDiarization.kt`, `SenseVoiceAsrEngine.kt`, `DigestStore.kt`, `segment_schema.sql`, `SqlcipherSegmentStore.kt`, `DailyDigestWorker.kt`, `LocalLlmEngine.kt`, `AudioPrivacyRedactor.kt`)**:
   - Auto-downgraded `knownOnly` when 0 speaker profiles exist (`check(!knownOnly || profiles.isNotEmpty())`), wrapped `normalize()` in `runCatching`, and covered NaN/zero resilience in `SpeakerClusters`.
   - Upgraded SQLCipher schema to v12 (`daily_digest.updated_epoch_ms`), compared digest freshness against latest non-deleted transcripts (`(a.flags & 4)=0`), scanned 7-day pending digest/coaching gaps, parsed multi-line `要点：`/`自测：`/`摘要：` outputs in `DigestFormat.parseChunk()`, wrapped chunk requests in `coroutineScope`, tracked only `succeededRows`, and stopped reporting partial digest failures as success.
   - Strengthened GGUF verify cache (`Os.stat().st_ino` + head/tail 64 KB fingerprint + cache invalidation on Qwen reinstall/delete) and marked confirmed all-authorized segments reviewed (`FLAG_REDACTED`) with per-segment error isolation in `AudioPrivacyRedactor`.
4. **Verification (`bash scripts/verify_v4_device.sh`, `task-324`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
   app [129, 0, 0, 0]
   xposed-module [17, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21347956 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 23237572 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21348276 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 21020524 bytes
   PENDING_DEVICE no device accessed during host checks
   ```

Next focus — Batch 3: Magisk `/system/priv-app` native library packaging & SQLCipher storage lock/query integrity.

---

### Batch 1: Security Boundaries, AppLock/Disguise Bypass Prevention, Duress Wipe & Recent Shredder · 2026-12-17

1. **External Jump Suppression & AppLock/Disguise Boundary (`AppLockGate.kt`, `MainActivity.kt`, `AppNavigator.kt`, `SosActivity.kt`, `VaultSettings.kt`, `MemoryScreen.kt`, `DeveloperDiagnosticsSheet.kt`, `Briefing.kt`, `BriefingSync.kt`, `EvidenceActions.kt`, `SceneSettings.kt`)**:
   - Replaced one-shot `StopLockSuppressor` consumption with timestamped external transition tracking (`60s` return window), `ACTION_SCREEN_OFF` receiver, `KeyguardManager.isDeviceLocked` checks, and explicit SAF callback tracking (`suppressNextStopLockForSaf()` / `markSafCallback()`), forcing relock (`open = false`) and Memo disguise recovery (`vaultRevealedFromMemo = false`) when screen locks or external absence expires.
   - Preserved unlock/route state across `isChangingConfigurations` in `MainActivity` + `AppLockRetentionViewModel` + `rememberSaveable` `AppNavigator.Saver`.
   - Fixed `MainActivity.onDisguiseModeChanged(true)` to lock `gate` and pause foreground AI, gated `LaunchedEffect(review)` on `gate.open`, hardened `SosActivity` against post-`onStop()` foreground resume bypass, fixed `AppLockGate` PIN-only App Lock toggle when `!canStrongBiometric && pinConfigured`, added re-entrancy guard & `NonCancellable` duress wipe in `submitPin()`, and completed `suppressNextStopLock()` / `clearSuppressedStopLock()` coverage.
2. **Duress Wipe Zero-Resurrection & Full Cleanup (`DuressWipeManager.kt`, `MainActivity.kt`, `TimelineViewModel.kt`, `EchoVaultApp.kt`, `DirectBootReceiver.kt`, `StorageTierManager.kt`, `HotVaultKeyManager.kt`, `SqlcipherSegmentStore.kt`, `ManualAiBatchService.kt`, `EchoKeepAliveService.kt`, `EchoInCallService.kt`, `VoiceCallRecorder.kt`, `GuardianControlService.kt`, `RuntimeRegistry.kt`, `SoundMapScreen.kt`, `MemoDisguiseScreen.kt`)**:
   - Eliminated lazy `by viewModels()` `TimelineViewModel` 70ms delayed SQLCipher/Keystore resurrection via `timelineLazy.isInitialized()` + process-wide `DuressWipeManager.tripDuress()` fuse checked in `HotVaultKeyManager`, `SqlcipherSegmentStore`, `StorageTierManager`, `EchoVaultApp`, `DirectBootReceiver`, `EchoKeepAliveService`, `ManualAiCoordinator`, and `TimelineViewModel`.
   - Upgraded `DuressWipeManager.executeDuressWipe()` to `cancelAllWork()` + `pruneWork()`, synchronously await `ManualAiBatchService` & `:guardian` `EchoKeepAliveService` capture exit, acquire nested `.vault.lock -> .open.lock -> .keys.lock`, safely stop bound `EchoInCallService` on main thread without breaking service reuse, clear `EchoRuntimeCoordinator` & `SlippyTileCache.memory`, wipe `cacheDir`/`deCtx.cacheDir`/`memo_notes.json`/`.part` temps with symlink-safe traversal, delete all CE/DE prefs (including `"enroll_windows"`, `"transcription_prefs"`, `"model_verify_cache"`, `"guardian_metrics"`) via `deleteSharedPreferences()`, and persist `duress_decoy` state across restarts.
3. **Recent 15-Minute Shredder (`RecentAudioShredder.kt`, `SqlcipherSegmentStore.kt`, `TimelineViewModel.kt`)**:
   - Sampled `now` after `resetOwner()` with `+2s` IPC window slack, atomically deleted `classroom_notes` / `place_coords` / `enroll_windows` in window, wiped orphaned `.opus`/`.part` files inside `.capture-*` without `.meta` sidecars, and completed local disk + DB cleanup even when Guardian IPC fails/times out while surfacing explicit warnings.
4. **Verification (`bash scripts/verify_v4_device.sh`, `task-173`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.33 sec (ECHOVAULT_HAS_OPUS=1)
   app [124, 0, 0, 0]
   xposed-module [17, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21320880 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 23210496 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21320604 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 20992937 bytes
   PENDING_DEVICE no device accessed during host checks
   ```

Next focus — Batch 2: Offline AI pipeline state machine, cross-process policy single source of truth, and hardware gates (`ADR-025`).

---

### V4 Full-Chain White-Box Audit & Red-Line Baseline Sync (`ADR-025`) · 2026-12-16

1. **Full-Chain Read-Only White-Box Audit Completed (Baseline `049511b`)**:
   - Audited all 6 domains (`:guardian`/Capture/Boot/IPC/Magisk, Offline AI/Sync, Storage/Crypto/Playback/SOS, Core UI/AppLock/Disguise/SoundMap/VoiceprintManager, Settings/Insights/Classroom/RAG/Evidence, `:xposed-module` API 102 & C++20 DSP/JNI/Build).
2. **Owner-Approved Red-Line & Doc Sync (`AGENTS.md`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`)**:
   - Added `ADR-025` and synchronized `AGENTS.md` & `docs/ARCHITECTURE.md` to match the owner-approved V4 baseline: unified sequential `AUTO_FOREGROUND` + `MANUAL_BACKGROUND` (`SPEAKER -> ASR -> HEALTH -> VECTOR -> DIGEST`) under strict thermal/memory/RAM/battery floors, default-on OSM street tiles (`DEFAULT_SOUND_MAP_STREET_TILES = true`, with mandatory cache bounding & duress wipe), `libxposed` API 102 (`ADR-005` superseded), `compileSdk = 37`, and `30 MB` per-ABI APK cap.
   - Zero source code changes made in this session; prepared a complete Codex remediation & refactoring work order covering all remaining P0–P3 defects.

Next focus — execute the Codex white-box remediation & refactor batches against `main` (`049511b`) and verify with `bash scripts/verify_v4_device.sh`.

---

### Real-Geo Fullscreen Sound Map, Voiceprint Manager & Session Memory Snapshot · 2026-12-15

1. **Real-Geo Sound Map Only & Scene Privacy Copy Sync (`SoundMapScreen.kt`, `SceneSettings.kt`, `docs/ARCHITECTURE.md`, `docs/INTERFACES.md`)**:
   - Removed legacy un-geolocated hashed cell/Wi-Fi markers and fake concentric radar placement from `BuiltInSoundMapCanvas`; the map now plots strictly real geo-tagged footprints (`lat != null && lon != null`) while legacy places remain filterable in the chips below.
   - Removed outdated `"仅保存网络与基站加盐摘要，不采集 GPS 坐标"` copy from `SceneSettings.kt` and synchronized `docs/ARCHITECTURE.md` & `docs/INTERFACES.md` (`V3-05`, `V4-01`, `V3-06`, `V4-07`).
2. **Default Street Tiles + 74 m Scale & Smooth Fullscreen Map (`SoundMapScreen.kt`, `AppNavigator.kt`, `MemoryScreen.kt`)**:
   - Enabled OpenStreetMap street tiles by default (`DEFAULT_SOUND_MAP_STREET_TILES = true`) with default zoom `17f` (`DEFAULT_SOUND_MAP_ZOOM = 17f`, scale bar `~74 m` at ~31° lat) and preserved default zoom without auto-zooming out on load.
   - Added a bottom-right fullscreen icon button (`Icons.Outlined.Fullscreen` / `Icons.Outlined.FullscreenExit`) transitioning smoothly via scale+fade into `FullScreenSoundMapSubpage` (`AppRoute.SoundMapFullScreen`) with time-range chips, full-bleed pan/zoom map, anchor/zoom controls, `"筛选此地点"`, and expandable tap-to-play recordings.
3. **Voiceprint Manager Subpage (`VoiceprintManagerScreen.kt`, `SpeakerProfileStore.kt`, `SqlcipherSegmentStore.kt`, `VaultSettings.kt`, `SettingsHub.kt`, `AppNavigator.kt`, `MemoryScreen.kt`)**:
   - Replaced the inline voiceprint list inside `设置 → 安全与隐私 → 声纹与路人脱敏` with a compact `"管理声纹"` entry row (`AppRoute.VoiceprintManager`) showing profile count and current `"本人"` name.
   - Added `SpeakerProfileStore.setSelf(label, isSelf)` (atomically updates `speaker_profiles.role`, demotes previous `"self"` profile, and rewrites historical `transcript_segments.speaker_label` `"本人 · X"` ↔ `"已授权 · X"` plus `enrollment_queue`), and `SqlcipherSegmentStore.boundSegmentCountsBySpeaker()` / `segmentsForSpeaker(label)` / `unbindSpeakerFromSegment(segmentUuid, label)`.
   - Built `VoiceprintManagerSubpage`: inspect all enrolled voiceprints, toggle `"我"` (`self`), expand bound audio recordings with tap-to-play, unbind individual recordings without deleting the voiceprint, or delete voiceprints with confirmation.
4. **Verification (`bash scripts/verify_v4_device.sh`, `task-750`) & Device Install**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
   app [120, 0, 0, 0]
   xposed-module [17, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21283908 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 23173520 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21283784 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 20955798 bytes
   PENDING_DEVICE no device accessed during host checks
   ```
   - Verified `aapt2 dump badging` = `com.melonhu.echovault` (`0.4.0-v4`, `versionCode=4`, `compileSdkVersion=37`) and installed onto connected device `192.168.31.180:5554` (`adb install -r` → `Success`).

#### Session Engineering Memory & Handoff Snapshot (2026-12-14 – 2026-12-15)

- **Commit Trail on `main`**:
  - `3ce0a2c`: APK cap 20 MB → 30 MB, fixed Settings subpage pop upward-jump/flicker, icon Play/Pause + hollow unpinned star, speaker clustering & enrollment fixes, `pinnedOnly` filter, LSPosed readiness self-check, Sound Map onboarding + 6 heavy bottom sheets promoted to full-screen push subpages.
  - `7d59c3f`: Refreshed all app/notification icons, replaced `"系统诊断"` disguise with full MD3 Expressive Memo app (`MemoDisguiseScreen.kt`, long-press `+` FAB enters vault), added `"关于应用"` + Apache-2.0 `LICENSE` + 14 third-party licenses, Magisk ZIP export to `Downloads` (`MagiskModuleExporter`), persistent circular-progress AI status pill + `ManualAiBatchService` (`dataSync`).
  - `eb33abb`: Fixed Qwen 3B daily digest (`-O2`, 2–4 threads, cached GGUF hash, `recentDigestStatus`/`pendingDigestDays`, 4-chunk cap), unified sequential reactive AI pipeline (`SPEAKER -> ASR -> HEALTH -> VECTOR -> DIGEST`), migrated `:xposed-module` to modern **LSPosed 102** (`io.github.libxposed:api:102.0.0` + `service:102.0.0`, `compileSdk = 37`, auto-synced VoIP scopes), added collapsible top `MagiskLsposedStatusCard`, unified all routing into `AppNavigator` + single centralized `BackHandler`, redesigned Memo search, switched enrollment to long-press utterance bubble (`>= 1 s`), added `TranscriptTextMetrics` (`minTokens = 2`), added Magisk step to `OnboardingFlow`.
  - `427f275`: Tuned CAM++ matching (`0.48` profile / `0.05` margin / `0.46` cluster / `0.5 s` min / two-pass `assignAll()`), removed package names from top LSPosed card, reordered AI Models page, updated KWS presets (`记个想法` / `记个灵感`) + integrated `Switch`, animated model cards, added SQLCipher Schema v11 (`lat_e5`/`lon_e5` + `place_coords`) and built-in interactive `SoundMapScreen` with flicker-free sheet.
  - *Current commit*: Real-geo-only map pins, removed outdated `"不采集 GPS 坐标"` copy & synced docs, default street tiles ON + 74 m scale (`zoom = 17f`), smooth fullscreen map (`AppRoute.SoundMapFullScreen`), and `"管理声纹"` subpage (`AppRoute.VoiceprintManager`).
- **Key Build, Test & Environment Notes for Future Sessions**:
  - **JDK & SDK**: Run Gradle with `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10` and `ANDROID_HOME=/Users/huzongyao/Library/Android/sdk`. `compileSdk = 37` (with `android.suppressUnsupportedCompileSdk=37` and `org.gradle.jvmargs=-Xmx3072m` in `gradle.properties`) is required by `io.github.libxposed:service:102.0.0`.
  - **APK Identity Gotcha**: Plain `./gradlew :app:assembleDebug` outputs `com.melonhu.echodebug`; `bash scripts/verify_v4_device.sh` ends with `./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule`, leaving `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk` built as production `com.melonhu.echovault`. Always check `aapt2 dump badging` before `adb install -r`.
  - **Untracked local file**: `.java-version` in repo root is local developer config — never stage or commit it.
  - **UI & Test Guardrails**: Never add raw emojis (`🔥`, `💡`, `●`) in `ui/` or `sos/` (enforced by `UiDesignSystemTest.uiSourcesContainNoRawEmojiBadges`), keep all in-app routes inside `AppNavigator` without duplicate `BackHandler`s, and keep `:xposed-module` runtime classpath strictly `kotlin-stdlib` + `annotations`.

Next focus — perform on-device UX verification of fullscreen Sound Map (street tiles, 74 m default scale, real-geo pins) and `"管理声纹"` (self-role toggle, bound audio playback/unbinding) on `192.168.31.180:5554`.

---

### Voiceprint Accuracy Tuning, Settings/Models Polish, Built-in Interactive Sound Map & Device Install · 2026-12-15

1. **Voiceprint Recognition Tuning (`SpeakerDiarization.kt`, `AiInferenceService.kt`, `SpeakerDiarizationTest.kt`)**:
   - Tuned CAM++ matching for real-world ambient/phone-mic/BT/Opus audio: lowered `PROFILE_MATCH_THRESHOLD` (`0.58 → 0.48` with `0.05` multi-profile separation margin below `0.56`) and `CLUSTER_MATCH_THRESHOLD` (`0.50 → 0.46`), lowered inference extraction minimum to `8000` samples (`0.5 s`, keeping enrollment `>= 1.0 s`), and upgraded `relabelRanges` to two-pass `assignAll()` cluster-centroid-to-profile reconciliation.
2. **Settings & AI Models UI Polish (`SettingsHub.kt`, `MemoryScreen.kt`)**:
   - Removed package-name sub-lines from the top Settings `MagiskLsposedStatusCard` scoped app list.
   - Reordered `Settings → AI 模型与同步` (`ModelsSection`) to place `"离线语音与摘要引擎"` and the `"校验完成"` status banner at the very top above `"转录与运行策略"`.
   - Replaced KWS presets with strictly 2 tags (`"记个想法"`, `"记个灵感"`) and integrated the enable/disable `Switch` directly into the `"灵感唤醒词"` card header with `AnimatedVisibility`.
   - Added smooth `AnimatedVisibility` (`expandVertically + fadeIn` / `shrinkVertically + fadeOut`) and chevron indicators to all model capability cards.
3. **Built-in Interactive Sound Map & Zero-Flicker Sheet (`PlaceSampler.kt`, `ContextAnchorProvider.kt`, `SegmentRecord.kt`, `SegmentSidecar.kt`, `SegmentPublisher.kt`, `segment_schema.sql`, `SqlcipherSegmentStore.kt`, `TimelineViewModel.kt`, `SoundMapScreen.kt`, `MemoryScreen.kt`)**:
   - Added SQLCipher Schema v11 (`lat_e5`, `lon_e5` on `audio_segments` + `place_coords`) populated from passive/last-known `LocationManager` fixes (zero active GPS battery drain, encrypted at rest).
   - Built an interactive Compose Canvas Web Mercator map (`BuiltInSoundMapCanvas`) with time-range filtering (`近 1 天` / `近 7 天` / `近 30 天` / `全部`), pan/pinch-zoom, tap-to-select pins, chronological dashed path, dynamic scale bar, current-location anchoring, and opt-in local-cached OpenStreetMap street tiles (offline cartographic/spatial view by default).
   - Fixed Sound Map bottom-sheet flicker by preserving `rows` across place/time transitions inside a steady-height container with a non-collapsing 2 dp progress bar.
   - Shortened CTA copy to `"筛选此地点"` / `"取消地点筛选"`, removed the separate `"清除地点"` chip, and integrated a trailing `×` clear button directly inside `"地点 · 已选"`.
4. **Verification (`bash scripts/verify_v4_device.sh`, `task-677`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
   app [117, 0, 0, 0]
   xposed-module [17, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21213904 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 23103516 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21213684 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 20887160 bytes
   PENDING_DEVICE no device accessed during host checks
   ```

Next focus — install the verified `com.melonhu.echovault` `arm64-v8a` APK onto connected device `192.168.31.180:5554`.

### Qwen 3B Digest Fix, Reactive Sequential AI Pipeline, LSPosed 102 Migration, Unified AppNavigator & UI Polish · 2026-12-15

1. **Qwen 3B Daily Digest Root-Cause Fix (`native-audio-engine/CMakeLists.txt`, `jni/llm.cpp`, `LocalLlmEngine.kt`, `DigestStore.kt`, `DailyDigestWorker.kt`, `AiInferenceService.kt`, `ManualAiBatchService.kt`, `Briefing.kt`)**:
   - Compiled `llama.cpp` with `-O2` (instead of `-Oz`), scaled CPU inference threads (`2–4` by core count), capped chunk generation to `320` tokens, and added redacted native failure logs.
   - Cached verified 2.1 GB GGUF `(size, mtime, sha256)` in private CE prefs so `:ai` restarts no longer stall 10 s re-hashing on every invocation.
   - Fixed date targeting via `DigestStore.recentDigestStatus()` / `pendingDigestDays()` (summarizes recent days with actual transcripts including today & yesterday; manual Qwen 3B start regenerates latest day if already done), capped per-day summary to at most 4 evenly sampled chunks of meaningful utterances, prevented silent failure swallowing, surfaced explicit `LlmPolicy.ineligibleReason()` diagnostics, and auto-reloaded `Briefing` on `digestRevision`.
2. **Unified Sequential & Reactive Offline AI State Machine (`ManualAiBatchService.kt`, `TimelineViewModel.kt`, `MemoryScreen.kt`)**:
   - Unified `AUTO_FOREGROUND` and `MANUAL_BACKGROUND` (`ManualAiBatchService`) over a shared sequential executor (`SPEAKER -> ASR -> HEALTH -> VECTOR -> DIGEST`).
   - Added foreground reactive segment watching (5 s count/ID check + multi-pass loop) so newly recorded slices arriving while the app stays open are automatically picked up and processed through all installed models without restarting the app.
3. **LSPosed 102 (`io.github.libxposed:api:102.0.0` + `service:102.0.0`) & Collapsible Settings Top Card (`gradle/libs.versions.toml`, `xposed-module/`, `LsposedServiceBridge.kt`, `EchoBridgeProvider.kt`, `SettingsHub.kt`, `VaultSettings.kt`, `ReadinessChecklist.kt`, `scripts/verify_v2_apks.py`)**:
   - Migrated `:xposed-module` off legacy Xposed API 82 (`xposed_init`, manifest meta-data) to modern `XposedModule` + `META-INF/xposed/{module.prop,java_init.list,scope.list}` (`minApiVersion=101`, `targetApiVersion=102`, `compileSdk = 37`).
   - Integrated `XposedServiceHelper` (`LsposedServiceBridge`) to read live `getScope()` and `getRunningTargets()`, automatically syncing scoped user apps to DE `voip_hooks` (eliminating manual VoIP checkboxes).
   - Removed the `"设置"` title in `SettingsRootDirectory` and added the top collapsible `MagiskLsposedStatusCard` showing Magisk readiness (+ Download Module), LSPosed API 102 status, and all checked apps.
4. **Unified App Navigation (`AppNavigator.kt`, `MainActivity.kt`, `MemoryScreen.kt`, `SettingsHub.kt`, `Briefing.kt`, `SceneSettings.kt`, `DeveloperDiagnosticsSheet.kt`, `ExobrainRagSheet.kt`, `EvidenceActions.kt`, `AboutScreen.kt`)**:
   - Replaced scattered overlay booleans and conflicting nested `BackHandler`s with one typed `AppNavigator` back stack + single centralized `BackHandler` (unwinding subpages step-by-step and returning non-home tabs to `MainTab.ECHO`), and suppressed `AppLockGate` stop-lock when launching in-app `SosActivity` so returning never drops into Memo disguise.
5. **UI & Filter Polish (`MemoDisguiseScreen.kt`, `MemoryScreen.kt`, `OnboardingFlow.kt`, `TranscriptTextMetrics.kt`, `SqlcipherSegmentStore.kt`, `SpeakerProfileStore.kt`)**:
   - Redesigned Memo search bar into an M3 Expressive tonal pill bar with animated focus border, clear/back controls, and live match count.
   - Replaced the bloated turn-picker enrollment dialog with long-press on any utterance bubble (`< 1 s` shows clear prompt; `>= 1 s` opens compact enrollment dialog and auto-pins if needed).
   - Added `TranscriptTextMetrics` and `SearchFilters.minTokens = 2` (default ≥ 2 words/CJK chars excluding punctuation, configurable in `TimelineFilterSheet`).
   - Fixed deleted voiceprints lingering in Filter → Speaker (`SpeakerProfileStore.remove` clears historical `transcript_segments.speaker_label`, `facets(true)` filters orphaned profile labels, and deletion refreshes `TimelineViewModel`).
   - Added Step 1 (`StepMagiskModule`) inside first-launch `OnboardingFlow` with one-tap `MagiskModuleExporter` download to `Downloads`.
6. **Verification (`bash scripts/verify_v4_device.sh`, `task-586`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
   app [116, 0, 0, 0]
   xposed-module [17, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21143856 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 23033472 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21144548 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 20818454 bytes
   PENDING_DEVICE no device accessed during host checks
   ```

Next focus — install updated `com.melonhu.echovault` `arm64-v8a` APK / Magisk module on device once ADB reconnects and verify live LSPosed 102 `getScope()` + Qwen 3B daily digest on device.

### Icon Refresh, MD3 Memo Disguise, About & Licenses, Magisk Module Export & Background-Safe Manual AI · 2026-12-15

1. **Brand & Memo Adaptive Icons (`app/src/main/res/mipmap-*`, `drawable-nodpi/`, `AndroidManifest.xml`, `EchoInCallService.kt`, `EchoKeepAliveService.kt`, `RecordingStartPolicy.kt`)**:
   - Replaced all legacy launcher/notification icons with fresh adaptive icons from `/Users/huzongyao/Downloads/icons/` (`ic_launcher`, `ic_launcher_round`, `ic_app_logo`, `ic_qs_echostone`) and `/Users/huzongyao/Downloads/memo_icons/` (`ic_launcher_memo`, `ic_launcher_memo_round`).
2. **Real MD3 Expressive Memo Disguise Mode (`MemoDisguiseScreen.kt`, `MainActivity.kt`, `AppLockGate.kt`, `VaultSettings.kt`, `LauncherDisguiseManager.kt`, `strings.xml`)**:
   - Deleted all `"系统诊断"` disguise code/strings and `DecoyEmptyScreen`.
   - Built a real MD3 Expressive Memo app (`MemoNote`, `MemoStore` atomic JSON persistence, search, category/pin filters, checklists, editor with auto-save & delete confirmation, and smooth animations).
   - Long-pressing the bottom-right floating `+` button enters the main vault (with an upfront confirmation dialog explaining the entry point before enabling and immediately switching to Memo mode). Unsuppressed background stops re-hide back into Memo; duress wipe enters an empty Memo decoy (`decoyOnly = true`).
3. **About Page & Full Licenses (`LICENSE`, `app/src/main/assets/licenses/`, `AboutScreen.kt`, `SettingsHub.kt`)**:
   - Added repo-root Apache License 2.0 `LICENSE` plus complete third-party license texts (`sqlcipher-LICENSE.txt`, `mit-LICENSE.txt`, `apache-2.0.txt`, `bouncycastle-LICENSE.txt`, `libfvad-LICENSE.txt`, `llama-LICENSE.txt`, `opus-COPYING.txt`).
   - Replaced bottom Settings version blurb with `"关于应用"` (`SettingsRoute.ABOUT`) showing app logo, version `v0.4.0-v4 (4)`, GitHub repository (`https://github.com/nanguaguag/EchoStone`), Telegram group (`t.me/EchoStone`), Apache-2.0 license viewer, and all 14 third-party dependency licenses.
4. **Magisk/KSU Module Export to Downloads (`app/build.gradle.kts`, `MagiskModuleExporter.kt`, `ReadinessChecklist.kt`)**:
   - Added `syncMagiskTemplateAssets` Gradle task syncing `magisk-module/` templates into generated APK assets (`assets/magisk_template/`).
   - Fixed Settings → 系统与诊断 → `"系统安装与特权授权"` (`SetupTarget.MODULE`): when unready, shows `"下载模块"` and exports a flashable `EchoStone-magisk-<versionName>.zip` (with the running APK bundled at `system/priv-app/EchoVault/EchoVault.apk`) into public `Downloads` via `MediaStore.Downloads`.
5. **Persistent Home AI Status Pill & Background-Safe Manual AI (`IAiInference.aidl`, `AiBatchPolicy.kt`, `LocalLlmEngine.kt`, `AiInferenceService.kt`, `SenseVoiceAsrEngine.kt`, `DailyDigestWorker.kt`, `SqlcipherSegmentStore.kt`, `ManualAiBatchService.kt`, `TimelineViewModel.kt`, `MemoryScreen.kt`, `DuressWipeManager.kt`, `EchoVaultApp.kt`)**:
   - Replaced `xxx/xxx` pill text with a persistent circular progress indicator + concise status text (`正在离线转录` / `后台处理中` / `待离线处理` / `离线已暂停` / `离线已完成`) that remains visible after completion.
   - Tapping opens a lightweight `AiPipelineStatusSheet` showing per-model progress (`SenseVoice`, `CAM++`, `CED`, `BGE`, `Qwen 3B`) with manual start/pause (all or per-stage).
   - Manual start launches `ManualAiBatchService` (`foregroundServiceType="dataSync"`) so processing continues cleanly when the app goes to background while honoring thermal (`< SEVERE`), `!lowMemory`, and `>= 7.5 GB RAM` (Qwen 3B) protections.
6. **Verification (`bash scripts/verify_v4_device.sh`, `task-271`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.14 sec (ECHOVAULT_HAS_OPUS=1)
   app [113, 0, 0, 0]
   xposed-module [17, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 21011275 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS x86_64 22826319 bytes, 8 libraries, signature, identity, ZIP and Xposed (EchoDebug)
   PASS arm64-v8a 21011615 bytes, 8 libraries, signature, identity, ZIP and Xposed (com.melonhu.echovault)
   PASS module 20682882 bytes
   PENDING_DEVICE no device accessed during host checks
   ```

Next focus — install the verified production `com.melonhu.echovault` `arm64-v8a` APK onto connected device `192.168.31.180:5554` and confirm install/launch.

### 30MB Cap, Nav/Transition Polish, Favorite Filter, Speaker Clustering & Enrollment, LSPosed Readiness, and Subpage Refactors · 2026-12-15

1. **APK Size Budget Raised (`20 MB` → `30 MB`)**: Updated `docs/DECISIONS.md`, `docs/ROADMAP.md`, `docs/UI_REDESIGN_PLAN.md`, `docs/AUDIT_V4_WHITEBOX.md`, `docs/V3_DEVICE_VERIFICATION.md`, `workorders/README.md`, `workorders/V*.md`, `.agents/skills/echovault-m3-redesign/SKILL.md`, plus build/audit gates (`app/build.gradle.kts`, `scripts/verify_v2_apks.py`) to `30_000_000` bytes.
2. **Settings Pop Flicker Fix (`MemoryScreen.kt`, `SettingsHub.kt`)**: Removed conditional `showNavBar` toggling from the root `Scaffold` (which snapped `NavigationBar` back in on frame 1 of pop, jumping bottom padding by ~80 dp). Lifted `SettingsSubpage`, `SceneRulesSubpage`, `DeveloperDiagnosticsSubpage`, `ExobrainRagSubpage`, `ConversationView`, and `EvidenceSubpage` into an outer `AnimatedContent` overlay stack (`slideFadeSpec`, `SizeTransform(clip = true)`) above the steady root `Scaffold`.
3. **Player & Filter UI (`MemoryScreen.kt`, `TimelineViewModel.kt`, `SqlcipherSegmentStore.kt`)**: Switched top-right unpinned star to hollow `Icons.Outlined.StarBorder` (filled `Icons.Rounded.Star` when pinned), replaced bottom `"播放"/"暂停"` text button with 52 dp `FilledIconButton` (`Icons.Rounded.PlayArrow` / `Icons.Rounded.Pause`), and added `SearchFilters.pinnedOnly` + `"仅看收藏"` `FilterChip`.
4. **Speaker Clustering & Voiceprint Enrollment (`SpeakerDiarization.kt`, `AiInferenceService.kt`, `SenseVoiceAsrEngine.kt`, `NightlyAiBatchWorker.kt`, `TranscriptStore.kt`, `TimelineViewModel.kt`, `MemoryScreen.kt`)**:
   - Tuned CAM++ cosine thresholds (`0.72 → 0.58` enrolled, `0.65 → 0.50` segment-local clusters matching `sherpa-onnx` default), added running-centroid updates in `SpeakerClusters`, and added `trimSilenceForEmbedding()` (20 ms RMS compaction with quiet-speech fallback) so pauses stop fracturing one speaker into A/B/C/D/E.
   - Upgraded voiceprint enrollment to support choosing a specific turn `[startMs, endMs]` (or default `0–4 s`), immediate foreground extraction when eligible (with charging-queue fallback preserving `"enroll_windows"`), in-place `relabel=true` speaker re-attribution (plus `"用最新声纹重新识别说话人"` menu item), and clearer left/right copy (`"本人 · ..."` right vs `"已授权 · ..."` left). Synced `docs/INTERFACES.md`.
5. **LSPosed Readiness Self-Verification (`IpcBridgeClient.kt`, `RuntimeRegistry.kt`, `EchoBridgeProvider.kt`, `GuardianControlService.kt`, `GuardianControlClient.kt`, `DiagnosticsViewModel.kt`, `ReadinessChecklist.kt`, `DeveloperDiagnosticsSheet.kt`)**:
   - Re-sends `onHookHeartbeat` once per newly acquired `ISystemBridge` binder in `IpcBridgeClient.refreshSystemPolicy()` so `LSPosed · 系统框架` recovers automatically after APK updates or `:guardian` restarts without rebooting.
   - Added separate `systemUiHook` (recorded when verified system-signed `com.android.systemui` calls `query_stealth_state`) and `voipHook` (recorded when verified whitelisted VoIP apps call `acquire_voip_sink`) runtime signals so `LSPosed · 系统界面` and `VoIP · 通话作用域` turn `"已就绪"` once actually reported.
6. **Sound Map Onboarding & Bottom Sheet Audit (`SceneSettings.kt`, `SoundMapScreen.kt`, `EvidenceActions.kt`, `ExobrainRagSheet.kt`, `DeveloperDiagnosticsSheet.kt`, `Briefing.kt`)**:
   - Redirected Sound Map `"前往开启"` straight to `SceneRulesSubpage(focusSoundMap = true)` with highlighted `"声音地图与位置授权"` card and live foreground/background location badges.
   - Promoted 6 heavy/long sheets (`SceneSettings`, `Evidence`, `DeveloperDiagnostics`, `ExobrainRag`, `DigestDetail`, `Classroom`) to full-screen push subpages with `TopAppBar` + `BackHandler`; kept 4 compact sheets (`GuardianQuickControlSheet`, `TimelineFilterSheet`, `SoundMapScreen`, `showConditionsSheet`).
7. **Verification (`bash scripts/verify_v4_device.sh`, `task-151`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.10 sec (ECHOVAULT_HAS_OPUS=1)
   app [113, 0, 0, 0]
   xposed-module [17, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 20268074 bytes, 8 libraries, signature, identity, ZIP and Xposed
   PASS x86_64 22083114 bytes, 8 libraries, signature, identity, ZIP and Xposed
   PASS arm64-v8a 20267974 bytes, 8 libraries, signature, identity, ZIP and Xposed
   PASS module 19969612 bytes
   PENDING_DEVICE no device accessed during host checks
   ```

Next focus — install updated `arm64-v8a` APK / Magisk module on device (when user approves) to verify pop animation smoothness, Sound Map flow, LSPosed scope reporting, and Dario clip clustering/relabeling on device.

### DSP Onset/LSTM Tuning, SenseVoice Valley Chunking, BT Mic Pill, Colored Speaker Avatars, Global Transitions & Orphan Index Cleanup · 2026-12-15

1. **Pre-Silero Audio Cleanup (`192.168.31.180:5554`)**:
   - Deleted all `2,112` encrypted segments recorded before `silero_vad.onnx` (`2026-12-14 00:41:39 +0800`): `2026-12-11` (`26`), `2026-12-12` (`959`), `2026-12-13` (`1,127`). Only `2026-12-14` (`393` files) remains on disk.
   - Added `SqlcipherSegmentStore.pruneMissingLocalSegments(audioRoot)` (respects `cold_archive_key IS NULL` and `evicted=0`, cascades + runs `TranscriptStore.PRUNE`) and wired `"清理缺失录音索引"` in `SettingsHub` (`系统与诊断`) so the user can drop matching encrypted SQLCipher rows without orphan entries.
2. **Native DSP Onset & Silero LSTM Preservation (`audio_pipeline.hpp` / `audio_pipeline.cpp`)**:
   - Added `onset_confirm_ms = 200` (10 consecutive candidate frames for ambient/BT; `call`/`voip` bypass delay so first syllables are never lost; unconfirmed onset frames stay in `ring_buffer_` so pre-roll flushes without duplication).
   - Added `vad_reset_after_ms = 500` so brief `< 500 ms` `-42 dBFS` energy dips no longer reset Silero's LSTM context; sustained silence (`>= 500 ms`) and closing an active segment still reset cleanly.
   - Fixed `close_active_segment()` so it only clears onset/silence counters when closing an active recording.
   - Benchmarked on `dario_16k.pcm`: segments dropped from `13` → `7` (`min_seg=1240ms`). Added `test_ambient_onset_confirmation_and_call_bypass` and updated `test_rejected_vad_does_not_open_hangover` in `dsp_pipeline_tests.cpp`.
3. **Tail Word Loss Fix (`SpeechChunker` in `AiInferenceService.kt`)**:
   - Root cause: `SpeakerDiarization.windowSeconds = 4` hard-sliced audio every `4.0 s` mid-word with zero trailing padding.
   - Added `SpeechChunker`: splits within `4–10 s` (with `cam++`) or `12–20 s` (without `cam++`) at the midpoint of a `200 ms` low-RMS pause (`<= 0.015f`), falling back to the lowest-RMS `40 ms` valley in the last `3 s`; appends `400 ms` (`6400` samples) trailing zero-padding for SenseVoice decoding only (leaving speaker identification and utterance timestamps exact). Added unit test `speechChunkerSplitsAtPauseAndPadsTail` in `UiDesignSystemTest`.
4. **Bluetooth vs Built-in Mic Pill & Echo Home Top-Left Layout**:
   - Propagated `ambientSourceTag` (`"bt"` / `"amb"`) from `EchoKeepAliveService` → `EchoRuntimeCoordinator` → `GuardianControlService` → `GuardianSnapshot` → `DiagnosticsUiState`.
   - `guardianPillStatus` now reports `"正在聆听 · 蓝牙麦"` vs `"正在聆听 · 机身麦"`. Verified live on device (`正在聆听 · 蓝牙麦` with A2DP connected).
   - Removed the `"回响"` title on `EchoHome`, moved `LiveGuardianPill` to the top-left, and kept the cancellable `"正在离线转录 X/Y"` pill on the top-right. Updated empty-state hint copy.
5. **Colored Speaker Identifier Avatars (`MemoryScreen.kt`)**:
   - Added `speakerAvatarGlyph` / `speakerColorIndex` / `SpeakerAvatar`: `"说话人 A"` displays `"A"` (not `"说"`), `"说话人 12"` → `"12"`, `"本人 · 张三"` → `"张"`, `"已授权 · 李四"` → `"李"`, unknown → `"?"`, with an 8-hue Light/Dark adaptive palette (guaranteed distinct indices for `A`–`H`). Added `speakerAvatarUsesIdentifierGlyphAndDistinctColors` in `UiDesignSystemTest`.
6. **Global Page Transitions & APK Size Headroom**:
   - Added shared `slideFadeSpec(forward)` (`ContentTransform` with subtle horizontal slide + fade + `SizeTransform(clip = false)`).
   - Wired across `MainActivity` (root onboarding ↔ main + `LockOverlay` instant enter / `fadeOut(180)` exit), `MemoryScreen` (3-tab switch + Timeline ↔ Conversation push/pop), `SettingsHub` (`ROOT` ↔ subpages), and `OnboardingFlow` steps.
   - Aligned `echovault_dsp` and `echovault_jni` in `native-audio-engine/CMakeLists.txt` with `-Os -ffunction-sections -fdata-sections` and `-Wl,--exclude-libs,ALL -Wl,--gc-sections` (matching `echovault_search` / `echovault_llm`), bringing `x86_64` APK down from `20,015,246 B` to `19,957,902 B` (**~42.1 KB headroom**).
7. **Verification (`bash scripts/verify_v4_device.sh`, `task-1134`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.09 sec (ECHOVAULT_HAS_OPUS=1)
   app [111, 0, 0, 0]
   xposed-module [17, 0, 0, 0]
   PASS Xposed runtime
   PASS arm64-v8a 18610342 bytes, 8 libraries, signature, identity, ZIP and Xposed
   PASS x86_64 19957902 bytes, 8 libraries, signature, identity, ZIP and Xposed
   PASS module 18343970 bytes
   PENDING_DEVICE no device accessed during host checks
   ```
   Installed `arm64-v8a` `EchoVault.apk` (`Success`) on `192.168.31.180:5554`; verified top-left `"正在聆听 · 蓝牙麦"`, removed `"回响"` title, and live `FLAG_SECURE` (`screencap` 0 B).

Next focus — user to tap `设置 → 系统与诊断 → 清理缺失录音索引` once on device to remove the remaining `2,112` encrypted SQLCipher index rows, and optionally re-import/re-transcribe the Dario interview to verify `SpeechChunker` tail-word preservation.

### Echo Home Top-Right Status Pills, Silero VAD Diagnosis & Live Device ASR Verification · 2026-12-14

1. **Echo Home Top-Right Header ([MemoryScreen.kt](../app/src/main/kotlin/com/melonhu/echovault/ui/MemoryScreen.kt))**: Moved `LiveGuardianPill` (compact `CircleShape`, tapping opens `GuardianQuickControlSheet`) and the cancellable `foregroundAsr` progress pill (`正在离线转录 X/Y` + close icon) to the top-right column beside the `"回响"` title; updated empty-state hint copy.
2. **Host Verification (`bash scripts/verify_v4_device.sh`, `task-833`)**:
   ```text
   1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
   PASS Xposed runtime
   PASS arm64-v8a 18647206 bytes, 8 libraries, signature, identity, ZIP and Xposed
   PASS x86_64 19994766 bytes, 8 libraries, signature, identity, ZIP and Xposed
   PASS module 18378618 bytes
   PENDING_DEVICE no device accessed during host checks
   ```
   *(Headroom: `x86_64` APK shrunk 4,096 B vs `03f5b16`, ~5.2 KB under 20 MB.)*
3. **Silero VAD & Short-Segment Diagnosis (`192.168.31.180:5554`)**:
   - `silero_vad.onnx` IS present (`2204103` B, `2026-12-14 00:41`, SHA-256 `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31`).
   - Host C++ `SileroVadDetector` benchmark: speech (`dario_16k.pcm`) `2356/4128` frames (`57.1%`, `max_p=1.000`); silence/white noise (`-32 dB`)/440 Hz tone/clicks/pink noise all `0.0%` (`max_p <= 0.147`).
   - Root causes of excess empty/short clips (`2,502` pre-import: `2026-12-11` 26, `2026-12-12` 959, `2026-12-13` 1127, `2026-12-14` 390; `393` after importing 3 test clips): (a) Dec 11–13 clips predate `silero_vad.onnx`; (b) Dec 14 before `AUDIT-B2` leaked energy-gate hangover; (c) `audio_pipeline.cpp` opens segments on a single candidate frame with no onset confirmation and calls `ring_buffer_.clear()` on open, creating `00:01`–`00:02` blips; (d) `if (!metrics.speech_candidate && vad_) vad_->reset()` drops speech frames across brief `-42 dBFS` dips (`1616/4128` `39.1%` vs `3002/4128` `72.7%` energy-ok).
   - Existing `.opus.enc` files use `EVC\x01` Keystore sealing, so raw waveforms cannot be decrypted off-device via adb shell.
4. **Live Device Install & End-to-End SenseVoice Test (`192.168.31.180:5554`)**:
   - Installed `arm64-v8a` `EchoVault.apk` (`versionCode=4`, `Success`). Confirmed top-right pills render cleanly and foreground ASR runs continuously beyond 32 items (`5/2005` → `101/2005`, then `6/1898` after relaunch) with **zero** `:ai` crashes after `22:15:02` (confirming `03f5b16` fixed `ced.int8.onnx` `SIGABRT`).
   - Sliced `/Users/huzongyao/Downloads/dario访谈.mp4` into 3 16 kHz mono Ogg Opus clips (`30.0s`, `30.0s`, `22.6s`), staged into `.capture-bt/` (Bluetooth A2DP device connected → `plan.tag == "bt"`) with MLS label `u:object_r:privapp_data_file:s0:c512,c768`, sealed into `2026-12-14/152{133,203,233}_000_amb_900{1,2,3}.opus.enc` (`+88 B` `EVC\x01` overhead each), and verified all 3 transitioned `待转录` → `已转写` cleanly via live SenseVoice on device.

Next focus — await user confirmation on whether to tune `audio_pipeline.cpp` (onset confirmation + avoiding Silero LSTM resets on brief energy dips) and fix `guardianPillStatus` to distinguish Bluetooth mic (`bt`) from built-in mic (`amb`).

### Fix `:ai` CED Short-Window `SIGABRT` & Foreground ASR 32-Item Cap · 2026-12-14

1. **Root Cause (Live ADB `192.168.31.180:5554`)**: While plugged in (`AC powered: true`, `Thermal Status: 0`), `NightlyAiBatchWorker` ran `AudioHealthTagger` (`ced.int8.onnx`) on the shared `:ai` process and repeatedly crashed it with `SIGABRT` (`Ort::Exception` in `/patch_embed/proj/Conv`: `Invalid input shape: {64,9}`) on trailing audio windows shorter than 16 Mel frames. When `:ai` died, foreground ASR received `IOException("ASR unavailable")` and aborted immediately at `1/32`.
2. **Fixes**:
   - `AudioHealthTagger`: Added `AcousticCounts.MIN_CED_SAMPLES = 16000` (1.0 s) and `shouldRunCedTagging()`; short trailing windows still compute SPL dose and KWS without invoking CED `Conv`.
   - `NightlyAiBatchWorker`: Added `blockedHealthUuids` to isolate non-corrupt health failures and prevent 16-pass crash/retry loops.
   - `SqlcipherSegmentStore` / `TimelineViewModel`: Added `pendingAsrCount()` for the true total, `pendingAsr(newestFirst = false)`, batched foreground ASR loop processing all pending segments newest-first, and tolerated up to 2 transient `:ai` restarts (`consecutiveFailures >= 3` breaks cleanly).
   - Added `cedSkipsShortTrailingWindowsToPreventNativeShapeAbort` in `HealthRadarAndKwsTest`.

```text
1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.09 sec (ECHOVAULT_HAS_OPUS=1)
app [109, 0, 0, 0]
xposed-module [17, 0, 0, 0]
PASS Xposed runtime
PASS arm64-v8a 18647206 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19998862 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18380004 bytes
PENDING_DEVICE no device accessed during host checks
```

Next focus — optional user confirmation to install updated `arm64-v8a` APK / Magisk module on `192.168.31.180:5554` and verify zero `:ai` crashes plus continuous foreground ASR beyond 32 items. *(Note: `x86_64` APK has ~1.1 KB headroom under 20 MB.)*

### EchoStone Rebrand, Configurable Charging/Foreground ASR & UX Polish (`ADR-024`) · 2026-12-14

1. **ADB Diagnosis (External Mic Backoff)**: Confirmed on `192.168.31.180:5554` that `dumpsys audio` had `MODE_NORMAL` and zero active recorders (`com.miui.voiceassist` ended at `19:36:00`), while `com.melonhu.echovault` was still running the pre-Batch-B1 APK (`lastUpdateTime=2026-12-14 16:13:43`, `:guardian` pid `3296` alive since `16:20:03`). After `src:MIC` (`session:129`, Classroom live captions) ended at `16:24:03`, `classroomMicActive = true` remained latched because that older build lacked `IBinder` leases and `NonCancellable` cleanup (already fixed in `AUDIT-B1`).
2. **Configurable Local Transcription Policy (`ADR-024`)**: Added `TranscriptionSettings` & `TranscriptionPrefs` (`AiBatchPolicy.kt`) with UI controls in `SettingsHub` (`AI 模型与同步 → 转录与运行策略`): charging-triggered local batch without 02:00 delay or Wi-Fi gate (`transcribeOnCharging`, default `true`), configurable `requireScreenOffWhenCharging` (default `false`), and cancellable app-open foreground auto-ASR (`autoTranscribeOnOpen`, default `true`, preset battery threshold `10%/20%/30%/50%`, default `20%`, thermal `< SEVERE`, `!lowMemory`). `ColdArchiveWorker` / `syncCold` keep `AiBatchPolicy.eligibleStrict` (`charging + screen off + unmetered Wi-Fi + thermal < SEVERE`); `LlmPolicy.eligible` keeps `charging + screen off + thermal < SEVERE + >= 7.5 GB RAM` (no Wi-Fi required). Wired `ForegroundAsrProgress` cancel banner into `MemoryScreen` and `cancelForeground(reqId)` via `options` in `AiInferenceService` / `SenseVoiceAsrEngine`.
3. **Copy & Silero Guidance**: Renamed `"amb"` display label from `"环境音"` → `"现场"` (`"正在聆听 · 现场麦"`), added `待转录` / `已转写` / `无文字` status badges on timeline cards, and surfaced `silero_vad.onnx` (2.2 MB) install prompts in `DebugConsoleScreen` and `OnboardingFlow`.
4. **Rebrand (`回响之石` / `EchoStone`)**: Updated `app_name` (production `"回响之石"`, debug `"EchoDebug"`), `OnboardingFlow`, `AppLockGate`, `DebugConsoleScreen`, `ReadinessChecklist`, `EvidenceAnchorManager`, `DailyDigestWorker` (`PRODID`), `MarkdownVaultSync` (exports `EchoStone`, reads legacy `EchoVault` notes cleanly), `xposed-module` description, `magisk-module` `module.prop`/`customize.sh`, `scripts/verify_v2_apks.py`, and living doc headers (`AGENTS.md`, `docs/*`, `workorders/README.md`, `初步系统架构与功能设计文档.md`). Preserved stable internal IDs (`com.melonhu.echovault`, `EchoVault.Cold.v1`, `libechovault_*.so`, `/system/priv-app/EchoVault`).
5. **Size Headroom**: Excluded 80 unused `/META-INF/*.version` files in `app/build.gradle.kts` to stay under the 20 MB `x86_64` APK cap.

```text
1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
app [108, 0, 0, 0]
xposed-module [17, 0, 0, 0]
PASS Xposed runtime
PASS arm64-v8a 18643110 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19990670 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18374885 bytes
PENDING_DEVICE no device accessed during host checks
```

Next focus — optional user confirmation to install the updated `arm64-v8a` APK / Magisk module on `192.168.31.180:5554` to clear the stale pre-B1 `classroomMicActive` latch and verify EchoStone rebrand + foreground auto-ASR on device.

### White-Box Audit Batch C (`AUDIT-C` P2/P3 `DONE` — All Audit Batches Closed) · 2026-12-14

Completed Batch C (`C-1`–`C-5`) from [AUDIT_V4_WHITEBOX.md](AUDIT_V4_WHITEBOX.md), closing all white-box audit batches (`A`, `B1`, `B2`, `B3`, `C`): expanded full todo list in `Briefing` with shared rollback helper, preserved `completed=1` in `DigestStore.save()`, excluded sleep/empty utterances from `utterancesForCoaching`, added `deleteClassroomNote`, decoupled `CommunicationCoach` from Qwen 3B (`NightlyAiBatchWorker` calls `DailyDigestWorker.analyzeCoaching`), added `WHERE (flags & 4)=0` to `daily_health_metrics`, checked `executeUpdateDelete()==1` and cleared `enrollment_queue` in `SpeakerProfileStore`, isolated corrupt `.meta` sidecars in `RecentAudioShredder`, pushed RAG time range into SQL (`SqlcipherSegmentStore.timeline`), decoupled `AiInferenceService.embedQuery` from the 7.5 GB RAM gate (while keeping `generateForeground` gated), preserved `ExobrainRagSheet` input on failure, fixed `OnboardingFlow`/`MainActivity` rotation/snapshot sync/skip-safe `dashcam`/chained `tokens → sense` download/auto-permission gate, locked `ColdConfig.region` with EOF check, fixed `MarkdownVaultSync` escaping (`!\[`, `---`, preserving `-`/`.`/`#`) and `.md.md` lookup, broadened `magisk-module/service.sh` component/XML matching, hardened `BluetoothMicRouter`/`PlaceSampler`/`AndroidMicCaptureSource`/`NativeCaptureSink`/`EchoKeepAliveService`/`SosActivity`/`SosCoordinator`/`SosShareProvider`, added PIN-clear & ≥10 MB model-delete confirmations, stealth Sound Map warning, `pid<=0` speaker switch disable, Tier 2 `isEscrowed()` label, classroom note deletion, and removed dead code (`EvidenceActions`, `SceneSettings`, `Panel`, `shouldNeverSuppressNotification`; `NoOpFuturePorts` kept per V2/V3 port red line).

```text
1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
app [107, 0, 0, 0]
xposed-module [17, 0, 0, 0]
PASS Xposed runtime
PASS arm64-v8a 18638606 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19990262 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18359809 bytes
PENDING_DEVICE no device accessed during host checks
```

Next focus — device install/smoke check (`PENDING_DEVICE` / `PENDING_PRIV_DEVICE`), plus optional visual polish review once unlocked device screenshots are available. *(Note: `x86_64` APK has ~9.7 KB headroom under 20 MB.)*

### White-Box Audit Batch B3 (`AUDIT-B3` P1 Xposed/VoIP `DONE`) · 2026-12-14

Completed Batch B3 (`B3-1`–`B3-3`) from [AUDIT_V4_WHITEBOX.md](AUDIT_V4_WHITEBOX.md): isolated `VoipCaptureReceiver` pipe lifetimes with `PipeSession`, failed closed when `linkToDeath` throws, added `PcmFrameAligner` carry preservation across partial reads, switched pipe reads to `Os.poll(50ms)` + `NativeCaptureSink.handlePendingShred()` to eliminate quiet-pipe shred timeouts and cross-thread FD closes; filtered `VoipAudioHook` to main/`:voip`/`:call`/`:video` processes, separated uplink/downlink `NonBlockingPcmRing` instances with `resampleAndMixToMono16k` on the worker, eliminated per-callback heap allocations (`offerShorts`/`offerByteBuffer`), snapshotted `ByteBuffer.position()` in `beforeHookedMethod`, tracked `WeakHashMap` active track/record sets, enforced frame-aligned drops and bounds checks, switched timers to `elapsedRealtime`, and rolled back/backed off failed `acquireAudioPipe`; hardened `IpcBridgeClient` (`DeadObjectException` single retry, unconditional policy polling, cache clearing on death/repeated failure, `startShortcuts` guard), `SystemServerHook`/`SystemUiPrivacyHook` (cached reflection, lazy filtered lists, main SystemUI process guard, `extractReason` precision, `appDiedLocked` PID-checked `guardianPid` reset, immutable collection guard, `emptyList()` return), and `AntiKillPolicy` (missing stop markers and non-guardian PID freeze allow).

```text
1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
app [107, 0, 0, 0]
xposed-module [18, 0, 0, 0]
PASS Xposed runtime
PASS arm64-v8a 18622222 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19969782 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18339712 bytes
```

Next focus — Batch C (`AUDIT-C`, P2/P3 polish, consistency, and dead-code cleanup).

### White-Box Audit Batch B2 (`AUDIT-B2` P1 Native/AI `DONE`) · 2026-12-14

Completed Batch B2 (`B2-1`–`B2-3`) from [AUDIT_V4_WHITEBOX.md](AUDIT_V4_WHITEBOX.md): added `failed_` guard and volatile memory zeroing in `OggOpusMuxer`, moved `SoftAgc` after gating (mono ambient only), decoupled `EnergyGate` hangover from Silero rejection and reset stateful VAD on non-candidate silence gaps, capped `"sos"` flashback duration, clamped `jni_bridge.cpp` privacy `pre_skip_48k` & frame bounds, hardened `llm.cpp` (`std::optional` failure signaling, `size+mtime` cache check, `<|im_start|>`/`<|im_end|>` special-token isolation, `int64_t` overflow check, `>1536` rejection, dynamic `piece`, UTF-8-safe truncation), added zero-norm/finite/`[0,2]` guards in `vec_distance.c`, switched `search.cpp` to retryable `dlopen` with `get_api()`/`inputs[i]`/`ExceptionCheck()`/rank/`token_type_ids` checks, decoupled `NightlyAiBatchWorker` stages with `blockedAsrIds`, isolated `models.verified()` errors, rethrew `CancellationException`, and preserved `Result.retry()` on interruption/failure, guarded `AiInferenceService.abortInference()` for active foreground calls & synchronized async `onTrimMemory()` release + `LinkageError` catch in `transcribe()`, and excluded unused `kotlin.kotlin_builtins` + androidx `LICENSE.txt` (~26.8 KB saved).

```text
1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
app [106, 0, 0, 0]
xposed-module [15, 0, 0, 0]
PASS Xposed runtime
PASS arm64-v8a 18609934 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19957494 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18329139 bytes
```

Next focus — Batch B3 (`AUDIT-B3`, Xposed & `VoipCaptureReceiver` P1 fixes).

### White-Box Audit Batch B1 (`AUDIT-B1` P1 App/UI `DONE`) · 2026-12-14

Completed Batch B1 (`B1-1`–`B1-7`) from [AUDIT_V4_WHITEBOX.md](AUDIT_V4_WHITEBOX.md): fixed custom KWS encoding & live reload + IPC-first sync (`KwsTriggerDetector`, `AudioHealthTagger`, `EchoKeepAliveService`, `NativeCaptureSink`, `GuardianControlService`, `TimelineViewModel`), added `IBinder`-leased `acquireClassroomMic`/`releaseClassroomMic` + `NonCancellable` cleanup + nonzero `requestId` in `Classroom`, surfaced swallowed errors across `EchoHome`, `DebugConsoleScreen`, `VaultSettings` (`gate.message`), and `Briefing` (todo rollback), distinguished disconnected Wi-Fi from unreadable SSID in `SceneAutomationEngine` (fail-closed default preserved), fixed `EncryptedOpusPlayer` `getMinBufferSize`/`STATE_INITIALIZED`/unsigned head/`ensureActive`, added `org.telegram.messenger.web` + immediate revocation to `VoipHookPanel`/`VoipCaptureReceiver`, hardened RFC 3161 EKU/KeyUsage/Content-Type/no-overwrite in `EvidenceAnchorManager`/`SqlcipherSegmentStore`, pinned `silero_vad.onnx` to verified commit `57053ec6ef95ab4704d380e3ff5b98c2f093586c`, and switched `TimelineViewModel` downloads to per-payload job/pause tracking.

```text
1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
app [106, 0, 0, 0]
xposed-module [15, 0, 0, 0]
PASS Xposed runtime
PASS arm64-v8a 18647470 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19995030 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18347136 bytes
```

Next focus — Batch B2 (`AUDIT-B2`, Native/AI P1 fixes). *(Note: `x86_64` APK has ~4.9 KB headroom under 20 MB; monitor/reclaim unused resources alongside B2–C.)*

### White-Box Audit Batch A (`AUDIT-A` P0 `DONE`) · 2026-12-14

Completed Batch A (`A-1`–`A-4`) from [AUDIT_V4_WHITEBOX.md](AUDIT_V4_WHITEBOX.md): aligned `RetentionCleanerScheduler.UNIQUE_WORK_NAME` (`"echovault-retention"`) and hardened `DuressWipeManager` / `GuardianControlService` (stop `:ai`, `EchoInCallService`, `VoipCaptureReceiver`, reset `SosCoordinator`/`SosShareProvider`, crypto-erase Keystore & keys/DB before bulk audio wipe, clear DE/CE sensitive files/prefs/SAF grants, report incomplete cleanup on locked `DE_STAGING`); hardened `SystemServerHook`/`SystemUiPrivacyHook` reflection boundaries (catch non-VM `Throwable`, `findClassIfExists`); cleared unpolled `completed_` FIFO & `RamFlashbackRing::packets_` on `shred_recent_and_reset()`, switched `recoverReplacement` to `RecentAudioShredder.wipe()`, caught `AEADBadTagException`, and cleared old transcripts/FTS/embeddings/health/coach rows on `commitPrivacy()` (synced `docs/ARCHITECTURE.md`); added 5s TTL `StopLockSuppressor` + fail-closed lock read in `AppLockGate`.

```text
1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.08 sec (ECHOVAULT_HAS_OPUS=1)
app [105, 0, 0, 0]
xposed-module [15, 0, 0, 0]
PASS Xposed runtime
PASS arm64-v8a 18639278 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19986838 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18340404 bytes
```

Next focus — Batch B1 (`AUDIT-B1`, App/UI P1 fixes).

### Product UX/IA Overhaul (`IA-01` – `IA-05` ALL `DONE`) · 2026-12-14

Re-architected EchoVault from the legacy 5-tab console into a calm, high-signal **3-Tab Material 3 Expressive** product (`回响` · `洞察` · `设置`) with strict single-authority entry points, de-jargonized Chinese copy (`?` help dialogs for technical details), and a skippable 5-step first-run Onboarding flow while keeping 100% real V1–V4 backend wiring:

1. **IA-01 (`MemoryScreen.kt`, `ExobrainRagSheet.kt`, `SoundMapScreen.kt`, `EvidenceActions.kt`, `strings.xml`)**: Replaced 5 tabs with 3 tabs (`回响` / `洞察` / `设置`); rebuilt Echo Home around 3 clean blocks (breathing `LiveGuardianPill` + `GuardianQuickControlSheet` for quick pause/RAM-save/15m-shred/SOS, Search bar + 3 disciplined pills `问回响`/`地点`/`筛选`, and lean timeline cards with ≤3 core badges); moved full `SegmentRecord` flags/context into collapsible `Conversation` detail header and `•••` overflow menu (`登记授权声纹`, `时间戳存证`, `抹除近 15 分钟`).
2. **IA-02 (`Briefing.kt`)**: Rebuilt `洞察` around 3 calm blocks (Daily Digest summary + checkable todos + full-digest export Sheet & `?` generation-conditions Sheet, compact Classroom Live Notes launcher card opening immersive `Classroom` Sheet, and condensed Acoustic & Coaching Health overview card navigating to the dedicated `HealthAndCoachingSubpage` with full 7/14-day charts & coaching list).
3. **IA-03 (`SettingsHub.kt`, `DebugConsoleScreen.kt`, `VaultSettings.kt`, `SceneSettings.kt`, `VaultComponents.kt`)**: Consolidated all low-frequency settings into a 4-group `设置` directory (`采集与场景` / `安全与隐私` / `AI 模型与同步` / `系统与诊断`) with back-navigable secondary subpages, `?` `HelpInfoButton` dialogs replacing inline jargon, single-authority SOS/Scene/AppLock/Refresh rules, and `V4UiStateTest.consoleUsesStateOnly` strictly preserved.
4. **IA-04 (`OnboardingFlow.kt`, `MainActivity.kt`)**: Added persistent (`onboarding_prefs` on `Dispatchers.IO`), skippable, re-enterable 5-step first-run Onboarding (Welcome → Permissions with live checkmarks → 24h vs RAM-30m mode + speaker anti-pollution → Adaptive Root/LSPosed check hidden for non-Root users + SenseVoice download → Ready summary); bypassed automatically on `GuardianArmActivity` (`armOnLaunch = true`).
5. **IA-05 (`app/build.gradle.kts`, `UiDesignSystemTest.kt`)**: Reclaimed ~45 KB unused BouncyCastle `CertPathReviewerMessages*.properties` and Kotlin `.kotlin_builtins` metadata; verified full `verify_v4_device.sh` suite, both ABIs `< 20 MB`, and real-device launch on `192.168.31.180:5554`.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
bash scripts/verify_v4_device.sh
./gradlew :app:assembleDebug --no-daemon && python3 scripts/verify_v2_apks.py
adb -s 192.168.31.180:5554 install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```
```text
1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.07 sec
app [104, 0, 0, 0]
xposed-module [14, 0, 0, 0]
lintDebug: 0 errors
PASS Xposed runtime
PASS arm64-v8a 18635182 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19982742 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18334659 bytes (EchoVault-magisk-0.4.0-v4.zip)
```

Next focus — joint visual polish pass once user shares Light/Dark screenshots from the phone (because `FLAG_SECURE` intentionally blocks `adb exec-out screencap -p`).

---

### Material 3 Expressive UI Redesign (`UI-01` – `UI-07` ALL `DONE`) · 2026-12-14

Completed full Material 3 Expressive (**Quiet Acoustic Vault**) UI redesign across `:app` (`UI-01` through `UI-07`) with 100% real backend wiring, full V1–V4 capability visibility, zero new heavy dependencies, and zero raw Unicode emoji badges:

1. **UI-01 (`Theme.kt`, `VaultComponents.kt`, `UiDesignSystemTest.kt`)**: Full M3 color hierarchy + `VaultSemanticColors` + 13-role `VaultTypography` + `tabular()` (`tnum`) + `VaultDimens` grid + shared `TonalSectionCard` / `StatusBadge` / `SettingSwitchRow` (inline blocker reason pills & `contentDescription` passthrough) / `InlineStatusBanner` / `KeyValueRow` / `EmptyStateCard` / `LegendDot`; removed all raw emojis (`🔥`, `💡`, `●`) with regression unit test.
2. **UI-02 (`MemoryScreen.kt`, `MainActivity.kt`, `SosActivity.kt`)**: Refined `NavigationBar`/`NavigationRail` with hairline divider & smooth `Crossfade`, error-styled 15m shred confirmation dialog, `LockOverlay` security card with keypad `Done` action, authentic `DecoyEmptyScreen`, and full M3 `SosActivity` review & 5x-power buffer configuration with inline `:guardian` running blocker & real append/save feedback.
3. **UI-03 (`MemoryScreen.kt`, `SceneSettings.kt`, `ExobrainRagSheet.kt`, `SoundMapScreen.kt`, `EvidenceActions.kt`)**: Live `SceneRules` summary badge on Timeline, inline 48dp semantic/literal toggle inside search field, pinned `"筛选"` chip opening complete `ModalBottomSheet` filter drawer, full `SegmentRecord` flags (`FLAG_PINNED`, `FLAG_INSPIRATION`, `FLAG_SLEEP`, `FLAG_RAM_FLASHBACK`, `FLAG_REDACTED`, `coldArchiveKey`) & capture context (`btDeviceName`, `peerDisplayRedacted`, `foregroundAppPkg`, `wifiSsid`/`cellId`) surfaced on cards & `Conversation` detail header, plus M3 `ModalBottomSheet` upgrades for RAG, Sound Map, Scene Settings, and RFC 3161 Evidence.
4. **UI-04 (`DebugConsoleScreen.kt`, `ReadinessChecklist.kt`, `DeveloperDiagnosticsSheet.kt`, `DiagnosticsViewModel.kt`)**: Pulsing `GuardianHeroCard` surfacing live 7-mode arbitration, Doze/background/LITTLE-core/exit health badges, and newly wired `DiagnosticsUiState.sosEnabled` state; inline prerequisite blockers on `preferHotword` & `dashcam`; separate high-risk shred card; Quick Settings tile hint; 3-state `ReadinessChecklist` with explicit per-item verification notes; and structured `DeveloperDiagnosticsSheet` (`V4UiStateTest.consoleUsesStateOnly` intact).
5. **UI-05 (`TimelineViewModel.kt`, `MemoryScreen.kt`, `app/build.gradle.kts`)**: Grouped all 14 `ModelManager.assets` into 7 AI capability modules with byte-accurate transfer progress; fixed `kwsPhrase` real-time highlight/persistence from `"kws"` prefs and `wifiOnlyDownload` persistence in `"model_prefs"`; excluded unused transitive `org/apache/commons/codec/language/bm/**` phonetic tables (~99 KB) to keep `x86_64` APK well under 20 MB.
6. **UI-06 (`Briefing.kt`, `Classroom.kt`, `BriefingSync.kt`, `HealthAnalyticsCharts.kt`)**: Added explicit top-bar refresh button + `PullToRefreshBox`, model/compute readiness badges (`Qwen`/`CED`/`LlmPolicy`), collapsible daily digest & Markdown/ICS export, framed live `Classroom` monitor, `BriefingSync` Obsidian/Calendar status cards, and redesigned rounded-bar & centered-heatmap `HealthAnalyticsCharts`.
7. **UI-07 (`VaultSettings.kt`)**: Structured 5 security zones (Physical Lock/Disguise/SOS/Argon2id Duress PIN with duplicate-PIN check, BIP-39 + Offline QR + Tier 2 Biometric Escrow, Remote S3/WebDAV Cold Backup with read-only lock on already-bound `ColdConfig.base` + HTTPS validation, `VoipHookPanel` with real `:guardian` IPC status & rollback on failure, and `VoiceSettings` CAM++ with inline blocker reasons & double-confirmation redaction dialog).

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
bash scripts/verify_v4_device.sh
adb -s 192.168.31.180:5554 install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```
```text
1/1 Test #1: echovault_dsp_host_tests ......... Passed 0.09 sec
app [103, 0, 0, 0]
xposed-module [14, 0, 0, 0]
lintDebug: 0 errors
PASS Xposed runtime
PASS arm64-v8a 18570837 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19918397 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18255871 bytes (EchoVault-magisk-0.4.0-v4.zip)
Device 192.168.31.180:5554: com.melonhu.echodebug installed & launched in Light/Dark modes (uiautomator verified; note FLAG_SECURE intentionally blocks shell screencap pixels per security contract)
```

Next focus — optional manual visual review on device (with screen unlocked) across all 5 tabs, Conversation detail, SOS, and App Lock overlay, or repackage production `EchoVault-magisk-0.4.0-v4.zip` when ready to flash `/system/priv-app`.

---

### V4 Audit, Bugfixes & `v0.4.0-v4` Install · 2026-12-14

Independent review of `V4-01`..`V4-07` found and fixed bugs before bumping version and updating the device:

1. **HuggingFace CDN redirect failure in `ModelDownloadManager`**: Live `HEAD`/`Range` checks showed HF LFS weights (`sense`, `qwen`, `bge`, `ced`) `302`-redirect to `us.gcp.cdn.hf.co`, which was missing from `hosts`; added `us.gcp.cdn.hf.co`, `eu.gcp.cdn.hf.co`, `cdn-lfs-eu-1.hf.co`, `cas-server.xethub.hf.co`, and `transfer.xethub.hf.co` plus unit tests in `WaveformAndDownloaderTest`.
2. **Stale download state & `.part` cleanup (`TimelineViewModel.models`)**: Deleting/importing a model asset now clears matching download transfer state (all KWS entries when removing KWS assets) and deletes leftover `.part` files.
3. **Waveform seek & progress edge cases (`MemoryScreen`)**: Disabled scrub gesture on zero-duration rows (`enabled = row.durationMs > 0L`), initialized drag `fraction` in `onDragStart` so tiny drags do not jump to `0`, and guarded zero-denominator progress with `coerceAtLeast(1L)`.
4. **Scene permission UX & App Lock (`SceneSettings`)**: Suppressed App Lock before launching location permission prompts (`gate?.suppressNextStopLock()`) and requested `ACCESS_BACKGROUND_LOCATION` once foreground location permissions are already granted.
5. **Defensive UI & wipe fixes (`ReadinessChecklist`, `ExobrainRagSheet`, `BriefingSync`, `CalendarTodoSync`, `DuressWipeManager`)**: Used non-null `LocalContext.current.packageName`, omitted trailing `" · "` when `ref.speaker` is blank, cleared stale `BriefingSync` status before re-prompting, defaulted nullable `CALENDAR_DISPLAY_NAME` to `"本地日历"`, and included `privacy.pending` in CE duress DB wipe targets.
6. **Version bump & verification**: Updated `versionCode = 4`, `versionName = "0.4.0-v4"` across `app/build.gradle.kts`, `magisk-module/module.prop`, and `scripts/verify_v4_device.sh`.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
bash -n scripts/verify_v4_device.sh
bash scripts/verify_v4_device.sh
python3 -c "import pathlib, scripts.verify_v2_apks as v; v.audit('x86_64', pathlib.Path('app/build/outputs/apk/debug/app-x86_64-debug.apk'), 'com.melonhu.echovault')"
bash scripts/verify_v4_device.sh --inspect 192.168.31.180:5554
```
```text
app [99, 0, 0, 0]
xposed-module [14, 0, 0, 0]
0 errors, 47 warnings
PASS Xposed runtime
PASS arm64-v8a 18543048 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19890608 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS EchoVault-magisk-0.4.0-v4.zip 18192953 bytes (SHA-256 0cf15c3927dc4958d112dfe9062eceae41b5ab8e87c5cd0158d0597b44e8fbe0)
PASS EchoVault.apk arm64-v8a 18543048 bytes (SHA-256 30ac620b30e3ef1c1fc4f4db2bd838f18e893c770c56cf85b0f16c6d21dc9872)
Device 192.168.31.180:5554: UPDATED_SYSTEM_APP versionCode=4 versionName=0.4.0-v4, KSU module staged in /data/adb/modules_update/echovault, verify_v4_device.sh --inspect PASS, :guardian capture/indexing (durationMs=5680 indexed=true) & MainActivity launch observed
```

`PENDING_DEVICE` / `PENDING_PRIV_DEVICE` — Core installation, `:guardian` capture/SQLCipher/indexing, and UI launch succeeded on `192.168.31.180:5554`; remaining V4 interactive workflows and post-reboot `/system/priv-app` + LSPosed hooks still require live acceptance per [V4 verification](V4_DEVICE_VERIFICATION.md).

Next focus — reboot `192.168.31.180:5554` to activate the staged `v0.4.0-v4` KSU module under `/system/priv-app` and run remaining `PENDING_DEVICE` / `PENDING_PRIV_DEVICE` checks.

### V4-07 · 2026-12-14

Guardian controls, setup checks and RAM flashback stay on the Console. Developer diagnostics
are in a separate modal. Sound Map selections scope timeline and RAG while retaining source
and speaker filters. See [V4 verification](V4_DEVICE_VERIFICATION.md) for outstanding checks.

Host checks passed. CTest 1/1, Magisk sh -n, both Gradle builds, debugRuntimeClasspath
(kotlin-stdlib 2.3.0 and annotations 13.0 only), every ELF LOAD 0x4000 and dexdump callbacks.
R8 Kotlin metadata warnings remain. JVM columns are tests, failures, errors, skipped.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
cmake -S native-audio-engine -B build-host -G Ninja
cmake --build build-host
ctest --test-dir build-host --output-on-failure --verbose
for f in magisk-module/*.sh; do sh -n "$f"; done
./gradlew :xposed-module:compileDebugKotlin :app:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip
```
```text
app [99, 0, 0, 0]
xposed-module [14, 0, 0, 0]
0 errors, 47 warnings
PASS Xposed runtime
PASS arm64-v8a 18543048 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19890608 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS arm64-v8a 18543048 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18190952 bytes
```

PENDING_DEVICE / PENDING_PRIV_DEVICE — Installed APK matched the previous V3 digest. Read-only observations recorded separately.

Ran `bash -n scripts/verify_v4_device.sh` and `bash scripts/verify_v4_device.sh` successfully.
With the same JDK, `./gradlew :app:dependencyInsight --configuration debugRuntimeClasspath --dependency androidx.compose.material3:material3 --no-daemon` resolved 1.4.0.
Ran `adb devices` and the harness with `--inspect` on the connected device. The installed
SHA-256 matched V3. No installation or settings changes. Production x86_64 audit passed separately.

Next focus — verify the V4 build identity on a designated privileged test device before live acceptance.

## Earlier handoffs

### V4-06 · 2026-12-13

Conversation uses 64 real RMS bins. The model screen supports manually started verified
downloads alongside browser/import. Apache Commons Compress 1.27.1 resolved from the version
catalog for the official KWS archive. The real upstream fixture was present for the JVM test.

Host checks passed. CTest 1/1, Magisk sh -n, both Gradle builds, debugRuntimeClasspath
(kotlin-stdlib 2.3.0 and annotations 13.0 only), every ELF LOAD 0x4000 and dexdump callbacks.
R8 Kotlin metadata warnings remain. JVM columns are tests, failures, errors, skipped.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
cmake -S native-audio-engine -B build-host -G Ninja
cmake --build build-host
ctest --test-dir build-host --output-on-failure --verbose
for f in magisk-module/*.sh; do sh -n "$f"; done
./gradlew :xposed-module:compileDebugKotlin :app:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip
```
```text
app [95, 0, 0, 0]
xposed-module [14, 0, 0, 0]
0 errors, 47 warnings
PASS arm64-v8a 18522568 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19870128 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS arm64-v8a 18522568 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18170877 bytes
```

PENDING_DEVICE / PENDING_PRIV_DEVICE — Real cold playback, network handoffs, Android TLS redirects and model downloads on device.

Next focus — V4-07.

### V4-05 · 2026-12-13

Briefing supports explicit local calendar selection, opt-in local SAF Markdown sync and
7/14-day M3 history. Initial x86_64 packaging failed at 20020706 bytes. Retain default, zh and en
resources to fit both ABIs. Other library translations fall back to defaults.

Host checks passed. CTest 1/1, Magisk sh -n, both Gradle builds, debugRuntimeClasspath
(kotlin-stdlib 2.3.0 and annotations 13.0 only), every ELF LOAD 0x4000 and dexdump callbacks.
R8 Kotlin metadata warnings remain. JVM columns are tests, failures, errors, skipped.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
cmake -S native-audio-engine -B build-host -G Ninja
cmake --build build-host
ctest --test-dir build-host --output-on-failure --verbose
for f in magisk-module/*.sh; do sh -n "$f"; done
./gradlew :xposed-module:compileDebugKotlin :app:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip
```
```text
app [91, 0, 0, 0]
xposed-module [14, 0, 0, 0]
0 errors, 45 warnings
PASS arm64-v8a 19920018 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19688930 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS arm64-v8a 19920166 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 19577492 bytes
```

PENDING_DEVICE / PENDING_PRIV_DEVICE — Calendar provider updates, SAF persistence and chart rendering.

Next focus — V4-06.

### V4-04 · 2026-12-13

Opt-in nightly CAM++ redaction uses four-second classification in :ai and a separate
single-owner Opus encoder with memory Ogg output on the batch worker. No plaintext temp audio.
Unrecognized windows become silence, including short unclassified tails. Overlapping voices can
be misclassified. Existing text and remote copies are unchanged.

Host checks passed. CTest 1/1, Magisk sh -n, both Gradle builds, debugRuntimeClasspath
(kotlin-stdlib 2.3.0 and annotations 13.0 only), every ELF LOAD 0x4000 and dexdump callbacks.
R8 Kotlin metadata warnings remain. JVM columns are tests, failures, errors, skipped.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
cmake -S native-audio-engine -B build-host -G Ninja
cmake --build build-host
ctest --test-dir build-host --output-on-failure --verbose
for f in magisk-module/*.sh; do sh -n "$f"; done
./gradlew :xposed-module:compileDebugKotlin :app:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip
```
```text
app [88, 0, 0, 0]
xposed-module [14, 0, 0, 0]
0 errors, 43 warnings
PASS arm64-v8a 18640378 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19987938 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS arm64-v8a 18640378 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18080978 bytes
```

PENDING_DEVICE / PENDING_PRIV_DEVICE — CAM++ mixed speech, physical power loss, SQLCipher and audio playback after replacement.

Next focus — V4-05.

### V4-03 · 2026-12-13

Exobrain retrieves lexical, vector and digest-linked utterances on IO and displays
ephemeral answers with audio links. Only the isolated inference process loads the LLM.

Host checks passed. CTest 1/1, Magisk sh -n, both Gradle builds, debugRuntimeClasspath
(kotlin-stdlib 2.3.0 and annotations 13.0 only), every ELF LOAD 0x4000 and dexdump callbacks.
R8 Kotlin metadata warnings remain. JVM columns are tests, failures, errors, skipped.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
cmake -S native-audio-engine -B build-host -G Ninja
cmake --build build-host
ctest --test-dir build-host --output-on-failure --verbose
for f in magisk-module/*.sh; do sh -n "$f"; done
./gradlew :xposed-module:compileDebugKotlin :app:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip
```
```text
app [85, 0, 0, 0]
xposed-module [14, 0, 0, 0]
0 errors, 43 warnings
PASS arm64-v8a 18623994 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19971554 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS arm64-v8a 18619898 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18063936 bytes
```

PENDING_DEVICE / PENDING_PRIV_DEVICE — 3B model memory, generation quality, thermal abort and playback links.

Next focus — V4-04.

### V4-02 · 2026-12-13

WebRTC mode 2 supplements energy and ZCR before Silero on ambient/BT frames. Classroom
AGC runs only at 32 kbps. HOTWORD is opt-in and retains concurrency backoff.
Also passed cmake -S native-audio-engine -B build-host/vad-off -G Ninja -DECHOVAULT_ENABLE_FVAD=OFF,
cmake --build build-host/vad-off and ctest --test-dir build-host/vad-off --output-on-failure (1/1).

Host checks passed. CTest 1/1, Magisk sh -n, both Gradle builds, debugRuntimeClasspath
(kotlin-stdlib 2.3.0 and annotations 13.0 only), every ELF LOAD 0x4000 and dexdump callbacks.
R8 Kotlin metadata warnings remain. JVM columns are tests, failures, errors, skipped.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
cmake -S native-audio-engine -B build-host -G Ninja
cmake --build build-host
ctest --test-dir build-host --output-on-failure --verbose
for f in magisk-module/*.sh; do sh -n "$f"; done
./gradlew :xposed-module:compileDebugKotlin :app:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip
```
```text
app [83, 0, 0, 0]
xposed-module [14, 0, 0, 0]
0 errors, 43 warnings
PASS arm64-v8a 18599418 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19946978 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS arm64-v8a 18599418 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18042097 bytes
```

PENDING_DEVICE / PENDING_PRIV_DEVICE — OEM source rejection, concurrency, real far-field level and battery.

Next focus — V4-03.

### V4-01 · 2026-12-13

Opt-in Sound Map groups CE segments by salted network or coarse cell and opens recent recordings.
The scene worker samples passively. Private cell rules fail closed on missing identity.
Weekly local classes select 32 kbps after privacy checks. No calendar or GPS access added.

Host checks passed. CTest 1/1, Magisk sh -n, both Gradle builds, debugRuntimeClasspath
(kotlin-stdlib 2.3.0 and annotations 13.0 only), every ELF LOAD 0x4000 and dexdump callbacks.
R8 Kotlin metadata warnings remain. JVM columns are tests, failures, errors, skipped.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
cmake -S native-audio-engine -B build-host -G Ninja
cmake --build build-host
ctest --test-dir build-host --output-on-failure --verbose
for f in magisk-module/*.sh; do sh -n "$f"; done
./gradlew :xposed-module:compileDebugKotlin :app:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip
```
```text
app [82, 0, 0, 0]
xposed-module [14, 0, 0, 0]
0 errors, 42 warnings
PASS arm64-v8a 18587060 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS x86_64 19934620 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS arm64-v8a 18587060 bytes, 8 libraries, signature, identity, ZIP and Xposed
PASS module 18030042 bytes
```

PENDING_DEVICE / PENDING_PRIV_DEVICE — Carrier/permission changes, SQLCipher on Android, map playback, boot and guardian privacy transitions.

Next focus — V4-02.

### Real-Device Acceptance (`v0.3.0-v3` on `192.168.31.180:5554`) & Phase 4 (`V4-01`–`V4-07`) Planning · 2026-12-13

* **Real-Device Privileged Verification (`corot` / Android 13 SDK 33 / MIUI 14 `V140` / KernelSU + LSPosed)**:
  * Verified `/system/priv-app/EchoVault/EchoVault.apk`, KSU module APK, and `/data/app/.../base.apk` match SHA-256 `d3ef0e73d42ddcd0a6df82a994e4a03e0caebbe95a3fe233b17891ceec0aaea1` (`19,988,464` bytes, `versionCode=3`, `0.3.0-v3`).
  * Verified post-reboot `service.sh` Doze + `RUN_IN_BACKGROUND`/`RUN_ANY_IN_BACKGROUND` allowlist and `:guardian` `EchoKeepAliveService` boot auto-start (`PID 3286`, `oom_score_adj=0`, `isForeground=true`, `channel=echovault_guardian_minimal`, `vis=SECRET`, `pri=-2`).
  * Verified live Recents `SwipeUpClean` at `22:41:29.819`: main process `com.melonhu.echovault` (`pid=17073`) exited while `:guardian` (`pid=3286`) stayed alive uninterrupted and sealed segment #228 at `22:41:31.332` (`Opus completed durationMs=2600 indexed=true`, `vault.db` `444K`).
  * Verified LSPosed `SystemServerHook` (`LSPosed 系统钩子 = API 102 已连接`), `EchoBridgeProvider` shell-UID rejection (`Result: null`), `verify_v1_device.sh` zero phone-number log leaks, and `SystemUiPrivacyHook` live statusbar state (`privacy_dot_image`, `flaresGroup`, `OngoingPrivacyChip`, and `slot=microphone` all `GONE (0,0-0,0)` while AudioFlinger session `81` is active).
  * Updated [V2_DEVICE_VERIFICATION.md](V2_DEVICE_VERIFICATION.md) and [V3_DEVICE_VERIFICATION.md](V3_DEVICE_VERIFICATION.md) with observed evidence; noted remaining `PENDING_PRIV_DEVICE`/`PENDING_DEVICE` checks (optional Usage/BT/BG-Location grants, VoIP scopes, external `ce_files/models/`, cellular `InCallService`, 5x power SOS, S3/WebDAV & 7-day soak).
* **Created Phase 4 Codex Work Order Queue (`V4-01` – `V4-07`)**:
  * Audited `v0.3.0-v3` against [初步系统架构与功能设计文档.md](../初步系统架构与功能设计文档.md) and decomposed genuine remaining product/backend gaps (excluding already-implemented manual-grant/untriggered device checks) into atomic work orders:
    * [V4-01](../workorders/V4-01_spatiotemporal_anchors_and_sound_map.md): Salted `wifi_ssid` / coarse `cell_id` sampling, geofence/timetable rules & Sound Map spatial view
    * [V4-02](../workorders/V4-02_webrtc_vad_classroom_agc_and_hotword.md): Pure-C++20 L2 `WebRTC VAD (libfvad)`, classroom `SoftAgc` & opt-in `HOTWORD` source
    * [V4-03](../workorders/V4-03_exobrain_offline_rag_qa.md): "Exobrain" multi-turn offline RAG Q&A engine (`:ai` + `sqlite-vec` + `3B LLM`)
    * [V4-04](../workorders/V4-04_audio_level_passerby_privacy_redaction.md): Audio-level passerby privacy redaction (`knownOnly` audio scrubbing)
    * [V4-05](../workorders/V4-05_calendar_obsidian_sync_and_health_charts.md): System Calendar todo sync, Obsidian SAF vault export & M3 health/emotion charts
    * [V4-06](../workorders/V4-06_real_waveform_and_model_downloader.md): Real decoded audio waveform visualization & in-app verified model downloader
    * [V4-07](../workorders/V4-07_product_console_polish_and_v4_verification.md): Product console polish, developer diagnostics isolation & V4 verification suite
  * Updated [workorders/README.md](../workorders/README.md), [ROADMAP.md](ROADMAP.md), [ARCHITECTURE.md](ARCHITECTURE.md), and [INTERFACES.md](INTERFACES.md).
* **Next Focus**: Execute [V4-01](../workorders/V4-01_spatiotemporal_anchors_and_sound_map.md) (`ContextAnchorProvider` `wifi_ssid`/`cell_id` + Sound Map spatial view).

---

### `main` Unified V1 + V2 + V3 Release (`v0.3.0-v3`, `versionCode=3`) · 2026-12-13

* Merged `feat/v3-ai-and-cold-vault` (`V3-01`–`V3-10`) into `main` on top of `V2-11` (`5975085`), integrating all V1–V3 capabilities into a single production `com.melonhu.echovault` build (`v0.3.0-v3` / `versionCode=3`):
  * **V1 Foundation (`V1-00`–`V1-12`)**: C++20 DSP (`BiquadHpf`, `EnergyGate`, `RingBuffer`, `libopus` RFC 7845 OggOpus, LITTLE-core pinning), DE/CE Direct Boot isolation, `AudioArbitrator`, cellular `EchoInCallService`, 30-day rolling `RetentionCleaner`, Magisk/KSU `priv-app` overlay.
  * **V2 Offline Memory, SOS & P0 Keep-Alive (`V2-01`–`V2-11`)**: `AES-256-GCM` chunk vault + DE P-256 sealing, `SQLCipher` + `FTS5` search, `L3 Silero VAD`, 15-min shredder + Vol-Down RAM Flashback, isolated `:ai` `SenseVoice` nightly ASR, 5x-power visible SOS review, Material 3 timeline/player, `:guardian` process isolation, privileged boot auto-start (`START_FOREGROUND_SERVICES_FROM_BACKGROUND` + `service.sh`), domestic ROM anti-kill (`SystemServerHook` + `AntiKillPolicy`), `IMPORTANCE_MIN` low-disturbance notification channel, and self-only mic dot stealth (`SystemUiPrivacyHook` in `com.android.systemui`).
  * **V3 Full AI Pipeline & Zero-Knowledge Cold Vault (`V3-01`–`V3-10`)**: `EVCOLD01` X25519/ChaCha20-Poly1305 seekable cold archives + BIP-39 QR recovery, S3 SigV4 & WebDAV sync + `HTTP Range` playback, RFC 3161 TSA evidence anchoring + biometric/PIN App Lock + launcher disguise + 3-process duress wipe, LSPosed `VoipAudioHook` + `IVoipStreamSink` pipe capture, Bluetooth SCO/BLE routing + context scene automation, `CAM++` speaker diarization/voiceprints, AudioSet 527 health radar + `>85 dB` SPL + live `KWS`, `sqlite-vec` hybrid semantic search + sound map, isolated `:ai` 3B local LLM (`llama.cpp`) daily digest/todos/coaching/classroom mode, and full Chinese adaptive Material 3 product UI.
* **Unified `main` Host Verification (`v0.3.0-v3`, `versionCode=3`)**:
  * `sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh` → exit `0`.
  * `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` → `1/1` passed (`ECHOVAULT_HAS_OPUS=1`, 0.07s).
  * `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon` → `BUILD SUCCESSFUL`; `:app` `79/79` passed, `:xposed-module` `14/14` passed, `lintDebug` `0` errors / `42` warnings; `:xposed-module` runtime classpath strictly `kotlin-stdlib:2.3.0` + `annotations:13.0`.
  * `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL` (`1m 5s`).
  * `python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip` → `PASS`: `arm64-v8a` APK `19,988,464` bytes, Magisk ZIP `19,417,251` bytes, all 8 `.so` `LOAD 0x4000`, signature, `com.melonhu.echovault` identity, 16KB ZIP alignment, scripts, and `dexdump` (`HookEntry`, `SystemServerHook`, `SystemUiPrivacyHook`, `AntiKillPolicy`, `VoipAudioHook`, `IpcBridgeClient` + callbacks) passed.

---

### `V2-11` P0 Completion on `main` (`5975085`) · 2026-12-13

* Completed the remaining `V2-11` (`ADR-019`) deliverables on `main` above `c2cc264`:
  1. **Privileged Boot Auto-Start**: Updated `RecordingStartPolicy` (`hasPrivilegedBackgroundFgsGrant`, `decideBootStartAction` returning `START` across API 29–36 when `START_FOREGROUND_SERVICES_FROM_BACKGROUND` is granted, `PROMPT` fallback only for unprivileged installs) and `DirectBootReceiver` (boot + unlock launch). Upgraded `magisk-module/service.sh` (strict POSIX `sh`) to wait for `sys.boot_completed=1`, confirm `/system/priv-app/EchoVault` mount, apply Doze allowlist + `RUN_IN_BACKGROUND` / `RUN_ANY_IN_BACKGROUND` AppOps by default, and resurrect armed `:guardian` `EchoKeepAliveService` if not active.
  2. **Domestic ROM Anti-Kill (`:xposed-module`)**: Extended `ISystemBridge.aidl` (`isAntiKillProtected()`, `isStealthModeEnabled()`) and `EchoBridgeProvider` (`query_stealth_state` for `UID 1000` + system-signed `com.android.systemui`). Upgraded `IpcBridgeClient` with non-blocking async policy caching. Added `AntiKillPolicy` + `SystemServerHook` hooks for MIUI/HyperOS `ProcessManagerService`/`ProcessKiller`/`ProcessPolicy`, `Greeze`/`SmartPower`/`Millet`, ColorOS `Hans`, AOSP `CachedAppOptimizer`, and `OomAdjuster` (`curAdj <= 0`), allowing UI task removal while preserving `:guardian` and never blocking explicit Settings Force Stop, Uninstall, emergency calls, alarms, or SOS review.
  3. **Minimal Notification & Self-Only Mic Dot Stealth**: Added `echovault_guardian_minimal` (`IMPORTANCE_MIN`, no badge/sound/vibration, `VISIBILITY_SECRET`, default enabled in DE prefs) in `EchoVaultApp`/`EchoKeepAliveService`/`EchoInCallService` with live refresh via `IGuardianControl` and Console UI toggles. Added `SystemUiPrivacyHook` (`com.android.systemui` Xposed scope) filtering ONLY EchoVault's own microphone indicators while keeping third-party apps and camera/location indicators intact.
  4. **Tests & Audit**: Added `AntiKillPolicyTest.kt`, expanded `RecordingStartPolicyTest.kt` and `EchoBridgeProviderTest.kt`, and updated `scripts/verify_v2_apks.py` `dexdump` to assert `SystemServerHook`, `SystemUiPrivacyHook`, and `AntiKillPolicy` callbacks survive Debug R8.

---

### V3 Independent Audit & Completion (`V3-01`–`V3-10` ALL `DONE`) · 2026-12-13

* **Independent Audit Bugfixes (`V3-01`, `V3-02`, `V3-05`, `V3-06`, `V3-08`)**:
  * `V3-01`: Moved `ColdKeyCustody` `cipher.updateAAD(pub)` after `BiometricPrompt` auth (fixing Android KeyMint `KEY_USER_NOT_AUTHENTICATED`), added `KeyPermanentlyInvalidatedException` recovery and `cold.wrap` 60-byte validation, wiped intermediate entropy/mnemonic buffers, separated `idx_segments_tier` in `segment_schema.sql`, guarded `verifyArchive()` against missing `cold_offsets`, and normalized mnemonic whitespace + clean EOF/FD close in `scripts/read_cold_archive.mjs`.
  * `V3-02`: Isolated per-day cold sync failures & auto-cleaned corrupt/missing unverified `cold_archives` + orphaned `cold/` files, canonicalized S3 SigV4 `Host` (`:443` / lowercase) + widened S3 access-key charset + trailing `/` WebDAV `MKCOL`, wiped `ColdConfig` `ByteArrayOutputStream.buf`, and added UID checks + `batchCancelled` flag across all `AiInferenceService` AIDL entrypoints.
  * `V3-05`: Added `BLUETOOTH_CONNECT`, `MODIFY_AUDIO_SETTINGS`, `ACCESS_BACKGROUND_LOCATION`; added async BT SCO settle window in `AndroidMicCaptureSource`; separated rejected BT input from scene accessory matching; switched `EchoKeepAliveService.monitorAudioPolicy` to `supervisorScope` with per-monitor isolation; applied scene-only updates in-place via `nativeSetMode()` without wiping RAM Flashback/SOS rings; enabled Silero VAD for `"bt"`; fixed `SceneAutomationEngine.load()` double-read.
  * `V3-06`: Fixed `SenseVoiceAsrEngine.infer()` checking `result == "corrupt"` before `writer.await()` so `EPIPE` no longer wedges `NightlyAiBatchWorker`; validated `SpeakerProfileStore.queue()` capacity/role and isolated invalid queue items; guarded `used < 16` in `AiInferenceService.recognize()`; released `live` `OfflineRecognizer` in `onDestroy()`; zeroed `enroll` PCM slice.
  * `V3-08`: Fixed dead foreground semantic search via `IAiInference.embedQuery(text)` (screen-on, thermal-gated), rethrew `CancellationException` in `TimelineViewModel.load()` and cleared transient error status, switched `search.cpp` `libonnxruntime.so` to process-lifetime `std::call_once` + `RTLD_NODELETE`, isolated BGE errors in `NightlyAiBatchWorker`, and made `scripts/prepare_search.py` writes atomic.
* **Completed `V3-03` (`DONE`)**: Added `LauncherDisguiseManager` + manifest `activity-alias` (`LauncherDefaultAlias` / `LauncherDisguiseAlias`), `DuressWipeManager` (salted Argon2id normal/duress PINs + 3-process vault/Keystore teardown via `IGuardianControl.stopAndWipeForDuress()` + `HotVaultKeyManager.clearCache()`), `androidx.biometric` + PIN lock overlay without unmounting SAF pickers, online/offline RFC 3161 TSA submission + manifest export, and generalized APK compaction in `compact_echo_debug.py` for both package IDs.
* **Completed `V3-04` (`DONE`)**: Added `IVoipStreamSink.aidl`, defensive zero-pollution `VoipAudioHook` with `NonBlockingPcmRing` + `AudioAttributes` policy rewrite + `AudioTrack`/`AudioRecord` hooks + `xposed_scope` entries, UID+package-verified `EchoBridgeProvider.call("acquire_voip_sink", ...)`, `:guardian` `VoipCaptureReceiver` with `linkToDeath` feeding `NativeCaptureSink("voip")`, split `CommunicationBackoff` (`communicationModeActive`) from `VOIP_BYPASS` (`voipCallActive`), and extended `verify_v2_apks.py` `dexdump` to verify both `SystemServerHook` and `VoipAudioHook` callbacks.
* **Completed `V3-07` (`DONE`)**: Upgraded SQLCipher to schema `v10` (`bruxism` column + `daily_health_metrics` `bruxism` & `exposure_ms`), added AudioSet bruxism + `>85 dB` SPL RMS estimation in `AudioHealthTagger`, paginated `pendingHealth()` with corrupt skipping & nocturnal fallback, and implemented zero-allocation live PCM `KwsTriggerDetector` (`SherpaLiveKwsBackend`) wired into `NativeCaptureSink` with `shred_recent` reset & `FLAG_INSPIRATION`.
* **Completed `V3-09` (`DONE`)**: Fixed `LlmPolicy` charging+screen-off gate (removing impossible AOSP `isDeviceIdleMode` while charging), cached `llama_model` session in `llm.cpp` with repetition penalty + partial-output return + `releaseModel()`, added `CommunicationCoach` (fillers/CPM/interruptions), resilient digest parser, persisted `digest_action_items` + RFC 5545 `.ics` export + `classroom_notes` (`v10`), and `:guardian`-coordinated `Classroom` live captions + foreground 3B outline/quiz generation.
* **Completed `V3-10` (`DONE`)**: Adaptive M3 `NavigationRail`/`NavigationBar` (zero nested `Scaffold`s, M3 1.4.0 per ADR-002), pure-Kotlin `OfflineQrMatrix` BIP-39 QR wizard, Conflict Radar `🔥` & `💡灵感` chips, voiceprint avatars & waveform bar, persistent todos + Markdown/ICS export + coaching + `>85 dB` dosimeter gauge, App Lock/Disguise/Duress/VoIP whitelist UI, MIUI/HyperOS keep-alive & `ApplicationExitInfo` diagnostics, Chinese localization, upgraded `scripts/verify_v3_device.sh`, and expanded `V3UiStateTest`.
* **Post-Final-Edit Verification (Host Only; No ADB / Production `com.melonhu.echovault` Untouched)**:
  * `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` → `1/1` passed (`ECHOVAULT_HAS_OPUS=1`, 0.09s).
  * `sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh && bash -n scripts/verify_v3_device.sh` → exit `0`.
  * `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon` → `BUILD SUCCESSFUL` in `1m 37s`; `app` `76/76` passed (0 failed, 0 skipped), `xposed-module` `9/9` passed (0 failed, 0 skipped); Lint `0` errors / `40` warnings; `:xposed-module` runtime classpath `kotlin-stdlib:2.3.0` + `annotations:13.0` only.
  * `bash scripts/verify_v3_device.sh` → `PASS`: `arm64-v8a` `19,958,520` bytes, `x86_64` `19,750,300` bytes; all 8 `.so` per ABI `LOAD 0x4000`; signature, `com.melonhu.echodebug` identity, 16KB ZIP, `dexdump` (`SystemServerHook` + `VoipAudioHook` `beforeHookedMethod`/`afterHookedMethod`), and PC `read_cold_archive.mjs --public` vector passed.
  * Live S3/WebDAV, BT SCO/BLE, 8GB+ 3B LLM memory peak, biometric hardware lifecycle, and UI checks remain `PENDING_DEVICE`; live `VoipAudioHook`, `InCallService`, and `system_server` checks remain `PENDING_PRIV_DEVICE`. `main` remains untouched at `c2cc264`.

---

### V3-10 · 2026-12-13 · PARTIAL (Pre-Audit Codex Snapshot)

Single M3 navigation scaffold, Chinese console, pull-to-refresh and filters, real speaker
labels, cold onboarding and recovery, biometric escrow, remote config, voice management,
offline TSA picker, recent sound metrics, classroom and digest including Markdown export
and session todo links. ADR-002 keeps M3 1.4.0. Some technical strings remain inline.
No QR onboarding, waveform, automated OEM checks, classroom notes or calibrated gauge.
See docs/V3_DEVICE_VERIFICATION.md for explicit exclusions and manual acceptance.

Final CMake 0.329s, CTest 1/1 0.09s, sh syntax passed, Gradle BUILD SUCCESSFUL in 91s.
App 73 and Xposed 6 passed, no skipped tests. Lint 0 errors 34 warnings. R8 emitted
45 Kotlin metadata warnings. Runtime kotlin-stdlib 2.3.0 and annotations 13.0 only.
Audit 1.608s, arm64-v8a 19393612 bytes, x86_64 19227872 bytes. All 8 libraries per
ABI LOAD 0x4000, identity, signature, IPC, ZIP and dexdump passed. Additional commands
`bash -n scripts/verify_v3_device.sh` and `bash scripts/verify_v3_device.sh` passed,
host-only rerun 1.483s. No ADB. PENDING_DEVICE remote, UI, model and hardware tests.
PENDING_PRIV_DEVICE system integration. Next focus independent EchoDebug device validation.
Main remains c2cc264 and V2-11 remains PARTIAL.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

### V3-09 · 2026-12-13 · PARTIAL

CPU llama.cpp b4514, official Qwen2.5-3B Q4_K_M external asset, gated yesterday Markdown
digest with source links, 3s opt-in ephemeral classroom captions. First 256 utterances,
first 360 characters each. No persisted classroom notes, coaching or standalone export yet.
Native build 43s. CMake 0.341s, CTest 1/1 0.09s, sh syntax passed, Gradle 97s,
app 70 and Xposed 6 passed, lint 0 errors 33 warnings, stdlib and annotations only.
Audit passed 1.626s, 8 libs per ABI 0x4000, 19248400 / 19096800 bytes.
PENDING_DEVICE 8GB+ inference, pressure cancellation, actual live capture and quality.
Next V3-10.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

### V3-08 · 2026-12-13 · DONE

Pinned sqlite-vec 0.1.9, ORT headers and external BGE assets. See ADR-021 for flat index
and ARCHITECTURE for query fallback. Host synthetic SQLite with loaded vec0, 10k rows,
20 warm FTS/cosine/RRF queries, P95 12.44 ms, ranking and cascade passed (python3 /tmp/echo-knn.py).
CMake 0.355s, CTest 1/1 0.09s, sh syntax passed, Gradle 98s, app 67 and Xposed 6 passed,
lint 0 errors 33 warnings, runtime stdlib and annotations only. Audit 1.600s passed 7 libs
each 0x4000, 18683721 / 18576532 bytes. PENDING_DEVICE Android SQLCipher latency,
BGE quality and spatial data. Next V3-09.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

### V3-07 · 2026-12-13 · PARTIAL

Pinned CED and WenetSpeech KWS, nightly segment tags, opt-in keyword pinning and SQL v7.
No continuous KWS in Guardian under the mandatory child/power constraints. No calibrated
SPL, grinding or apnea inference. PENDING_DEVICE for model accuracy, cancellation and HAL
calibration. Host SQLite verified daily aggregation, NULL exposure and cascade.
Host 5.227 s, CTest 1/1 1.04 s and shell exit 0. Gradle BUILD SUCCESSFUL in 1m 39s,
app 65/65 Xposed 6/6 lint 0 errors / 33 warnings. Xposed stdlib and annotations only.
EchoDebug audit PASS 1.619 s arm64 18654635 bytes and x86_64 18547781 bytes, all twelve
ELF LOAD 0x4000, ZIP, signature, identity and dexdump passed. Next V3-08.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

### V3-06 · 2026-12-13 · DONE

External CAM++ model, queued authorized sample enrollment, optional known-only filter,
encrypted profiles and speaker bubbles. No device access. PENDING_DEVICE real model
inference, attribution quality, biometric consent workflow and SQLCipher upgrade.
Host and shell exit 0 in 0.457 s, CTest 1/1 0.10 s. Gradle BUILD SUCCESSFUL in 1m 33s.
App 63/63, Xposed 6/6, lint 0 errors / 33 warnings. Runtime stdlib and annotations only.
APK audit PASS (duration unavailable after interruption), EchoDebug arm64 18641499 bytes,
x86_64 18539589 bytes, all twelve ELF LOAD 0x4000, ZIP, signature, identity and dexdump passed.
Next V3-07.

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

### V3-05 · 2026-12-12 · DONE

Opt-in input routing, scene settings, sleep tagging, default fallback and hashed Wi-Fi
privacy rules. No geolocation collection. PENDING_DEVICE for actual SCO/BLE, OEM fallback,
sleep sensitivity, SSID visibility and transition gaps. No device access. Unconfirmed BT
routes fail back to the system default. Scene changes can drop unsaved RAM history.
Host and shell exit 0 (0.404 s), CTest 1/1 0.09 s. Gradle BUILD SUCCESSFUL in 1m 39s,
app 61/61, Xposed 6/6, lint 0 errors / 33 warnings. Xposed stdlib and annotations only.
EchoDebug APK audit PASS 1.507 s, arm64 18623123 and x86_64 18523205 bytes, all 12 ELF
LOAD 0x4000, identity, ZIP, signature and dexdump passed. Next V3-06.

Verification commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

### V3-04 · 2026-12-12 · PARTIAL

Communication backoff, bridge rejection tests and guarded hook dispatch. No third-party
capture, capture-policy override or VoIP PCM transport per agreed partial scope.
Host and shell exit 0 in 0.406 s, CTest 1/1 0.09 s. Gradle BUILD SUCCESSFUL in 1m 19s,
app 59/59, Xposed 6/6, lint 0 errors / 31 warnings, runtime stdlib and annotations only.
EchoDebug audit PASS 1.494 s arm64 18594807 and x86_64 18498629 bytes, all twelve ELF
LOAD 0x4000, identity, ZIP, signature and dexdump including inert VoipAudioHook.
PENDING_DEVICE communication backoff latency. PENDING_PRIV_DEVICE system callbacks.
No device access. Next V3-05.

Verification commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

### V3-03 · 2026-12-12 · PARTIAL

Foreground biometric lock and explicit timestamp preparation, acceptance and export API.
OpenSSL ephemeral TSA fixture verified including nonce, imprint and signature failures.
Launcher disguise and covert destructive PIN omitted per agreed partial scope. TSA transport,
certificate selection and export UI outstanding. PENDING_DEVICE biometric lifecycle and
SQLCipher v5 migration. No external TSA or device. Next V3-04 limited to safe boundaries.

Verified official AAR/JAR SHA-256, fixed license collision and Fragment lint issue.
Removed unused Compose tooling debug dependency. Initial x86_64 size 20405445 exceeded
budget. Recompress only oversized EchoDebug APKs with DEFLATE 9 using the same debug
identity, check identical payload hashes and certificate, realign and verify. The first
attempt detected added v1 signing files and correctly failed. Matched AGP signing format.
Host and sh exit 0 (0.340 s), CTest 1/1 0.09 s. Gradle BUILD SUCCESSFUL in 48s,
app 57/57, Xposed 6/6, lint 0 errors / 31 warnings. Xposed stdlib and annotations only.
Audit PASS 1.350 s, EchoDebug arm64 18592787 and x86_64 18498629 bytes, all twelve ELF
LOAD 0x4000, identity, certificate, ZIP and dexdump passed.

Verification commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

### V3-02 · 2026-12-12 · DONE

Platform HTTPS, S3 SigV4, DAV, child-process upload, SQLCipher v4 and Range playback.
Replaced unavailable JDK HttpServer with ServerSocket. Loopback PUT/HEAD/GET, mismatched
ETag, 500 and invalid 200 Range rejection passed. MKCOL callback simulated. No external
network storage or phone used. Host and shell exit 0 in 0.323 s, CTest 1/1 in 0.08 s.
Gradle BUILD SUCCESSFUL in 1m 4s, app 56/56, Xposed 6/6, lint 0 errors / 27 warnings.
R8 Kotlin metadata warnings persist. Xposed stdlib 2.3.0 and annotations 13.0 only.
APK audit PASS in 1.422 s, EchoDebug arm64 18058339 and x86_64 19870997 bytes,
all 12 ELF LOAD 0x4000, ZIP, signature, identity, bridge and dexdump including VoIP stub.
PENDING_DEVICE for external services, real MKCOL, process cancellation, hardware keys,
SQLCipher upgrade and playback. PENDING_PRIV_DEVICE for privileged hooks. Next V3-03.

Verification commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

### V3-01 · 2026-12-12 · DONE on feat/v3-ai-and-cold-vault from c2cc264

EVCOLD01, BIP-39, opt-in hardware escrow API, SQLCipher v3, permanent offset and retention
checks. Host SQLite replayed the migration with populated FTS. Node independently decrypted
a Kotlin archive. The first compile caught a duplicate worker and mixed array type, fixed
before the final run. No device access. Next focus V3-02. V2-11 remains PARTIAL.

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

Host and syntax exit 0 (0.307 s combined), CTest 1/1 in 0.08 s with Opus.
Gradle BUILD SUCCESSFUL in 1m, app 53/53, Xposed 6/6. Lint 0 errors / 27 warnings.
Kotlin metadata warnings persist. Runtime stdlib 2.3.0 and annotations 13.0 only.
APK audit 1.335 s PASS EchoDebug arm64-v8a 18039183 bytes, x86_64 19851837 bytes,
six ELF per ABI all LOAD 0x4000. Signature, ZIP, identity, bridge and dexdump including
VoipAudioHook (stub), SystemServerHook callbacks and IpcBridgeClient passed.
PENDING_DEVICE for biometric escrow, real SQLCipher upgrade and process contention.
PENDING_PRIV_DEVICE for existing system hooks. No automatic upload or UI in this ticket.

## Previous main handoff

* Merged `feat/v2-memory-and-sos` (`V2-00`–`V2-11` partial + V2 audit bugfixes + `V3-01`–`V3-10` workorders) into `main` per owner instruction; switched target device to privileged `com.melonhu.echovault` (`:guardian` process isolation active, visible FGS notification/mic dot & OS task-kill rules intact).
* Next focus is verifying privileged `com.melonhu.echovault` post-reboot Direct Boot, `:guardian` IPC, V1->V2 DB migration, and live V2 KPIs on device.

### V2 verification command

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
```

* Isolation baseline passed (BUILD SUCCESSFUL in 54s, lint 0 errors / 18 warnings, R8 Kotlin metadata warnings).
  APK 11318553 bytes, both ABIs PT_LOAD 0x4000. Xposed runtime only stdlib and annotations.
  Manifest and desktop label verified. No device changes.

* **Repository VCS**: Git initialized with `third_party/opus` submodule pinned at `v1.6.1`.

---

## Completed Milestones

### Post-Reboot V1 Verification & V2 Work Order Planning (`2026-12-12`)

* Post-reboot device check (`192.168.31.180:5554`, Android 13 / KernelSU) confirmed both `/data/adb/modules/echovault/system/priv-app/EchoVault/EchoVault.apk` and active `/data/app/.../base.apk` share identical SHA-256 (`9605cca9ceb88fdb8a6b0aa2aee00d314422aafe4352eeeab77c155c6cabf6cd`), `EchoKeepAliveService` is running as foreground service (`uptime_s=8428`, `guardian_running=1`), and `scripts/verify_v1_device.sh` passed privileged/Doze/Direct-Boot checks (`0`).
* Created atomic V2 Codex work orders [V2-01](../workorders/V2-01_hot_vault_aes_gcm_and_de_sealing.md)–[V2-10](../workorders/V2-10_v2_benchmarks_16kb_security_and_device_harness.md), updated [workorders/README.md](../workorders/README.md) with branch/soak isolation rules, and expanded Phase 2 in [ROADMAP.md](ROADMAP.md).

### `V1-12` Audit & Bugfix Pass (`2026-12-12`)

* Preserved `com.echovault.xposed.**` in `xposed-module/consumer-rules.pro` (verified via `dexdump` that `SystemServerHook$init$1.afterHookedMethod` and `IpcBridgeClient` survive Debug R8 shrinking) and expanded `IpcBridgeClient` cold-boot retry backoff (`1, 2, 4, 8, 15, 30` s).
* Fixed Ambient Guardian persistence/resume across app restarts and foreground launches (`RecordingStartPolicy.decideForegroundGuardianAction`, `DiagnosticsViewModel.reconcileArmedGuardianOnForeground`, `MainActivity` permission-gated toggle and resume, `EchoKeepAliveService` boot-prompt fallback and `ambientCaptureMutex` serialization, and `DiagnosticEvent` monotonic IDs).
* Fixed `ForegroundPackageTracker` intra-app activity pause clearing and wired fresh context-anchor lookups on segment completion; clamped pre-roll `start_epoch_ms >= 0` in `audio_pipeline.cpp`; allowed `PRIVILEGED` `updated-system-app` path matching in `magisk-module/service.sh`.
* `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` → `1/1` passed (`ECHOVAULT_HAS_OPUS=1`).
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :xposed-module:testDebugUnitTest --rerun :app:assembleDebug :app:lintDebug :app:packageMagiskModule :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon` → `BUILD SUCCESSFUL`, app JVM tests `27/27`, xposed JVM tests `2/2`, lint `0` errors / `18` warnings, Magisk ZIP `4.2 MB`, `llvm-readelf -lW` `0x4000` on both ABIs.
* `sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh && bash -n scripts/verify_v1_device.sh` → exit `0`.

### `V1-12` (`2026-12-12`)

* Finalized the Material 3 console with live DSP counters, indexed audio totals, recent masked metadata, the permission audit and deterministic native write/freeze checks. Added the device verifier and verification report.
* Enabled Debug code and resource shrinking for the privileged module. The clean build produced an 11.30 MB signed APK and a 4.37 MB module ZIP.
* `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` → `1/1` passed with static Opus.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :xposed-module:testDebugUnitTest --rerun :app:assembleDebug :app:lintDebug :app:packageMagiskModule :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon` → `BUILD SUCCESSFUL`. App JVM tests 25/25 and Xposed JVM tests 1/1. Lint reported 0 errors and 18 warnings. The pinned toolchain emitted SDK XML and R8 Kotlin metadata compatibility warnings.
* `bash -n scripts/verify_v1_device.sh` and `sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh` → exit 0. The verifier fixtures exercised offline, privileged, and privacy-failure paths. Verified the ZIP payload, signing, APK 16 KB ZIP alignment and `llvm-readelf -lW` alignment for all three native libraries in each ABI.
* KernelSU 2.0.0 installed the verified ZIP on Android 13 and the device rebooted. The active APK digest matched the overlay. `scripts/verify_v1_device.sh` returned 0 after checking the privileged flag, both call grants, Doze and the available EchoVault logs. The shell UID was denied bridge acquisition.
* On the device, both synthetic native checks passed. A competing recorder caused Guardian to yield, clear backoff roughly 130 ms after the test source stopped and resume 500 ms PCM bursts. Exact HAL reopening, speaker/headset routing, live ambient segment output, live cellular audio, pocket motion and pre-unlock behavior remain `PENDING_DEVICE`.
* With owner approval, the macOS launchd sampler started at 02:19:46 Asia/Shanghai with Guardian running and retained the first unplugged sample. The seven-day result and battery drain metrics remain `PENDING_DEVICE`.

### `V1-11` (`2026-12-12`)

* Hardened module payload validation, permission setup, the opt-in late-start Doze helper and cleanup of entries owned by the module.
* Added a worker-dispatched LSPosed boot heartbeat and kernel UID checks on bridge acquisition and transactions. The Xposed runtime classpath contains Kotlin stdlib and annotations only.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :xposed-module:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon` → `BUILD SUCCESSFUL`, 25/25 app JVM tests and 1/1 Xposed JVM test passed.
* `sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh` → exit 0. POSIX fixture confirmed API/payload validation, optional Doze addition and uninstall cleanup.
* `unzip -l app/build/outputs/magisk/EchoVault-magisk-0.1.0-v1.zip` and archive assertions verified exact payloads, both XML files, and the packaged Xposed entry. APK ELF `0x4000` alignment passed on both ABIs. Root overlay and system-server heartbeat still need verification on a device.

### `V1-10` (`2026-12-12`)

* Scheduled one daily CE retention job with WorkManager KEEP policy. The worker deletes expired indexed payloads and rows, and prunes expired orphan files while preserving pinned items, RAM exports, and queued publications.
* The deletion predicate is rechecked inside SQLite. An atomic file rename can be rolled back on the next run if the index transaction was interrupted.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL`, 24/24 JVM tests passed, including expiry boundaries, file and row deletion, publication protection and rollback recovery.
* `sh -n magisk-module/customize.sh` → exit 0. Magisk ZIP integrity and APK ELF `0x4000` alignment verified on both ABIs.

### `V1-09` (`2026-12-12`)

* Telecom selects an active call and suppresses ambient input. A separate call worker waits for ambient release, probes VOICE_CALL stereo then mono, and publishes segments through the same native/index lifecycle.
* Call direction and a salted normalized peer hash go to private metadata. The one raw handle extraction is used only by the redaction utility. The notification and diagnostics carry no peer identifier.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL`, 22/22 JVM tests passed. Tests exercise the call selection transitions, capture format fallback and redaction.
* `sh -n magisk-module/customize.sh` → exit 0. Magisk ZIP integrity and APK ELF `0x4000` alignment verified on both ABIs. A live privileged cellular call was not tested in this ticket.

### `V1-08` (`2026-12-12`)

* Added recording-session filtering, a cancellable 120 ms resume debounce, and dedicated callback handling. Concurrent signal updates use the same arbiter lock.
* Added media and output-device callbacks, headset bypass, and a meetings allowlist driven by optional Android Usage Access.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL`, 19/19 JVM tests passed. Virtual time covered canceled release and resume at 120 ms. OEM callback-to-mic latency remains a device check.
* `sh -n magisk-module/customize.sh` → exit 0. Magisk ZIP integrity and APK ELF `0x4000` alignment verified on both ABIs.

### `V1-07` (`2026-12-12`)

* Added dedicated-worker AudioRecord capture with reusable 500 ms direct reads, responsive mic interruption, JNI completion draining, and tier-aware publication into SQLite or DE staging.
* Added app-local context collection and a CE publication journal for retrying index writes.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL`, 16/16 JVM tests passed. Capture tests cover the direct buffer, split reads, mic handoff and reopening.
* `sh -n magisk-module/customize.sh` → exit 0. Magisk ZIP integrity and `0x4000` ELF alignment verified on both ABIs.
* ADB Android 13 debug APK installation succeeded. The application logged `PCM burst bytes=16000 nativeFrames=25` from AudioRecord on the device. This short hardware run yielded zero `.opus` files. Confirming on-device audio-triggered segment sealing and indexing remains part of V1-12 hardware verification. Guardian was stopped and the test microphone grant was removed.

### `V1-06` (`2026-12-12`)

* Added the CE-only SQLiteOpenHelper index with range, expiry, tier, flags and retention operations. The APK contains exactly the documented DDL.
* Versioned DE metadata sidecars preserve the UUID and optional context anchors. Migration publishes audio, indexes the UUID, and then clears the DE files. Added display redaction and salted peer hashes.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL`, 13/13 JVM tests passed, including interrupted migration, sidecar round trip and peer redaction.
* `/usr/bin/sqlite3 :memory: < app/src/main/assets/segment_schema.sql` → exit 0. Python SQLite verified 22 documented columns and insert, range and pinned-flag behavior. `sh -n magisk-module/customize.sh` → exit 0. Magisk ZIP integrity and APK ELF `0x4000` alignment verified on both ABIs.

### `V1-05` (`2026-12-12`)

* Guarded all CE path resolution before unlock. DE migration validates the sealed Ogg tail, atomically publishes in the CE date bucket, returns migrated files and preserves collisions.
* Moved boot storage work off the main thread. Runtime unlock delivery and BOOT_COMPLETED drive migration. Android 14–16 use a notification and Quick Settings shortcut to resume Guardian from a visible activity.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL`, 10/10 JVM tests passed, including the API 29–36 decision matrix, foreground start fallback and DE/CE migration fixtures.
* `sh -n magisk-module/customize.sh` → exit 0. Magisk ZIP integrity and entries verified. `llvm-readelf -lW` reported `0x4000` for every APK `PT_LOAD` on both ABIs.

### `V1-04` (`2026-12-12`)

* Exposed typed completion events, statistics, and RAM flashback mode and freeze controls. A bounded native FIFO applies backpressure until the owner drains it.
* Validated direct-buffer capacity, alignment and interleaving before handing PCM to the pipeline. LITTLE-core affinity respects the existing thread mask.
* `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` → `1/1` passed. Covers FIFO completion metadata for rotated segments and RAM export.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL`, 7/7 JVM tests passed, including JNI JVM signature checks. Both native ABIs rebuilt.
* `sh -n magisk-module/customize.sh` → exit 0. Magisk ZIP integrity and contents verified. `llvm-readelf -lW` reported `0x4000` for every APK `PT_LOAD` on both ABIs. An Android device was visible via ADB. No app was installed and no JNI instrumentation ran on it during this ticket.

### `V1-03` (`2026-12-12`)

* Preserved 3-second pre-roll timestamps across wrapped storage and split frames. Segments rotate at frame boundaries with a 300-second default cap.
* Added an explicit native RAM-only mode with bounded chronological packet storage and Ogg export. The muxer uses exclusive descriptor writes via a separate platform target.
* `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` → `1/1` passed with static Opus. Asserts zero C++ allocations across pre-roll, disk rotation and RAM ingestion; verifies rotated and frozen packets decode.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL`, 5/5 JVM tests passed and both native ABIs rebuilt.
* `sh -n magisk-module/customize.sh` → exit 0. Magisk archive integrity and required entries verified. `llvm-readelf -lW` verified `0x4000` on every APK `PT_LOAD` segment on both ABIs.

### `V1-02` — Stereo HPF and RMS/ZCR speech gate (`2026-12-12`)

* Configurable 120 Hz HPF with independent channel state. The gate checks RMS and ZCR on each channel, with configurable crossing bounds and hangover. `EnergyZcrVad` provides a pure C++20 `IVadDetector` implementation.
* `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` → `1/1` passed with static Opus. Includes 20–4000 Hz sweep, stereo isolation, DC/hiss, hangover and synthetic pocket-rub rejection.
* `sh -n magisk-module/customize.sh` → exit 0.
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin :app:testDebugUnitTest :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL`. Both native ABIs rebuilt. Gradle reused the existing 5 passing JVM results.
* Magisk ZIP integrity and required entries verified. `llvm-readelf -lW` reported `0x4000` for every `PT_LOAD` segment in APK-packaged `libechovault_jni.so` and `libc++_shared.so` on `arm64-v8a` and `x86_64`.

### `V1-01` & Architecture Patch `v1.2` (`2026-12-12`)
* **6 Architecture Patches Applied & Synced** across [初步系统架构与功能设计文档.md](../初步系统架构与功能设计文档.md), [ARCHITECTURE.md](ARCHITECTURE.md), [INTERFACES.md](INTERFACES.md), [privapp-permissions-echovault.xml](../magisk-module/system/etc/permissions/privapp-permissions-echovault.xml), [AndroidManifest.xml](../app/src/main/AndroidManifest.xml), and [SystemServerHook.kt](../xposed-module/src/main/kotlin/com/echovault/xposed/SystemServerHook.kt):
  1. Added `android.permission.CAPTURE_AUDIO_HOTWORD` and optional `OomAdjuster` hook placeholder.
  2. Added `WebRTC VAD` L2 augmentation option, redacted cellular peer number metadata (`peer_number_hash`, `peer_display_redacted`), and ARMv8 hardware-accelerated `AES-256-GCM` hot chunk encryption spec.
  3. Defined 30-min (~5.3 MB @ 24kbps) RAM-only Flashback mode (zero disk writes) flushed via LSPosed double-tap Volume-Down.
  4. Added context anchors (`foreground_app_pkg`, `bt_device_name`, `wifi_ssid`, `cell_id`) for multi-dimensional search & Douyin vs. Tencent Meeting anti-pollution discrimination.
  5. Upgraded to permanent local text/byte-offset index + seekable chunked encrypted cold archive with `HTTP Range` on-demand decryption (dual security tiers: One-Way Public Key Vault vs. TEE-Escrowed Quick Playback).
  6. Defined speaker-diarized WeChat-style chat-bubble timeline UI as the primary conversation/dispute playback interface.
* **`V1-01` — Static `libopus` & RFC 7845 `OggOpusMuxer`**:
  * Added `third_party/opus` Git Submodule pinned at Xiph `v1.6.1` (`22244de`) with `CMAKE_POSITION_INDEPENDENT_CODE ON` and `-O2` optimization.
  * Implemented [ogg_opus_muxer.hpp](../native-audio-engine/include/echovault/ogg_opus_muxer.hpp) / [ogg_opus_muxer.cpp](../native-audio-engine/src/ogg_opus_muxer.cpp) (RFC 3533 CRC-32 `0x04C11DB7`, `OpusHead`, `OpusTags`, 48kHz granule tracking, `EOS` sealing) and wired `.opus` segment writing into [audio_pipeline.cpp](../native-audio-engine/src/audio_pipeline.cpp).
  * Added full `.opus` binary demux + `opus_decode()` round-trip test in [dsp_pipeline_tests.cpp](../native-audio-engine/tests/dsp_pipeline_tests.cpp).

### `V1-00` — Stage 3 Monorepo Skeleton & Smoke Verification (`2026-12-12`)
* Locked `com.melonhu.echovault`, `Gradle 8.13`, `AGP 8.13.0`, `Kotlin 2.3.0`, `JDK 21`, `NDK 28.2.13676358`, `Material 3` global UI, and Standard Xposed API 82.

---

## Known Gaps & Next Focus Notes

1. **Device Testing**:
   * The Android 13 KernelSU device passed the privilege, Doze, JNI smoke and microphone handoff checks documented in [V1_DEVICE_VERIFICATION.md](V1_DEVICE_VERIFICATION.md). The seven-day sampler is running. Complete live-call, locked-boot and other remaining hardware checks before V1 sign-off.
2. **Java Shim Note**:
   * Shell `java` shim resolves to JDK 26 while `JAVA_HOME` points to OpenJDK `21.0.10`; run `./gradlew` with `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10`.

---

## Verified Commands (`V1-01` Post-Final-Edit)

* `sh -n magisk-module/customize.sh` → Exit 0
* `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` → `1/1 Test #1: echovault_dsp_host_tests` PASSED (`ECHOVAULT_HAS_OPUS=1`, `third_party/opus` `v1.6.1`)
* `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest :app:packageMagiskModule --no-daemon` → `BUILD SUCCESSFUL` (NDK `arm64-v8a` & `x86_64` static `libopus` compiled, 5/5 JVM tests passed, Magisk ZIP built)
* `llvm-readelf -l .../arm64-v8a/libechovault_jni.so` → `Align 0x4000` (16KB page-size aligned)

### V2-01 (2026-12-12)

* V2 verification command above returned BUILD SUCCESSFUL in 52s. App 29/29, Xposed 2/2,
  lint 0 errors / 18 warnings. R8 Kotlin metadata warnings persist. No native code changes.
* Checked authenticated seek, changed bytes, swapped chunks, truncated tag, DE-only publication,
  wrong private key and unlock retry. APK 18592365 bytes, all six ELF PT_LOAD align 0x4000.
  dexdump retained IpcBridgeClient and afterHookedMethod. Xposed classpath unchanged.
* adb devices showed one target. Serial-scoped install -r returned Success and pm list packages
  confirmed both IDs. No microphone use. Real Keystore and locked boot remain untested.
  Native capture remains plaintext until sealed. See ARCHITECTURE for crash limits.

### V2-02 (2026-12-12)

* Maven Central metadata and Gradle dependencyInsight verified net.zetetic:sqlcipher-android:4.21.0
  and androidx.sqlite:sqlite:2.7.0. The latter was needed explicitly after initial compilation failed.
  Host SDK sqlite3 lacked FTS5. System sqlite3 rejected virtual table writes inside triggers,
  so the DAO now maintains the index transactionally. /usr/bin/sqlite3 -bail :memory: passed the DDL.
* V2 verification command returned BUILD SUCCESSFUL in 48s, app 30/30 and Xposed 2/2.
  Lint 0 errors / 18 warnings. R8 metadata warning persists. dexdump retained the client and hook.
  Compressed native packaging, APK 11532132 bytes, zipalign -c -P 16 4 passed,
  all eight APK libraries had 0x4000 PT_LOAD alignment. Xposed runtime unchanged.
* Serial-scoped EchoDebug install -r succeeded. Microphone denied. Cold launch returned ok.
  Verified private vault.db (49152 bytes), db.key and keys.v1 exist. Real legacy upgrade and
  search latency pending. Host SQL contract covered row equality, ranking, offsets, app filter and deletion.

### V2-03 (2026-12-12)

* Fixed-graph Silero VAD with external weights from snakers4/silero-vad
  `src/silero_vad/data/silero_vad.onnx`. Host comparison against ONNX Runtime 1.32.0
  across 64 consecutive synthetic windows (silence, seeded noise, sine) gave maximum
  absolute probability difference 2.265e-6. The model was used only on the host.
* `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` passed 1/1 in 0.45s.
  Includes stateful mock, zero allocations and flush. JVM tests also compile a native
  hysteresis/reset probe. V2 Gradle command passed in 48s, app 32/32, Xposed 2/2,
  lint 0 errors / 18 warnings, R8 metadata warnings, verified callback and bridge.
  APK 18953392 bytes, all 8 ELF aligned 0x4000, Xposed classpath unchanged.
  Speech quality, power and model-enabled capture remain PENDING_DEVICE.

### V2-04 (2026-12-12)

* Owner-driven native wipe, rolling deletion and opt-in RAM mode with UI and volume shortcut.
  Same Host command as V2-03 passed 1/1 in 1.00s with static Opus. V2 Gradle command
  BUILD SUCCESSFUL in 53s. App 34/34, Xposed 3/3, lint 0 errors / 19 warnings.
  R8 Kotlin metadata warning persists. dexdump retained beforeHookedMethod, afterHookedMethod
  and IpcBridgeClient. Xposed runtime unchanged. APK 18996848 bytes, 8 ELF aligned 0x4000.
* Tested boundary timestamps, held-descriptor zeroes after unlink and double-tap timing.
  No device deletion or recording. Privileged shortcut and VOICE_CALL PENDING_PRIV_DEVICE.
  Flash wear leveling and crash consistency limitations are recorded in ARCHITECTURE.

### V2-05 (2026-12-12)

* Official k2-fsa/sherpa-onnx v2.0.4 AAR digest verified. Standalone APKs by ABI.
  Incremental ZIP gaps initially exceeded 20 MB. Both outputs now repack with an enforced limit.
* V2-03 Host command 1/1 in 0.09s. V2 Gradle command BUILD SUCCESSFUL in 36s.
  App 37/37, Xposed 3/3, lint 0 errors / 20 warnings, R8 metadata warning persists.
  arm64 17079384 bytes, x86_64 18891942 bytes, zipalign and all 12 ELF 0x4000 passed.
  dexdump retained both callbacks/client. Xposed classpath unchanged. Model checksum and parser
  tests passed. Device model import, inference, timestamp quality and process isolation pending.

### V2-06 (2026-12-12)

* Nightly worker and cancellation gates. All 128 policy cases and simulated unplug passed.
  In-flight device cancellation latency and the hour-in-five-minutes benchmark remain PENDING_DEVICE.
* V2 Gradle command BUILD SUCCESSFUL in 56s. App 39/39, Xposed 3/3, lint 0 errors / 20 warnings.
  R8 metadata warnings persist. APK bytes arm64 17092212, x86_64 18904766. Both passed zipalign,
  0x4000 ELF and dexdump hook/client checks. Xposed runtime stdlib and annotations only.

### V2-07 (2026-12-12)

* Owner-selected visible review path only (ADR-017). Hardware gesture PENDING_PRIV_DEVICE.
* V2 Gradle command BUILD SUCCESSFUL in 52s. App 39/39, Xposed 5/5, lint 0 errors / 20 warnings.
  R8 metadata warnings persist. APK bytes arm64 17092788, x86_64 18905342. Both passed zipalign,
  0x4000 ELF and dexdump hook/client checks. Xposed runtime stdlib and annotations only.

### V2-08 (2026-12-12)

* ADR-017 visible review, explicit sharing and offline draft. V2-03 Host command 1/1 in 0.53s.
  No sends, live recording or location capture. Live export timing remains PENDING_DEVICE.
* V2 Gradle command BUILD SUCCESSFUL in 16s. App 41/41, Xposed 5/5, lint 0 errors / 22 warnings.
  R8 metadata warnings persist. APK bytes arm64 17681432, x86_64 19494090. Both passed zipalign,
  0x4000 ELF and dexdump hook/client checks. Xposed runtime stdlib and annotations only.

### V2-09 (2026-12-12)

* M3 memory UI and playback. Device install -r returned Success, am start -W Status ok
  (launch state UNKNOWN), process alive, both packages listed and microphone denied.
  No visible frame, real audio playback or model import verified. Seeking scans authenticated
  pages but skips decoding before the warm-up. Call sides are visual turns only.
* V2 Gradle command BUILD SUCCESSFUL in 68s. App 44/44, Xposed 5/5, lint 0 errors / 23 warnings.
  R8 metadata warnings persist. APK bytes arm64 17930232, x86_64 19742890. Both passed zipalign,
  0x4000 ELF and dexdump hook/client checks. Xposed runtime stdlib and annotations only.

### V2-10 Audit Bugfixes & V3 Work Order Planning (2026-12-12)

* Independent review of `V2-01`–`V2-10` verified the architecture and fixed 3 issues:
  1. `SegmentStore.markTierMigrated` / `SqlcipherSegmentStore.markTierMigrated` / `SegmentIndex.migrateStaging` now update `size_bytes` to the CE `EVC/01` length on DE→CE migration so `NightlyAiBatchWorker` does not misclassify migrated segments as corrupt (`file.length() != row.sizeBytes`), with regression coverage in `HotVaultCryptoTest.retryMigrationMatchesExistingCeFileAndUpdatesSizeBytes`.
  2. `StorageTierManager.migrateEncrypted` now loops `right.read` across chunk boundaries and compares only the valid `0 until n` slice without API-33-only `Arrays.equals` overloads.
  3. `MemoryScreen` playback `Slider` clamps `durationMs.coerceAtLeast(1L)` to prevent zero-width range issues, adds unique keys to `LazyColumn` `state.hits`, and zeroes nested `Scaffold`/`TopAppBar` insets in `DebugConsoleScreen`.
* Split Phase 3 (`V3-01`–`V3-10`) into atomic Codex work orders in [workorders/README.md](../workorders/README.md) and updated [ROADMAP.md](ROADMAP.md).
* Post-final-edit verification:
  * `cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose` → `1/1` passed (`ECHOVAULT_HAS_OPUS=1`, 0.08s).
  * `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon` → `BUILD SUCCESSFUL` (app `45/45`, xposed `5/5`, lint `0` errors / `28` warnings, `:xposed-module` runtime classpath `kotlin-stdlib` + `annotations` only).
  * `python3 scripts/verify_v2_apks.py` → `PASS` on `arm64-v8a` (17,940,884 bytes) and `x86_64` (19,753,538 bytes), all 6 `.so` per ABI `PT_LOAD 0x4000`, signature/identity/ZIP/Xposed verified.

### V2-10 (2026-12-12)

* Added binary audit, read-only device snapshot, debug-only aggregate metrics and
  disposable SQLCipher migration, AES seek, FTS5 and deletion boundary probe.
  [Commands, checksums, evidence and pending cases](V2_DEVICE_VERIFICATION.md).
* CTest 1/1 passed. V2 Gradle command BUILD SUCCESSFUL in 59s. App 44/44, Xposed 5/5.
  Lint 0 errors / 28 warnings, R8 Kotlin metadata warnings. Hook runtime stdlib and
  annotations only. Both ABI audits passed including 12 ELF files and dexdump.
* Android 13 arm64 install -r Success. APK hash matched. Both IDs present, no active
  EchoDebug Guardian or :ai observed. External model hashes matched. Synthetic probe
  passed with 10,000 rows, 30 warm SQLCipher queries and P95 2.024 ms.
* PENDING_DEVICE for live audio, playback, RAM deletion, SOS timing, interrupted migration,
  one-hour charging ASR and unplug cancellation. Phone was awake on battery.
  PENDING_PRIV_DEVICE for system hooks, locked boot, Doze and VOICE_CALL.
  Skipped production module packaging to preserve V1 isolation.

### V2-11 (2026-12-12) · PARTIAL

* The six guardian components, private AIDL, diagnostic snapshots, RAM settings and
  export, acknowledged deletion, SOS review lifetime, SQLCipher timeout and file locks
  are implemented. Existing hook callbacks have runtime and linkage guards. No system
  process-management bypass, privacy suppression or privileged recording restart was
  added. The module helper is unchanged. No phone access, merge or soak restart.
* Local checks on this working tree, including pre-existing uncommitted audit fixes:

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
bash -n scripts/verify_v2_device.sh
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
export PATH="$JAVA_HOME/bin:$PATH"
python3 scripts/verify_v2_apks.py
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.1.0-v1.zip
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:assembleDebug --no-daemon
python3 scripts/verify_v2_apks.py
```

* Shell syntax exit 0. CTest 1/1, ECHOVAULT_HAS_OPUS=1, 0.08 s total.
  Gradle BUILD SUCCESSFUL in 1m 13s. App 50/50, Xposed 6/6, lint 0 errors / 27 warnings.
  R8 Kotlin metadata warnings persist. Xposed runtime kotlin-stdlib 2.3.0 and annotations 13.0.
* EchoDebug arm64-v8a 17,960,720 bytes, x86_64 19,773,374 bytes. Production-ID debug
  module BUILD SUCCESSFUL in 44s. ZIP 17,689,074 bytes, arm64 EchoVault.apk 17,960,696 bytes.
  ZIP SHA-256 `76299263e4f08cad557ed5d3e3bf456ad43a62ee60b9afe1d70e8d8ef519ec55`.
  Signature, ZIP, ID, bridge, six manifest placements, private control and dexdump
  HookEntry, SystemServerHook, both existing callback methods and IpcBridgeClient passed.
  NDK 28.2.13676358 llvm-readelf -lW showed 0x4000 for every LOAD in six libraries
  per audited APK. No SystemUiPrivacyHook was built. Restored and rechecked both default
  EchoDebug outputs after module packaging (10s). The module uses debug signing.
* Independently exported the staged source with pinned Opus and verified AAR.
  `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun --no-daemon`
  passed in 28s, App 49/49 and Xposed 6/6. The additional working-tree test belongs
  to the prior migration audit. Both suites include the separate JVM exclusion check.
* PENDING_DEVICE for UI/guardian process death, SOS cancellation, live native reset,
  concurrent SQLCipher and file operations. PENDING_PRIV_DEVICE for boot and Telecom.
