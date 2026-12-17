# Architecture Decision Records (ADRs)

> Do not reverse `ACCEPTED` decisions without explicit architectural justification and user confirmation. Decisions marked `PROPOSED` await Checkpoint 1 sign-off.

---

## ADR-001: BCR-Style `priv-app` + `InCallService` + `VOICE_CALL` for Cellular Recording
* **Status**: `ACCEPTED`
* **Context**: Recording both uplink and downlink cellular call audio reliably across Android 10–16 without relying on fragile OEM dialer UI/Accessibility hacks.
* **Decision**: Mount `:app` in `/system/priv-app` via Magisk/KernelSU/APatch module, declare `privapp-permissions` (`CAPTURE_AUDIO_OUTPUT`, `CONTROL_INCALL_EXPERIENCE`), implement `android.telecom.InCallService` (`directBootAware="true"`), and capture `MediaRecorder.AudioSource.VOICE_CALL` (stereo preferred, mono fallback).
* **Consequences**: Survives dialer app updates across AOSP/HyperOS/ColorOS/OneUI. Requires Root + system overlay mounting; OEM HAL quirks (e.g., VoLTE/VoWiFi handoff drops) are handled defensively without falling back to speakerphone loopback.

## ADR-002: Android Build & Native Baseline (AGP 8.13.x / Kotlin 2.x / JDK 21 / NDK r28 / C++20)
* **Status**: `ACCEPTED`
* **Context**: Local machine has JDK 21 & JDK 26, Gradle 9.4.1 global, Android SDK up to API 37, and NDK 26/27/28. AGP 9.0 removes legacy `BaseExtension` APIs used by various Xposed/KSP plugins.
* **Decision**: Pin Gradle Wrapper to `8.13`, `AGP 8.13.0`, `Kotlin 2.3.0`, `JDK 21` toolchain, `compileSdk = 36`, `targetSdk = 35`, `minSdk = 29`, `NDK 28.2.13676358`, `CMake 3.22.1+`, `C++20`, ABIs `arm64-v8a` + `x86_64`.
* **Consequences**: Automatic 16KB ELF alignment via NDK r28 for Android 15/16 devices, predictable plugin compatibility, and zero interference from local JDK 26 default shims.

## ADR-003: Two-Tier Direct Boot Storage (DE/CE) & Android 14–16 Boot-Start Mitigation
* **Status**: `ACCEPTED`
* **Context**: CE storage and CE Keystore keys are locked prior to first device unlock (`LOCKED_BOOT_COMPLETED`). Additionally, Android 14–16 (`targetSdk >= 34/35`) forbids launching `foregroundServiceType="microphone"` directly from `BOOT_COMPLETED`/`LOCKED_BOOT_COMPLETED`.
* **Decision**:
  1. Split storage strictly into `DE` (`de_files/config`, `de_files/staging`) and `CE` (`ce_files/vault/...`) managed by `StorageTierManager`. Migrate staging to CE on `USER_UNLOCKED`.
  2. `EchoInCallService` activates directly during Direct Boot via Telecom binding (exempt from boot FGS ban).
  3. `DirectBootReceiver` runs ambient FGS via `RecordingStartPolicy`, catching `ForegroundServiceStartNotAllowedException` gracefully on Android 14–16 and falling back to an actionable notification + Quick Settings tile (with optional Root `service.sh` integration later).
* **Consequences**: Zero post-boot crash loops on Android 15/16 while guaranteeing call recording immediately after reboot before unlock.

## ADR-004: Kernel-Verified Binder IPC via `ContentProvider` (`EchoBridgeProvider`)
* **Status**: `ACCEPTED`
* **Context**: `:app` is signed with our own key (mounted via Magisk), not the OEM ROM key, so custom `signature` permissions do not match `system_server`. Moreover, Android SELinux blocks `untrusted_app` (VoIP targets) from connecting to `priv_app` Unix sockets.
* **Decision**: Expose an exported, `directBootAware="true"` `ContentProvider` (`EchoBridgeProvider`) whose `call()` method validates `Binder.getCallingUid() == Process.SYSTEM_UID` (for `system_server`) and returns typed AIDL Binders (`ISystemBridge`). V3 VoIP processes will acquire `IVoipStreamSink` (backed by `SharedMemory`/`ParcelFileDescriptor`) brokered via `system_server` or package-verified `call()`.
* **Consequences**: Works across enforcing SELinux on Android 10–16 without custom SEPolicy patches, eliminates `system_server` ClassLoader pollution, and prevents forged SOS triggers from untrusted apps.

