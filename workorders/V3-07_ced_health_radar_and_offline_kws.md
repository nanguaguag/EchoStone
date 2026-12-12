# Work Order `V3-07`: `CED / Zipformer` 527-Class Acoustic Health Radar & Offline `KWS` Inspiration Capsule

* **Status**: `TODO`
* **Modules**: `:app` (`core/ai/`, `audio/`, `storage/`)
* **Depends On**: `V3-05`, `V3-06`

---

## 1. Objective

Add `sherpa-onnx` `Audio Tagging` (`CED` / `Zipformer` AudioSet 527-class) to nightly `:ai` batching for sleep & health radar telemetry (snoring, suspected apnea gaps, bruxism, coughing/sneezing, `>85 dB` exposure), plus ultra-low-power opt-in offline `KWS` keyword spotting on the active capture stream for hands-free inspiration bookmarking (`💡灵感`).

---

## 2. Deliverables

1. **Pinned Audio Tagging & `KWS` Model Assets (`core/ai/ModelManager.kt`)**:
   - Pin exact `CED` / `Zipformer` AudioSet 527-class ONNX model + class label map and `sherpa-onnx` `KWS` keyword model in `ModelManager.assets` (`ce_files/models/` only).
2. **Nightly Acoustic Health Radar (`core/ai/AudioHealthTagger.kt`, `storage/HealthTelemetryStore.kt`)**:
   - Run 527-class tagging inside `:ai` during `NightlyAiBatchWorker` (strictly under `Charging + Screen Off + Idle + Unlocked + Unmetered Wi-Fi`) on sleep-tagged / nocturnal and daytime segments.
   - Persist aggregated daily acoustic health metrics (snore episodes, suspected breathing pause intervals, bruxism counts, cough/sneeze counts, `>85 dB` high-SPL exposure duration from DSP/tagging) in SQLCipher (`health_events` / `daily_health_metrics` tables) with zero raw audio or transcript Logcat leakage.
3. **Offline `KWS` Inspiration Capsule (`audio/KwsTriggerDetector.kt`, `audio/NativeCaptureSink.kt`)**:
   - Opt-in offline keyword spotter running on already-captured PCM bursts (no second microphone stream!), using zero-allocation ring handoff and resetting cleanly on `shred_recent` / `AudioArbitrator` yield.
   - When a user-configured wake phrase is detected, pin/tag the active/next segment with a dedicated `FLAG_INSPIRATION` bit in `SegmentRecord.flags` and surface a subtle local card on the timeline.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/HealthRadarAndKwsTest.kt`)**:
   - Test AudioSet label mapping (snore, cough, sneeze, alarm, speech), daily apnea/cough aggregation queries, `>85 dB` exposure accumulation, and `KWS` opt-in flagging + shred reset.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
python3 scripts/verify_v2_apks.py
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(ai,audio): add AudioSet 527 health radar and offline KWS inspiration trigger [V3-07]`
