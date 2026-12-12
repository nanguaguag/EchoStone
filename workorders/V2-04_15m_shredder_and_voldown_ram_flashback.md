# Work Order `V2-04`: 15-Minute Physical Shredder ("后悔药") & Vol-Down RAM Flashback

* **Status**: `TODO`
* **Modules**: `:native-audio-engine`, `:xposed-module`, `:app` (`audio/`, `storage/`, `ipc/`)
* **Depends On**: `V2-01`, `V2-02`

---

## 1. Objective

Implement two privacy-critical V2 capabilities:
1. **15-Minute Physical Shredder ("后悔药")**: Atomically wipe active RAM audio buffers, physically overwrite & unlink audio segments from the last 15 minutes across DE/CE storage, and purge matching DB/FTS5 rows.
2. **Dashcam 30-Min RAM Mode + Double-Tap Volume-Down Flush**: Allow running Ambient Guardian in zero-disk-I/O RAM flashback mode (~5.3 MiB @ 24kbps) and trigger an instant flush to sealed encrypted storage via LSPosed double-tap `KEYCODE_VOLUME_DOWN` (or UI/tile action).

---

## 2. Deliverables

1. **Native RAM Buffer Shredding (`native-audio-engine/`)**:
   - Add `AudioPipeline::shred_recent_and_reset()` + JNI `nativeShredRecent(handle: Long): Int` to zero-overwrite `PcmRingBuffer`, `RamFlashbackRing`, `frame_scratch_`, and abort/unlink any currently open unsealed `.opus` capture file without publishing it.
   - Add C++ host test verifying RAM rings are wiped and unsealed capture is discarded cleanly with zero leaks.
2. **15-Minute Shredder Service (`storage/RecentAudioShredder.kt`)**:
   - Execute on `Dispatchers.IO` under `StorageTierManager.withPublicationLock`:
     - Request active ambient/call pipeline flush/shred of in-memory buffers (`now - 15 min` window).
     - Locate all DE staging and CE vault `.opus`/`.opus.enc` segments overlapping `[now - 900_000L, now]`.
     - Overwrite file bytes with zeros/random + `fd.sync()` before `unlink`, and delete matching `audio_segments` + `transcript_segments` + `transcript_fts` rows transactionally (or mark/purge `FLAG_SHREDDED`).
   - Add a quick notification action on `EchoKeepAliveService` and control hook in `DiagnosticsViewModel`.
3. **Double-Tap Volume-Down Hook & Dashcam Mode (`ISystemBridge.aidl`, `SystemServerHook.kt`, `EchoBridgeProvider.kt`, `EchoKeepAliveService.kt`)**:
   - Add `oneway void onRamFlashbackTriggered(long triggerEpochMs)` to `ISystemBridge.aidl`.
   - Implement a pure, non-blocking `DoubleTapKeyDetector` (for `KEYCODE_VOLUME_DOWN` within e.g. `400ms`, zero allocations/I/O on input thread) inside `:xposed-module` hooked into `PhoneWindowManager.interceptKeyBeforeQueueing` (respecting `isGuardianActive` / opt-in flag safely without blocking key delivery).
   - Wire `EchoBridgeProvider` -> `EchoKeepAliveService` RAM flashback freeze into `SegmentPublisher` -> encrypted `.opus.enc` with `FLAG_RAM_FLASHBACK`, plus Dashcam mode preference in DE prefs.
4. **Unit Tests**:
   - JVM tests for `DoubleTapKeyDetector` timing windows, `RecentAudioShredder` 15-minute boundary & file zero-overwrite verification, and `dexdump` check that R8 keeps all `SystemServerHook` callbacks.

---

## 3. Acceptance & Verification Commands

```bash
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(privacy,xposed): add 15-minute physical shredder and Vol-Down RAM flashback [V2-04]`
