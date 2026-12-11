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

## 2. Work Order Queue (Execute Strictly in Order)

1. [V1-02](V1-02_dsp_hpf_energy_gate_and_webrtc_vad_eval.md) — DSP HPF, EnergyGate & Optional WebRTC VAD L2 Augmentation
2. [V1-03](V1-03_ring_buffer_pipeline_and_ram_flashback.md) — RingBuffer, AudioPipeline Zero-Alloc Audit & 30m RAM Flashback Ring
3. [V1-04](V1-04_jni_bridge_and_little_core_affinity.md) — JNI Segment Event Queue, Context Propagation & LITTLE-Core Affinity
4. [V1-05](V1-05_direct_boot_storage_tier_and_boot_policy.md) — Direct Boot DE/CE Storage Tier & Android 14–16 Boot Recovery
5. [V1-06](V1-06_sqlite_segment_index_and_context_anchors.md) — V1 SQLite `audio_segments` Store & Context Anchor Persistence
6. [V1-07](V1-07_keepalive_service_and_audiorecord_capture.md) — `EchoKeepAliveService` & 500ms-Burst `AudioRecord` Capture Loop
7. [V1-08](V1-08_audio_arbitrator_concurrency_and_anti_pollution.md) — `AudioArbitrator`, `AudioRecordingCallback` Backoff & App-Aware Anti-Pollution
8. [V1-09](V1-09_incall_service_voice_call_recording.md) — `EchoInCallService` `VOICE_CALL` Stereo/Mono Capture & Redacted Peer Metadata
9. [V1-10](V1-10_rolling_retention_cleaner.md) — `WorkManager` 30-Day Rolling `RetentionCleanerWorker`
10. [V1-11](V1-11_magisk_module_and_xposed_bridge_hardening.md) — Magisk/KSU Module Hardening & Xposed `EchoBridgeProvider` IPC Tests
11. [V1-12](V1-12_material3_diagnostics_ui_and_v1_release_readiness.md) — Material 3 Diagnostics Console Polish, Device Verify Script & Final V1 Sign-Off

---

## 3. Non-Negotiable Per-Ticket Loop (Every Work Order)

For **EACH** work order `V1-XX`:
1. **Implement** only the scope of `V1-XX`. Keep V2/V3 heavy dependencies (`sherpa-onnx`, `llama.cpp`, `SQLCipher`, `sqlite-vec`, S3/WebDAV SDKs) strictly **OUT** of V1 builds.
2. **Verify** AFTER your final code edit of `V1-XX`:
   - C++ / DSP tickets:
     ```bash
     cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
     ```
   - Kotlin / NDK / Magisk tickets (ALWAYS export JDK 21 to bypass the macOS JDK 26 shim):
     ```bash
     sh -n magisk-module/customize.sh
     JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest :app:packageMagiskModule --no-daemon
     ```
   - Never claim an unrun test passed; never relax assertions to make a test green.
3. **Sync Docs**: Update [docs/ROADMAP.md](../docs/ROADMAP.md) (`DONE`) and [docs/PROGRESS.md](../docs/PROGRESS.md) (exact verified output + next ticket).
4. **Commit**: Create one clean Conventional Commit per ticket:
   ```bash
   git status -u
   git add -A
   git commit -m "<type>(<scope>): <imperative summary> [V1-XX]"
   ```

---

## 4. Environment & Hardware Rules

* **Toolchain on this Mac**:
  * Use `JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10` for all `./gradlew` commands.
  * NDK r28 (`28.2.13676358`) and `ANDROID_HOME=/Users/huzongyao/Library/Android/sdk` are installed.
  * `llvm-readelf` path: `$ANDROID_HOME/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf`.
* **ADB / Physical Device Rule (`V1-12`)**:
  * Run `adb devices` first. If no physical rooted device is connected, complete every host/JVM/NDK/Magisk/APK check, deliver `scripts/verify_v1_device.sh` for on-device smoke & 7-day power soak, and explicitly mark live hardware tests as `PENDING_DEVICE` in `docs/PROGRESS.md` and your final summary.
