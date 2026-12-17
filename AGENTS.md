# EchoStone Engineering Constitution (`AGENTS.md`)

> **Role**: Authoritative engineering charter for all human engineers and AI coding agents working in `EchoStone` (repo folder `EchoVault`).
> **Rule**: Read the relevant living docs before touching any code. Never violate the architectural red lines below.

---

## 1. Project Identity & Living Documentation Map

**EchoStone（回响之石）** is a root-privileged, offline-first, zero-knowledge personal acoustic memory system for Android 10–16 (`priv-app` + `C++20/NDK` DSP/Opus engine + `LSPosed 102` hooks + isolated `:ai` offline inference pipeline).

| Document | Purpose | Authority |
| :--- | :--- | :--- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Complete system design, build baseline, DE/CE boundaries, IPC, DSP pipeline | **Single Source of Truth (SSOT)** |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Numbered Architecture Decision Records (ADRs); do not reverse without explicit user approval | Binding |
| [docs/INTERFACES.md](docs/INTERFACES.md) | JNI contracts, C++ DSP interfaces, IPC AIDL/Binder schema, file naming, DB schema | Binding |
| [docs/ROADMAP.md](docs/ROADMAP.md) | Atomic V1 tasks (`V1-01`–`V1-12`) with verification criteria, plus V2/V3 milestones | Task Queue |
| [workorders/README.md](workorders/README.md) | Detailed per-ticket Codex/Agent execution work orders (`V1-02`–`V1-12`) | Execution Specs |
| [docs/PROGRESS.md](docs/PROGRESS.md) | Session handoff state, verified test results, blockers, single next focus task | Live State |
| [初步系统架构与功能设计文档.md](初步系统架构与功能设计文档.md) | Initial product & high-level concept doc (synced with v1.1 pointer to `docs/ARCHITECTURE.md`) | Historical / Product Context |

---

## 2. Global Architectural Red Lines (Non-Negotiable)

1. **Zero Business Logic or ClassLoader Pollution in Xposed Hooks (`libxposed` API 102)**
   - `:xposed-module` targets modern `libxposed` API 102 (`io.github.libxposed:api:102.0.0`, runtime classpath strictly `kotlin-stdlib` + `annotations`).
   - `SystemServerHook`, `SystemUiPrivacyHook`, and `VoipAudioHook` MUST NOT import UI (`Compose`), DB, AI, or heavy Kotlin/framework logic into `system_server`, `com.android.systemui`, or hooked VoIP apps.
   - Input/key interception in `PhoneWindowManager.interceptKeyBeforeQueueing` MUST be **non-blocking** (microsecond budget; dispatch asynchronously over IPC and return immediately).
2. **Zero Blocking Work on the Android Main (UI) Thread**
   - All `AudioRecord` reads, JNI calls, file I/O, crypto operations, retention scans, tile/model I/O, and AI inference MUST execute on dedicated `CoroutineDispatcher`s or native worker threads.
   - Never lazily instantiate `ViewModel`s or mutate Compose UI state directly from background/binder/system callback threads.
3. **Power Budgeting & Hardware Safety Gates (see ADR-024 & ADR-025)**
   - **Remote cold-archive uploads (`ColdArchiveWorker` / `syncCold`)** MUST remain strictly under `Charging + Screen Off / Idle + Unmetered Wi-Fi + thermal < SEVERE`.
   - **Unattended scheduled `LLM` summarization (`NightlyAiBatchWorker` → `Qwen2.5-3B`)** MUST remain under `Charging + Screen Off / Idle + thermal < SEVERE + !lowMemory + >= 7.5 GB RAM` (no Wi-Fi required).
   - **Charging-triggered local batch (`NightlyAiBatchWorker`)** is governed by user-configurable `TranscriptionPrefs` (`transcribeOnCharging`, optional `requireScreenOffWhenCharging`, no time-of-day or Wi-Fi restriction).
   - **App-open foreground auto-pipeline (`ManualAiCoordinator` `AUTO_FOREGROUND`)** is owner-approved to run all installed offline stages sequentially (`SPEAKER → ASR → HEALTH → VECTOR → DIGEST`) while the app is open (`autoTranscribeOnOpen`, default `true`), provided EVERY stage enforces `unlocked + interactive + (charging || battery >= minBatteryPercentOnOpen) + thermal < SEVERE + !lowMemory` (plus `>= 7.5 GB RAM` for `Qwen 3B`) and pauses cleanly when backgrounded.
   - **User-initiated manual background AI (`ManualAiBatchService`, `dataSync` FGS)** is owner-approved to run selected or all installed stages across background/screen-off transitions, while ALWAYS enforcing `unlocked + thermal < SEVERE + !lowMemory` (plus `>= 7.5 GB RAM` for `Qwen 3B`).
   - **Interactive foreground inference (`Exobrain RAG`, `Classroom` live captions/outline, `embedQuery`)** MUST enforce `unlocked + interactive + thermal < SEVERE + !lowMemory` (plus `>= 7.5 GB RAM` for `Qwen 3B`).
   - **Hard Floor**: Never silently bypass `thermal < SEVERE`, `!lowMemory`, `>= 7.5 GB RAM` (for Qwen 3B), or `UserManager.isUserUnlocked` (for CE data).
