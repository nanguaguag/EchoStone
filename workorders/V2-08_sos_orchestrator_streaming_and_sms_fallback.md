# Work Order `V2-08`: `:app` Silent SOS Orchestrator (Pre-2m + Streaming 3m, Fake Shutdown & SMS Fallback)

* **Status**: `TODO`
* **Modules**: `:app` (`sos/`, `ipc/`, `audio/`, `ui/`)
* **Depends On**: `V2-01`, `V2-04`, `V2-07`

---

## 1. Objective

Implement the `:app`-side silent SOS subsystem triggered by `ISystemBridge.onSilentSosTriggered`: immediately capture/export the preceding 2 minutes + stream 3 minutes of 15–30 second encrypted slices, attach coarse location/network context, support offline degraded SMS fallback (coordinates + last ~50 chars of local ASR transcript), and offer an optional fake low-battery shutdown cover screen.

---

## 2. Deliverables

1. **SOS State Machine & Streaming Pipeline (`sos/SosCoordinator.kt`, `sos/SosTransportPort.kt`)**:
   - Enforce kernel-UID verification inside `EchoBridgeProvider` (already implemented) and trigger `SosCoordinator` off the Binder thread.
   - Step 1 (`T+0s`): Export up to **2 minutes** of buffered audio (`RamFlashbackRing` / recent hot vault segments) as encrypted slice #0 (`< 5s` readiness KPI).
   - Step 2 (`T+0s..T+180s`): Force active ambient capture (elevated SOS priority in `AudioArbitrator`, overriding speaker suppression and optional silent mode) and rotate/seal encrypted `.opus.enc` emergency slices every **15–30 seconds** (`SOS` tag).
   - Define clean `SosTransportPort` interface (local queued export + user-configured HTTPS/webhook stub, zero hardcoded endpoints or secrets!).
2. **Coarse Context & Offline SMS Fallback (`sos/SosContextCollector.kt`, `sos/SosSmsFallback.kt`)**:
   - Collect last-known/single-shot coarse coordinates via AOSP `LocationManager` (no Play Services dependency!) + Wi-Fi/cell context if permitted, gracefully omitting unavailable fields.
   - **Strict Privacy & Consent Gate**: `SosSmsFallback` runs **ONLY** when network upload fails/unavailable AND the user explicitly enabled SMS fallback with configured trusted contact numbers.
   - Format concise SMS payload containing coordinates + up to the last **50 characters** of recent local transcript (if available). Never log phone numbers, coordinates, or transcript text to Logcat!
3. **Optional Fake Low-Battery Shutdown Cover (`ui/SosCoverActivity.kt`)**:
   - Optional opt-in full-screen black/low-battery shutdown animation Activity launched quietly while `SosCoordinator` continues streaming in `EchoKeepAliveService` / SOS foreground service.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/SosCoordinatorTest.kt`)**:
   - Test pre-2m slice export + 15–30s chunk rotation + automatic stop at 3m.
   - Test transport failure -> SMS fallback decision, 50-char transcript truncation, and Logcat redaction assertions.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:assembleDebug :app:lintDebug --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(sos): implement silent pre-2m + streaming-3m SOS orchestrator and SMS fallback [V2-08]`
