# EchoVault Autonomous Execution Work Orders (`workorders/`)

> **Audience**: Coding Agent (Codex) executing work orders sequentially in focused sessions.
> **Current `main` Baseline**: `v0.4.0-v4` (`versionCode = 4`, unified V1 + V2 + V3 + V4 after independent review fixes and KernelSU/ADB device install).
> **Completed on host**: **Phase 4 (`V4-01` – `V4-07`)** — Context anchors, L2 `WebRTC VAD`/AGC, Exobrain RAG, audio privacy redaction, calendar/analytics, real waveform/model downloader, product console polish, and V4 review bugfixes.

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

### Phase 1: V1 Foundation (`V1-02` – `V1-12`) — `DONE (HOST + PRIV_DEVICE VERIFIED)`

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
11. [V1-12](V1-12_material3_diagnostics_ui_and_v1_release_readiness.md) — Material 3 Diagnostics Console Polish, Device Verify Script & Final V1 Sign-Off (`HOST_READY / PRIV_DEVICE_BOOT_VERIFIED`)

### Phase 2: V2 — Offline Memory Search & Silent SOS (`V2-01` – `V2-11`) — `DONE (MERGED TO main)`

> **Note**: `V2-01`–`V2-11` are implemented and merged into `main` (`v0.3.0-v3`). Real-device `:guardian` `SwipeUpClean` survival, `START_FOREGROUND_SERVICES_FROM_BACKGROUND` boot auto-start, `IMPORTANCE_MIN` channel, and SystemUI privacy-dot suppression are verified on Android 13 / MIUI 14 (`corot`).

1. [V2-01](V2-01_hot_vault_aes_gcm_and_de_sealing.md) — Hot Vault `AES-256-GCM` Chunk Crypto & Direct Boot DE Asymmetric Sealing (`DONE`)
2. [V2-02](V2-02_sqlcipher_migration_and_fts5_search.md) — `SQLCipher` Encrypted Database & `FTS5` Transcript/Search Schema (`DONE`)
3. [V2-03](V2-03_silero_vad_and_pure_dsp_isolation.md) — `L3 Silero VAD` Adapter & Pure-C++20 DSP Hot-Path Isolation (`DONE`)
4. [V2-04](V2-04_15m_shredder_and_voldown_ram_flashback.md) — 15-Minute Physical Shredder ("后悔药") & Vol-Down RAM Flashback (`DONE`)
5. [V2-05](V2-05_isolated_ai_process_and_sensevoice_engine.md) — Isolated `:ai` Process, Model Manager & `sherpa-onnx` (`SenseVoice-Small`) (`DONE`)
6. [V2-06](V2-06_power_gated_nightly_asr_scheduler.md) — Strict Power-Gated Nightly Batch ASR Scheduler (`Charging + Screen Off`) (`DONE`)
7. [V2-07](V2-07_xposed_5x_power_sos_and_policy_hooks.md) — LSPosed 5x-Power Visible SOS Review Hook (`ADR-017`) (`DONE`)
8. [V2-08](V2-08_sos_orchestrator_streaming_and_sms_fallback.md) — `:app` Visible SOS Review, Local Audio Queue & Confirmed Sharing (`DONE`)
9. [V2-09](V2-09_material3_timeline_search_and_encrypted_playback_ui.md) — Material 3 Timeline, "搜字听音" Search & Encrypted Audio Playback UI (`DONE`)
10. [V2-10](V2-10_v2_benchmarks_16kb_security_and_device_harness.md) — V2 Benchmarks, 16KB/Security Audit & On-Device Verification Harness (`DONE`)
11. [V2-11](V2-11_guardian_process_isolation_anti_kill_and_stealth.md) — **P0** `:guardian` Process Isolation, Domestic ROM Anti-Kill & Self-Only Stealth (`DONE — PRIV_DEVICE VERIFIED`)

### Phase 3: V3 — Full AI Pipeline, VoIP/BT Capture & Zero-Knowledge Cold Vault (`V3-01` – `V3-10`) — `DONE (MERGED TO main)`

