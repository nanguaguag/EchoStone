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

The build retains versionCode 3 and versionName 0.3.0-v3. Compare digests before attributing results.

* Production arm64 APK SHA-256 `a2c982153cdb93df373af21f18a05c56541ada5cb37b992e31faae007688c9a8`
* ZIP SHA-256 `17d32789dcffc3c7e9e97032517f1244dc71892daa05e49c0d2405fea494513c`

## Read-only inspection

Run `adb devices`, then `bash scripts/verify_v4_device.sh --inspect SERIAL` for a selected device.
The inspection compares the installed APK digest with the module and reports system-package,
guardian, Doze and AppOps observations. It does not collect private logs, inspect user audio,
change grants, start components or install packages.

The connected device had the earlier V3 APK SHA-256
`d3ef0e73d42ddcd0a6df82a994e4a03e0caebbe95a3fe233b17891ceec0aaea1`.
Observed system package, guardian process, Doze exemption and both background AppOps allowed.
These observations apply only to that earlier build. No V4 device functionality has been verified.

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
