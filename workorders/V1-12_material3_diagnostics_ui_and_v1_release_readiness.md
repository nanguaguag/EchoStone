# Work Order `V1-12`: Material 3 Diagnostics UI Polish & V1 Release Readiness

* **Status**: `TODO`
* **Modules**: `:app`, `scripts/`
* **Depends On**: `V1-07`, `V1-08`, `V1-09`, `V1-10`, `V1-11`

---

## 1. Objective

Complete the Material 3 V1 diagnostics shell (displaying live native DSP counters, stored segment counts, recent segments with redacted metadata/context anchors, RAM flashback freeze test trigger, and privilege audit), verify full Host + Android builds cleanly, and provide an automated `adb` verification script for physical rooted device soak testing.

## 2. Deliverables

1. **Material 3 Diagnostics Console Enhancements (`ui/DiagnosticsViewModel.kt`, `ui/DebugConsoleScreen.kt`)**:
   - Strictly follow **latest Material 3** (`material3`, dynamic color, tonal surfaces, zero Material 2).
   - Display real-time stats from `NativeAudioEngine.nativeGetStats()`, `SegmentStore` count & total bytes on disk, RAM Flashback freeze button (for V1 manual check), and recent segment cards (redacted peer display, source type `amb`/`call`, duration, context anchors).
   - Keep UI completely stateless and read-only for diagnostics/control (V2/V3 WeChat-bubble transcript playback remains out of V1).
2. **On-Device Verification Script (`scripts/verify_v1_device.sh`)**:
   - Executable `bash` script (`set -euo pipefail`) checking `adb` device connectivity, `priv-app` permission grant state (`dumpsys package com.melonhu.echovault | grep CAPTURE_AUDIO_OUTPUT`), Doze whitelist, Direct Boot status, and Logcat PII leakage check (`EchoVault` tags free of raw phone numbers).
3. **Final End-to-End V1 Verification**:
   - Run full Host C++ CMake + CTest (`ctest --output-on-failure --verbose`).
   - Run full Gradle lint/compile/tests/Magisk ZIP (`:xposed-module:compileDebugKotlin`, `:app:testDebugUnitTest`, `:app:lintDebug` if clean or note warnings, `:app:assembleDebug`, `:app:packageMagiskModule`).
   - Verify `llvm-readelf -l` 16KB ELF alignment on `arm64-v8a/libechovault_jni.so`.
   - Check `adb devices`: if a rooted device is attached, execute `scripts/verify_v1_device.sh`; if no device is attached, explicitly mark physical 7-day soak & live call tests as `PENDING_DEVICE` in `docs/PROGRESS.md` (NEVER fabricate device metrics!).

## 3. Acceptance & Verification Commands

```bash
bash -n scripts/verify_v1_device.sh
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug :app:packageMagiskModule --no-daemon
"$ANDROID_HOME/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf" -l app/build/intermediates/merged_native_libs/debug/mergeDebugNativeLibs/out/lib/arm64-v8a/libechovault_jni.so | grep -E 'LOAD|Align'
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md` (marking V1 host/build readiness complete and noting `PENDING_DEVICE` if no ADB target attached), then commit:
`feat(app): finalize V1 Material 3 diagnostics console and release verification [V1-12]`
