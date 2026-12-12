# Work Order `V2-06`: Strict Power-Gated Nightly Batch ASR Scheduler

* **Status**: `TODO`
* **Modules**: `:app` (`core/ai/`, `storage/`, `EchoVaultApp.kt`)
* **Depends On**: `V2-02`, `V2-05`

---

## 1. Objective

Implement the `WorkManager` nightly batch transcription scheduler that transcribes pending CE segments (`asr_status == 0`) inside the isolated `:ai` process strictly under `Charging + Screen Off / Idle` (+ Wi-Fi when configured) constraints, writing transcripts, emotion tags, and acoustic events into `SQLCipher + FTS5` while **guaranteeing zero heavy AI execution on battery**.

---

## 2. Deliverables

1. **Power & Thermal Gate Policy (`core/ai/AiBatchPolicy.kt`)**:
   - Pure testable evaluator checking:
     - `isUserUnlocked == true` (`CE_HOT_VAULT`)
     - `isCharging == true` (`BatteryManager.isCharging` / `BATTERY_PLUGGED_*`)
     - `isInteractive == false` (`PowerManager.isInteractive == false` for unattended batch; allow bypass ONLY for explicit user-triggered single-segment foreground action)
     - `thermalStatus < PowerManager.THERMAL_STATUS_SEVERE`
     - Required `SenseVoice` weights ready in `ModelManager`
2. **Batch Worker & Scheduler (`core/ai/NightlyAiBatchWorker.kt`)**:
   - Enqueue unique periodic + charging-triggered `WorkManager` job (`ExistingPeriodicWorkPolicy.KEEP`) with `Constraints`: `requiresCharging = true`, `requiresDeviceIdle = true`, `requiredNetworkType = NetworkType.UNMETERED` (when Wi-Fi constraint enabled, or local-only offline execution when models are already present — ensure runtime check enforces `AGENTS.md` Red Line 3!).
   - Query pending CE segments (`asr_status == 0`, skipping `FLAG_MEDIA_SUPPRESSED` or `FLAG_SHREDDED`).
   - Before each segment in the batch loop, re-verify `AiBatchPolicy`! If the user unplugs the charger or turns on the screen / coroutine cancels, immediately stop, unbind `:ai` `AiInferenceService` so its process can exit, leave unfinished segments at `asr_status = 0`, and return `Result.retry()`.
   - Persist `TranscriptStore` utterances + `FTS5` entries atomically and mark `asr_status = 1` (or `2` on corrupt/unreadable payload).
   - **KPI target**: 1 hour of audio transcribed in `< 5 minutes` on charging device.
3. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/NightlyAiSchedulerTest.kt`)**:
   - Verify `AiBatchPolicy` blocks execution on battery, screen-on, severe thermal state, locked Direct Boot, or missing weights.
   - Verify mid-batch unplug aborts cleanly without marking remaining segments done (`asr_status` stays `0`) and releases `:ai` binding.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(ai): enforce charging/idle power gates in nightly ASR batch worker [V2-06]`
