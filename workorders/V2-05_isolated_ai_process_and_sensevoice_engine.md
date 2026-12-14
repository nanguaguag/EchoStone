# Work Order `V2-05`: Isolated `:ai` Process, Model Manager & `sherpa-onnx` (`SenseVoice-Small`)

* **Status**: `TODO`
* **Modules**: `:app` (`core/ai/`, `core/ports/`, `gradle/libs.versions.toml`, `AndroidManifest.xml`)
* **Depends On**: `V2-01`, `V2-02`

---

## 1. Objective

Integrate `sherpa-onnx` (`SenseVoice-Small` Int8) inside a dedicated, memory-isolated `:ai` Android process (`android:process=":ai"`), backed by an external weight manager in `ce_files/models/` (keeping APK `< 30 MB` and ensuring OOM in AI inference never kills `EchoKeepAliveService`).

---

## 2. Deliverables

1. **Verified `sherpa-onnx` Integration & 16KB Check (`gradle/libs.versions.toml`, `app/build.gradle.kts`)**:
   - Verify the exact official `sherpa-onnx` Android AAR/Maven coordinate (or prebuilt JNI `.so` + Java/Kotlin API) supporting `arm64-v8a` & `x86_64`.
   - Verify `llvm-readelf -lW` reports `0x4000` (16KB) `LOAD` alignment on `libsherpa-onnx-jni.so` and `libonnxruntime.so`, and verify `app-debug.apk` remains `< 30 MB` (weights stay strictly external in `ce_files/models/`!).
2. **External Model Manager (`core/ai/ModelManager.kt`)**:
   - Manage `SenseVoice-Small` Int8 (~220 MB) and `Silero VAD` weights in `ce_files/models/` (`StorageTierManager.requireCeAvailable()` enforced).
   - Support atomic `.part` download/local import with manifest SHA-256 checksum verification before activation and disk-space preflight checks.
3. **Isolated `:ai` Process Service (`core/ai/AiInferenceService.kt`, `AndroidManifest.xml`)**:
   - Declare `AiInferenceService` with `android:process=":ai"`, `android:exported="false"`, `android:directBootAware="false"`.
   - Decode `.opus.enc` (via `HotVaultCryptoPort` streaming chunk decrypt into memory + `libopus` / decoder — **zero plaintext `.opus` temp files on disk**) to 16kHz mono float/int16 PCM.
   - Run `SenseVoice-Small` inference to produce structured utterances: text, millisecond start/end offsets, emotion label (`ANGRY`/`HAPPY`/`SAD`/`NEUTRAL`), and acoustic event tags (`laughter`, `cry`, `cough`, `sneezing`, `applause`).
   - Implement `AsrEnginePort` via clean IPC client binding to `:ai` and explicit `unbind()` / `stopSelf()` release after batch completion.
   - **Red Line Check**: Never log decrypted transcripts to Logcat!
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/AiModelAndParserTest.kt`)**:
   - Test `ModelManager` SHA-256 pass/mismatch/corrupt `.part` cleanup.
   - Test `SenseVoice` output parser (language/emotion/event token extraction + millisecond timestamp mapping) and `AsrEnginePort` error handling when models are missing or device is locked.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug :app:packageMagiskModule --no-daemon
ls -lh app/build/outputs/apk/debug/app-debug.apk
```

## 4. Commit Standard

Update `docs/DECISIONS.md` (`:ai` process boundary ADR), `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(ai): add isolated :ai process, model manager, and sherpa-onnx SenseVoice engine [V2-05]`
