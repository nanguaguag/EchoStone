# Work Order `V4-03`: "Exobrain" Multi-Turn Offline RAG Q&A Engine (`:ai` + `sqlite-vec` + `3B LLM`)

* **Status**: `DONE` (host, PENDING_DEVICE / PENDING_PRIV_DEVICE)
* **Modules**: `:app` (`core/ai/`, `storage/`, `ui/`), `docs/`
* **Depends On**: `V3-08`, `V3-09`

---

## 1. Objective

Turn EchoVault's existing `FTS5` + `bge-small-zh` + `sqlite-vec` retrieval from a passive segment list into the blueprint's **"外挂大脑 RAG" (Exobrain natural-language Q&A)**: retrieve top-K relevant utterances/digests across days, construct a prompt-injection-safe bounded context window, synthesize a grounded answer via `:ai` `Qwen2.5-3B`, and attach clickable source citations (`segmentUuid` + millisecond offset) for instant playback.

---

## 2. Deliverables

1. **RAG Context Retriever & Prompt Builder (`core/ai/RagQueryEngine.kt`)**:
   - Accept a natural-language question + optional date/speaker/source filters on `Dispatchers.IO`.
   - Combine `SqlcipherSegmentStore.timeline()` (`FTS5`), `IAiInference.embedQuery()` (`bge-small-zh`), `VectorSearchStore.nearest()`, and `DigestStore` summaries via RRF, selecting top-K distinct excerpts up to a bounded character budget (`<= 1400` chars) with sanitized `<` / control characters (prompt-injection defense matching `DigestFormat.prompt()`).
   - Format Qwen2.5 ChatML prompt instructing strict citation format `[原文#N]` and explicit abstention when evidence is missing.
   - **Privacy Red Line**: NEVER log the user question, retrieved transcripts, or LLM answers to Logcat.
2. **Gated Foreground Inference & Citation Parsing (`core/ai/AiInferenceService.kt`, `core/ai/RagQueryEngine.kt`)**:
   - Reuse `IAiInference.generateForeground(prompt)` and `finishGenerate()` under strict `LlmPolicy.foregroundEligible()` (`>= 7.5 GB` physical RAM, interactive screen, thermal `< SEVERE`, `Qwen2.5-3B` SHA-256 verified) with `CancellationException` propagation and lifecycle cleanup (`ON_PAUSE` / `ON_STOP` aborts & frees model).
   - Parse `[原文#N]` references into typed `RagCitation(index, segmentUuid, startOffsetMs, speaker, timestampEpochMs, excerpt)` linked to the exact SQLCipher rows.
3. **Material 3 "外挂大脑问答" UI (`ui/ExobrainRagSheet.kt` or tab section inside `Timeline` / `Briefing`)**:
   - Clean M3 conversational Q&A UI (question input, example prompt chips, explicit model/RAM availability check banner, grounded answer card, clickable citation chips jumping directly to `TimelineViewModel.jump(uuid, offsetMs)`).
   - Keep zero blocking I/O on the Main thread.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/RagQueryEngineTest.kt`)**:
   - Test prompt character budgeting, injection-delimiter neutralization, `[原文#N]` citation extraction & bounds validation, graceful abstention/missing-model handling, and zero Logcat leakage.

---

## 3. Acceptance & Verification Commands

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ARCHITECTURE.md`, `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(ai,ui): implement offline Exobrain RAG Q&A engine with audio citations [V4-03]`
