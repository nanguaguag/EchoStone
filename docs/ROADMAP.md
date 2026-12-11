# EchoVault Delivery Roadmap (`ROADMAP.md`)

> Execute one atomic task at a time. Each task MUST pass its verification step before marking `DONE`.

---

## Phase 1: V1 Foundation & Acquisition Core

### Stage 3 Skeleton (`V1-00`) — `DONE`
* **`V1-00` — Gradle Monorepo, CMake Dual-Target & Magisk Packaging Skeleton** (`DONE`)
  * **Scope**: `settings.gradle.kts`, `gradle/libs.versions.toml`, `:app` minimal Compose debug shell + service/receiver/InCallService skeletons, `:native-audio-engine` pure C++20 DSP + JNI headers + Host PC CMake test target, `:xposed-module` entry + `ISystemBridge.aidl`, `magisk-module/` template + ZIP pack task.
  * **Verify**:
    1. Host C++ CMake configure + build + `ctest --output-on-failure` passes.
    2. `./gradlew :app:compileDebugKotlin :xposed-module:compileDebugKotlin packageMagiskModule` passes (or exact SDK-missing diagnostic if offline).

### Atomic V1 Tasks (`V1-01` – `V1-12`)

| ID | Task | Dependencies | Deliverables | Verification Criteria |
| :--- | :--- | :--- | :--- | :--- |
| **`V1-01`** | Pin & build `libopus` static target + RFC 7845 `OggOpusMuxer` (`DONE`) | `V1-00` | `third_party/opus` (`v1.6.1`), `OggOpusMuxer.{hpp,cpp}`, `AudioPipeline` segment muxing | Host `ctest` encodes 1s synthetic 16kHz PCM to valid `.opus` (verified `OggS`/`OpusHead`/`OpusTags`/CRC32/`EOS` + `opus_decode` round-trip) and NDK `arm64-v8a`/`x86_64` build passes. |
| **`V1-02`** | Implement `BiquadHpf` (120Hz) & `EnergyGate` (RMS/ZCR + hangover) (`DONE`) | `V1-00` | `BiquadHpf.{hpp,cpp}`, `EnergyGate.{hpp,cpp}` | Host `ctest`: 40Hz pocket-rumble attenuated `>15 dB`; 1kHz speech passes `<1 dB` loss; silence dropped cleanly after hangover. |
| **`V1-03`** | Implement lock-free/pre-allocated `RingBuffer` (3–5s pre-roll) & `AudioPipeline` state machine (`DONE`) | `V1-01`, `V1-02` | `RingBuffer.hpp`, `AudioPipeline.{hpp,cpp}`, `EnergyVadFallback` | Host `ctest`: onset after silence prepends exact 3s pre-roll without frame drop or heap alloc in hot loop. |
| **`V1-04`** | Implement JNI Bridge (`NativeAudioEngine`) & LITTLE-core thread pinning (`DONE`) | `V1-03` | `jni_bridge.cpp`, `cpu_affinity.cpp`, `NativeAudioEngine.kt` | Android instrumented/unit test + NDK `.so` build (`arm64-v8a` & `x86_64`) verifying 16KB ELF alignment (`llvm-readelf -l`). |
| **`V1-05`** | Implement `StorageTierManager` (DE/CE boundary) & `DirectBootReceiver` (`DONE`) | `V1-00` | `StorageTierManager.kt`, `DirectBootReceiver.kt`, `RecordingStartPolicy.kt` | Robolectric/unit tests verify DE-only access when locked, `USER_UNLOCKED` atomic staging→CE migration, graceful `ForegroundServiceStartNotAllowedException` handling. |
| **`V1-06`** | Implement `SegmentIndexStore` (V1 SQLite metadata repository) (`DONE`) | `V1-05` | `SegmentDatabase.kt`, `SegmentDao.kt` | JVM/Android unit test inserts, queries time ranges, and updates flags for `audio_segments`. |
| **`V1-07`** | Implement `EchoKeepAliveService` & large-buffer `AudioRecord` capture loop (`DONE`) | `V1-04`, `V1-05`, `V1-06` | `EchoKeepAliveService.kt`, `AmbientAudioSource.kt` | `./gradlew :app:testDebugUnitTest` + manual/device log verifying 500ms burst reads feeding 20ms native frames & segmented `.opus` output. |
| **`V1-08`** | Implement `AudioArbitrator` (concurrency backoff + speaker anti-pollution) (`DONE`) | `V1-07` | `AudioArbitrator.kt`, `MediaPollutionMonitor.kt`, `MicConcurrencyMonitor.kt` | Unit tests covering priority transitions (`VOICE_CALL` > `EXTERNAL_APP` > `MEDIA_PLAYBACK` > `AMBIENT`) and `<= 150ms` resume timing logic. |
| **`V1-09`** | Implement `EchoInCallService` (BCR-style `VOICE_CALL` stereo/mono recording) (`DONE`) | `V1-04`, `V1-08` | `EchoInCallService.kt`, `VoiceCallRecorder.kt` | Unit/state-machine test on call `DIALING -> ACTIVE -> DISCONNECTED`; stereo fallback to mono tested; redacted logs verified. |
| **`V1-10`** | Implement 30-day rolling `RetentionCleaner` (`WorkManager`) (`DONE`) | `V1-06` | `RetentionCleanerWorker.kt` | Unit test with mocked clock deletes expired segments (`> 30 days`) from disk + SQLite while preserving pinned segments (`flags & 2`). |
| **`V1-11`** | Finalize `magisk-module/` (`customize.sh`, `privapp-permissions`, optional `service.sh`) & `:xposed-module` bridge verification (`DONE`) | `V1-00`, `V1-05` | `magisk-module/*`, `EchoBridgeProvider.kt`, `SystemServerHook.kt` | `sh -n` passes on all Magisk shell scripts; `packageMagiskModule` ZIP structure verified; UID-check unit test on `EchoBridgeProvider`. |
| **`V1-12`** | V1 Debug Console UI & On-Device 7-Day Stability / Power Soak Sign-off (`HOST_READY / PENDING_DEVICE`) | `V1-07`..`V1-11` | `DebugConsoleScreen.kt`, `DiagnosticsViewModel.kt`, soak report | `./gradlew :app:assembleDebug` + real rooted device verification (cellular call + mic backoff + pocket test + battery drain measurement). |

