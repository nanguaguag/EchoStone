# Work Order `V2-03`: `L3 Silero VAD` Adapter & Pure-C++20 DSP Hot-Path Isolation

* **Status**: `TODO`
* **Modules**: `:native-audio-engine`, `:app` (`audio/`)
* **Depends On**: `V1-12`

---

## 1. Objective

Upgrade the L3 voice-activity verification layer behind `IVadDetector` to support `Silero VAD` (~1.8 MB external model in `ce_files/models/`) alongside optional lightweight L2 `libfvad`, while keeping `echovault_dsp` 100% pure standard C++20, zero heap allocations on the real-time audio hot path, and deterministic fallback to `EnergyZcrVad` during Direct Boot or before model download.

---

## 2. Deliverables

1. **Preserve Pure C++20 `echovault_dsp` Boundary (`native-audio-engine/CMakeLists.txt`)**:
   - `echovault_dsp` MUST remain pure C++20 with zero `#include <jni.h>`, `<android/log.h>`, or mandatory ONNX Runtime linkage so `echovault_host_tests` stays sub-second and dependency-free.
   - Optionally evaluate pure-C `libfvad` behind a CMake toggle or keep `EnergyZcrVad` + frame-window adapter clean behind `IVadDetector`.
2. **`Silero VAD` External Runner & JNI/Bridge Wiring (`native-audio-engine/`, `:app` `audio/SileroVadVerifier.kt`)**:
   - Implement `SileroVadDetector` implementing `IVadDetector` (or a dedicated post-L2 confirmation adapter running on 32ms/30ms or 512-sample @ 16kHz windows with persistent RNN hidden state `h`/`c` reset cleanly on segment close/flush).
   - Load the `silero_vad.onnx` weights strictly from external `ce_files/models/` (NEVER bundled into APK `assets/`).
   - When CE is locked (`DE_STAGING`) or the model file is absent/corrupt, fall back automatically and safely to V1 `EnergyZcrVad` without interrupting capture.
3. **Zero-Allocation Hot-Path & Host Tests (`native-audio-engine/tests/dsp_pipeline_tests.cpp`, `:app` tests)**:
   - Verify `AudioPipeline` with a stateful `IVadDetector` mock (e.g., 512-sample sub-frame accumulator, reset on `flush_segment()`) performs zero C++ heap allocations during `process_pcm()`.
   - Add JVM unit tests verifying `SileroVad` state reset, probability threshold hysteresis, and safe fallback when model file is missing or device is in Direct Boot.

---

## 3. Acceptance & Verification Commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(dsp,vad): add external Silero VAD adapter and preserve zero-alloc pipeline [V2-03]`
