# EchoStone System Architecture (SSOT)

* **Document Status**: Engineering Single Source of Truth (v1.2 — synced to V4 `0.4.0-v4` / ADR-025)
* **Target Platform**: Android 10 – 16 (`API 29` – `API 36`) on rooted devices (`Magisk` / `KernelSU` / `APatch` + `LSPosed`)
* **Core Paradigm**: `Privileged System Base (priv-app)` + `Real-Time Native Acoustic Engine (C++20 / NDK)` + `Minimal Scope Xposed Hooks (LSPosed)` + `Deferred Offline AI Pipeline (V2/V3)`

---

## 1. Android Build & Toolchain Baseline

| Parameter | Baseline Setting | Rationale |
| :--- | :--- | :--- |
| **ApplicationId** | `com.melonhu.echovault` | Production only. V2 uses `echoInstallId=com.melonhu.echodebug` for ordinary installs. Production ID kept consistent with `privapp-permissions-echovault.xml`. |
| **minSdk** | `29` (Android 10) | Required for `AudioPlaybackCapture` (V3), scoped DE/CE storage APIs, and modern `InCallService` + `VOICE_CALL` compatibility. |
| **targetSdk** | `35` (Android 15) *(Recommended)* | Stable modern behavior baseline; avoids Android 16 strict enforcement surprises in V1 while honoring Android 15 FGS & 16KB rules. |
| **compileSdk** | `37` (`android.suppressUnsupportedCompileSdk=37`) | Required by `io.github.libxposed:service:102.0.0` (ADR-025); `targetSdk` remains `35` for stable runtime behavior. |
| **AGP / Gradle Wrapper** | `AGP 8.13.0` / `Gradle 8.13` | Avoids AGP 9.0 DSL breaking changes (`BaseExtension` removal) against third-party Xposed/KSP plugins while supporting Kotlin 2.3. |
| **Kotlin / JVM Toolchain** | `Kotlin 2.3.0`, **JDK 21** | Gradle toolchain pinned to JDK 21 to prevent local system JDK 26 shim incompatibility. |
| **Global UI Standard** | **Latest Material 3** (`Compose BOM 2025.12.00` / `material3 1.4.x`) | Mandatory global UI standard with dynamic color (`Build.VERSION_CODES.S+`), M3 surface hierarchy, and zero Material 2 fallback. |
| **NDK / SDK CMake** | `NDK 28.2.13676358` (r28) / `CMake 3.22.1+` | NDK r28 provides default 16KB ELF page-size alignment mandatory for Android 15/16 devices. |
| **C++ Standard** | `C++20` (`-Wall -Wextra -Wpedantic`) | Enables `std::span`, concepts, clean RAII, and identical host/target compilation. |
| **Target ABIs** | `arm64-v8a` (primary), `x86_64` (emulator) | Covers modern Android 10–16 rooted devices and local x86_64 emulator testing. |

---

## 2. Logical Architecture & Layer Separation

```text
+======================================================================================+
| :app (Kotlin / Jetpack Compose) — User Space & Orchestration                         |
|  • V1 Debug Shell UI (Service status, permission diagnostics, toggles, redacted logs)|
|  • AudioArbitrator (InCallService + AudioRecordingCallback + Media anti-pollution)    |
|  • DirectBootReceiver & StorageTierManager (DE staging -> CE hot vault migration)    |
|  • RetentionCleaner (30-day rolling hot vault pruning via WorkManager)               |
|  • V2/V3 Abstract Ports: IAsrEngine, ILlmSummarizer, IHotVaultCrypto, IColdBackup    |
+======================================================================================+
          | (JNI: DirectByteBuffer + opaque handle)      ^ (UID-verified Binder via Provider)
          v                                              |
+---------------------------------------+  +-------------------------------------------+
| :native-audio-engine (C++20 / NDK)    |  | :xposed-module (libxposed API 102)        |
|  [echovault_dsp] (Pure C++20, Host)   |  |  • SystemServerHook (V2: 5x power SOS;    |
|   -> BiquadHpf (120Hz 2nd-order)      |  |    V1: safe identity & IPC ping shell)    |
|   -> EnergyGate (RMS dBFS + ZCR)      |  |  • VoipAudioHook (V3: VoIP capture bypass;|
|   -> RingBuffer (3–5s pre-roll PCM)   |  |    V1: empty scoped hook shell)           |
|   -> IVadDetector (V1: EnergyFallback)|  |  STRICT RULE: Zero UI/DB/AI/blocking I/O  |
|   -> IOpusEncoder (libopus + OggOpus) |  +-------------------------------------------+
|  [echovault_jni] (Android JNI glue)   |
+---------------------------------------+
          ^
          | (Root Privilege Overlay)
+---------------------------------------+
| magisk-module/ (Magisk/KSU/APatch)    |
|  • /system/priv-app/EchoVault/        |
|  • privapp-permissions-echovault.xml  |
|  • (CAPTURE_AUDIO_OUTPUT, etc.)       |
+---------------------------------------+
```

---

## 3. Direct Boot Storage Boundary (DE vs CE) & Boot-Start Policy

### 3.1 Strict Two-Tier Storage Model

Before the user unlocks the lockscreen after a reboot, Android restricts access to Credential Encrypted (CE) storage and CE-bound Keystore keys. EchoVault strictly isolates storage tiers:

