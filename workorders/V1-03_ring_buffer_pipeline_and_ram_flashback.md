# Work Order `V1-03`: `PcmRingBuffer`, Zero-Alloc Pipeline Audit & RAM Flashback Ring

* **Status**: `TODO`
* **Module**: `:native-audio-engine` (`echovault_dsp`)
* **Depends On**: `V1-02`

---

## 1. Objective

Complete `AudioPipeline` production readiness: 3–5 second pre-roll verification, automatic segment max-duration rotation (preventing oversized single `.opus` files), zero hot-path heap allocation enforcement, and a pure-RAM encoded-packet circular buffer (`RamFlashbackRing`) supporting the 30-minute (~5.3 MB @ 24 kbps) "Dashcam" zero-disk-I/O mode.

## 2. Deliverables

1. **Segment Max-Duration Rollover (`audio_pipeline.hpp`, `audio_pipeline.cpp`)**:
   - Add `max_segment_seconds` (e.g., `300s` = 5 min default, configurable) to `PipelineConfig` so continuous speech cleanly closes and opens the next sequenced `.opus` segment without dropping frames.
   - Track exact `active_segment_start_ms` and `active_segment_duration_ms`.
2. **RAM-Only Flashback Ring (`include/echovault/ram_flashback_ring.hpp`, `src/ram_flashback_ring.cpp`)**:
   - Fixed-capacity byte/packet circular buffer (e.g., configurable `max_bytes`, default ~5.5 MiB for 30 min @ 24 kbps) storing encoded Opus packets + frame durations in RAM with zero disk writes.
   - Implement `freeze_to_ogg_opus(const std::string& output_path, int sample_rate_hz, int channels, uint16_t pre_skip_48k)` using `OggOpusMuxer` to flush all currently retained RAM packets chronologically into a valid playable `.opus` file on trigger!
3. **Zero-Allocation Hot-Path Audit & Host Tests (`tests/dsp_pipeline_tests.cpp`)**:
   - Verify `PcmRingBuffer` 3-second (48,000 samples @ 16kHz) wrap-around & chronological drain.
   - Verify `AudioPipeline` segment rotation splits a continuous stream cleanly into `>= 2` valid `.opus` files when `max_segment_seconds = 1` or `2`.
   - Verify `RamFlashbackRing` overwrites oldest packets cleanly when capacity is reached and `freeze_to_ogg_opus()` produces a valid `OggOpus` file decodable by `opus_decode()`.
   - Update `CMakeLists.txt` with `src/ram_flashback_ring.cpp`.

## 3. Acceptance & Verification Commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(dsp): add AudioPipeline segment rotation and 30m RAM flashback ring [V1-03]`
