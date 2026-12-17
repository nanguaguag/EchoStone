---
name: echovault-m3-redesign
description: >-
  Material 3 Expressive visual and information-architecture redesign runbook for EchoVault
  Jetpack Compose UI (`:app`). Use whenever redesigning, polishing, or refactoring screens,
  themes, navigation, or dialogs under `app/src/main/kotlin/com/melonhu/echovault/ui/` or `sos/`.
---

# EchoVault Material 3 UI Redesign Skill

Use this runbook to elevate EchoVault from an engineer-assembled console into a cohesive,
high-craft **Quiet Acoustic Vault** Material 3 (`1.4.0` / Compose BOM `2025.12.00`) application
while preserving 100% real backend wiring and full capability visibility.

---

## 1. Non-Negotiable Functional Integrity Rules (Anti-Fake-UI Contract)

1. **Zero Decorative or No-Op Controls**:
   - Every `Button`, `Switch`, `Chip`, `Card`, `Slider`, `TextButton`, and `IconButton` MUST bind to
     a real `ViewModel` state/action, `AppLockGate`, `GuardianControlClient` IPC call, or
     verified encrypted Store/SharedPreferences persistence.
   - Never add mock toggles, hardcoded demo numbers, fake waveforms, placeholder charts, or
     switches whose state lives only in transient `remember { mutableStateOf(...) }` when the
     underlying setting persists across navigation or process restarts.
2. **State Echo & Persistence Hygiene**:
   - Selected states (such as active KWS wake phrase in `"kws"`, Wi-Fi download constraint,
     enrolled voiceprint filters, active Scene rules, bound Cold Config URL) MUST load from real
     storage/ViewModel on entry and visually reflect the active value.
   - Whenever a prerequisite blocks an action (e.g., `dashcam` / `sosEnabled` requiring
     `:guardian` to be stopped; `preferHotword` requiring `!stealthMode && !minimalNotification`;
     `ColdConfig.save` forbidding `base` host change once bound; `Classroom` / `Exobrain`
     requiring models + thermal/RAM readiness), display the **exact reason** inline beside the
     control and keep disabled state deterministic.
3. **Expose All Real Backend Capabilities**:
   - Never hide, orphan, or delete real V1–V4 capabilities during UI cleanup. Surface existing
     flags (`SegmentRecord.FLAG_PINNED`, `FLAG_INSPIRATION`, `FLAG_SLEEP`, `FLAG_RAM_FLASHBACK`,
     `FLAG_REDACTED`), segment context metadata (`btDeviceName`, `peerDisplayRedacted`,
     `foregroundAppPkg`, `wifiSsid`/`cellId` privacy grouping, `coldArchiveKey`, `asrStatus`),
     background AI/Cold/Retention policy readiness (`AiBatchPolicy` / `LlmPolicy`), SOS triggers,
     and full `DiagnosticsUiState` fields cleanly in the appropriate hierarchy.

---

## 2. Aesthetic Direction: Quiet Acoustic Vault (Material 3 Expressive)

- **Visual Personality**: Calm, tactile, acoustic-instrument precision. Deep acoustic slate/cyan
  (`VaultLightColors` / `VaultDarkColors` fallback when dynamic color is off, full Material You
  `dynamicColor` support on Android 12+).
- **Surface Tonal Layering**: Replace flat undifferentiated `Card(...)` stacks with M3 container
  elevation tokens (`surfaceContainerLowest` -> `surfaceContainerLow` -> `surfaceContainer` ->
  `surfaceContainerHigh` -> `surfaceContainerHighest`), using `primaryContainer` / `errorContainer`
  sparingly for Hero states and destructive confirmations.
- **Root `Surface` Content Color**: Wrap full-screen pushed subpages and standalone routes in Material 3
  `Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground)`
  instead of bare `Column(Modifier.background(...))`, so `LocalContentColor` never falls back to
  default black in Dark Mode.
- **Concise UI Copy**: Keep labels, subtitles, help text, and status banners terse and direct; avoid
  parenthetical mini-tutorials or multi-clause filler while keeping critical destructive/safety
  warnings intact.
- **Typography & Tabular Numerals**: Complete `VaultTypography` across display/headline/title/
  body/label roles. Apply `fontFeatureSettings = "tnum"` on all timestamps, audio durations,
  segment counters, byte transfers, and acoustic dose bars so digits never jitter during playback
  or downloads.
- **Iconography Over Raw Emoji**: Ban raw Unicode Emoji (`🔥`, `💡`, `●`) as UI badges or filter
  icons. Replace them with `Icons.Outlined.*` / `Icons.Rounded.*` paired with compact M3 tonal
  status chips (`Surface` + `labelSmall`).
