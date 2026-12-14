# Work Order `V3-08`: `sqlite-vec` Hybrid Semantic Search & Sound Map Spatial Index

* **Status**: `TODO`
* **Modules**: `:app` (`storage/`, `core/ai/`, `gradle/libs.versions.toml`, `native-audio-engine/` if CMake wrapper needed)
* **Depends On**: `V3-06`

---

## 1. Objective

Integrate `sqlite-vec` into EchoVault's SQLCipher search pipeline paired with a pinned lightweight multilingual/Chinese text embedding model (`bge-small-zh` ONNX inside `:ai`), enabling hybrid `FTS5` exact + vector semantic search (Reciprocal Rank Fusion) and optional coarse spatial-temporal sound-map queries.

---

## 2. Deliverables

1. **Verified `sqlite-vec` Native Integration & 16KB Audit (`native-audio-engine/`, `gradle/libs.versions.toml`)**:
   - Integrate verified `sqlite-vec` static/JNI extension loaded cleanly alongside `libsqlcipher.so` (or statically linked into a dedicated native helper), verifying **`llvm-readelf -lW` `Align 0x4000`** on both `arm64-v8a` & `x86_64` and APK `< 30 MB` per ABI.
2. **External Embedding Model & `:ai` Vectorizer (`core/ai/ModelManager.kt`, `core/ai/TextEmbeddingEngine.kt`)**:
   - Pin quantized `bge-small-zh` ONNX model + tokenizer in `ModelManager.assets` (`ce_files/models/`).
   - Generate utterance embeddings in `:ai` during `NightlyAiBatchWorker` (and on-demand query embedding for search terms) under strict power gates for batch indexing.
3. **Hybrid Search & Sound Map Store (`storage/VectorSearchStore.kt`, `storage/SqlcipherSegmentStore.kt`)**:
   - Create `utterance_vec` virtual table / vector index linked to `transcript_segments.id` with transactional cascade deletion when segments are purged or shredded (`RecentAudioShredder` & `RetentionCleaner`).
   - Implement `HybridSearchEngine` fusing `FTS5` BM25 scores and `sqlite-vec` cosine distance via Reciprocal Rank Fusion (RRF), plus optional coarse `cell_id`/location-bucket queries for Sound Map timeline filtering.
   - **Privacy Red Line**: Never log search queries, embeddings, or transcript text to Logcat.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/HybridVectorSearchTest.kt`)**:
   - Test `sqlite-vec` KNN query + RRF fusion ranking, cascade deletion consistency with `RecentAudioShredder`, and `< 150ms` hybrid query latency on synthetic corpus.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
python3 scripts/verify_v2_apks.py
```

## 4. Commit Standard

Update `docs/DECISIONS.md` (`sqlite-vec` integration ADR), `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(storage,ai): integrate sqlite-vec hybrid semantic search and sound map index [V3-08]`
