# Work Order `V1-02`: DSP `BiquadHpf`, `EnergyGate` & Lightweight L2 VAD Refinement

* **Status**: `TODO`
* **Module**: `:native-audio-engine` (`echovault_dsp`)
* **Depends On**: `V1-01`

---

## 1. Objective

Harden the L1/L2 acoustic filtering funnel in pure C++20 so pocket-fabric friction and steady ambient noise are aggressively rejected with negligible CPU cost, and prepare clean L2 speech-feature gating (RMS + ZCR + optional lightweight pure-C `WebRTC VAD / libfvad` adapter interface behind `IVadDetector` / L2 configuration, without adding heavy neural runtimes).

## 2. Deliverables

1. **Refine `BiquadHpf` (`include/echovault/biquad_hpf.hpp`, `src/biquad_hpf.cpp`)**:
   - Support stereo independent state (`channels = 2`) verification in host tests (verify channel 0 and channel 1 filter states do not bleed into each other).
   - Expose frequency/runtime reset & cutoff reconfiguration cleanly.
2. **Refine `EnergyGate` & L2 Speech Gate (`include/echovault/energy_gate.hpp`, `src/energy_gate.cpp`, `include/echovault/vad_interface.hpp`)**:
   - Add ZCR upper/lower speech-band sanity bounds (reject high-frequency hiss/static or pure DC/sub-bass artifacts where appropriate, keeping configurable flags so standard voice bands always pass).
   - Implement a lightweight pure-C++ / spectral-tilt or `EnergyZcrVad` (`IVadDetector`) implementation alongside `EnergyVadFallback` (zero heap allocation, zero ONNX dependency), documenting clean drop-in slot for optional `libfvad` / `Silero VAD` in V1-late/V2.
3. **Host PC Unit Tests (`native-audio-engine/tests/dsp_pipeline_tests.cpp`)**:
   - Frequency sweep test on `BiquadHpf` (20 Hz, 40 Hz, 80 Hz vs 300 Hz, 1 kHz, 4 kHz) asserting strict attenuation curve (`>15 dB` below 40 Hz, `<1.5 dB` at >=300 Hz).
   - Stereo `VOICE_CALL` channel-isolation HPF test (30 Hz rumble on ch0 + 1 kHz tone on ch1).
   - Noisy-pocket simulation test: continuous 40 Hz + transient cloth-rub burst rejected by L1+L2 without triggering `frames_encoded`, while speech burst passes.

## 3. Acceptance & Verification Commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:compileDebugKotlin --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(dsp): harden 120Hz stereo BiquadHpf, EnergyGate ZCR bounds, and pocket-noise tests [V1-02]`
