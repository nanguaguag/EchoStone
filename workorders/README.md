# EchoVault V1 Autonomous Execution Work Orders (`workorders/`)

> **Audience**: Coding Agent (Codex) executing V1 end-to-end in a fresh session.
> **Baseline Commit**: `452f022` (`V1-00` + `v1.2` architecture patches + `V1-01` static `libopus` & `OggOpusMuxer`).

---

## 1. Mandatory Pre-Flight Reading

Before touching any file, read in order:
1. [AGENTS.md](../AGENTS.md) — Global architectural red lines & coding standards.
2. [docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md) — System SSOT (`v1.2` aligned).
3. [docs/DECISIONS.md](../docs/DECISIONS.md) — Settled ADRs (`ADR-001`–`ADR-010`).
4. [docs/INTERFACES.md](../docs/INTERFACES.md) — JNI, C++, SQLite, AIDL, and file naming contracts.
5. [docs/PROGRESS.md](../docs/PROGRESS.md) & [docs/ROADMAP.md](../docs/ROADMAP.md) — Current handoff state.

---

## 2. Work Order Queues (Execute Strictly in Order)

### Phase 1: V1 Foundation (`V1-02` – `V1-12`) — `HOST_COMPLETE / V1-12_SOAK_RUNNING`

1. [V1-02](V1-02_dsp_hpf_energy_gate_and_webrtc_vad_eval.md) — DSP HPF, EnergyGate & Optional WebRTC VAD L2 Augmentation (`DONE`)
2. [V1-03](V1-03_ring_buffer_pipeline_and_ram_flashback.md) — RingBuffer, AudioPipeline Zero-Alloc Audit & 30m RAM Flashback Ring (`DONE`)
3. [V1-04](V1-04_jni_bridge_and_little_core_affinity.md) — JNI Segment Event Queue, Context Propagation & LITTLE-Core Affinity (`DONE`)
4. [V1-05](V1-05_direct_boot_storage_tier_and_boot_policy.md) — Direct Boot DE/CE Storage Tier & Android 14–16 Boot Recovery (`DONE`)
5. [V1-06](V1-06_sqlite_segment_index_and_context_anchors.md) — V1 SQLite `audio_segments` Store & Context Anchor Persistence (`DONE`)
6. [V1-07](V1-07_keepalive_service_and_audiorecord_capture.md) — `EchoKeepAliveService` & 500ms-Burst `AudioRecord` Capture Loop (`DONE`)
7. [V1-08](V1-08_audio_arbitrator_concurrency_and_anti_pollution.md) — `AudioArbitrator`, `AudioRecordingCallback` Backoff & App-Aware Anti-Pollution (`DONE`)
8. [V1-09](V1-09_incall_service_voice_call_recording.md) — `EchoInCallService` `VOICE_CALL` Stereo/Mono Capture & Redacted Peer Metadata (`DONE`)
9. [V1-10](V1-10_rolling_retention_cleaner.md) — `WorkManager` 30-Day Rolling `RetentionCleanerWorker` (`DONE`)
10. [V1-11](V1-11_magisk_module_and_xposed_bridge_hardening.md) — Magisk/KSU Module Hardening & Xposed `EchoBridgeProvider` IPC Tests (`DONE`)
11. [V1-12](V1-12_material3_diagnostics_ui_and_v1_release_readiness.md) — Material 3 Diagnostics Console Polish, Device Verify Script & Final V1 Sign-Off (`HOST_READY / SOAK_RUNNING`)

### Phase 2: V2 — Offline Memory Search & Silent SOS (`V2-01` – `V2-10`) — `QUEUED`

> **CRITICAL V2 Branch & Soak Isolation Rule**:
> * Execute ALL V2 work orders on a dedicated branch (e.g., `git checkout -b feat/v2-memory-and-sos` from `main`) while the V1 7-day power/stability soak remains running on `main`.
> * **NEVER** run `adb install` or `ksud module install` with V2 builds onto the V1 soak phone until the V1 soak window is signed off or the user explicitly switches the device to V2.

