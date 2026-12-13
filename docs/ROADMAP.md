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

## Phase 2: V2 — Offline Memory Search & Silent SOS *(EchoDebug isolation DONE)*

> Execute V2 work orders on an isolated `feat/v2-memory-and-sos` branch so the V1 7-day device soak on `main` (`e378950`) remains uncontaminated.

| ID | Task | Dependencies | Deliverables | Verification Criteria |
| :--- | :--- | :--- | :--- | :--- |
| **`V2-01`** | Hot Vault `AES-256-GCM` chunk crypto & Direct Boot DE asymmetric sealing (`DONE`) | `V1-12` | `ChunkedAesGcmCipher.kt`, `HotVaultKeyManager.kt`, `DeSealingEnvelope.kt` | Unit tests verify chunk-seek decryption, tag/AAD tamper rejection, DE public-key seal without private key, and CE re-seal on unlock. |
| **`V2-02`** | `SQLCipher` encrypted DB migration & `FTS5` transcript/search store (`DONE`) | `V2-01` | `VaultDatabaseKeyProvider.kt`, `SqlcipherSegmentStore.kt`, `TranscriptStore.kt`, `segment_schema.sql` | Verified Maven coords in `libs.versions.toml`; `llvm-readelf -lW` `0x4000` on `libsqlcipher.so`; V1->V2 row preservation & `FTS5` tests pass. |
| **`V2-03`** | `L3 Silero VAD` adapter & pure-C++20 DSP hot-path isolation (`DONE`) | `V1-12` | `SileroVadVerifier.kt`, `IVadDetector` adapter, optional `libfvad` eval | `echovault_dsp` stays pure C++20; zero hot-path allocations verified via host `ctest`; fallback to `EnergyZcrVad` tested when locked/missing weights. |
| **`V2-04`** | 15-minute physical shredder ("后悔药") & Vol-Down RAM flashback (`DONE`) | `V2-01`, `V2-02` | `RecentAudioShredder.kt`, `nativeShredRecent`, `DoubleTapKeyDetector.kt`, `ISystemBridge.aidl` | Host C++ shred test passes; 15-min file/DB purge & Vol-Down double-tap tests pass; `dexdump` confirms R8 keeps hook callbacks. |
| **`V2-05`** | Isolated `:ai` process, external Model Manager & `sherpa-onnx` (`SenseVoice-Small`) (`DONE`) | `V2-01`, `V2-02` | `AiInferenceService.kt` (`:ai`), `ModelManager.kt`, `SenseVoiceAsrEngine.kt` | `llvm-readelf -lW` `0x4000` on `sherpa-onnx` `.so`; APK `< 20 MB` (models in `ce_files/models/`); zero plaintext temp files; `:xposed-module` untouched. |
| **`V2-06`** | Strict power-gated nightly ASR batch scheduler (`WorkManager`) (`DONE`) | `V2-02`, `V2-05` | `AiBatchPolicy.kt`, `NightlyAiBatchWorker.kt` | Unit tests enforce `Charging + Screen Off/Idle + Unlocked` + thermal guard and clean abort/release on unplug. |
| **`V2-07`** | LSPosed 5x-power visible SOS review shortcut (ADR-017) (`DONE`) | `V1-12` | `PowerSosDetector.kt`, `SystemServerHook.kt`, `IpcBridgeClient.kt` | Non-blocking `interceptKeyBeforeQueueing` state-machine unit tests pass; `:xposed-module` classpath clean; `dexdump` retains all hook methods. |
| **`V2-08`** | Visible SOS review, local audio queue and confirmed sharing (ADR-017) (`DONE`) | `V2-01`, `V2-04`, `V2-07` | `SosCoordinator.kt`, `SosTransportPort.kt`, `SosSmsFallback.kt`, `SosActivity.kt` | Unit tests verify pre-2m + 15–30s chunking, 3m cap, offline SMS truncation (`<=50` chars), and zero PII/transcript Logcat leaks. |
| **`V2-09`** | Material 3 V2 timeline, "搜字听音" search & encrypted playback UI (`DONE`) | `V2-01`, `V2-02`, `V2-04`, `V2-05`, `V2-06`, `V2-08` | `EncryptedOpusPlayer.kt`, M3 Timeline/Bubble/Controls screens | Zero plaintext temp files on playback; M3-only compliance; search debounce & player seek unit tests + `lintDebug` + `assembleDebug` pass. |
| **`V2-10`** | V2 benchmarks, 16KB/security audit & on-device verification harness (`HOST_READY`, synthetic device checks passed, live KPIs `PENDING_DEVICE`) | `V2-03`, `V2-04`, `V2-06`, `V2-08`, `V2-09` | `scripts/verify_v2_device.sh`, `docs/V2_DEVICE_VERIFICATION.md` | Host CTest, JVM tests, `lintDebug`, `dexdump`, all-`.so` `llvm-readelf` `0x4000`, APK `< 20 MB`, and [device evidence](V2_DEVICE_VERIFICATION.md). |
| **`V2-11`** | **P0** `:guardian` isolation, domestic ROM anti-kill, privileged boot auto-start & self-only stealth (`DONE — HOST VERIFIED / PENDING_PRIV_DEVICE`) | `V2-10` | Private `IGuardianControl` AIDL, 6 `:guardian` components, privileged boot start (`RecordingStartPolicy` + `service.sh`), `AntiKillPolicy` + `SystemServerHook` (`ProcessManager`/`ProcessKiller`/`Greeze`/`SmartPower`/`Millet`/`Hans`/`OomAdjuster`), `IMPORTANCE_MIN` channel, `SystemUiPrivacyHook`, `AntiKillPolicyTest` | `sh -n`, `ctest`, `:xposed-module` 11/11, `:app` 53/53, `lintDebug` 0 errors, runtime classpath stdlib+annotations only, `packageMagiskModule` + `verify_v2_apks.py --module` (17.72 MB ZIP, 6 `0x4000` libs, `dexdump` hooks) pass. On-device swipe/boot verification pending user request. |

