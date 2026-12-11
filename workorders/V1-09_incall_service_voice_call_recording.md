# Work Order `V1-09`: `EchoInCallService` `VOICE_CALL` Capture & Redacted Peer Metadata

* **Status**: `TODO`
* **Module**: `:app` (`service/`, `audio/`)
* **Depends On**: `V1-04`, `V1-08`

---

## 1. Objective

Implement BCR-style cellular call recording in `EchoInCallService` + `VoiceCallRecorder`: capture `MediaRecorder.AudioSource.VOICE_CALL` (stereo uplink/downlink preferred, automatic mono fallback if HAL rejects stereo), extract call direction & SHA-256 hashed + redacted peer metadata into `SegmentStore`, and never log raw phone numbers to Logcat.

## 2. Deliverables

1. **Voice Call Recorder (`audio/VoiceCallRecorder.kt`)**:
   - Runs strictly on dedicated background worker thread (never main thread).
   - Probes `AudioRecord` initialization with `MediaRecorder.AudioSource.VOICE_CALL` at `16000 Hz`, `CHANNEL_IN_STEREO` first; falls back cleanly to `CHANNEL_IN_MONO` on failure; handles missing `CAPTURE_AUDIO_OUTPUT` (`SecurityException`) gracefully with diagnostic event (no crash).
   - Feeds PCM into its own dedicated `NativeAudioEngine` handle (`sourceTag = "call"`, stereo/mono channels matching opened `AudioRecord`), flushes and registers `SegmentRecord` on call end.
2. **Redacted Call Metadata Extractor (`service/CallMetadataExtractor.kt`, `service/EchoInCallService.kt`)**:
   - Extracts `callDirection` (`IN` / `OUT` via `Call.Details.callDirection` on API 29+), computes salted/deterministic `peerNumberHash` (SHA-256), and builds `peerDisplayRedacted` (e.g., `OUT:***1234` or `IN:UNKNOWN`).
   - Red line check: Verify NO `Log.*` or `EchoRuntimeCoordinator.recordEvent(...)` ever receives unredacted `handle.schemeSpecificPart`.
   - Start/stop `VoiceCallRecorder` on `STATE_ACTIVE` -> `STATE_DISCONNECTED` / `onCallRemoved`.
3. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/CallRecordingTest.kt`)**:
   - Test stereo-to-mono fallback state machine using fake `AudioRecord` opener.
   - Test `CallMetadataExtractor` redaction (`13800138000` -> never present in redacted display, SHA-256 hex length = 64).

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(call): implement BCR-style VOICE_CALL recorder and redacted peer metadata [V1-09]`