| Storage Tier | Context API | Path Layout | Contents | Lifecycle |
| :--- | :--- | :--- | :--- | :--- |
| **DE (Device Encrypted)** | `context.createDeviceProtectedStorageContext()` | `de_files/config/`<br>`de_files/staging/` | • Armed/whitelist preferences (no PII)<br>• Pre-unlock `.opus` staging segments | Accessible at `LOCKED_BOOT_COMPLETED`. Migrated & purged after `USER_UNLOCKED`. |
| **CE (Credential Encrypted)** | `context.filesDir` (default CE context) | `ce_files/vault/audio/YYYY-MM-DD/`<br>`ce_files/vault/db/`<br>`ce_files/models/` | • 30-day rolling `.opus` segments<br>• Metadata DB (SQLite V1 → SQLCipher V2)<br>• Runtime downloaded AI weights (V2/V3) | Accessible ONLY when `UserManager.isUserUnlocked == true`. |

**Hard Rule**: All `android:directBootAware="true"` components (`DirectBootReceiver`, `EchoInCallService`, `EchoKeepAliveService`, `EchoBridgeProvider`) MUST access `StorageTierManager` which blocks any CE read/write while locked. In V2, `de_files/staging/` segments are asymmetrically sealed with a local public key stored in DE so pre-unlock physical dumps cannot expose plaintext audio (private unsealing key stays CE-protected).

### 3.2 Handling Android 14–16 `BOOT_COMPLETED` Microphone FGS Restrictions

Starting with Android 14 and expanded in Android 15/16 (`targetSdk >= 34/35`), calling `startForegroundService()` with `foregroundServiceType="microphone"` directly from `LOCKED_BOOT_COMPLETED` or `BOOT_COMPLETED` throws `ForegroundServiceStartNotAllowedException` for non-exempt callers.

EchoVault handles post-reboot resumption via two distinct paths:
1. **Cellular Calls (`EchoInCallService`) — Always Active in Direct Boot**:
   - Bound directly by system `Telecom` (`android.permission.BIND_INCALL_SERVICE`) when a call starts. System binding grants foreground microphone eligibility even before first unlock (proven BCR architecture).
2. **24h Ambient Guardian (`EchoKeepAliveService`) — Graceful 3-Layer Recovery**:
   - **Android 10–13**: `DirectBootReceiver` attempts to start an armed Guardian. An OS start rejection falls back to the arming notification.
   - **Android 14–16**: `RecordingStartPolicy` posts an arming notification for an armed Guardian that is stopped. The notification and Quick Settings tile open an internal activity that starts the microphone FGS once visible and permission is granted.
   - **Optional Root Doze Helper (`V1-11` / User Opt-In)**: A module-local `enable-doze-helper` marker enables the late-start script. It checks for a completed boot and the mounted privileged package before applying a supported Doze allowlist entry. It does not start a microphone service.

The process registers for `USER_UNLOCKED` at runtime. `BOOT_COMPLETED` retries interrupted migration. The I/O worker copies only sealed OggOpus staging files with a valid final page and publishes each target atomically in CE. It indexes versioned DE sidecars through the CE-only Android SQLite repository before removing the staging files. The sidecar UUID makes retries idempotent.

---

## 4. Cross-Process & Cross-Boundary Communication

### 4.1 `:app` (Kotlin) ↔ `:native-audio-engine` (C++20 JNI)

- **State Ownership**: Zero global mutable state in C++. Kotlin owns an opaque `jlong` native pointer (`EchoAudioEngine*`) created by `nativeCreate` and freed by `nativeDestroy`.
- **Audio Ingress**: Kotlin reads large batches from `AudioRecord` (`500ms–1000ms` buffer = e.g., `25 x 20ms` frames @ 16kHz) into a pre-allocated direct `ByteBuffer` and calls `nativeProcessPcm(handle, directBuffer, sampleCount, timestampMs)`.
- **Thread Pinning**: When processing in dedicated native worker mode or JNI worker loop, C++ optionally applies `sched_setaffinity` to LITTLE cores within the thread’s allowed mask. It reads `/sys/devices/system/cpu/cpu*/cpu_capacity` or falls back to `cpufreq/cpuinfo_max_freq`, and leaves the mask alone if there is no reliable distinction.
- **Audio Egress**: C++ writes finalized RFC 7845 OggOpus `.opus` segments directly to the POSIX directory/file path opened in the active DE/CE tier (or via `ParcelFileDescriptor` FD), returning typed `NativeCompletedSegment` events to the owner via `nativePollCompletedSegment`. A fixed native FIFO provides backpressure when the owner fails to drain it.

### 4.2 `:xposed-module` (`system_server` / VoIP Apps) ↔ `:app` (`priv-app`)

**Problem**:
1. EchoVault is signed with the developer/user key and mounted in `/system/priv-app` via Magisk, NOT signed with the OEM platform key — so `signature` permissions do NOT match `system_server`.
2. Android SELinux `neverallow` rules block `untrusted_app` (e.g., WeChat) from connecting to `priv_app` Unix sockets.

