# Work Order `V2-07`: LSPosed 5x-Power Silent SOS Hook & Optional Keep-Alive/Privacy Hooks

* **Status**: `TODO`
* **Modules**: `:xposed-module`, `:app` (`ipc/`)
* **Depends On**: `V1-12`

---

## 1. Objective

Implement the non-blocking 5x-power-button silent SOS interception in `system_server` (`PhoneWindowManager.interceptKeyBeforeQueueing`), suppressing OEM emergency alarm sirens when armed and dispatching asynchronously via `ISystemBridge.onSilentSosTriggered`, plus optional guarded `OomAdjuster` / privacy-indicator hooks.

---

## 2. Deliverables

1. **Deterministic Non-Blocking `PowerSosDetector` (`xposed-module/.../PowerSosDetector.kt`)**:
   - Pure state machine (zero allocations, zero I/O, microsecond budget) detecting `5` consecutive `KEYCODE_POWER` `ACTION_DOWN` presses (`repeatCount == 0`) within a bounded window (e.g. `2500ms`), emitting trigger count and resetting safely on timeout.
   - Configurable enabled state synced via `ISystemBridge` (or cached locally in `system_server` hook and refreshed asynchronously via `IpcBridgeClient`, NEVER blocking `interceptKeyBeforeQueueing` with Binder calls!).
2. **`PhoneWindowManager.interceptKeyBeforeQueueing` Hook (`SystemServerHook.kt`, `IpcBridgeClient.kt`)**:
   - Hook `com.android.server.policy.PhoneWindowManager.interceptKeyBeforeQueueing(KeyEvent, int)` cleanly across Android 10–16 (handle signature differences gracefully).
   - When `PowerSosDetector` reaches `5` presses and SOS interception is enabled:
     - Dispatch `bridge.onSilentSosTriggered(epochMs, pressCount)` via `IpcBridgeClient` on its daemon worker (never on the input thread!).
     - Suppress OEM emergency SOS broadcast/alarm flags safely without breaking normal single-press screen wake/sleep behavior on presses 1–4.
3. **Optional `OomAdjuster` & Privacy Indicator Shells (`xposed-module/`)**:
   - Add guarded, opt-in hooks for `OomAdjuster` (`com.melonhu.echovault` `oom_score_adj` protection when `isGuardianActive()`) and privacy dot suppression policy, catching `LinkageError`/`NoSuchMethodError` cleanly so ROM updates never bootloop `system_server`.
   - Maintain `:xposed-module` zero-pollution red line (`kotlin-stdlib` + `annotations` only) and `consumer-rules.pro` keep coverage (`dexdump` verified!).
4. **Unit Tests (`xposed-module/src/test/kotlin/com/echovault/xposed/PowerSosDetectorTest.kt`)**:
   - Test 4 presses -> no trigger, 5 rapid presses -> triggers once, slow spacing -> window resets, key `ACTION_UP` / long-press `repeatCount > 0` ignored, and non-blocking async dispatch test.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(xposed): implement non-blocking 5x-power silent SOS hook in system_server [V2-07]`