4. **Mandatory `libopus` — Never Use OEM `MediaCodec` for Opus**
   - Audio encoding MUST use statically compiled Xiph `libopus` inside `:native-audio-engine`. Do NOT replace it with `android.media.MediaCodec` (inconsistent OEM encoders, missing DTX/VBR controls).
5. **Centralized, Verified Dependency Management & Build Baseline**
   - All JVM/Android dependencies and plugins MUST be declared in `gradle/libs.versions.toml`; external native/AI/crypto archives (`sherpa-onnx`, `llama.cpp`, `sqlite-vec`, `libfvad`, BouncyCastle/Biometric/Fragment jars) MUST be SHA-256 pinned and verified at build time.
   - `compileSdk = 37` (with `android.suppressUnsupportedCompileSdk=37`, required by `libxposed:service:102.0.0`), `targetSdk = 35`, `minSdk = 29`, `JDK 21`, per-ABI APK cap `<= 30,000,000` bytes.
   - **Never fabricate, guess, or recall unverified library coordinates or version numbers.** Verify exact versions against official repositories or build resolution before committing.
6. **Strict Process & Module Isolation (V4 Baseline)**
   - Keep the 3-process architecture cleanly separated: `main` (Compose UI, playback, WorkManager, SQLCipher owner, `ManualAiBatchService`), `:guardian` (capture, `InCallService`, VoIP receiver, Direct Boot migration, `EchoBridgeProvider`, `GuardianControlService`), and `:ai` (ONNX Runtime, `llama.cpp`, remote cold upload).
   - Never bundle AI model weights inside APK `assets/`; store verified weights exclusively under external CE `ce_files/models/`.
   - Preserve abstract ports (`FuturePorts.kt`) and keep `echovault_dsp` 100% pure C++20 with zero JNI/Android/AI runtime links.
7. **Direct Boot Storage Isolation (DE vs CE) & Privileged Boot-Start Policy**
   - Components marked `android:directBootAware="true"` MUST ONLY access `DeviceProtectedStorageContext` (DE) prior to `UserManager.isUserUnlocked`.
   - Never read Credential Encrypted (CE) storage or CE-bound Android Keystore keys before unlock.
   - Production `com.melonhu.echovault` leverages privileged `START_FOREGROUND_SERVICES_FROM_BACKGROUND` for boot-start across API 29–36 (ADR-019); unprivileged installs and any OS rejection MUST still gracefully catch `ForegroundServiceStartNotAllowedException` / `SecurityException` and degrade to the arming notification + Quick Settings tile.
8. **Zero Secrets, Zero Raw Audio/PII Leaks, Security Boundaries & Sound Map Policy (ADR-025)**
   - Never hardcode keys, tokens, salts, passwords, or private endpoints in source files.
   - Never log raw PCM bytes, decrypted transcripts, unredacted phone numbers/contacts, raw SSIDs/cell IDs, or exact coordinates to `Logcat`. Always redact or hash sensitive identifiers in debug logs.
   - **Sound Map & Online Street Tiles (Owner-Approved Relaxation)**: Passive/last-known local coordinates (`lat_e5`/`lon_e5`, `place_coords`, Schema v11 — zero active GPS polling, encrypted at rest in SQLCipher) and default-on OpenStreetMap street tile loading (`DEFAULT_SOUND_MAP_STREET_TILES = true`, default zoom `17f`, cached locally in `cacheDir/osm_tiles/` with an in-map offline toggle) are explicitly permitted by the owner. Tile caches (RAM + disk) MUST be bounded, deduplicated, and completely wiped on Duress Wipe.
   - **App Lock, Disguise & Duress Wipe Integrity**: `AppLockGate` and Memo Disguise MUST fail closed and MUST NOT be bypassable across external Activity stops/screen-offs; `DuressWipeManager` MUST completely clear Keystore aliases, keys, DB, audio, WorkManager jobs, tile/waveform caches, and all sensitive CE/DE prefs without post-wipe vault resurrection.