## ADR-005: Xposed Framework API Selection — Standard Xposed API 82
* **Status**: `SUPERSEDED BY ADR-025` *(Originally confirmed at Checkpoint 1; migrated to `libxposed` API 102 in V4)*
* **Context**: Hooks must run inside `system_server` (V2 SOS) and VoIP apps (V3) across original LSPosed, LSPosed_mod, JingMatrix LSPosed, and ReLSPosed on Android 10–16.
* **Decision**: Use **Standard Xposed API 82 (`de.robv.android.xposed:api:82`)** wrapped with tiny Kotlin inline helpers inside `:xposed-module`, rather than `YukiHook 1.5.x` (`yukihook-core` + `KavaRef` + `KSP`) or `libxposed` API 100+.
* **Rationale**: API 82 works universally across every legacy and modern LSPosed fork, adds near-zero footprint inside `system_server`, avoids KSP/AGP friction, and can be swapped inside `:xposed-module` later without changing `:app` or AIDL contracts.

## ADR-006: Packaging Topology — Single APK (`:xposed-module` Library)
* **Status**: `ACCEPTED` *(Confirmed at Checkpoint 1)*
* **Context**: `:app` (`com.melonhu.echovault`) must reside in `/system/priv-app/` via Magisk; `:xposed-module` must be enabled in LSPosed Manager.
* **Decision**: Keep `:xposed-module` as a decoupled Gradle Android Library module compiled into the **single `:app` APK** (`com.melonhu.echovault`), while ensuring AI models (V2/V3) are stored externally in `ce_files/models/` rather than APK `assets/` so `/system/priv-app` APK remains lightweight (`< 30 MB`).
* **Rationale**: Single install/update experience and zero cross-APK trust bootstrapping.

## ADR-007: Static `libopus` in CMake & Pure C++20 Host PC DSP Testing
* **Status**: `ACCEPTED`
* **Context**: OEM `MediaCodec` Opus encoders vary wildly across ROMs and lack fine-grained VBR/DTX controls. Testing DSP/VAD/Opus on physical phones slows iteration.
* **Decision**: Use statically compiled Xiph `libopus` (`third_party/opus` Git Submodule primary; host `pkg-config opus` / optional `FetchContent` / stub fallback). Isolate pure C++20 DSP logic into `echovault_dsp` (zero JNI headers) tested by `echovault_host_tests` via CTest on macOS/Linux Host PCs.
* **Consequences**: Deterministic audio compression across all Android ROMs and sub-second host unit test feedback for HPF, EnergyGate, RingBuffer, and OggOpus muxing.

## ADR-008: RFC 7845 OggOpus (`.opus`) Segment Format for V1 Hot Storage
* **Status**: `ACCEPTED`
* **Context**: Raw `libopus` packets lack frame boundaries, sample rate headers, seeking, and player compatibility.
* **Decision**: Wrap Opus frames in standard RFC 7845 OggOpus (`.opus`) pages directly in C++ (`OggOpusMuxer`). In V2/V3, encryption wraps `.opus` segments without inventing an incompatible custom audio codec format.
* **Consequences**: Every V1 recording can be inspected directly on PC/Android players and fed straight into `sherpa-onnx` in V2.

## ADR-009: V1 Scope Quarantine & Silero VAD Placement
* **Status**: `ACCEPTED`
* **Context**: Initial design listed `Silero VAD` inside V1 KPIs while placing `sherpa-onnx` in V2. Adding ONNX Runtime or `sherpa-onnx` in V1 skeleton would bloat the APK and violate V1 scope quarantine.
* **Decision**: In V1, define a clean C++ `IVadDetector` interface in `echovault_dsp` backed initially by `EnergyVadFallback` (L1 HPF + L2 RMS/ZCR + hangover). Keep `sherpa-onnx`, `llama.cpp`, `SQLCipher`, `sqlite-vec`, and S3/WebDAV out of V1 builds. Optionally evaluate ultra-light C VAD (`libfvad`) or introduce `Silero VAD` cleanly at the V1→V2 boundary once `sherpa-onnx`/ONNX lands.
* **Consequences**: Keeps V1 fast, minimal, low-power, and free of premature heavy native dependencies.

