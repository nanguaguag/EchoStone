# Work Order `V3-04`: LSPosed `VoipAudioHook` (WeChat / QQ / Telegram Bypass) & `IVoipStreamSink` IPC

* **Status**: `TODO`
* **Modules**: `:xposed-module`, `:app` (`ipc/`, `audio/`)
* **Depends On**: `V2-10`

---

## 1. Objective

Implement V3 VoIP call audio capture (`source_type = "voip"`) via `:xposed-module` (`VoipAudioHook`) and kernel-verified `IVoipStreamSink` Binder/SharedMemory IPC (`EchoBridgeProvider`), hooking whitelisted VoIP apps safely with zero ClassLoader pollution and preempting ambient mic capture via `AudioArbitrator` (`VOIP_BYPASS`).

---

## 2. Deliverables

1. **AIDL & Brokered IPC Contract (`xposed-module/.../IVoipStreamSink.aidl`, `app/.../ipc/EchoBridgeProvider.kt`)**:
   - Define `IVoipStreamSink.aidl` supporting `onVoipCallStateChanged(pkg, active, sampleRateHz, channels)` and `acquireAudioPipe()` / `SharedMemory` (`ashmem`) or `ParcelFileDescriptor` pipe handoff.
   - Extend `EchoBridgeProvider.call("acquire_voip_sink", ...)` per ADR-004: verify caller UID belongs to a user-enabled whitelisted VoIP package (`com.tencent.mm`, `com.tencent.mobileqq`, `org.telegram.messenger`, etc., resolved via `PackageManager.getPackagesForUid`) and enforce per-session capability check.
   - **SELinux Safety**: Never open Unix domain sockets from `untrusted_app`; route strictly over Binder + `ParcelFileDescriptor` / `SharedMemory`.
2. **Defensive `VoipAudioHook` (`xposed-module/.../VoipAudioHook.kt`)**:
   - Maintain `:xposed-module` zero-pollution red line (`kotlin-stdlib` + `annotations` only; no Compose, DB, Coroutines, or AI).
   - Hook `AudioAttributes.Builder.setAllowedCapturePolicy` / `AudioTrack` / `AudioRecord` / VoIP playback capture blocks inside whitelisted packages ONLY, clearing `ALLOW_CAPTURE_BY_NONE` when user opt-in is active and streaming PCM/state asynchronously on a dedicated background worker (never blocking real-time audio render/capture threads!).
   - Wrap all reflection/method hooks in `LinkageError` / `NoSuchMethodError` / `RuntimeException` guards so VoIP app updates never crash target apps.
   - Update `xposed-module/consumer-rules.pro` and verify via `dexdump` that `VoipAudioHook` callbacks survive R8 shrinking.
3. **`AudioArbitrator` `VOIP_BYPASS` & `:app` VoIP Sink (`audio/AudioArbitrator.kt`, `audio/VoipCaptureReceiver.kt`)**:
   - Wire `VOIP_BYPASS` (priority #2, right below `CELLULAR_VOICE_CALL` and above `EXTERNAL_APP_BACKOFF`) so active hooked VoIP calls yield `AMBIENT_GUARDIAN` immediately and route captured VoIP audio into `NativeCaptureSink` (`sourceTag = "voip"`, `SegmentPublisher` -> encrypted `.opus.enc` + SQLCipher).
4. **Unit Tests (`app/src/test/kotlin/.../VoipArbitrationTest.kt`, `xposed-module/src/test/kotlin/.../VoipAudioHookTest.kt`)**:
   - Test `AudioArbitrator` priority transitions: `AMBIENT -> VOIP_BYPASS -> CELLULAR_VOICE_CALL -> AMBIENT` and `EXTERNAL_APP_BACKOFF` suppression while `VOIP_BYPASS` is active.
   - Test `EchoBridgeProvider` package-UID authorization (allowing whitelisted VoIP UID, rejecting arbitrary untrusted UIDs).

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(xposed,audio): implement VoipAudioHook and brokered IVoipStreamSink capture [V3-04]`