**Solution: Kernel-Verified Binder IPC via `EchoBridgeProvider` (`ContentProvider.call`)**:
- `:app` exposes an exported, `directBootAware="true"` `ContentProvider` (`com.melonhu.echodebug.bridge`).
- **`system_server` (`UID 1000`) → `:app` (V1/V2)**:
  - `system_server` bypasses Android 11+ `<queries>` visibility restrictions automatically.
  - Hook calls `contentResolver.call(BRIDGE_URI, "acquire_system_bridge", ...)`.
  - `EchoBridgeProvider` checks the kernel-reported app ID against `Process.SYSTEM_UID` on acquisition and on each Binder call. The user offset is removed first.
  - Returns an `ISystemBridge` AIDL `IBinder` supporting `oneway` asynchronous notifications (V1: ping/diagnostics; V2: 5x-power SOS trigger).
  - The system-services hook posts a one-shot boot heartbeat to a single worker, where provider acquisition and retries happen.
- **VoIP App → `:app` (V3 Stub Only)**:
  - `system_server` hook acts as a zero-overhead Binder Broker (or `EchoBridgeProvider` validates target VoIP package + session nonce) to hand over an `IVoipStreamSink` Binder carrying a `SharedMemory` (`ashmem`) / `ParcelFileDescriptor` pipe.
- **Anti-Pollution Guarantee**: `:xposed-module` contains ONLY thin Xposed hook entrypoints and AIDL client stubs. Zero Compose, Room, Coroutines bloat, or AI dependencies enter `system_server`.

---

## 5. NDK `libopus` Strategy & Host PC DSP Testing

### 5.1 Dual-Target CMake Architecture (`native-audio-engine/CMakeLists.txt`)

`native-audio-engine` cleanly separates platform-agnostic DSP from Android JNI:
1. **`echovault_dsp` (`STATIC` library)**:
   - Pure C++20. **Zero** `#include <jni.h>`, `<android/log.h>`, or Android NDK symbols.
   - Contains `BiquadHpf`, `EnergyGate`, `RingBuffer`, `OggOpusMuxer`, `IVadDetector`, `IOpusEncoder`, `AudioPipeline`.
2. **`echovault_jni` (`SHARED` library, `if(ANDROID)`)**:
   - Links `echovault_dsp`, Android `log`, and `opus`.
   - Enforces 16KB page-size alignment (`NDK r28` default + explicit linker check).
3. **`echovault_host_tests` (`EXECUTABLE`, `if(NOT ANDROID AND ECHOVAULT_BUILD_TESTS)`)**:
   - Built natively on macOS/Linux Host PCs with `cmake` + `ninja` + `clang++` and executed via `ctest --output-on-failure`.
   - Validates HPF 120Hz pocket-rumble rejection, RMS/ZCR gating & hangover, RingBuffer 3–5s pre-roll continuity, OggOpus CRC/header framing, and Opus encode/decode round-trip without touching a phone.

The muxer writes through a separate POSIX descriptor target. It opens files exclusively with mode `0600` and writes preallocated Ogg pages without a `FILE` buffer. The DSP target's sources and headers stay portable C++20.

### 5.2 `libopus` Resolution Order

CMake resolves `opus` deterministically without breaking offline workflows:
1. **Git Submodule (Primary for Release & Android NDK)**: `third_party/opus` pinned to Xiph release tag (`v1.5.2` or `v1.6.1`), built statically via `add_subdirectory` (`OPUS_BUILD_PROGRAMS=OFF`, `OPUS_BUILD_TESTING=OFF`).
2. **Host System Library (Fast Host PC Dev)**: When `NOT ANDROID` and `ECHOVAULT_USE_SYSTEM_OPUS=ON`, discovers Homebrew/system `opus` via `pkg-config` (verified `opus 1.6.1` installed on host).
3. **CMake `FetchContent` (Optional On-Demand)**: When `ECHOVAULT_FETCH_OPUS=ON`, pulls pinned `xiph/opus` tag.
4. **Stub Fallback (`ECHOVAULT_ENABLE_OPUS=OFF`)**: Compiles `StubOpusEncoder` implementing `IOpusEncoder` so Stage 3 skeleton & DSP tests compile offline before `third_party/opus` is initialized.

---

## 6. Real-Time Audio Pipeline, Concurrency & Anti-Pollution

### 6.1 Frame Processing & Low-Power Scheduling

* **Capture Specification**:
  * Ambient mic: `16,000 Hz`, `Mono (1 ch)`, `PCM_16BIT` (`32 KB/s` raw).
  * Cellular `VOICE_CALL`: `16,000 Hz` (with HAL fallback rate detection), `Stereo (2 ch)` uplink/downlink separation when supported, falling back cleanly to `Mono (1 ch)`.
* **Large-Buffer Burst Processing**:
  * `AudioRecord` configures a `500ms–1000ms` hardware/ring read buffer to reduce AP wakeups from `50 Hz` to `1–2 Hz`.
  * Each burst (`8,000`–`16,000` samples) is sliced inside C++ into **`20ms` (`320`-sample)** DSP/Opus frames on a LITTLE-core-pinned loop.
  * The ambient worker requests 500 ms reads into one reusable direct buffer. A separate control coroutine interrupts a blocked read when arbitration withdraws the mic, so the owner can release hardware before flushing the native stream. The owner restarts on tier changes and ambient resume.