## Phase 3: V3 — Full AI Pipeline & Zero-Knowledge Cold Vault *(Merged to `main` — ALL `DONE`)*

| ID | Task | Dependencies | Deliverables | Verification Criteria |
| :--- | :--- | :--- | :--- | :--- |
| **`V3-01`** | `age` (X25519) seekable cold archive, BIP-39 recovery & permanent offset index (`DONE`) | `V2-11` | `ColdArchiveFormat.kt`, `ColdKeyCustody.kt`, SQLCipher v3 offset fields | BIP-39 derivation, byte-range single-segment decrypt, tamper rejection, Tier-1 zero private key persistence pass unit tests. |
| **`V3-02`** | S3 & WebDAV cold backup sync (`ColdBackupPort`) & `HTTP Range` playback (`DONE`) | `V3-01` | `ColdArchiveWorker.kt`, S3 SigV4/WebDAV clients, `EncryptedOpusPlayer` Range | MockWebServer SigV4/WebDAV upload + `HEAD` verify + failed upload retention + Range chunk playback tests pass; APK `< 20 MB`. |
| **`V3-03`** | RFC 3161 TSA evidence anchoring, App Lock, disguise & duress wipe (`DONE`) | `V3-01` | `EvidenceAnchorManager.kt`, `AppLockGate.kt`, `LauncherDisguiseManager.kt`, `DuressWipeManager.kt` | DER `TimeStampReq` encoding/verify, online/offline TSA, `androidx.biometric` + PIN gate, launcher alias disguise, decoy PIN full CE key/DB teardown tests pass. |
| **`V3-04`** | LSPosed `VoipAudioHook` (WeChat/QQ/TG) & `IVoipStreamSink` IPC (`DONE`) | `V2-11` | `IVoipStreamSink.aidl`, `VoipAudioHook.kt`, `EchoBridgeProvider`, `VoipCaptureReceiver.kt`, `AudioArbitrator` | `VOIP_BYPASS` priority arbitration + UID package whitelist tests pass; `:xposed-module` classpath clean; `dexdump` retains `VoipAudioHook` & `SystemServerHook` callbacks. |
| **`V3-05`** | Bluetooth SCO/BLE mic routing & context-aware scene automation (`DONE`) | `V2-11` | `BluetoothMicRouter.kt`, `SceneAutomationEngine.kt` | BT connect/detach `amb <-> bt` fallback & scene bitrate/sleep/privacy-mute policy unit tests pass. |
| **`V3-06`** | `CAM++` speaker diarization & voiceprint enrollment (`:ai`) (`DONE`) | `V2-11` | `SpeakerProfileStore.kt`, `ModelManager` `CAM++` pin, `:ai` embedding extractor | SQLCipher v2→v10 migration, cosine voiceprint matching, cluster mapping unit tests pass; weights external in `ce_files/models/`. |
| **`V3-07`** | `CED / Zipformer` 527-class health radar & offline `KWS` inspiration capsule (`DONE`) | `V3-05`, `V3-06` | `AudioHealthTagger.kt`, `HealthTelemetryStore.kt`, `KwsTriggerDetector.kt`, `NativeCaptureSink.kt` | AudioSet snore/bruxism/cough/sneeze/gap + `>85 dB` SPL aggregation & live/nightly `KWS` `FLAG_INSPIRATION` + shred reset tests pass. |
| **`V3-08`** | `sqlite-vec` hybrid semantic search & sound map spatial index (`DONE`) | `V3-06` | `VectorSearchStore.kt`, `TextEmbeddingEngine.kt`, `HybridSearchEngine.kt` | `llvm-readelf -lW` `0x4000` on `sqlite-vec`; RRF `FTS5` + vector ranking & cascade shred tests pass (`< 150ms`). |
| **`V3-09`** | Isolated `:ai` 3B local LLM (`llama.cpp`/`MNN-LLM`) digest, todos & classroom (`DONE`) | `V3-08` | `LocalLlmEngine.kt`, `DailyDigestWorker.kt`, `CommunicationCoach.kt`, `DigestStore.kt`, `Classroom.kt` | `llvm-readelf -lW` `0x4000`; `>= 8 GB` RAM + charging/screen-off gate tests; cached `llama.cpp` session, persistent todos + ICS export, coaching metrics & classroom outline/quiz tests pass. |
| **`V3-10`** | Full Material 3 product UI overhaul & V3 end-to-end verification harness (`DONE`) | `V3-01`..`V3-09` | M3 UI overhaul (`ui/`), `OfflineQrMatrix.kt`, `scripts/verify_v3_device.sh`, `docs/V3_DEVICE_VERIFICATION.md` | Adaptive M3 UI + real speaker avatars + waveform + Conflict Radar + dosimeter + QR/Security/VoIP + MIUI keep-alive diagnostics; CTest, JVM, lint, all-`.so` `0x4000`, APK `< 20 MB`, `dexdump` & harness pass. |