1. [V2-01](V2-01_hot_vault_aes_gcm_and_de_sealing.md) — Hot Vault `AES-256-GCM` Chunk Crypto & Direct Boot DE Asymmetric Sealing
2. [V2-02](V2-02_sqlcipher_migration_and_fts5_search.md) — `SQLCipher` Encrypted Database & `FTS5` Transcript/Search Schema
3. [V2-03](V2-03_silero_vad_and_pure_dsp_isolation.md) — `L3 Silero VAD` Adapter & Pure-C++20 DSP Hot-Path Isolation
4. [V2-04](V2-04_15m_shredder_and_voldown_ram_flashback.md) — 15-Minute Physical Shredder ("后悔药") & Vol-Down RAM Flashback
5. [V2-05](V2-05_isolated_ai_process_and_sensevoice_engine.md) — Isolated `:ai` Process, Model Manager & `sherpa-onnx` (`SenseVoice-Small`)
6. [V2-06](V2-06_power_gated_nightly_asr_scheduler.md) — Strict Power-Gated Nightly Batch ASR Scheduler (`Charging + Screen Off`)
7. [V2-07](V2-07_xposed_5x_power_sos_and_policy_hooks.md) — LSPosed 5x-Power Silent SOS Hook & Optional Keep-Alive/Privacy Hooks
8. [V2-08](V2-08_sos_orchestrator_streaming_and_sms_fallback.md) — `:app` Silent SOS Orchestrator (Pre-2m + Streaming 3m, Fake Shutdown & SMS Fallback)
9. [V2-09](V2-09_material3_timeline_search_and_encrypted_playback_ui.md) — Material 3 Timeline, "搜字听音" Search & Encrypted Audio Playback UI
10. [V2-10](V2-10_v2_benchmarks_16kb_security_and_device_harness.md) — V2 Benchmarks, 16KB/Security Audit & On-Device Verification Harness
11. [V2-11](V2-11_guardian_process_isolation_anti_kill_and_stealth.md) — **P0** `:guardian` Process Isolation, Domestic ROM Anti-Kill & Invisible Keep-Alive *(Blocker before restarting 7-day soak)*

### Phase 3: V3 — Full AI Pipeline, VoIP/BT Capture & Zero-Knowledge Cold Vault (`V3-01` – `V3-10`) — `QUEUED`

> **V3 Execution Prerequisites**:
> * Complete `V2-11` (`:guardian` anti-kill + stealth), verify `V2-10` live cases, and deploy `com.melonhu.echovault` Magisk build before merging or deploying V3 to the daily driver.
> * Every new native dependency (`sqlite-vec`, `llama.cpp`/`MNN-LLM`, crypto native libs) MUST pass `llvm-readelf -lW` `0x4000` (16KB page alignment) on both `arm64-v8a` & `x86_64` and keep per-ABI APKs `< 20 MB` (all AI weights strictly in `ce_files/models/`).
> * Strictly uphold `AGENTS.md` Red Line 3: never schedule or auto-run `CAM++`, `CED`, `bge-small-zh`, `3B LLM`, or cold backup sync on battery (`Charging + Screen Off / Idle + Unmetered Wi-Fi + Unlocked` required; only foreground Classroom Live Captions is explicitly user-triggered).