* **3-Stage Filter Funnel**:
  * **L1 — `BiquadHpf`**: 2nd-order Butterworth high-pass filter (`fc = 120 Hz`, `Q = 0.7071`) attenuating pocket fabric friction and wind rumble (`>24 dB` attenuation below `30 Hz`).
  * **L2 — `EnergyGate` + Optional `WebRTC VAD`**: Per-channel RMS dBFS and Zero-Crossing Rate (ZCR) bounds. Either channel can qualify, with both features tested on the same channel. V1 defaults to 125–9000 crossings per second and 1200 ms of hangover. `EnergyZcrVad` exposes the same features through `IVadDetector`. That boundary can also host pure-C `WebRTC VAD (libfvad)` or the deferred V2 Silero VAD.
  * **L3 — `IVadDetector` + `RingBuffer` / RAM Flashback**: Pre-roll retains **3–5 seconds** of recent HPF-cleaned PCM. The optional native RAM-only mode keeps up to **30 minutes** of compressed audio subject to a **5.5 MiB packet byte budget**. Explicit freeze writes the retained packets to OggOpus. The LSPosed trigger is deferred to V2.
* **Encoding & Container**:
  * `libopus` (`OPUS_APPLICATION_VOIP`, `VBR=ON`, `DTX=ON`, `16–32 kbps` dynamic target) muxed into standard **RFC 7845 OggOpus (`.opus`)** segments (immediately inspectable and `sherpa-onnx`-compatible in V2).
  * A disk segment starts at the first retained pre-roll frame and rotates at a configurable frame boundary, with a 300-second default cap. The audio owner serializes ingress, rotation, flush and RAM export.
  * The capture worker drains native completion events after reads and flush. A closed file leaves the capture directory only during publication into its tier. Device staging writes the metadata sidecar before publishing audio. CE publication journals the metadata in the capture directory until SQLite records the segment.

### 6.2 Audio Source Priority & Anti-Pollution State Machine (`AudioArbitrator`)

1. **`CELLULAR_VOICE_CALL`** *(Highest Priority)*: `EchoInCallService` selects an active Telecom call and yields the ambient microphone before starting its own recording thread. The VOICE_CALL source tries 16 kHz stereo then mono before compatible rate fallbacks. The recorder releases the source and seals audio when the selected call stops being active.
2. **`VOIP_BYPASS`** *(V3 Placeholder)*: Triggered by hooked VoIP process signaling active voice/video call.
3. **`EXTERNAL_APP_BACKOFF`**: `AudioManager.AudioRecordingCallback` filters EchoVault's own session IDs and interrupts ambient capture on external activity. A 120 ms debounce follows the last release callback, with a device validation target of **150 ms** to resume. A renewed claim cancels the pending resume.
4. **`MEDIA_PLAYBACK_SUPPRESSED`**: Playback and output-device callbacks refresh `AudioManager.isMusicActive()` and headset presence. If the user grants Usage Access, the foreground package can exempt allowlisted meeting apps. Speaker playback from entertainment or an unknown app suppresses ambient capture. Connected headset output bypasses speaker suppression.
5. **`AMBIENT_GUARDIAN`** *(Default Idle-Active)*: Continuous low-power ambient capture routed via built-in mic (or optional Bluetooth SCO/BLE mic in V3).

---

## 7. V1 Strict Scope vs. V2/V3 Extension Boundaries

| Capability | V1 Scope (Implemented in V1 Roadmap) | V2 / V3 Scope (Interface Placeholder Only in V1) |
| :--- | :--- | :--- |
| **Privilege & Packaging** | Magisk/KernelSU/APatch `priv-app` module, `privapp-permissions` (`CAPTURE_AUDIO_OUTPUT`, `CAPTURE_AUDIO_HOTWORD`, `CONTROL_INCALL_EXPERIENCE`), Direct Boot DE/CE manager | Optional MIUI Millet / ColorOS Hans / `OomAdjuster` hook tuning |
| **Audio Capture & DSP** | `AudioRecord` large buffer, `InCallService` (`VOICE_CALL` + redacted peer metadata), `AudioRecordingCallback` backoff, speaker/app-aware anti-pollution, `BiquadHpf`, `EnergyGate`, `RingBuffer`, `libopus` OggOpus, 30-day cleaner | Optional `WebRTC VAD` L2 / `Silero VAD` L3 (`IVadDetector` impl), 30m ~5.3 MB RAM flashback, context anchors (`fgPkg`/`BT`/`Wi-Fi`), VoIP hook bypass |
| **Xposed Hooks** | Module manifest, `EchoBridgeProvider` UID-verified IPC, `SystemServerHook` (`OomAdjuster` / SOS / Vol-Down shells) & `VoipAudioHook` shells | V2: 5x power SOS, Vol-Down RAM flashback flush, privacy dot & optional `OomAdjuster`; V3: WeChat/TG audio hook |
| **Storage & Security** | Unencrypted DE/CE `.opus` segments (`0700` app-private) + SQLite metadata index + 30-day rolling prune | V2: `SQLCipher` + `FTS5` + ARMv8 `AES-256-GCM` hot chunks + 15m shredder; V3: Permanent local text/byte-offset index + chunked seekable cold archive (`HTTP Range` on-demand playback, X25519 one-way / TEE-escrowed dual modes) |
| **AI & UI Layer** | Compose Material 3 V1 diagnostics shell + `IAsrEngine`, `ILlmSummarizer`, `IVadDetector` ports only | V2: `sherpa-onnx` (`SenseVoice`), WeChat-style speaker-diarized chat-bubble timeline UI; V3: `CAM++`, `CED/Zipformer`, `KWS`, `llama.cpp`/`MNN` 3B LLM in isolated `:ai` process |

