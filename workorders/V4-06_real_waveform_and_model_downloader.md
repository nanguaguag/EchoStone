# Work Order `V4-06`: Real Decoded Audio Waveform Visualization & In-App Verified Model Downloader

* **Status**: `DONE` (host, PENDING_DEVICE / PENDING_PRIV_DEVICE)
* **Modules**: `:app` (`playback/`, `core/ai/`, `ui/`), `docs/`
* **Depends On**: `V3-10`

---

## 1. Objective

Replace two remaining prototype shortcuts in the V3 UI:
1. Replace `WaveformBar`'s deterministic UUID-hash pseudo-bars in `MemoryScreen.kt` with **genuine decoded RMS amplitude envelopes** computed off-thread from the encrypted `.opus.enc` / `EVCOLD01` segment without creating plaintext files.
2. Add an **in-app verified model downloader** alongside manual file import on the `Models` screen, letting users fetch SHA-256-pinned models directly from official HuggingFace/GitHub sources with pause/cancel, unmetered-Wi-Fi option, and progress feedback.

---

## 2. Deliverables

1. **Real RMS Waveform Extractor (`playback/WaveformEnvelopeExtractor.kt`, `ui/TimelineViewModel.kt`, `ui/MemoryScreen.kt`)**:
   - On `Dispatchers.IO`, stream authenticated chunks from `ChunkedAesGcmCipher` (or legacy `.opus`; gracefully fall back to uniform placeholder while remote `EVCOLD01` is unrecovered) through `OpusStream.decode`, downsampling PCM into `64` normalized `[0.08f..1.0f]` RMS bins.
   - Cache computed `FloatArray` envelopes in an in-memory bounded `LruCache` (never writing plaintext PCM/envelope files to public cache; cleared on `closeStoreForDuress()`).
   - Bind `WaveformBar` in `Conversation` to real bins when loaded, supporting smooth tap/drag scrubbing synced with `Slider` and active `Utterance` highlighting.
2. **In-App Verified Model Downloader (`core/ai/ModelDownloadManager.kt`, `ui/MemoryScreen.kt`, `ui/TimelineViewModel.kt`)**:
   - Maintain a strict allowlist mapping each `ModelAsset` in `ModelManager.assets` to its exact official HTTPS URL (no redirects to untrusted arbitrary origins without HTTPS, `HttpURLConnection` streaming into `ce_files/models/<name>.part` with resume/cancel and optional "仅在非计费 Wi-Fi 下下载" guard).
   - Expose per-asset download progress (`bytesDownloaded / totalBytes`, status text, error diagnostics) via `StateFlow` in `TimelineViewModel` and commit atomically ONLY after `ModelManager` verifies exact byte length and SHA-256 digest.
   - Retain existing browser link + `OpenDocument()` local import fallback intact.
3. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/WaveformAndDownloaderTest.kt`)**:
   - Test RMS envelope binning on synthetic PCM bursts (silent gaps vs high-amplitude speech peaks), `LruCache` clearing on duress wipe, and `ModelDownloadManager` local `ServerSocket` HTTPS/HTTP fixture testing progress callbacks, cancellation `.part` cleanup, and SHA-256 mismatch rejection.

---

## 3. Acceptance & Verification Commands

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(playback,ai,ui): render real Opus RMS waveforms and add verified model downloader [V4-06]`
