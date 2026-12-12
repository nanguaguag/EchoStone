# Work Order `V2-11`: P0 `:guardian` Process Isolation, Domestic ROM Anti-Kill & Invisible Keep-Alive

* **Status**: `TODO` *(P0 Blocker before 7-day soak restart)*
* **Modules**: `:app` (`service/`, `boot/`, `ipc/`, `audio/`, `storage/`, `sos/`, `ui/`, `AndroidManifest.xml`, `build.gradle.kts`), `:xposed-module`, `magisk-module/`
* **Depends On**: `V2-10`

---

## 1. Objective

Deliver **zero-touch, swipe-proof, system-level continuous capture** on rooted Chinese OEM ROMs (MIUI / HyperOS `SwipeUpClean` / `LockScreenClean` / `Greeze` / `SmartPower` / `Millet`, ColorOS `Hans`, OriginOS, OneUI):
1. Isolate all background capture, Telecom `InCallService`, Direct Boot, and Xposed bridge components into a dedicated **`android:process=":guardian"`** process so swiping away or killing the UI task (`MainActivity`) **never interrupts capture or kills the listener**.
2. Upgrade `magisk-module/` + `priv-app` boot-start + `packageMagiskModule` so the production `com.melonhu.echovault` Magisk ZIP builds cleanly (`< 20 MB` per ABI) and automatically starts `:guardian` on boot without manual UI interaction.
3. Implement **P0 mandatory** LSPosed `system_server` + `com.android.systemui` hooks (`OomAdjuster`, `ProcessManagerService` `SwipeUpClean` / `LockScreenClean` / `Greeze` / `Millet` / `Hans` bypass, and optional self-only stealth mode hiding EchoVault's own status-bar notification / green mic dot while keeping third-party privacy indicators and SOS emergency calls/alarms 100% intact per `ADR-019`).

---

## 2. Architecture & Process Boundary Audit (Critical)

Currently `EchoRuntimeCoordinator`, `CaptureControls`, and `SosCoordinator` are process-local singletons. Moving `EchoKeepAliveService` into `:guardian` without IPC would break UI diagnostics, RAM flashback freeze, 15-minute shredder (`CaptureControls.shredActive()`), and SOS pre-buffer control!

### Process Ownership Table

| Process | Components | Responsibilities |
| :--- | :--- | :--- |
| **`${applicationId}:guardian`** | `EchoKeepAliveService`, `EchoInCallService`, `GuardianControlService`, `EchoBridgeProvider`, `DirectBootReceiver`, `ShredReceiver` | Owns `AudioArbitrator`, `NativeCaptureSink`, `CaptureControls`, `SosBuffer`, `SegmentPublisher`, `EchoRuntimeCoordinator`, and `ISystemBridge` Binder. Zero Compose/UI bloat. |
| **`${applicationId}` (Main UI)** | `MainActivity`, `GuardianArmActivity`, `SosActivity`, `EchoGuardianTileService`, `WorkManager` workers (`RetentionCleanerWorker`, `NightlyAiBatchWorker`), `VaultProbeActivity` | Pure manager/viewer UI + scheduled CE maintenance. Binds `IGuardianControl` to query diagnostics, toggle anti-pollution, trigger RAM freeze, coordinate live native shred, and control SOS recording. Can be swiped away anytime. |
| **`${applicationId}:ai`** | `AiInferenceService` | Isolated ONNX / `sherpa-onnx` inference process (unchanged from `V2-05`). |

---

## 3. Deliverables

### 3.1 Process Isolation & Cross-Process Control (`:app`)
1. **`EchoVaultApp.kt` Process-Aware Initialization**:
   - Inspect `Application.getProcessName()`:
     - `:ai` → return immediately (unchanged).
     - `:guardian` → initialize notification channels and `ACTION_USER_UNLOCKED` receiver ONLY (do not load UI or enqueue WorkManager jobs unnecessarily on pre-unlock).
     - Main process → initialize notification channels, `ACTION_USER_UNLOCKED`, and WorkManager schedulers (`RetentionCleanerScheduler`, `NightlyAiBatchWorker`).
2. **`AndroidManifest.xml` & `IGuardianControl.aidl` (`app/src/main/aidl/com/melonhu/echovault/ipc/IGuardianControl.aidl`)**:
   - Assign `android:process=":guardian"` to `EchoKeepAliveService`, `EchoInCallService`, `EchoBridgeProvider`, `DirectBootReceiver`, `ShredReceiver`, and a non-exported `GuardianControlService` (`directBootAware="true"`, `exported="false"`).
   - Define `IGuardianControl.aidl` + `GuardianControlClient.kt` (clean `ServiceConnection` with timeout/retry and `unbindService` lifecycle):
     - Status snapshot (`serviceRunning`, `guardianArmed`, `activeMode`, `ambientMicOpen`, `foregroundPackage`, `nativeLoaded`, `littleCoresPinned`, `bridgeApiVersion`, `CaptureMetrics`, recent `DiagnosticEvent`s, `ramActive`, `sosAvailable`, `sosRecording`, `sosQueuedPaths`, `sosReviewPending`);
     - Control commands: `setSpeakerAntiPollution(boolean enabled)`, `requestRamFreeze()`, `shredActiveCapture(): boolean` (calls `CaptureControls.shredActive()` inside `:guardian` before `RecentAudioShredder` deletes vault/staging files!), `beginSosRecording()`, `stopSosRecording()`, `clearSosReview()`.
   - Wire `DiagnosticsViewModel`, `TimelineViewModel`, `EchoGuardianTileService`, `RecentAudioShredder`, `MainActivity`, and `SosActivity` to `GuardianControlClient` cleanly so every UI control works identically across process boundaries.
   - Ensure `SqlcipherSegmentStore` sets `PRAGMA busy_timeout=5000` so concurrent `:guardian` (publication) and main-process (UI search / `NightlyAiBatchWorker` / `RecentAudioShredder`) reads/writes never fail spuriously with `SQLITE_BUSY`.
   - Ensure `StorageTierManager` uses a cross-process file lock (`FileChannel.lock()` on a dedicated `.vault.lock` file in DE/CE) inside `withPublicationLock` in addition to the JVM mutex when `:guardian` and main-process shredder/cleaner operate on files concurrently.

### 3.2 Privileged Boot Auto-Start, Magisk Packaging & Watchdog (`:app`, `magisk-module/`)
1. **`RecordingStartPolicy.kt` Privileged FGS Recovery**:
   - Check `context.checkSelfPermission("android.permission.START_FOREGROUND_SERVICES_FROM_BACKGROUND") == PackageManager.PERMISSION_GRANTED` (or privileged system flag).
   - When granted (`priv-app`), `decideBootStartAction` returns `BootStartAction.START` on **ALL API levels 29–36** (including Android 14–16), immediately launching `EchoKeepAliveService` (`:guardian`) on `LOCKED_BOOT_COMPLETED` / `BOOT_COMPLETED` without waiting for user tap; keep `BootStartAction.PROMPT` fallback only if `startForegroundService` throws or lacks privileged grant (`EchoDebug`).
   - Do NOT auto-start `:guardian` if the user explicitly disarmed Guardian (`guardian_armed == false` in DE prefs).
2. **`magisk-module/service.sh` (Strict POSIX `sh`) & `app/build.gradle.kts` Packaging**:
   - Update `magisk-module/service.sh`:
     - Wait for `sys.boot_completed == 1` and verify `/system/priv-app/EchoVault` is mounted;
     - Apply Doze allowlist (`dumpsys deviceidle whitelist "+$ev_package"`) **by default** (remove requirement for manual `enable-doze-helper` marker file, keeping opt-out via `disable-doze-helper` if ever needed);
     - Grant `appops set "$ev_package" RUN_IN_BACKGROUND allow` and `RUN_ANY_IN_BACKGROUND allow`;
     - If Guardian is armed in DE prefs (`/data/user_de/0/$ev_package/shared_prefs/echovault_de_boot_prefs.xml` contains `name="guardian_armed" value="true"`) and `:guardian` process is not running, invoke `am start-foreground-service -n "$ev_package/com.melonhu.echovault.service.EchoKeepAliveService"` (fallback `am startservice`) to guarantee immediate boot-time resurrection.
   - Update `packageMagiskModule` in `app/build.gradle.kts`:
     - Support ABI-split debug APKs (`splits.abi` enabled) via configurable `-PechoMagiskAbi=arm64-v8a` (default `arm64-v8a`), packaging `app-$abi-debug.apk` as `system/priv-app/EchoVault/EchoVault.apk` and asserting packaged APK `< 20 MB` and `com.melonhu.echovault` production ID when building the Magisk ZIP (`-PechoInstallId=com.melonhu.echovault`).

### 3.3 P0 Domestic ROM Anti-Kill & Invisible Stealth Hooks (`:xposed-module`, `:app`)
1. **Extend `ISystemBridge.aidl` & `EchoBridgeProvider.kt`**:
   - Add UID-verified methods (`Process.SYSTEM_UID` + system-package check for `com.android.systemui`):
     - `boolean isAntiKillProtected()` (true when Guardian is armed in DE prefs or active)
     - `boolean isStealthModeEnabled()` (reads DE pref `stealth/enabled`, default `false` on `EchoDebug`, `true` or user-toggleable on privileged `EchoVault`)
   - Update `IpcBridgeClient.kt` to cache `antiKillProtected` and `stealthModeEnabled` asynchronously on its background worker (refreshing on heartbeat, boot, and periodic/event triggers) so **hot-path hooks NEVER perform blocking Binder calls**.
2. **P0 `SystemServerHook.kt` Anti-Kill Engine (`android` process)**:
   - **Pure `xposed-module` red line**: zero Compose, DB, Coroutines, or AI dependencies; every hook wrapped in `LinkageError`/`NoSuchMethodError`/`RuntimeException` guards so ROM updates NEVER bootloop `system_server`.
   - Implement `AntiKillPolicy.kt` (pure unit-testable decision logic) + `SystemServerHook` hooks for:
     - **MIUI / HyperOS `ProcessManager` (`SwipeUpClean`, `LockScreenClean`, `OneKeyClean`, `AutoClean`)**: hook `com.miui.server.process.ProcessManagerService` / `ProcessKiller` / `ProcessPolicy` (`kill`, `killProcess`, `forceStopPackage`, `killBackgroundProcesses` taking `ProcessConfig` or package/process args) — when target matches `com.melonhu.echovault` (`:guardian`) and `antiKillProtected` is true and policy is NOT explicit Settings user Force-Stop / Uninstall, strip `com.melonhu.echovault` from kill targets or skip killing `:guardian` while still allowing the UI task (`MainActivity`) to close cleanly from Recents!
     - **MIUI / HyperOS `GreezeManager` / `SmartPower` / `PowerMillet` & ColorOS `Hans` / AOSP `CachedAppOptimizer`**: guard freeze/suspend methods (`freezeProcess`, `freezePids`, `uidFreeze`, etc. via `findClassIfExists`) so `com.melonhu.echovault:guardian` UID/PID is never frozen while audio capture is active.
     - **`OomAdjuster` Priority Protection**: hook `com.android.server.am.OomAdjuster` (`computeOomAdjLSP` / `applyOomAdjLSP`) / `ProcessRecord` to pin `com.melonhu.echovault:guardian` to protected priority (`oom_adj <= 0` / persistent-service tier, never cached/killed by LMKD during normal operation).
     - **Stealth Notification Suppression (when `isStealthModeEnabled()` is true)**: in `NotificationManagerService` (`enqueueNotificationInternal`), suppress posting or hide/minimize `EchoKeepAliveService`'s persistent `echovault_guardian` notification (and optionally `EchoInCallService` ongoing notification) ONLY when `stealthModeEnabled` is true AND `:guardian` is anti-kill protected — while NEVER suppressing `CHANNEL_BOOT_PROMPT` error prompts or SOS review notifications (`NOTIFICATION = 3103`).
3. **Self-Only Microphone Privacy Indicator Stealth (`com.android.systemui` in `:xposed-module`)**:
   - Add `com.android.systemui` (and `com.miui.securitycenter` if needed) to `xposed-module/src/main/res/values/arrays.xml` and `HookEntry.kt`.
   - Implement `SystemUiPrivacyHook.kt`: hook `PrivacyItemController` / `AppOpsPrivacyItemMonitor` (or `MiuiPrivacyChip` / `PermissionUsageMonitor` defensively across Android 12–16) to filter out **ONLY `com.melonhu.echovault`** when `stealthModeEnabled` is true (verified asynchronously via `IpcBridgeClient`).
   - **Hard Safety Guard**: NEVER filter out camera/location or any third-party app's microphone privacy dot! NEVER alter emergency calls (`110/119/120/911`) or alarms (`ADR-017` SOS review remains visible and user-confirmed).
4. **Stealth Toggle in Settings UI (`DebugConsoleScreen.kt`)**:
   - Expose a clean toggle in Console ("无感隐身模式 / Stealth Keep-Alive", backed by DE pref `stealth/enabled`) showing current `:guardian` PID/process isolation status, LSPosed `antiKill` hook heartbeat status, and Doze/autostart status.

### 3.4 Unit & Build Tests
1. **`AntiKillPolicyTest.kt` (`:xposed-module`)**:
   - Test `SwipeUpClean`, `LockScreenClean`, `AutoClean`, `Millet/Greeze` freeze vs explicit Settings `ForceStop` / `Uninstall` discrimination; verify UI task close (`removeTask`) does not kill `:guardian`; verify privacy filter only matches `com.melonhu.echovault` mic item and preserves all third-party apps + camera/location items.
2. **`GuardianProcessControlTest.kt` (`:app`)**:
   - Test `RecordingStartPolicy` privileged `START_FOREGROUND_SERVICES_FROM_BACKGROUND` boot-start on API 29–36 vs unprivileged fallback; test `GuardianControlClient` state mapping and cross-process shred coordination contract; verify `SqlcipherSegmentStore` sets `busy_timeout`.
3. **Binary & Script Audit**:
   - Verify `sh -n magisk-module/*.sh`.
   - Verify `:xposed-module:dependencies --configuration debugRuntimeClasspath` remains strictly `kotlin-stdlib` + `annotations` only.
   - Verify `dexdump` retains `HookEntry`, `SystemServerHook`, `SystemUiPrivacyHook`, `IpcBridgeClient` under Debug R8.
   - Verify `packageMagiskModule` with `-PechoInstallId=com.melonhu.echovault` builds a `< 20 MB` Magisk ZIP containing `system/priv-app/EchoVault/EchoVault.apk` (with `arm64-v8a` `0x4000` ELF alignment).

---

## 4. Acceptance & Verification Commands

```bash
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
```

## 5. Commit Standard

Update `docs/DECISIONS.md` (`ADR-019`), `docs/ARCHITECTURE.md`, `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(keepalive,xposed,magisk): isolate :guardian process with P0 anti-kill and stealth mode [V2-11]`