Unlocked application startup and unlock delivery enqueue the same unique 24-hour WorkManager retention job. The worker prunes CE recordings strictly older than 30 days, preserving pinned recordings, RAM exports and pending publications. It stages payload deletion by rename inside the index transaction. The next run recovers that rename if interrupted.

The Material 3 diagnostics console reads immutable worker-published counters and loads recent redacted vault records off the UI thread. Its synthetic Opus and RAM freeze checks use app-private cache. Debug APKs are code- and resource-shrunk for the privileged module size budget.

### V2-01 publication boundary

On EchoDebug the native writer still uses a private plaintext capture file until segment close.
The owner journals the completion, syncs encrypted output, atomically renames it and unlinks
the plaintext. A crash before journaling or a failed seal can leave private plaintext in the spool.
Journal recovery runs on the next preparation of that source and tier. DE migration decrypts
directly into the CE encryptor. See ADR-011 and the V2-01 audio envelope contract.

### V2-02 index upgrade

The app process owns migration. On first unlocked database access, a transaction copies
legacy rows with IDs to an encrypted sibling, checks the count and sets schema version 2.
The writer closes and syncs the import before atomic rename. Successful reopen precedes
unlinking the legacy database and journals. Unlink cannot guarantee flash block erasure.
Model workers must use app-owned IPC for database access.

### V2-03 L3 gate

The optional ambient IVadDetector evaluates the pinned Silero graph on L2 candidate
frames. It gates segment start. Existing energy hangover and rotation still control
recording continuity. No weights, JNI headers or inference runtime are linked into DSP.

### V2-04 deletion and RAM mode

The DE preference selects RAM mode at ambient session start. RAM history lasts only
for the lifetime of the capture owner. Interruption or tier change ends this history.
The ordinary app UI can request an encrypted export. The optional shortcut requires
a privileged test device. User-requested deletion from the notification uses an internal
receiver. File overwrite, sync and unlink cannot guarantee flash-layer erasure or roll
back together with database changes after a crash. A locked request only touches DE.

### V2-05 inference

The separate :ai process shares the application UID, not the main process heap.
It skips app startup scheduling and vault initialization. See ADR-015 for the IPC and
per-ABI standalone APK choice. Model imports verify pinned length and digest before rename.

### V2-06 charging-triggered & foreground-cancellable inference (ADR-024)

Local batch transcription (`NightlyAiBatchWorker`) no longer waits for local 02:00 or
unmetered Wi-Fi. Under `TranscriptionPrefs` (`transcribeOnCharging`, default `true`),
WorkManager schedules a charging-constrained hourly periodic worker plus an immediate
one-shot request, optionally requiring `DeviceIdle`/`!interactive` via
`requireScreenOffWhenCharging` (default `false`). Remote cold-archive uploads
(`ColdArchiveWorker`) keep the strict `AiBatchPolicy.eligibleStrict` gate (`charging +
screen off + unmetered Wi-Fi + thermal < SEVERE`). Unattended Qwen 3B summarization keeps
`charging + screen off + thermal < SEVERE + >= 7.5 GB RAM` (no Wi-Fi required).

When `autoTranscribeOnOpen` is enabled (default `true`), opening Echo Home runs pending
`SenseVoice` segments in `:ai` (`options.foreground = true`, `requestId` tracked in
`AiInferenceService.foreground`) with a cancellable progress bar. Foreground runs enforce
`interactive`, `thermal < SEVERE`, `!lowMemory`, and `charging || battery >= minBatteryPercentOnOpen`
(default `20%`), stop on background pause, and suppress auto-restart for the session if cancelled.

### V2-07 optional power shortcut

The system key callback observes only power and volume-down timing. A prestarted worker
handles provider lookup, opt-in checks and one-way IPC after a matching gesture.
The power gesture requests an app review under ADR-017. No system gestures are consumed.

### V2-08 foreground SOS

Foreground requests open review. Background requests use an actionable notification
where permitted. No alarms are disabled. The owner may include a recent coarse location
or the last 50 transcript code points. An offline SMS draft requires explicit selection
and a trusted recipient. Android handles the final send. A local export requires active
ambient capture. Loss of capture or leaving review stops additional audio. No webhook
or unattended network transport is configured.

### V2-09 memory interface

Timeline, local models and diagnostics share the Material 3 shell. Query changes debounce
for 70 ms. I/O, model verification and decoding use background dispatchers. Pause cancels
playback, releases the track and retains the position. The review page continues to follow
ADR-017. The destructive recent deletion action in the UI asks for confirmation.

### V2-10 verification

The debug source set contains a DUMP-permission-gated activity that creates an independent
temporary CE directory, ephemeral keys and synthetic fixtures on an I/O worker. It invokes
the actual database migration, timeline search and vault purge methods. The activity never
calls the global shred entry point or requests audio. The device script only reads state.
See [device evidence and limits](V2_DEVICE_VERIFICATION.md).

### V2-11 Guardian process boundary

