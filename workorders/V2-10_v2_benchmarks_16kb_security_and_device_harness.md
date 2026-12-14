# Work Order `V2-10`: V2 Benchmarks, 16KB/Security Audit & On-Device Verification Harness

* **Status**: `TODO`
* **Modules**: `scripts/`, `docs/`, `:app`, `:native-audio-engine`, `:xposed-module`
* **Depends On**: `V2-03`, `V2-04`, `V2-06`, `V2-08`, `V2-09`

---

## 1. Objective

Perform full end-to-end V2 verification across host tests, 16KB ELF alignment of all native libraries, APK `< 30 MB` budget, R8 Xposed retention, security/privacy red lines, and automated on-device verification harness for V2 KPIs (`< 5m` 1h charging ASR, `< 100ms` FTS5 search, `< 5s` 5x-power SOS first slice).

---

## 2. Deliverables

1. **V2 Device Verification Script (`scripts/verify_v2_device.sh`)**:
   - Extend/complement `scripts/verify_v1_device.sh` (`bash` + `set -euo pipefail`) to validate on a rooted physical device:
     - Privileged permissions + Doze + `EchoBridgeProvider` heartbeat active (`system_server` Xposed hook verified).
     - Zero plaintext `.opus` / `.wav` / decrypted transcript strings in Logcat or temp cache directories.
     - `:ai` process isolation (`ps -A | grep :ai` stops cleanly when batch finishes) and zero ASR runs while unplugged on battery.
     - On-device benchmark checklist hooks for: 1h charging ASR timing, FTS5 search latency, 15m shredder purge audit, and 5x-power SOS first-chunk timing.
2. **Full Host & Binary Audit**:
   - Run Host C++ CMake + CTest (`ctest --output-on-failure --verbose`).
   - Run `:xposed-module:dependencies --configuration debugRuntimeClasspath` verifying zero Compose/DB/AI pollution.
   - Run `llvm-readelf -lW` on **every** `.so` packaged inside `app-debug.apk` (`libechovault_jni.so`, `libc++_shared.so`, `libsqlcipher.so`, `libsherpa-onnx-jni.so`, `libonnxruntime.so`, etc.) verifying `Align 0x4000`.
   - Run `dexdump` verifying `SystemServerHook` `XC_MethodHook` overrides and `IpcBridgeClient` survive R8.
   - Verify `app-debug.apk` size `< 30 MB` (weights strictly external in `ce_files/models/`).
3. **Documentation Sync (`docs/V2_DEVICE_VERIFICATION.md`, `docs/ARCHITECTURE.md`, `docs/ROADMAP.md`, `docs/PROGRESS.md`)**:
   - Record exact host/build results and mark any unrun hardware benchmarks explicitly as `PENDING_DEVICE` (never fabricate metrics!).

---

## 3. Acceptance & Verification Commands

```bash
bash -n scripts/verify_v2_device.sh
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :app:packageMagiskModule :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md`, `docs/PROGRESS.md`, and `docs/V2_DEVICE_VERIFICATION.md`, then commit:
`chore(v2): add V2 device verification harness and complete V2 host/binary audit [V2-10]`