1. [V3-01](V3-01_age_seekable_cold_archive_and_bip39.md) — `age` (X25519 + XChaCha20-Poly1305) Seekable Cold Archive, BIP-39 Recovery & Permanent Offset Index
2. [V3-02](V3-02_s3_webdav_cold_backup_and_http_range_playback.md) — S3 & WebDAV Cold Backup Sync (`ColdBackupPort`) & `HTTP Range` Streaming Playback
3. [V3-03](V3-03_tsa_evidence_applock_disguise_and_duress_wipe.md) — RFC 3161 TSA Evidence Anchoring, App Lock, Launcher Disguise & Duress Wipe
4. [V3-04](V3-04_xposed_voip_audio_hook_and_stream_sink.md) — LSPosed `VoipAudioHook` (WeChat / QQ / Telegram Bypass) & `IVoipStreamSink` IPC
5. [V3-05](V3-05_bluetooth_mic_routing_and_scene_automation.md) — Bluetooth SCO / BLE Mic Routing & Context-Aware Scene Automation
6. [V3-06](V3-06_campp_speaker_diarization_and_voiceprints.md) — `CAM++` Speaker Diarization & Known Voiceprint Enrollment (`:ai` Process)
7. [V3-07](V3-07_ced_health_radar_and_offline_kws.md) — `CED / Zipformer` 527-Class Acoustic Health Radar & Offline `KWS` Inspiration Capsule
8. [V3-08](V3-08_sqlite_vec_hybrid_semantic_search.md) — `sqlite-vec` Hybrid Semantic Search & Sound Map Spatial Index
9. [V3-09](V3-09_isolated_local_llm_digest_and_classroom.md) — Isolated `:ai` 3B Local LLM (`llama.cpp` / `MNN-LLM`) Daily Digest, Action Items & Classroom Notes
10. [V3-10](V3-10_material3_ui_overhaul_and_v3_verification.md) — Full Material 3 UI Overhaul & V3 End-to-End Verification Harness

---

## 3. Non-Negotiable Per-Ticket Loop (Every Work Order)

For **EACH** work order `V1-XX` / `V2-XX`:
1. **Implement** only the scope of the active ticket. In V2, keep V3-only features (`age` cold backup/S3/WebDAV/`HTTP Range`, `VoipAudioHook`, `CAM++` diarization, `CED/Zipformer`, `KWS`, `sqlite-vec`, `llama.cpp` 3B LLM) strictly **OUT** of V2 builds. Verify exact Maven coordinates before editing `gradle/libs.versions.toml` (`AGENTS.md` Red Line 5).
2. **Verify** AFTER your final code edit of the ticket:
   - C++ / DSP tickets:
     ```bash
     cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
     ```
   - Kotlin / NDK / Magisk / Xposed tickets (ALWAYS export JDK 21 to bypass the macOS JDK 26 shim):
     ```bash
     sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
     JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
     ```
   - Whenever new native `.so` dependencies (`SQLCipher`, `sherpa-onnx`, etc.) or Xposed hooks are added, verify `llvm-readelf -lW` (`0x4000` on both `arm64-v8a` & `x86_64`), `dexdump` (`SystemServerHook` `XC_MethodHook` overrides retained under R8), and APK size `< 20 MB` (weights external in `ce_files/models/`).
   - Never claim an unrun test passed; never relax assertions to make a test green.
3. **Sync Docs**: Update [docs/ROADMAP.md](../docs/ROADMAP.md) (`DONE`), [docs/PROGRESS.md](../docs/PROGRESS.md), and [docs/INTERFACES.md](../docs/INTERFACES.md) / [docs/DECISIONS.md](../docs/DECISIONS.md) when contracts or ADRs evolve.
4. **Commit**: Create one clean Conventional Commit per ticket:
   ```bash
   git status -u
   git add -A
   git commit -m "<type>(<scope>): <imperative summary> [<TASK_ID>]"
   ```

---

## 4. Environment & Hardware Rules

* **Toolchain on this Mac**:
  * Use `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10` for all `./gradlew` commands.
  * NDK r28 (`28.2.13676358`) and `ANDROID_HOME=/Users/huzongyao/Library/Android/sdk` are installed.
  * `llvm-readelf` path: `$ANDROID_HOME/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf`.
* **ADB / Physical Device Rule (`V1-12`)**:
  * Run `adb devices` first. If no physical rooted device is connected, complete every host/JVM/NDK/Magisk/APK check, deliver `scripts/verify_v1_device.sh` for on-device smoke & 7-day power soak, and explicitly mark live hardware tests as `PENDING_DEVICE` in `docs/PROGRESS.md` and your final summary.