The main process owns Compose, playback, the tile and WorkManager. The app-private
`:guardian` process owns both microphone services, Direct Boot migration, the bridge,
the notification deletion receiver and the bound control service. Each process has a
separate heap under the same app UID. Only main schedules nightly and retention work.
The `:ai` service retains its existing startup and power gates.

`EchoVault` is packaged as a `/system/priv-app` module under `com.melonhu.echovault`
with `START_FOREGROUND_SERVICES_FROM_BACKGROUND` and `ADR-019` process-isolation,
domestic ROM anti-kill, and self-only stealth boundaries:
- **Privileged Boot Auto-Start**: When `START_FOREGROUND_SERVICES_FROM_BACKGROUND` is granted,
  `RecordingStartPolicy.decideBootStartAction` returns `BootStartAction.START` across API 29–36
  (launching `:guardian` `EchoKeepAliveService` directly on `LOCKED_BOOT_COMPLETED`,
  `BOOT_COMPLETED`, and `USER_UNLOCKED`); unprivileged installs still degrade to `PROMPT`.
  `magisk-module/service.sh` (strict POSIX `sh`) applies Doze allowlist, `RUN_IN_BACKGROUND` /
  `RUN_ANY_IN_BACKGROUND` AppOps, and resurrects armed `:guardian` after boot by default
  (opt-out via `disable-doze-helper`).
- **Domestic ROM Anti-Kill (`:xposed-module`, `android`)**: `SystemServerHook` + `AntiKillPolicy`
  cache `ISystemBridge.isAntiKillProtected()` asynchronously off hot paths and protect `:guardian`
  against MIUI/HyperOS `ProcessManagerService`/`ProcessKiller`/`ProcessPolicy` (`SwipeUpClean`,
  `LockScreenClean`, `OneKeyClean`, `AutoClean`), `Greeze`/`SmartPower`/`Millet`, ColorOS `Hans`,
  AOSP `CachedAppOptimizer`, and `OomAdjuster` (`curAdj <= 0`), while allowing UI task/main-process
  removal and never blocking explicit Settings Force Stop, Uninstall, emergency calls, or alarms.
- **Minimal Notification & Self-Only Mic Dot Stealth**: `EchoVaultApp` defines
  `echovault_guardian_minimal` (`IMPORTANCE_MIN`, no badge/sound/vibration, `VISIBILITY_SECRET`,
  default enabled in DE prefs) for collapsed low-disturbance FGS notifications. `SystemUiPrivacyHook`
  (`com.android.systemui` scope) queries `EchoBridgeProvider` (`query_stealth_state`) asynchronously
  and filters ONLY EchoVault's own microphone privacy indicator when `stealth_mode` is enabled,
  preserving all third-party apps' indicators, camera/location indicators, and SOS/boot prompts.

The UI observes the private control Binder while subscribed. No UI singleton owns the
microphone. The manifest receiver migrates on boot, the guardian runtime receiver handles
unlock and the main runtime receiver only schedules maintenance. All three DE settings
(armed, RAM and SOS) are read and written in the guardian process. User-confirmed SOS
export is leased to the review activity and stops on stop, rotation or Binder death.
A help request can also post an actionable notification. Opening review clears it.

Publication, retention, pin updates, deletion and migration share a reentrant JVM lock
and one DE file lock. Database initialization and key initialization have separate
locks. Order when nested is publication, database open, key initialization. No client
waits for a native reset while holding a file lock. Database writes use DELETE journaling
with a 5 s busy timeout. Timeouts, crashes and filesystem errors can still interrupt a
multi-file operation. The V2-01 and V2-04 limitations continue to apply.

### V3-01 cold storage

On `main` (`v0.3.0-v3`), retention keeps CE metadata and search rows permanently until
explicitly shredded or erased; on the earlier EchoDebug development branch without remote
cold config, unindexed/unverified payloads remain local past 30 days. The worker rechecks
the verified archive relation and protected flags in a transaction under the existing publication
lock. Eviction commits a payload marker. Recovery restores uncommitted renames. Unindexed and
unverified payloads remain local, so storage can grow beyond 30 days without working backup.

A caller on an I/O worker selects the date bucket and cutoff. ColdArchiveStager reads
sealed CE inputs outside the publication lock, checks cancellation between blocks,
syncs ciphertext and stages offsets in one SQLCipher transaction under the lock. A crash
before SQL commit may leave an unreferenced encrypted file. V3-02 owns remote verification.
No change to the guardian, bridge or inference Binder contracts.

### V3-02 cold sync

Main schedules a constrained worker. Without an enrolled recipient and configured HTTPS
destination, no upload can occur. Main owns authenticated hot reads, encrypted staging
and database transactions under ADR-015. The private :ai service receives a read-only
ciphertext descriptor and transient destination parameters. It runs the upload and HEAD
check synchronously on a Binder worker. Only a successful response permits publication.
Both processes apply AiBatchPolicy. Main monitors every 250 ms and the child checks
between chunks. Screen-on and power disconnect reuse batch abort. User-selected playback
reads on the existing I/O dispatcher. No background capture service is started.

### V3-03 foreground access, disguise, duress wipe & pinned evidence

