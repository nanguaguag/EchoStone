# Work Order `V2-09`: Material 3 Timeline, "搜字听音" Search & Encrypted Audio Playback UI

* **Status**: `TODO`
* **Modules**: `:app` (`playback/`, `ui/`)
* **Depends On**: `V2-01`, `V2-02`, `V2-04`, `V2-05`, `V2-06`, `V2-08`

---

## 1. Objective

Upgrade the thin V1 Compose diagnostics shell into the full **Material 3** V2 interface: `< 100ms` `FTS5` transcript search ("搜字听音"), WeChat-style conversation bubble timeline ("气泡式对话流") with emotion/acoustic event badges, zero-temp-file in-memory `AES-256-GCM` streaming OggOpus playback with millisecond seek, and control panels for 15-min Shredder, Dashcam RAM mode, Offline Model Manager, and Silent SOS settings.

---

## 2. Deliverables

1. **Zero-Plaintext-Temp-File Encrypted Playback (`playback/EncryptedOpusPlayer.kt`, `native-audio-engine/` decode helper if needed)**:
   - Decrypt `.opus.enc` (via `HotVaultCryptoPort`) and legacy `.opus` chunks directly in RAM (`AudioTrack` + `libopus` JNI decode or streaming `MediaDataSource`), supporting play/pause and millisecond `seekTo(offsetMs)` with **zero plaintext `.opus`/`.wav` files written to disk or cache**.
2. **Material 3 V2 Navigation & Screens (`ui/`, strict M3 + dynamic color, zero Material 2)**:
   - **Timeline & Search ("搜字听音")**: Instant `FTS5` keyword search bar + filter chips (source `amb`/`call`, emotion tags, context anchors `foregroundAppPkg`/`btDeviceName`), showing matched utterance snippets; tapping a result opens the segment and seeks directly to `start_offset_ms`.
   - **Conversation Bubble Detail ("气泡式对话流")**: Left/right chat-bubble feed per segment (`call` mapped by uplink/downlink channel or turn; `amb` showing timestamped utterances, `SenseVoice` emotion/event badges, pin/shred actions) + synchronized playback scrubber.
   - **Controls, Models & Diagnostics**:
     - Preserve V1 Diagnostics Console & Permission Audit tab.
     - Add 15-min "后悔药" shredder action (with confirmation), 30-min Dashcam RAM-only mode switch, Offline Model Manager (download/verify/delete `SenseVoice` & `Silero VAD` in `ce_files/models/`), and Silent SOS configuration (5x-power toggle, fake-shutdown toggle, emergency contacts, test mode).
3. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/PlaybackAndSearchUiTest.kt`)**:
   - Test `EncryptedOpusPlayer` seek-to-millisecond chunk resolution and temp-dir zero-file invariant.
   - Test `TimelineViewModel` search debounce, filter state, pin/shred updates, and `UiState` immutability.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(ui,playback): build Material 3 FTS5 search timeline, bubble feed, and encrypted player [V2-09]`
