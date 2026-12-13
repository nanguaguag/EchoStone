# Work Order `V4-02`: Optional L2 `WebRTC VAD (libfvad)`, `HOTWORD` Concurrency & Classroom Far-Field AGC

* **Status**: `DONE` (host, PENDING_DEVICE / PENDING_PRIV_DEVICE)
* **Modules**: `:native-audio-engine/`, `:app` (`audio/`, `ui/`), `third_party/`, `docs/`
* **Depends On**: `V3-10`

---

## 1. Objective

Complete the remaining real-time acoustic pipeline enhancements from the system blueprint:
1. Optional pure-C **L2 `WebRTC VAD` (`libfvad`)** voice-activity pre-filter alongside scalar `EnergyGate` inside `echovault_dsp` (preserving 100% pure C++20/C host testability with zero JNI headers or hot-path heap allocations).
2. Pure-C++20 **Classroom / Far-Field `SoftAgc`** stage inside `echovault_dsp` so far-field lecture/meeting speech at 32 kbps is leveled cleanly without clipping.
3. User opt-in **`CAPTURE_AUDIO_HOTWORD` (`AudioSource.HOTWORD`)** concurrency switch in `AndroidMicCaptureSource` / Console settings with automatic fallback to `VOICE_RECOGNITION` / `MIC`.

---

## 2. Deliverables

1. **Pinned `libfvad` Integration in `echovault_dsp` (`third_party/` or `native-audio-engine/CMakeLists.txt`, `include/echovault/`, `src/`)**:
   - Pin verified BSD-3-Clause `libfvad` (commit hash + SHA-256) with `ECHOVAULT_ENABLE_FVAD` option (`ON` by default when source present, clean fallback when disabled).
   - Wrap `Fvad` inside RAII `WebRtcVad` implementing/augmenting `IVadDetector` / L2 gating in `AudioPipeline` (accepting 16 kHz 20 ms frames = 320 samples, pre-allocated state at initialization, zero allocations in `process()`).
   - Keep `echovault_dsp` 100% free of `<jni.h>` and `<android/log.h>`.
2. **Pure-C++20 `SoftAgc` (`include/echovault/soft_agc.hpp`, `src/soft_agc.cpp`, `src/audio_pipeline.cpp`, `jni/jni_bridge.cpp`)**:
   - Implement a lightweight lookahead/RMS-tracked gain normalizer + soft limiter (`target_dbfs = -18.0f`, `max_gain_db = +16.0f`, smooth attack/release) with pre-allocated state and zero heap allocations per frame.
   - Activate `SoftAgc` dynamically via `nativeSetMode` / `PipelineConfig` ONLY when `classroom` / `far_field` mode is active (`32000 bps`), keeping normal ambient/call capture untouched.
3. **Opt-In `HOTWORD` Source Toggle (`audio/AndroidMicCaptureSource.kt`, `service/EchoKeepAliveService.kt`, `ipc/IGuardianControl.aidl`, `ui/`)**:
   - Expose a DE-backed preference (`prefer_hotword_source`, default `false`) in `RecordingStartPolicy` + Console/Scene settings allowing rooted/privileged users to test `AudioSource.HOTWORD` concurrent capture (already declared in `privapp-permissions-echovault.xml`), cleanly falling back to `VOICE_RECOGNITION` -> `MIC` if the device HAL rejects `1999`.
4. **Tests (`native-audio-engine/tests/dsp_pipeline_tests.cpp`, `app/src/test/kotlin/com/melonhu/echovault/`)**:
   - Host `ctest`: verify `WebRtcVad` rejects stationary fan/pocket noise while passing 16 kHz speech, verify `SoftAgc` boosts `-45 dBFS` speech without exceeding `int16_t` range (`0` clipped wraps), and verify zero hot-path allocations (`AudioPipeline::process`).
   - JVM test: verify `HOTWORD` candidate ordering and fallback when `preferHotword` is toggled.
   - Verify `llvm-readelf -lW` reports `0x4000` on `libechovault_jni.so` for both `arm64-v8a` and `x86_64`.

---

## 3. Acceptance & Verification Commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/DECISIONS.md` (if `libfvad` pin added), `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(dsp,audio): add L2 WebRTC VAD, classroom soft AGC, and opt-in HOTWORD source [V4-02]`
