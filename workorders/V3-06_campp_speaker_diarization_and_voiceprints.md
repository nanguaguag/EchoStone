# Work Order `V3-06`: `CAM++` Speaker Diarization & Known Voiceprint Enrollment (`:ai` Process)

* **Status**: `TODO`
* **Modules**: `:app` (`core/ai/`, `storage/`, `ui/`)
* **Depends On**: `V2-10`

---

## 1. Objective

Integrate `sherpa-onnx` `CAM++` speaker embedding & diarization inside the isolated `:ai` process (`AiInferenceService`), replacing the V2 alternating-turn placeholder (`turn.index % 2`) with real speaker clustering and enrolled known-voiceprint matching (`Self`, family, colleagues) stored in SQLCipher.

---

## 2. Deliverables

1. **Pinned `CAM++` Model Asset (`core/ai/ModelManager.kt`)**:
   - Add the pinned `CAM++` ONNX speaker embedding model (`size` + `SHA-256`) to `ModelManager.assets`, stored strictly externally in `ce_files/models/` (never in APK `assets/`).
2. **SQLCipher `speaker_profiles` Schema v3 (`storage/SqlcipherSegmentStore.kt`, `assets/segment_schema.sql`)**:
   - Upgrade `vault.db` schema safely (`v2 -> v3`) in a single transaction, adding `speaker_profiles` (`id`, `label`, `role`, `embedding_blob`, `updated_epoch_ms`, `enrolled_sample_count`).
   - Add `SpeakerProfileStore` for CRUD, enrollment, and cosine-similarity matching against enrolled profiles.
3. **`:ai` Diarization & Voiceprint Attribution (`core/ai/AiInferenceService.kt`, `IAiInference.aidl`, `core/ai/SenseVoiceAsrEngine.kt`)**:
   - Extract per-utterance / sliding-window speaker embeddings inside `:ai` (`SpeakerEmbeddingExtractor` from `sherpa-onnx`, single-owner lifecycle, released in `finally`).
   - Cluster unknown voices within a segment (`Speaker A`, `Speaker B`) and match against enrolled profiles (`Self` vs `Other`), returning `speaker` labels in the bounded JSON response written to `transcript_segments.speaker_label`.
   - Enforce `AiBatchPolicy` power/charging/idle/Wi-Fi gates and child-process `abortInference()` on unplug/screen-on.
   - Support optional "known-speakers-only" privacy filter flag (redacting/dropping unrecognized passerby utterances if user-enabled).
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/SpeakerDiarizationTest.kt`)**:
   - Test SQLCipher v2 -> v3 migration preserving all V1/V2 segments and FTS5 transcripts.
   - Test cosine similarity matching, cluster assignment stability, and `ModelManager` `CAM++` checksum verification.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
python3 scripts/verify_v2_apks.py
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(ai,storage): add CAM++ speaker diarization and voiceprint profiles [V3-06]`
