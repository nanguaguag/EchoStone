# EchoVault Phase 4 verification

## Host result · 2026-12-14

Run `bash scripts/verify_v4_device.sh` from this checkout on the documented JDK 21 / Android SDK Mac.
It defaults to host-only verification. It runs the CMake/Ninja host suite, script parsing,
JVM tests, lint, both EchoDebug ABI builds, the Xposed runtime audit and a production-ID
arm64 Magisk ZIP build. The production build replaces the EchoDebug outputs. Replay the
standalone audit only after rebuilding EchoDebug. No device installation is performed.

For the optional KWS integration fixture, put the unmodified
[upstream release archive](https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01.tar.bz2)
in `app/build/fixtures/kws.tar.bz2` before running. Without it, that one test is skipped.
The recorded run included the fixture. Model weights are excluded from the APK.

| Check | Observed |
| --- | --- |
| CTest, sh -n, bash -n | 1/1, three Magisk scripts, V4 harness passed |
| JVM | app 99, Xposed 14, zero failures, errors or skips |
| lintDebug | 0 errors, 47 warnings |
| Xposed debugRuntimeClasspath | kotlin-stdlib 2.3.0 and annotations 13.0 only |
| Material 3 | dependencyInsight resolved material3 and material3-android 1.4.0 |
| EchoDebug arm64-v8a / x86_64 | 18,543,048 / 19,890,608 bytes |
| Production-ID arm64-v8a / x86_64 | 18,543,048 / 19,890,608 bytes |
| Production Magisk ZIP | 18,190,952 bytes |

The per-ABI audit checked signatures, identity, ZIP alignment, all LOAD entries of eight libraries
per ABI at 0x4000 and dexdump callbacks. The production x86_64 APK was additionally checked using
`verify_v2_apks.audit` with the production identity. R8 still warns about Kotlin metadata.
The UI source audit found no Material 2 controls. Navigation icons with adjacent labels are
decorative. The shared theme supports dynamic light and dark palettes. Static source checks
cover the console's separation from blocking operations. Runtime frame timing, contrast and
screen-reader behavior require device checks.

The build now uses `versionCode = 4` and `versionName = "0.4.0-v4"`. Compare digests before attributing results.

* Production `arm64-v8a` APK SHA-256 `30ac620b30e3ef1c1fc4f4db2bd838f18e893c770c56cf85b0f16c6d21dc9872` (`18,543,048` bytes)
* Production Magisk/KSU ZIP (`EchoVault-magisk-0.4.0-v4.zip`) SHA-256 `0cf15c3927dc4958d112dfe9062eceae41b5ab8e87c5cd0158d0597b44e8fbe0` (`18,192,953` bytes)

## Device installation & inspection (`192.168.31.180:5554`)

Run `adb devices`, then `bash scripts/verify_v4_device.sh --inspect SERIAL` for a selected device.
The inspection compares the installed APK digest with the module and reports system-package,
guardian, Doze and AppOps observations. It does not collect private logs, inspect user audio,
change grants, start components or install packages.

After applying V4 review bugfixes and bumping to `0.4.0-v4`, the updated Magisk/KSU module was
staged via `ksud module install` (`/data/adb/modules_update/echovault` for next reboot) and the
updated `arm64-v8a` APK was installed via `adb install -r` (`UPDATED_SYSTEM_APP`, `versionCode=4`,
`versionName=0.4.0-v4`). On `192.168.31.180:5554`:

* `verify_v4_device.sh --inspect` reported `PASS installed APK matches audited module`,
  `Observed system package`, `Observed guardian process`, `Observed Doze exemption`,
  `Observed RUN_IN_BACKGROUND allow`, and `Observed RUN_ANY_IN_BACKGROUND allow`.
* `:guardian` (`EchoKeepAliveService`) recorded real `AudioRecord` PCM through the C++ `AudioPipeline`
  / `libopus` path (`PCM burst bytes=16000 nativeFrames=25`) and sealed an indexed segment
  (`Opus completed durationMs=5680 indexed=true`) with `SQLCipher` keying returning `0`.
* `LauncherDefaultAlias` (`MainActivity`) launched cleanly without app crashes.
* Feature-level V4 checks (model downloads, Exobrain RAG/voice playback on device, scene automation,
  background location/calendar/Bluetooth grants, screen-reader announcements, and LSPosed call/VoIP
  hooks after rebooting into the updated `/system/priv-app` module) remain `PENDING_DEVICE` /
  `PENDING_PRIV_DEVICE`.

## Outstanding acceptance

Use disposable test data and consenting participants. Keep credentials, recordings, transcripts,
questions, network names and location identifiers out of reports.

| Ticket | State | Evidence still required on a matching build |
| --- | --- | --- |
| V4-01 | PENDING_PRIV_DEVICE | Before/after unlock, permission denial and revocation, privacy precedence, passive cell transitions and place/time playback |
| V4-02 | PENDING_PRIV_DEVICE | HAL rejection and fallback, communication backoff, classroom speech, battery and thermal behavior |
| V4-03 | PENDING_DEVICE | Model verification, low RAM and thermal rejection, background cancellation and citation offset playback |
| V4-04 | PENDING_DEVICE | Disposable mixed-speaker clips, opt-out, charger interruption, crash recovery, protected-file byte equality and SQLCipher consistency |
| V4-05 | PENDING_DEVICE | Duplicate calendar updates, local folder grant persistence and revocation, chart dates and time-zone changes |
| V4-06 | PENDING_DEVICE | Approved HTTPS hosts, offline/resume, authenticated cold playback, scrub gestures and duress clearing with disposable fixtures |
| V4-07 | PENDING_PRIV_DEVICE | Privileged install and scope evidence, five tabs, SOS and map on phone/tablet, dark/light themes, TalkBack, StrictMode and seven-day soak |