## ADR-010: Global Material 3 UI Standard (`Compose BOM` + M3 `1.4.x` + Dynamic Color)
* **Status**: `ACCEPTED` *(Confirmed at Checkpoint 1)*
* **Context**: User mandated the latest Material 3 as the global UI standard across all screens and diagnostic surfaces.
* **Decision**: Use Jetpack Compose BOM `2025.12.00` (shipping Material 3 `1.4.x`, the latest M3 line compatible with `compileSdk 36` and `AGP 8.13.0`), `dynamicDarkColorScheme`/`dynamicLightColorScheme` on Android 12+ with cohesive tonal fallback palettes, Material 3 surface containers, and explicit `material-icons-extended`. Zero Material 2 (`androidx.compose.material`) dependencies allowed.
* **Consequences**: Consistent modern Material 3 visual language from V1 debug console through V2/V3 timeline and health radar UIs.

## ADR-011 — V2 local sealing

V2-01 uses a hardware Android Keystore AES key with unlocked-device requirement.
It wraps the random audio DEK and P-256 keypair in CE `vault/keys.v1`. Only the public key is
copied to DE `config/sealing.pub`. The app caches unwrapped keys in process after unlock for
screen-off operation. The optional user authentication setting defaults off. Capture preparation
fails closed when required keys are unavailable. Existing key bundles are never silently reset.

## ADR-012 — Encrypted transcript search

Use the SQLCipher Android driver for the CE index and built-in FTS5 trigram for mixed
CJK and Latin text. Keep the V1 table intact. Avoid opening the index from Direct Boot.
Use an independent database passphrase protected by the V2-01 Keystore hierarchy.

## ADR-013 — Fixed Silero graph

The generic ONNX Runtime Android 1.32.0 AAR exceeds the APK budget even compressed.
V2-03 specializes the official Silero 16 kHz branch in portable C++20. Only the exact
serialized model in INTERFACES is supported. Changes require re-extracting tensor offsets,
checking the graph and validating probabilities against ONNX Runtime before changing the digest.

## ADR-014 — Capture owner controls

Export and wipe requests are consumed on the existing native handle owner. Requesters
do not call JNI across threads. Explicit recent deletion takes precedence over retention
pins and drops the whole RAM session history. The system shortcut is opt-in through
the RAM-only setting and does not start recording.

## ADR-015 — Inference process and APK delivery

Bind the non-exported CE-only :ai service from the owner process. The app holds audio keys
and the database. Only a pipe of authenticated Ogg bytes crosses into inference. A synchronous
worker Binder call returns bounded JSON and the client unbinds in finally. No foreground
service dependency on model availability. No model assets or dynamic executable downloads.
Each device installs one standalone APK. Gradle produces one APK for each target ABI because
the two sets of compressed JNI + ONNX Runtime libraries alone exceed 20 MB together.
The GitHub AAR is versioned and SHA-256 pinned in the catalog and verified before build.
The production Magisk packaging task is not a distribution path for this branch.

## ADR-016 — Batch cancellation

The inference library has a synchronous decode call. When an active batch loses
eligibility, the :ai service may terminate only its own process after verifying its
process name. The owner retains pending state on disconnect. A stopped worker does
not commit partial results. Unmetered Wi-Fi is mandatory even with local weights.

## ADR-017 — Visible SOS review (owner confirmed 2026-12-12)

Keep Android emergency calls, alarms, process priorities and microphone indicators intact.
Five power presses request a cancellable UI. Sharing requires an explicit user action.
No cover screen, unattended sending or automatic SMS. This supersedes conflicting parts
of V2-07 and V2-08.

## ADR-018 — Separate synthetic and live acceptance evidence

Use disposable CE fixtures and ephemeral keys for on-device storage checks during the V1
soak. Keep synthetic results separate from live measurements. A process snapshot cannot
establish power compliance over time. The host and device reports retain unobserved cases
as pending. Only the debug variant exposes the probe, guarded by android.permission.DUMP.

## ADR-019 — P0 `:guardian` process isolation, domestic ROM anti-kill, and self-only stealth (owner confirmed 2026-12-12)

