# Work Order `V4-04`: Audio-Level Passerby Privacy Redaction (`knownOnly` Audio Scrubbing)

* **Status**: `DONE` (host, PENDING_DEVICE / PENDING_PRIV_DEVICE)
* **Modules**: `:app` (`core/ai/`, `storage/`, `audio/`, `ui/`), `:native-audio-engine/` (optional decode/encode helper if needed), `docs/`
* **Depends On**: `V3-06`

---

## 1. Objective

Extend `V3-06`'s text-only `knownOnly` filter ("仅转写已登记声音") to fulfill the blueprint's **"声纹隐私过滤模式"**: when explicitly enabled by the user, the nightly power-gated pipeline attenuates/replaces audio windows belonging to unrecognized passersby inside stored `.opus.enc` segments, rather than only hiding their transcripts.

---

## 2. Deliverables

1. **Power-Gated `AudioPrivacyRedactor` (`core/ai/AudioPrivacyRedactor.kt`)**:
   - Runs **strictly** inside `NightlyAiBatchWorker` under `Charging + Screen Off / Idle + Unlocked + Unmetered Wi-Fi` (never on battery, never in `:guardian` hot loop).
   - Never modifies segments that are `FLAG_PINNED` (`flags & 2 != 0`), `FLAG_SHREDDED`, `cold_entries.evicted = 1`, or have anchored `evidence_proofs` (`sha256_hex` / TSA request/response).
   - Uses `:ai` `CAM++` speaker attribution windows (`SpeakerDiarization`) to identify time spans `[startSample, endSample)` classified as unknown/non-enrolled (`speaker == null` or non-enrolled cluster when `redactUnenrolledAudio == true`), zeroes/attenuates those PCM windows into low-level comfort noise, re-encodes via single-owner libopus OggOpus, and atomically re-seals into `.opus.enc` using `HotVaultKeyManager`.
   - Updates `size_bytes` and sets a new `SegmentRecord.FLAG_REDACTED` bitmask (e.g. `32`) in `SqlcipherSegmentStore` inside `storage.withPublicationLock` before replacing the old `.opus.enc` file via crash-safe temp write + sync + atomic move.
2. **Opt-In Settings & Safety Notice (`ui/VaultSettings.kt`, `storage/SegmentRecord.kt`)**:
   - Add an explicit opt-in toggle under `授权声纹（CAM++）` ("夜间自动抹除未登记路人原声"), disabled by default and gated on at least one enrolled voiceprint + explicit confirmation dialog explaining irreversibility and pinned-evidence exemption.
3. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/AudioPrivacyRedactorTest.kt`)**:
   - Verify window masking preserves enrolled-speaker audio and silences unknown windows, verify pinned/TSA-evidenced segments are never touched, and verify `size_bytes` / `FLAG_REDACTED` atomic update and rollback on interruption.

---

## 3. Acceptance & Verification Commands

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(ai,storage,ui): add opt-in nightly audio redaction for unenrolled passersby [V4-04]`