MainActivity hosts an opaque M3 lock overlay driven by androidx.biometric.BiometricPrompt and
optional salted Argon2id normal/duress PINs (DuressWipeManager), locking on background stop
without unmounting in-app SAF document pickers. LauncherDisguiseManager switches between
LauncherDefaultAlias (回响之石) and LauncherDisguiseAlias (备忘录, `@mipmap/ic_launcher_memo`),
opening a real Material 3 Expressive Memo shell (`MemoDisguiseScreen`) until the user long-presses
the bottom-right floating `+` button to enter the main vault (re-hiding on background stop). Duress
PIN entry runs a 3-process teardown (cancelling WorkManager and manual AI runs, calling
IGuardianControl.stopAndWipeForDuress(), closing SQLCipher, wiping CE/DE keys & audio, deleting
Keystore aliases) and enters an empty Memo decoy (`decoyOnly = true`). EvidenceAnchorManager
supports offline TSQ/TSR and explicit user-initiated HTTPS RFC 3161 submission.

### V4 Manual & Reactive Offline AI Pipeline, LSPosed 102 & Unified Routing

- **Unified Offline AI Pipeline (`ManualAiCoordinator` + `ManualAiBatchService`)**: Runs all installed
  stages sequentially (`SPEAKER -> ASR -> HEALTH -> VECTOR -> DIGEST`) in two modes: `AUTO_FOREGROUND`
  (automatically starts on app resume and reactively re-triggers when new segments arrive while the app
  stays open; pauses cleanly on background) and `MANUAL_BACKGROUND` (`ManualAiBatchService`
  `foregroundServiceType="dataSync"`, continues across background transitions). Qwen 3B compiles
  `llama.cpp` with `-O2`, dynamically selects 2–4 CPU threads, caches verified GGUF `(size, mtime, sha256)`,
  targets recent un-digested days with transcripts (including today & yesterday), caps chunks to 4
  representative blocks per day, and surfaces explicit thermal/memory/RAM diagnostics.
- **Modern `libxposed` API 102 (`io.github.libxposed:api:102.0.0` + `service:102.0.0`)**: `:xposed-module`
  migrated off legacy `de.robv.android.xposed` (`assets/xposed_init`) to `XposedModule` +
  `META-INF/xposed/{module.prop,java_init.list,scope.list}` (`minApiVersion=101`, `targetApiVersion=102`)
  while keeping runtime deps strictly `kotlin-stdlib` + `annotations`. `LsposedServiceBridge` in `:app`
  binds `XposedServiceHelper`, reads live `getScope()` and `getRunningTargets()`, drives the top
  collapsible Settings status card, and automatically mirrors scoped user apps into DE `voip_hooks`.
- **Unified Routing (`AppNavigator`)**: Centralizes all tabs (`MainTab`) and pushed subpages
  (`AppRoute`) under a single `BackHandler` in `MemoryScreen` and suppresses `AppLockGate` stop-lock
  around in-app `SosActivity` launches, eliminating conflicting `BackHandler`s and accidental returns to
  Memo disguise mode. `MagiskModuleExporter` is integrated both in first-launch `OnboardingFlow` (Step 1)
  and the top Settings status card.

### V3-04 VoIP bypass & communication backoff