Supersedes the process-priority and self-microphone-indicator restrictions in ADR-017:
1. Background capture, Telecom `InCallService`, Direct Boot, and `EchoBridgeProvider` run in
   an isolated `:guardian` process while the UI remains a disposable manager in the main process,
   communicating via `IGuardianControl` AIDL.
2. Domestic ROM anti-kill (`OomAdjuster`, `ProcessManager` `SwipeUpClean`/`LockScreenClean`,
   `Greeze`/`SmartPower`/`Millet`/`Hans`, and privileged `START_FOREGROUND_SERVICES_FROM_BACKGROUND`
   boot recovery) is P0 mandatory for production `com.melonhu.echovault` builds.
3. Self-only stealth mode may suppress EchoVault's own ongoing guardian notification and
   status-bar microphone dot via `system_server` / `com.android.systemui` hooks when explicitly
   enabled, without suppressing any third-party app's privacy indicators. Android emergency
   calls, alarms, and visible user-confirmed SOS review remain untouched.

## ADR-020 — V3-01 local archive and recovery

Use a versioned EVCOLD01 container with independent ChaCha20-Poly1305 blocks and ephemeral
X25519. The companion Node reader supplies interoperability. Standard age readers cannot
open this container. Bouncy Castle lightweight primitives run without registering a provider.
The catalog pins the Maven Central jar and preBuild verifies its SHA-256.

Keep only the recipient in CE by default. Explicit escrow uses per-operation authenticated
hardware Android Keystore AES-GCM. Recovery words remain essential if the hardware key is
invalidated. This format reveals the recipient, record UUIDs, lengths and order. Anyone
with the recipient can construct a fresh archive. Trust the local SQLCipher manifest for
object identity. Independent recovery requires a trusted copy of the archive digest.

## ADR-021 — V3-08 vector retrieval

Use the sqlite-vec cosine kernel in a separate JNI library. Keep a flat index of fixed-size
vectors in SQLCipher to retain foreign keys and avoid runtime extension loading in Android.
Lookup cost is linear. Measure cursor and JNI costs on device before scaling the corpus.
Reuse the installed ONNX runtime in :ai with matching headers. Fetch pinned source and
headers via scripts/prepare_search.py, never bundle model weights.

## ADR-022 — V3-09 bounded local generation

Build CPU-only llama.cpp b4514 from the SHA-256 pinned source archive in the version
catalog. Only :ai loads the JNI entry point, with a verified external Qwen2.5-3B-Instruct
Q4_K_M GGUF. In addition to the existing batch gates require device idle, total physical
memory >= 7,500,000,000 bytes and no low-memory signal. This intersection can prevent
runs on devices that never idle on a charger. No automatic relaxation. Abort the isolated
worker on power disconnect, screen on or memory pressure. Do not execute model output.

## ADR-023 — V4-02 optional WebRTC VAD

Use the BSD-3-Clause C library from https://github.com/dpirch/libfvad at
`532ab666c20d3cfda38bca63abbb0f152706c369`. The vendored codeload tar.gz SHA-256 is
`bf639e4a5bc37b1c90e047c42524e80a1d0cecadeb6e0a61a33580fca22a00ab`.
CMake verifies the archive before extracting. Link statically when present by default.
ECHOVAULT_ENABLE_FVAD=OFF retains energy/ZCR and existing L3. Ship the license with the app.

## ADR-024 — EchoStone Rebrand & Configurable Charging / Foreground ASR

1. **Brand Rename**: User-facing Chinese name is now **回响之石** and English brand name is
   **EchoStone** (launcher label `回响之石` for `com.melonhu.echovault`, `EchoDebug` kept for
   debug identity). Stable internal identifiers (`com.melonhu.echovault`, Keystore alias
   `EchoVault.Cold.v1`, native libraries `libechovault_*.so`, `/system/priv-app/EchoVault`
   mount path, DE/CE prefs and DB files) are intentionally preserved to avoid destructive
   data/key migration on existing devices.
