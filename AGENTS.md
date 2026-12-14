# EchoStone Engineering Constitution (`AGENTS.md`)

> **Role**: Authoritative engineering charter for all human engineers and AI coding agents working in `EchoStone` (repo folder `EchoVault`).
> **Rule**: Read the relevant living docs before touching any code. Never violate the architectural red lines below.

---

## 1. Project Identity & Living Documentation Map

**EchoStone（回响之石）** is a root-privileged, offline-first, zero-knowledge personal acoustic memory system for Android 10–16 (`priv-app` + `C++20/NDK` DSP/Opus engine + `LSPosed` hooks + offline AI pipeline in V2/V3).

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

1. **Zero Business Logic or ClassLoader Pollution in Xposed Hooks**
   - `SystemServerHook` and `VoipAudioHook` MUST NOT import UI (`Compose`), DB, AI, or heavy Kotlin stdlib/framework logic into `system_server` or hooked target apps.
   - Input/key interception in `PhoneWindowManager.interceptKeyBeforeQueueing` MUST be **non-blocking** (microsecond budget; dispatch asynchronously over IPC and return immediately).
2. **Zero Blocking Work on the Android Main (UI) Thread**
   - All `AudioRecord` reads, JNI calls, file I/O, crypto operations, retention scans, and AI inference MUST execute on dedicated `CoroutineDispatcher`s or native worker threads.
3. **Strict Power Budgeting — User-Configurable Local ASR & Strict Cloud/LLM Gates (see ADR-024)**
   - Remote cold-archive uploads (`ColdArchiveWorker`) MUST remain strictly under `Charging + Screen Off / Idle + Unmetered Wi-Fi + thermal < SEVERE`.
   - Unattended `LLM` summarization (`Qwen2.5-3B`) MUST remain under `Charging + Screen Off / Idle + thermal < SEVERE + >= 7.5 GB RAM` (no Wi-Fi required since inference is offline).
   - Local `SenseVoice` transcription is governed by user-configurable `TranscriptionPrefs`: charging-triggered batch (no time-of-day/Wi-Fi restriction, optional `requireScreenOffWhenCharging`) and cancellable foreground app-open auto-transcription (default `battery >= 20%` or charging, `thermal < SEVERE`, `!lowMemory`). Never silently bypass thermal/memory protections.
4. **Mandatory `libopus` — Never Use OEM `MediaCodec` for Opus**
   - Audio encoding MUST use statically compiled Xiph `libopus` inside `:native-audio-engine`. Do NOT replace it with `android.media.MediaCodec` (inconsistent OEM encoders, missing DTX/VBR controls).
5. **Centralized, Verified Dependency Management**
   - All JVM/Android dependencies and plugins MUST be declared in `gradle/libs.versions.toml`.
   - **Never fabricate, guess, or recall unverified library coordinates or version numbers.** Verify exact versions against official repositories or build resolution before committing.
6. **Strict Scope Quarantine (V1 vs V2/V3)**
   - V1 MUST ONLY implement capture, DSP filtering, Opus encoding, cellular `InCallService` recording, anti-pollution/concurrency backoff, keep-alive/Direct Boot, and 30-day rolling storage.
   - V2/V3 technologies (`sherpa-onnx`, `llama.cpp`/`MNN`, `SQLCipher`, `sqlite-vec`, S3/WebDAV SDKs, `age`/BIP-39) are represented **exclusively as clean Kotlin/C++ abstract interfaces** in V1. Do NOT add heavy dependencies prematurely.
7. **Direct Boot Storage Isolation (DE vs CE)**
   - Components marked `android:directBootAware="true"` MUST ONLY access `DeviceProtectedStorageContext` (DE) prior to `UserManager.isUserUnlocked`.
   - Never read Credential Encrypted (CE) storage or CE-bound Android Keystore keys before unlock.
   - Never call `startForegroundService()` with `microphone` type directly from `BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED` without handling Android 14–16 `ForegroundServiceStartNotAllowedException`.
8. **Zero Secrets, Zero Raw Audio/PII Leaks**
   - Never hardcode keys, tokens, salts, passwords, or private endpoints in source files.
   - Never log raw PCM bytes, decrypted transcripts, or unredacted phone numbers/contacts to `Logcat`. Always redact or hash sensitive identifiers in debug logs.
9. **Documentation & Existing Comment Integrity**
   - Preserve existing unrelated comments and docstrings. Keep `docs/ARCHITECTURE.md`, `docs/INTERFACES.md`, and `docs/PROGRESS.md` synchronized with code changes.

---

## 3. Coding Standards

### Kotlin & Android (`:app`, `:xposed-module`)
- **Language**: Kotlin 2.x with explicit API visibility (`internal` by default for implementation classes; `public` only for module/contract boundaries).
- **Concurrency**: Structured concurrency (`CoroutineScope`, `StateFlow`, `Channel`). Use dedicated `Dispatchers.IO` or single-thread audio executors; never `GlobalScope`.
- **UI**: Jetpack Compose **latest Material 3** (`material3` + dynamic color + M3 semantic color/typography/shape tokens) as the global UI standard. Stateless screens consuming immutable `UiState` from `ViewModel` (`StateFlow`); never fall back to legacy Material 2 (`androidx.compose.material`). Keep V1 UI strictly a thin diagnostics/control shell.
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
