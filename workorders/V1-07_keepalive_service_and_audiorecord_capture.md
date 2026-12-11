# Work Order `V1-07`: `EchoKeepAliveService` & 500ms Large-Buffer `AudioRecord` Loop

* **Status**: `TODO`
* **Module**: `:app` (`audio/`, `service/`)
* **Depends On**: `V1-04`, `V1-05`, `V1-06`

---

## 1. Objective

Implement the production `AudioRecord` ambient capture loop inside `EchoKeepAliveService`, reading 500ms PCM bursts into a pre-allocated `DirectByteBuffer`, feeding `NativeAudioEngine` on a LITTLE-core-pinned dedicated thread, and registering finalized `.opus` segments (with context anchors) into `SegmentStore`.

## 2. Deliverables

1. **Audio Capture Abstraction (`audio/PcmCaptureSource.kt`, `audio/AndroidMicCaptureSource.kt`)**:
   - Define `PcmCaptureSource` interface (`open(sampleRateHz, channels, bufferBytes)`, `read(directBuffer, byteCount)`, `close()`) so capture loop logic is 100% testable on JVM without hardware!
   - Implement `AndroidMicCaptureSource` wrapping `android.media.AudioRecord` (`16000 Hz`, `MONO`, `ENCODING_PCM_16BIT`, large buffer `>= 500ms` = `16000 bytes`, `MediaRecorder.AudioSource.VOICE_RECOGNITION` or `MIC`, with configurable `HOTWORD` fallback check when `CAPTURE_AUDIO_HOTWORD` is granted).
2. **Capture Loop & Context Anchor Collector (`audio/ContextAnchorProvider.kt`, `service/EchoKeepAliveService.kt`)**:
   - Collect lightweight non-blocking context anchors (`btDeviceName` via `AudioManager.getDevices()`, `foregroundAppPkg` best-effort placeholder/nullable, `wifiSsid`/`cellId` nullable in V1 when location permission absent).
   - Run capture loop on the single-thread `EchoVault-AudioWorker` executor (NEVER on main thread!).
   - Respond reactively to `EchoRuntimeCoordinator.arbitrator.activeMode` (`AMBIENT_GUARDIAN` = record & feed native; `EXTERNAL_APP_BACKOFF` = release `AudioRecord` hardware immediately; `MEDIA_PLAYBACK_SUPPRESSED` / `CELLULAR_VOICE_CALL` = pause/yield ambient capture cleanly; `IDLE` = stop loop).
   - Poll `NativeAudioEngine.nativePollCompletedSegment()` after bursts and persist `SegmentRecord` to `SegmentStore` (or DE sidecar when locked).
3. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/CaptureLoopTest.kt`)**:
   - Using fake `PcmCaptureSource` + fake native sink interface, test burst sizing (500ms reads), mode transition yield (releasing `AudioRecord` on `EXTERNAL_APP_BACKOFF`), and resume.

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(audio): implement 500ms-burst AudioRecord capture loop and segment indexing [V1-07]`