2. **Configurable Local Transcription Policy** (updates ADR-022 / `AGENTS.md` §2.3 with
   explicit user approval):
   - Local charging batch (`NightlyAiBatchWorker` / `AiBatchPolicy.eligible`) runs whenever
     plugged in (no 02:00 initial delay and no `UNMETERED` Wi-Fi requirement). Whether
     screen-off (`DeviceIdle` / `!interactive`) is required while charging is user-configurable
     in `TranscriptionPrefs` (`requireScreenOffWhenCharging`, default `false`).
   - App-open foreground transcription (`autoTranscribeOnOpen`, default `true`) runs in `:ai`
     with a cancellable progress banner on Echo Home, enforcing `thermal < THERMAL_STATUS_SEVERE`,
     `!lowMemory`, and `charging || batteryPercent >= minBatteryPercentOnOpen` (preset
     `10%/20%/30%/50%`, default `20%`). Cancelling suppresses auto-restart for the current
     session; moving to background stops it immediately via `cancelForeground`.
   - `ColdArchiveWorker` (`AiBatchPolicy.eligibleStrict`) keeps `Charging + Screen Off +
     Unmetered Wi-Fi + thermal < SEVERE`. `LlmPolicy.eligible` keeps `Charging + Screen Off +
     thermal < SEVERE + >= 7.5 GB RAM` (no Wi-Fi requirement).

## ADR-025 — V4 Owner-Approved Policy Relaxations & Baseline Sync (owner confirmed 2026-12-16)

Codifies the owner-approved V4 baseline and red-line relaxations already reflected in the codebase, superseding conflicting V1/V2 constraints in ADR-002, ADR-005, and `AGENTS.md`:

1. **Unified Sequential Foreground & Manual Background Offline AI (`ManualAiCoordinator` + `ManualAiBatchService`)**:
   - `AUTO_FOREGROUND` (triggered on app open when `autoTranscribeOnOpen = true` and reactively as new segments arrive) is permitted to run **all installed offline stages sequentially** (`SPEAKER -> ASR -> HEALTH -> VECTOR -> DIGEST`, including `Qwen2.5-3B`), provided every stage enforces `unlocked + interactive + (charging || battery >= minBatteryPercentOnOpen) + thermal < SEVERE + !lowMemory` (plus `>= 7.5 GB RAM` for `Qwen 3B`) and pauses cleanly when backgrounded.
   - `MANUAL_BACKGROUND` (explicit user start via `ManualAiBatchService`, `foregroundServiceType="dataSync"`) is permitted to continue running selected or all installed stages across background/screen-off transitions, while strictly enforcing `unlocked + thermal < SEVERE + !lowMemory` (plus `>= 7.5 GB RAM` for `Qwen 3B`).
   - Unattended scheduled `NightlyAiBatchWorker` Qwen 3B digests retain `charging + screen-off + unlocked + thermal < SEVERE + !lowMemory + >= 7.5 GB RAM` (no Wi-Fi required), and `ColdArchiveWorker` retains strict `Charging + Screen Off / Idle + Unmetered Wi-Fi + thermal < SEVERE`.
   - Interactive `Classroom` live captions, `Exobrain RAG`, and `embedQuery` MUST enforce `unlocked + interactive + thermal < SEVERE + !lowMemory` (plus `>= 7.5 GB RAM` for `Qwen 3B`).
2. **Sound Map Default Online OSM Street Tiles (`SoundMapScreen.kt`)**:
   - Passive/last-known encrypted local coordinates (`lat_e5`/`lon_e5`, `place_coords`, Schema v11 — zero active GPS polling) and default-on OpenStreetMap street tiles (`DEFAULT_SOUND_MAP_STREET_TILES = true`, default zoom `17f` ~74 m scale, cached locally in `cacheDir/osm_tiles/` with an in-map toggle to offline spatial view) are explicitly approved by the owner.
   - Local tile caches (in-memory and `cacheDir/osm_tiles/`) MUST remain bounded, request-deduplicated, and completely wiped during `DuressWipeManager.executeDuressWipe()`.
3. **Modern `libxposed` API 102, `compileSdk = 37`, & 30 MB APK Budget (Supersedes ADR-005, updates ADR-002)**:
   - `:xposed-module` uses `io.github.libxposed:api:102.0.0` + `service:102.0.0` (`META-INF/xposed/{module.prop,java_init.list,scope.list}`, `minApiVersion=101`, `targetApiVersion=102`) with runtime dependencies strictly restricted to `kotlin-stdlib` + `annotations`.
   - Build baseline uses `compileSdk = 37` (`android.suppressUnsupportedCompileSdk=37`, required by `libxposed:service:102.0.0`), `targetSdk = 35`, `minSdk = 29`, `JDK 21`, and per-ABI APK cap `<= 30,000,000` bytes.
