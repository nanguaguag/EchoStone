# Work Order `V1-08`: `AudioArbitrator` Concurrency Backoff & App-Aware Anti-Pollution

* **Status**: `TODO`
* **Module**: `:app` (`audio/`)
* **Depends On**: `V1-07`

---

## 1. Objective

Implement full system microphone contention backoff (`AudioManager.AudioRecordingCallback` yielding immediately and resuming within `<= 150ms` after release) and speaker playback anti-pollution (`AudioManager.isMusicActive()` + output device check + foreground app allowlist/denylist distinguishing Douyin/Bilibili vs. Tencent Meeting/Zoom/Feishu).

## 2. Deliverables

1. **Mic Concurrency Monitor (`audio/MicConcurrencyMonitor.kt`)**:
   - Registers `AudioManager.AudioRecordingCallback` on dedicated handler/executor.
   - Filters out EchoVault's own active recording session (`clientAudioSessionId`) so EchoVault does NOT backoff from itself!
   - When an external app activates a recording session, immediately sets `externalMicBusy = true` (releasing `AudioRecord`); when cleared, schedules a debounced resume (`120ms` <= `150ms` SLA) via coroutine/handler!
2. **Media Anti-Pollution Monitor (`audio/MediaPollutionMonitor.kt`)**:
   - Evaluates `isMusicActive`, connected wired/Bluetooth output `AudioDeviceInfo` (`TYPE_WIRED_HEADSET`, `TYPE_WIRED_HEADPHONES`, `TYPE_BLUETOOTH_A2DP`, `TYPE_BLE_HEADSET`, `TYPE_USB_HEADSET`), and optional `foregroundAppPkg`.
   - Implement pure policy function `shouldSuppressForSpeakerMedia(musicActive, hasHeadsetOutput, foregroundPkg)`:
     - Headset connected -> `false` (keep recording ambient!).
     - Speaker active + meeting app (`com.tencent.wemeet.app`, `us.zoom.videomeetings`, `com.ss.android.lark`, `com.microsoft.teams`, etc.) -> `false` (allow recording meeting speaker!).
     - Speaker active + no headset + non-meeting/entertainment app (`com.ss.android.ugc.aweme`, `tv.danmaku.bili`, etc. or unknown) -> `true` (suppress ambient!).
3. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/AudioArbitratorTest.kt`)**:
   - Expand tests to cover self-session filtering, `<= 150ms` debounce timing logic, headset bypass, Douyin speaker suppression, and Tencent Meeting speaker allowlist!

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(audio): add AudioRecordingCallback backoff and app-aware media anti-pollution [V1-08]`
