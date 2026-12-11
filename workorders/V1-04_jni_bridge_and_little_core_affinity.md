# Work Order `V1-04`: JNI Bridge Completion, Segment Events & 16KB Alignment

* **Status**: `TODO`
* **Modules**: `:native-audio-engine` (`echovault_jni`), `:app` (`NativeAudioEngine`)
* **Depends On**: `V1-03`

---

## 1. Objective

Expose complete native observability, segment-completion event polling, runtime RAM-flashback mode/freeze controls, and verified JNI lifecycle management between Kotlin and C++20, verifying `arm64-v8a` and `x86_64` NDK binaries with 16KB ELF alignment.

## 2. Deliverables

1. **Completed Segment Event Queue in C++ (`audio_pipeline.hpp` / `jni_bridge.cpp`)**:
   - Add bounded lock-free/mutex-light `CompletedSegmentMeta` queue inside `AudioPipeline` (`file_path`, `source_tag`, `start_epoch_ms`, `duration_ms`, `size_bytes`, `sample_rate_hz`, `channels`, `flags`).
   - Add JNI methods on `NativeAudioEngine`:
     - `nativePollCompletedSegment(handle: Long): String?` (or structured data / JSON-free compact pipe-delimited or object return; verify `env->ExceptionCheck()`).
     - `nativeSetRamFlashbackMode(handle: Long, enabled: Boolean, maxRamBytes: Int): Int`
     - `nativeFreezeRamFlashback(handle: Long, outputDir: String, timestampMs: Long): String?`
     - `nativeGetStats(handle: Long): LongArray` (`[framesProcessed, framesGatedOut, framesEncoded, bytesEncoded, segmentsWritten]`).
   - Keep `docs/INTERFACES.md` synchronized with any new JNI signatures!
2. **Host Test & Android NDK Verification**:
   - Add C++ test in `dsp_pipeline_tests.cpp` verifying `CompletedSegmentMeta` emission when a segment closes.
   - Build Android NDK (`arm64-v8a`, `x86_64`) and verify `llvm-readelf -l` reports `Align 0x4000` (`16384` bytes) for all `LOAD` segments.

## 3. Acceptance & Verification Commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:assembleDebug :app:testDebugUnitTest --no-daemon
"$ANDROID_HOME/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf" -l app/build/intermediates/merged_native_libs/debug/mergeDebugNativeLibs/out/lib/arm64-v8a/libechovault_jni.so | grep -E 'LOAD|Align'
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(jni): expose segment event polling, stats, and RAM flashback controls [V1-04]`
