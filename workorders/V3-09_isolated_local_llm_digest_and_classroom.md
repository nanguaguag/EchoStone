# Work Order `V3-09`: Isolated `:ai` 3B Local LLM (`llama.cpp` / `MNN-LLM`) Daily Digest, Action Items & Classroom Notes

* **Status**: `TODO`
* **Modules**: `:app` (`core/ai/`, `core/ports/`, `storage/`, `gradle/libs.versions.toml`), optional `:native-llm` or CMake target
* **Depends On**: `V3-08`

---

## 1. Objective

Implement `LlmSummarizerPort` backed by a 4-bit quantized 3B local LLM (`llama.cpp` or `MNN-LLM`) executing strictly inside the isolated `:ai` process with external GGUF/MNN weights in `ce_files/models/`, delivering nightly daily digests, verbal action-item extraction ("外挂海马体"), communication coaching reviews, and opt-in foreground Classroom Live Captions + structured study notes.

---

## 2. Deliverables

1. **Verified `llama.cpp` / `MNN-LLM` Native Target & 16KB Check (`gradle/libs.versions.toml` / CMake)**:
   - Integrate verified `llama.cpp` or `MNN-LLM` native library targeting `arm64-v8a` & `x86_64`, verifying `llvm-readelf -lW` `0x4000` ELF alignment and keeping APK `< 30 MB` per ABI (model weights strictly external in `ce_files/models/`).
   - Pin official 4-bit quantized 3B model metadata (size + SHA-256) in `ModelManager`.
2. **Strict Memory & Power Preflight (`core/ai/AiBatchPolicy.kt`, `core/ai/LocalLlmEngine.kt`)**:
   - Enforce **unattended batch gate**: `ActivityManager.MemoryInfo.totalMem >= 7_500_000_000L` (8 GB+ devices), `lowMemory == false`, `Charging + Screen Off + Idle + Unlocked + Unmetered Wi-Fi + Non-Severe Thermal`.
   - Execute inference inside `:ai` (`IAiInference` bounded IPC) with immediate child process termination (`abortInference()`) on unplug/screen-on/LMK pressure, releasing KV-cache & model context cleanly on completion.
3. **Structured Outputs & Classroom Foreground Mode (`core/ai/DailyDigestWorker.kt`, `storage/DigestStore.kt`)**:
   - Implement `LlmSummarizerPort.summarizeDay(dateIso)` generating & storing in SQLCipher:
     - Daily narrative digest;
     - Extracted verbal action items / promises (with source `segment_uuid` + `start_offset_ms` jump links + Calendar/ICS or Markdown export);
     - Optional communication-coach metrics (filler-word count, speech rate, interruptions) on tagged meeting/interview segments.
   - Implement foreground opt-in **Classroom Live Mode** (explicit user launch only, per `AGENTS.md` Red Line 3): low-latency SenseVoice streaming captions in foreground + post-class LLM outline/key-points/self-quiz generation.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/LocalLlmPolicyAndDigestTest.kt`)**:
   - Test 8 GB RAM / battery / screen-on rejection for unattended LLM runs.
   - Test prompt chunking budget, structured JSON/Markdown digest & action-item parser, and `DailyDigest` storage persistence.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
python3 scripts/verify_v2_apks.py
```

## 4. Commit Standard

Update `docs/DECISIONS.md` (local LLM runtime & RAM gate ADR), `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(ai,storage): add isolated 3B local LLM daily digest, todos, and classroom mode [V3-09]`