1. [V3-01](V3-01_age_seekable_cold_archive_and_bip39.md) — `age` (`EVCOLD01`) Seekable Cold Archive, BIP-39 Recovery & Permanent Offset Index (`DONE`)
2. [V3-02](V3-02_s3_webdav_cold_backup_and_http_range_playback.md) — S3 & WebDAV Cold Backup Sync (`ColdBackupPort`) & `HTTP Range` Streaming Playback (`DONE`)
3. [V3-03](V3-03_tsa_evidence_applock_disguise_and_duress_wipe.md) — RFC 3161 TSA Evidence Anchoring, App Lock, Launcher Disguise & Duress Wipe (`DONE`)
4. [V3-04](V3-04_xposed_voip_audio_hook_and_stream_sink.md) — LSPosed `VoipAudioHook` (WeChat / QQ / Telegram / WhatsApp Bypass) & `IVoipStreamSink` IPC (`DONE`)
5. [V3-05](V3-05_bluetooth_mic_routing_and_scene_automation.md) — Bluetooth SCO / BLE Mic Routing & Context-Aware Scene Automation (`DONE`)
6. [V3-06](V3-06_campp_speaker_diarization_and_voiceprints.md) — `CAM++` Speaker Diarization & Known Voiceprint Enrollment (`:ai` Process) (`DONE`)
7. [V3-07](V3-07_ced_health_radar_and_offline_kws.md) — `CED / Zipformer` 527-Class Acoustic Health Radar & Offline `KWS` Inspiration Capsule (`DONE`)
8. [V3-08](V3-08_sqlite_vec_hybrid_semantic_search.md) — `sqlite-vec` Hybrid Semantic Search & Sound Map Spatial Index (`DONE`)
9. [V3-09](V3-09_isolated_local_llm_digest_and_classroom.md) — Isolated `:ai` 3B Local LLM (`llama.cpp`) Daily Digest, Action Items & Classroom Notes (`DONE`)
10. [V3-10](V3-10_material3_ui_overhaul_and_v3_verification.md) — Full Material 3 UI Overhaul & V3 End-to-End Verification Harness (`DONE`)

### Phase 4: V4 — Context Anchors, Exobrain RAG, Audio Privacy & Product Polish (`V4-01` – `V4-07`) — `DONE` on host · [device checks pending](../docs/V4_DEVICE_VERIFICATION.md)

> **V4 Execution Rules**:
> * Work on `main` or an explicit `feat/v4-*` branch, keeping all `AGENTS.md` red lines and `ADR-001`–`ADR-022` intact (`ADR-017` visible SOS, `ADR-019` `:guardian` anti-kill + self-only stealth).
> * Preserve per-ABI APK size strictly `< 20,000,000` bytes (models remain external in `ce_files/models/`), all `.so` `LOAD 0x4000`, and `:xposed-module` runtime dependencies strictly `kotlin-stdlib` + `annotations`.
> * Validate BOTH EchoDebug standalone (`python3 scripts/verify_v2_apks.py`) OR production Magisk ZIP (`./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule && python3 scripts/verify_v2_apks.py --module ...`) cleanly after each ticket.

1. [V4-01](V4-01_spatiotemporal_anchors_and_sound_map.md) — Spatiotemporal Context Anchors (`wifi_ssid`, `cell_id`, `geofence`, timetable) & Sound Map View
2. [V4-02](V4-02_webrtc_vad_classroom_agc_and_hotword.md) — Optional L2 `WebRTC VAD (libfvad)`, `HOTWORD` Concurrency & Classroom Far-Field AGC
3. [V4-03](V4-03_exobrain_offline_rag_qa.md) — "Exobrain" Multi-Turn Offline RAG Q&A Engine (`:ai` + `sqlite-vec` + `3B LLM`)
4. [V4-04](V4-04_audio_level_passerby_privacy_redaction.md) — Audio-Level Passerby Privacy Redaction (`knownOnly` Audio Scrubbing)
5. [V4-05](V4-05_calendar_obsidian_sync_and_health_charts.md) — System Calendar Todo Sync, Obsidian SAF Vault Export & M3 Health/Emotion Charts
6. [V4-06](V4-06_real_waveform_and_model_downloader.md) — Real Decoded Audio Waveform Visualization & In-App Verified Model Downloader
7. [V4-07](V4-07_product_console_polish_and_v4_verification.md) — Product Console Polish, Developer Diagnostics Isolation & V4 Verification Suite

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