---

## Phase 2: V2 — Offline Memory Search & Silent SOS *(Deferred)*
* Integrate `sherpa-onnx` (`SenseVoice-Small` + `Silero VAD`) inside isolated `:ai` process scheduled strictly on `Charging + Screen Off + Wi-Fi`.
* Migrate V1 SQLite to `SQLCipher` + `FTS5` full-text timestamp search + DE public-key sealing.
* Implement 5x-power `SystemServerHook` (`PhoneWindowManager.interceptKeyBeforeQueueing`) → `ISystemBridge.onSilentSosTriggered()` → pre-2m + streaming-3m SOS + SMS fallback.
* Implement "15-minute shredder" ("后悔药") & "Dashcam" rolling 30-min mode.

## Phase 3: V3 — Full AI Pipeline & Zero-Knowledge Cold Vault *(Deferred)*
* Implement `age` (X25519 + XChaCha20-Poly1305) daily cold archive + BIP-39 recovery + S3/WebDAV sync.
* Implement `VoipAudioHook` (WeChat/QQ/TG capture) + `BluetoothSco`/BLE mic routing.
* Implement `CAM++` speaker diarization, `CED/Zipformer` 527-class sleep/health radar, offline KWS, `sqlite-vec` semantic search, and isolated `:ai` `llama.cpp`/`MNN` 3B LLM daily digest.