- **Motion (Native Compose Only)**: Use `AnimatedContent` / `AnimatedVisibility` /
  `animateColorAsState` / `animateFloatAsState` and custom `Canvas` waveforms/pulse rings.
  Preserve crisp transitions without unnecessary heavy animations.
- **Edge-to-Edge & Reachability**: Respect `enableEdgeToEdge()`, `WindowInsets`, `imePadding()`,
  minimum `48.dp` touch targets, and clear reading widths (`NavigationBar` on compact screens,
  `NavigationRail` on `>= 600.dp`).

---

## 3. Hard Technical & Test Guardrails

1. **Strict APK Size Ceiling (`< 30,000,000` bytes)**:
   - `app-arm64-v8a-debug.apk` and `app-x86_64-debug.apk` must stay under the `30,000,000`-byte cap.
   - **DO NOT** add heavy UI libraries (Lottie, Coil, large font files, PNG/WebP hero illustrations,
     third-party chart kits) or broaden `resourceConfigurations` beyond `listOf("zh", "en")`.
   - Use Compose `Canvas`, `androidx.compose.material3`, and `material-icons-extended` (trimmed by
     R8) only.
2. **Thread & Xposed Safety (`AGENTS.md`)**:
   - Zero blocking I/O, `runBlocking`, `Thread.sleep`, `File(`, `getSystemService(`, or
     `NativeAudioEngine.` inside UI Composables. Keep all I/O inside ViewModels (`Dispatchers.IO`)
     or guarded helper coroutines.
   - Keep `FLAG_SECURE` in `MainActivity` and `SosActivity`, and call `gate?.suppressNextStopLock()`
     before launching any SAF document picker, runtime permission dialog, or system Settings intent.
3. **Protect Existing UI/State Unit Tests**:
   - Keep `V4UiStateTest` constraints intact (`DebugConsoleScreen.kt` MUST NOT reference
     `NativeStats(`, `state.events`, or `state.vault`; keep diagnostics in
     `DeveloperDiagnosticsSheet`).
   - Preserve `V3UiStateTest`, `V4UiStateTest`, and `PlaybackAndSearchUiTest` public/internal
     contracts (`SearchFilters`, `TimelineState`, `waveformBars`, `debouncedSearch`, `selfBubble`,
     `recoveryWords`, `dosimeterFraction`, `sourceDisplayLabel`, `emotionDisplayLabel`,
     `OfflineQrMatrix`, `SetupTarget`, `DiagnosticsUiState`, `PrivilegeSnapshot`, `readiness()`),
     or update tests carefully only when deliberately expanding state fields.
   - Keep existing accessibility `contentDescription` hooks (`"录音守护"`, `"外放时暂停录音"`,
     `"低打扰通知"`, `"隐藏自身麦克风绿点"`, `"优先尝试 HOTWORD"`, `"仅用内存"`, etc.).

---

## 4. Reference & Closed-Loop Verification Workflow

Execute screens **one atomic work package at a time** (per `docs/UI_REDESIGN_PLAN.md`):

1. **Read Contracts First**: Read the target `.kt` file(s), bound ViewModel/Store/Service code, and
   `docs/UI_REDESIGN_PLAN.md` section for that ticket. Verify every button's exact backend target.
2. **Optional Mobbin Design Lookup**: If the Mobbin MCP plugin has active paid access in the
   session, run `mobbin_mobbin` tools under Mobbin `best-practices` & `search` rules for structural
   patterns on that single screen (`platform = "ios"`). If Mobbin returns a plan/auth refusal, do
   not retry — proceed cleanly with Material 3 tokens and real-device screenshot iteration.
3. **Implement Cleanly**: Refactor the screen/component with zero business-logic drift and add/update
   unit tests for any new ViewModel state fields (e.g., persisted KWS phrase or Wi-Fi download pref).
4. **Build & Host Gate (Mandatory Every Ticket)**:
   ```bash
   export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10; export PATH="$JAVA_HOME/bin:$PATH"
   export ANDROID_HOME=/Users/huzongyao/Library/Android/sdk
   ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
   python3 scripts/verify_v2_apks.py
   ```
   Confirm `0` unit test failures, `0` lint errors, and both `arm64-v8a` & `x86_64` APKs pass
   `< 30,000,000` bytes.
5. **Real-Device Visual Critique (Light + Dark Mode)**:
   Pass `-PechoInstallId=com.melonhu.echovault` when installing onto a `com.melonhu.echovault`
   device (`./gradlew -PechoInstallId=com.melonhu.echovault :app:assembleDebug` or via
   `verify_v4_device.sh`), then run `bash scripts/verify_v4_device.sh --inspect <SERIAL>`. Note that
   `MainActivity` enforces `FLAG_SECURE`, so `adb exec-out screencap` returns empty on secure
   windows unless inspected via `uiautomator dump` or on-device view hierarchy checks alongside Light
   and Dark theme verification.