9. **Documentation & Existing Comment Integrity**
   - Preserve existing unrelated comments and docstrings. Keep `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`, `docs/INTERFACES.md`, and `docs/PROGRESS.md` synchronized with code changes.

---

## 3. Coding Standards

### Kotlin & Android (`:app`, `:xposed-module`)
- **Language**: Kotlin 2.x with explicit API visibility (`internal` by default for implementation classes; `public` only for module/contract boundaries).
- **Concurrency**: Structured concurrency (`CoroutineScope`, `StateFlow`, `Channel`). Use dedicated `Dispatchers.IO` or single-thread audio executors; never `GlobalScope`.
- **UI**: Jetpack Compose **latest Material 3** (`material3` + dynamic color + M3 semantic color/typography/shape tokens) as the global UI standard. Stateless screens consuming immutable `UiState` from `ViewModel` (`StateFlow`); never fall back to legacy Material 2 (`androidx.compose.material`) and never add raw emoji badges in `ui/` or `sos/`. Keep all Vault in-app routing unified under `AppNavigator` with a single centralized `BackHandler`.
- **Formatting**: 4-space indent, max 120 chars/line, follow `.editorconfig`.

### C++20 & CMake (`:native-audio-engine`)
- **Standard**: C++20 (`-std=c++20`), `-Wall -Wextra -Wpedantic` on first-party targets (`-Werror` in CI/host tests).
- **Decoupling**: The `echovault_dsp` CMake target MUST remain **100% pure standard C++20** with zero `#include <jni.h>` or `<android/log.h>` so all DSP, buffering, VAD, and codec logic builds and runs natively on macOS/Linux Host PCs.
- **Memory & Real-Time Safety**: Use RAII (`std::unique_ptr`), `std::span`, and pre-allocated buffers. **Zero heap allocations (`new`/`malloc`/`std::vector::push_back` resizing) on the real-time audio processing hot path** after initialization.
- **JNI Hygiene**: Keep JNI glue strictly in `jni/` wrapper files; verify `env->ExceptionCheck()` and null pointers; manage native lifecycle solely through opaque handle wrappers (`jlong`) with explicit `nativeDestroy`.

### Shell & Magisk Module (`magisk-module/`, `scripts/`)
- **Magisk Scripts**: `customize.sh`, `service.sh`, `post-fs-data.sh` MUST be strict POSIX `sh` compatible with Magisk/KernelSU BusyBox `ash` (no Bashisms like `[[ ]]`, arrays, or `pipefail`). Quote all variable expansions (`"$MODPATH"`).
- **Build/Host Scripts**: Use `#!/usr/bin/env bash` with `set -euo pipefail` (or Python 3) only for macOS/Linux host tooling.

---

## 4. Git Commit Convention

Follow Conventional Commits scoped to module and roadmap ID:
```text
<type>(<scope>): <imperative summary> [<TASK_ID>]

# Types: feat | fix | refactor | docs | test | build | chore
# Scopes: app | dsp | jni | codec | xposed | magisk | docs | repo
# Example: feat(dsp): implement 120Hz BiquadHPF and RMS energy gate [V1-03]
```

---

## 5. Mandatory Closed-Loop Workflow (Every Task / Session)

Every coding session MUST execute this 5-step loop in order:

1. **Orient**: Read `docs/PROGRESS.md`, check the active task in `docs/ROADMAP.md`, and read matching contracts in `docs/INTERFACES.md`, `docs/DECISIONS.md`, and `docs/ARCHITECTURE.md`.
2. **Scope Check**: Work on **one atomic task at a time**. If an unexpected dependency or architectural conflict arises, record it rather than silently rewriting settled ADRs.
3. **Implement**: Make minimal, clean, well-documented changes within the designated modules.
4. **Verify**:
   - C++ / DSP changes: Configure & run Host PC CMake + `ctest --output-on-failure` (and NDK build if Android toolchain is active).
   - Kotlin / Android changes: Run `./gradlew :app:compileDebugKotlin` / `./gradlew testDebugUnitTest` / `./gradlew :app:assembleDebug` (report exact commands and pass/fail status; never claim an unrun check passed).
   - Magisk changes: Validate script syntax (`sh -n`) and ZIP archive contents.
5. **Handoff**: Update `docs/PROGRESS.md` (what changed, exact verification output, known gaps/blockers, next single focus task) and mark task status in `docs/ROADMAP.md`.