CommunicationBackoff observes AudioManager communication mode and yields ambient capture via
EXTERNAL_APP_BACKOFF (communicationModeActive). For opted-in whitelisted VoIP apps, VoipAudioHook
(:xposed-module, kotlin-stdlib + annotations only) acquires a UID+package-verified IVoipStreamSink
from EchoBridgeProvider, streams PCM non-blockingly over a ParcelFileDescriptor pipe into
VoipCaptureReceiver (:guardian), and preempts ambient capture via VOIP_BYPASS (priority #2) with
Binder linkToDeath cleanup.

### V3-05 ambient route and scenes

The guardian waits for an initial scene decision under a supervisorScope. Input device callbacks
and a 15-second policy refresh drive route changes. Scene-only updates (bitrate/sleep) apply in
place via nativeSetMode() without tearing down RAM flashback or SOS rings; only input device or
privacy-mute transitions reopen AudioRecord. AndroidMicCaptureSource waits briefly for async BT
SCO routing settle and falls back to platform default on failure. Silero VAD runs for both amb
and bt mono 16 kHz capture.

### V3-06 speaker attribution

Main owns CE profiles. The existing gated worker sends authenticated Ogg and bounded
profile copies to :ai. Opt-in enrollment queues the first four seconds of a pinned
sample. The user must select single-speaker audio with permission. No new microphone
recording is requested. A segment owns one extractor, each inference owns a stream.
When absent the optional model leaves the original ASR window intact with no guessed
speaker identity. Similarity scores are heuristics and must never authenticate a user.

### V3-07 acoustic events & live KWS

`NightlyAiBatchWorker` paginates `pendingHealth()` in `:ai` under `TranscriptionPrefs` charging gates (ADR-024/ADR-025),
computing AudioSet 527 snore/bruxism/cough/sneeze/breathing-gap counts plus nominal >85 dB SPL
exposure_ms in SQLCipher v10. Optional live KWS (KwsTriggerDetector + SherpaLiveKwsBackend) runs
with a pre-allocated float scratch buffer on already-captured NativeCaptureSink PCM bursts (no
second microphone), resets cleanly on shred_recent/close, and sets FLAG_INSPIRATION|FLAG_PINNED.

### V3-08 hybrid search

Batch utterance vectorization runs behind the :ai power gate; interactive single-query embedding
uses foreground-only IAiInference.embedQuery(text) (UID + screen-on + thermal gated) with RRF k=60
fusion over SQLCipher + sqlite-vec. libonnxruntime.so is loaded once with RTLD_NODELETE.

### V3-09 local LLM, coaching & classroom

Unattended daily digests run in `:ai` under `charging + screen-off + unlocked + thermal < SEVERE + >= 7.5 GB RAM + !lowMemory` (no Wi-Fi required per ADR-024; see also ADR-025 for foreground auto-pipeline and manual `dataSync` runs) with a session-cached `llama.cpp` model and repetition penalty, persisting `digest_action_items` (with `.ics`/`.md` export) and deterministic `CommunicationCoach` metrics. Foreground Classroom mode yields `:guardian` via `IGuardianControl.acquireClassroomMic`/`releaseClassroomMic`, pre-warms SenseVoice via `prepareCaptions()`, splits continuous speech at energy valleys with tail padding (`SpeechChunker`), persists `classroom_notes` (including plain-text-only notes), and generates multi-chunk full-lecture outlines/quizzes via explicit user-triggered `generateForegroundStreaming()` (`IAiStreamCallback`).

### V3-10 application surface

One adaptive Material 3 scaffold (NavigationBar / NavigationRail) switches between timeline,
briefing/health, vault/security, models, and diagnostics. Keeps ADR-002 baseline and Material 3
1.4.0 with zero Material 2 controls, pure-Kotlin BIP-39 QR code, Conflict Radar, voiceprint
avatars, waveform bar, dosimeter gauge, security/disguise/VoIP controls, and MIUI keep-alive audit.

### Phase 4 implemented extensions (`V4-01` – `V4-07`)

Phase 4 (`workorders/V4-01_*`..`V4-07_*`) completes the remaining blueprint gaps on top of the
verified `v0.3.0-v3` foundation: salted `wifi_ssid`/`cell_id` context anchors + geofence/schedule
triggers + Sound Map spatial UI (`V4-01`), pure-C++20 L2 `WebRTC VAD (libfvad)` + classroom
`SoftAgc` + opt-in `HOTWORD` source (`V4-02`), multi-turn offline Exobrain RAG Q&A (`V4-03`),
nightly passerby audio-level redaction (`V4-04`), System Calendar + Obsidian SAF vault sync + M3
health/emotion charts (`V4-05`), real decoded Opus RMS waveforms + verified in-app model downloader
(`V4-06`), and product console polish (`V4-07`).

### V4-01

Opt-in Sound Map groups CE segments by network/coarse cell and optional passive encrypted local
coordinates (`lat_e5`/`lon_e5`, `place_coords`, Schema v11 — zero active GPS polling, encrypted at
rest). Legacy hashed cell/Wi-Fi entries without real coordinates are omitted from map pins. The
built-in interactive `SoundMapScreen` enables local-cached OpenStreetMap street tiles by default at
zoom 17 (~74 m scale) and transitions smoothly into `FullScreenSoundMapSubpage` (`AppRoute.SoundMapFullScreen`).
The scene worker samples passively. Private cell rules fail closed on missing identity. Weekly local
classes select 32 kbps after privacy checks. Security settings (`VaultSettings`) route voiceprint
management to `VoiceprintManagerSubpage` (`AppRoute.VoiceprintManager`) to view bound audio, switch
the `"我"` (`self`) identity, unbind recordings, or delete profiles.

### V4-02

WebRTC mode 2 supplements energy and ZCR before Silero on ambient/BT frames. Classroom
AGC runs only at 32 kbps. HOTWORD is opt-in and retains concurrency backoff.
Also passed cmake -S native-audio-engine -B build-host/vad-off -G Ninja -DECHOVAULT_ENABLE_FVAD=OFF,
cmake --build build-host/vad-off and ctest --test-dir build-host/vad-off --output-on-failure (1/1).

### V4-03

Exobrain retrieves lexical, vector and digest-linked utterances on IO and displays
ephemeral answers with audio links. Only the isolated inference process loads the LLM.

### V4-04

Opt-in nightly CAM++ redaction uses four-second classification in :ai and a separate
single-owner Opus encoder with memory Ogg output on the batch worker. No plaintext temp audio.
Unrecognized windows become silence, including short unclassified tails. Overlapping voices can
be misclassified. On commit, existing segment transcripts, FTS entries, embeddings, health and
coaching rows are removed and `asr_status` resets to 0; remote copies remain unchanged.

### V4-05

Briefing supports explicit local calendar selection, opt-in local SAF Markdown sync and
7/14-day M3 history. Initial x86_64 packaging failed at 20020706 bytes. Retain default, zh and en
resources to fit both ABIs. Other library translations fall back to defaults.

### V4-06

Conversation uses 64 real RMS bins. The model screen supports manually started verified
downloads alongside browser/import. Apache Commons Compress 1.27.1 resolved from the version
catalog for the official KWS archive. The real upstream fixture was present for the JVM test.

### V4-07

Guardian controls, setup checks and RAM flashback stay on the Console. Developer diagnostics
are in a separate modal. Sound Map selections scope timeline and RAG while retaining source
and speaker filters. See [V4 verification](V4_DEVICE_VERIFICATION.md) for outstanding checks.
