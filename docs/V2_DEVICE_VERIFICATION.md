# EchoDebug V2 verification · 2026-12-12

## Isolation

Only `com.melonhu.echodebug` is an installation target. The Kotlin namespace remains
`com.melonhu.echovault`. Each ABI has a complete standalone signed APK. Select one
matching the device. Never use the production module packaging or installation tasks
on this branch. No production APK, root module, sampler, alarm policy, or reboot changes
are needed. The device harness only reads state. It never runs a test recording.

## Reproduction

From the project root on the configured macOS host:

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
bash -n scripts/verify_v2_device.sh
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
python3 scripts/benchmark_v2_search.py
adb devices
scripts/verify_v2_device.sh "$SERIAL"
```

The last command accepts an explicit serial or chooses the only online physical device.
The snapshot exits 2 for missing access or an unavailable target and 1 on failed checks.
Exit 0 can include pending checks. The script checks only EchoDebug's UID and selected
log tags, without echoing raw lines. It checks cache filenames, not the content of arbitrary
files. Lack of matching logs is inconclusive. The APK audit checks the manifest identity,
the signing and ZIP checks, each ELF LOAD segment, both callbacks and the bridge class.
Debug metrics are the most recent observations and are not a historical safety guarantee.

## Device acceptance cases

| Scenario | Evidence needed | Status |
| --- | --- | --- |
| Coexistence | Both IDs listed, debug bridge independent, no active debug Guardian | See snapshot below |
| Legacy upgrade | Isolated fixture with known V1 rows, verify ciphertext, count, IDs, retry and removal | PENDING_DEVICE |
| Locked boot | DE-only seal and unlock migration on a dedicated device | PENDING_PRIV_DEVICE |
| Power | Charging + idle + screen off + unlocked + unmetered Wi-Fi, interrupt mid-segment and verify status 0 and no new decode | PENDING_DEVICE |
| ASR | Verified Int8 weights and tokens, exactly 3600000 ms pending fixture. Compare asr_wall_ms with 300000. Observe separate PID during decode and unbind after completion | PENDING_DEVICE |
| Search | Representative encrypted corpus, three or more code points. Repeat and check search_ms below 100. Debounce excluded | PENDING_DEVICE |
| Playback | Synthetic CE and V1 files, seek, pause, corrupt tag, inspect cache before/after | PENDING_DEVICE |
| Shred | Disposable fixtures only. Check shred_completed, interval boundaries, removal of audio and FTS rows, and empty RAM after confirmation | PENDING_DEVICE |
| SOS | Opt-in, prebuffer and explicitly save. Check sos_first_ms below 5000 from save confirmation, nine 20 s exports, dismiss chooser without sending | PENDING_DEVICE |
| System hooks | Allowlist, heartbeat, volume gesture and power review without changing native emergency behavior | PENDING_PRIV_DEVICE |
| Call capture | VOICE_CALL under privilege on a separate test device | PENDING_PRIV_DEVICE |

Use only synthetic samples for this checklist. No external sharing was exercised. A cached
AI process does not prove that inference is running. A snapshot alone cannot establish
battery safety. User review time is excluded from SOS export latency per ADR-017.

## Recorded results on 2026-12-12

* Script syntax passed for the device harness and all three existing Magisk scripts.
  No privileged ZIP was built or installed. The branch delivers ABI-specific ordinary
  apps and the production packaging task expects a universal APK.
* Host DSP CTest 1/1 passed in 0.21 s total with ECHOVAULT_HAS_OPUS=1.
  Gradle BUILD SUCCESSFUL in 59s, 108 actionable tasks, 28 executed and 80 up-to-date.
  App 44/44 and Xposed 5/5, no skipped tests. Lint 0 errors and 28 warnings.
  R8 Kotlin metadata warnings remain. Debug runtime dependencies of the hook module
  were kotlin-stdlib 2.3.0 and annotations 13.0 only.
* ARM64 17,938,296 bytes and x86_64 19,750,954 bytes. Both passed identity, signing,
  ZIP alignment and dexdump checks for both callback names and IpcBridgeClient.
  All LOAD headers from all six libraries per ABI showed 0x4000 using NDK
  28.2.13676358 llvm-readelf -lW. Neither package contained model weights.
* Host SQLite FTS5 with 10,000 synthetic rows and 30 warm runs measured median
  2.000 ms and P95 3.000 ms. This host query and dataset differ from the phone probe.

### Android 13 arm64 snapshot

After selecting the only online physical serial and checking the ABI, package ID and
absence of an active debug Guardian, the commands below updated EchoDebug. The probe
is restricted to holders of android.permission.DUMP. Wait for a fresh started value and
a completed passed field before interpreting the latest report.

```bash
adb devices
adb -s "$SERIAL" install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
adb -s "$SERIAL" shell 'sha256sum "$(pm path com.melonhu.echodebug | cut -d: -f2)"'
adb -s "$SERIAL" shell am start -W -n com.melonhu.echodebug/com.melonhu.echovault.storage.VaultProbeActivity
scripts/verify_v2_device.sh "$SERIAL"
adb -s "$SERIAL" shell run-as com.melonhu.echodebug cat shared_prefs/vault_probe.xml
```

* Install returned Success. Installed and host SHA-256 both matched
  `15411c8de9e6af0a74c16f9014f11297ecbcc1dc2a14f1a16e1618b9664ef385`.
  The probe cold start returned Status ok. The script exited 0 with pending cases.
  Both IDs and the debug bridge were present. The debug microphone permission was
  granted. No EchoDebug Guardian or AI process was observed. No recording was started.
* Synthetic storage probe passed. Two legacy rows retained IDs 7 and 8. The legacy
  file was removed and the new database reopened without a plaintext SQLite header.
  Authenticated reading after a seek to byte 65,535 matched the generated bytes.
  A segment ending exactly at the cutoff was removed with its transcript and search
  hits. A segment ending 1 ms earlier survived. No probe directories remained.
* SQLCipher timeline search over 10,000 synthetic utterances in one segment returned
  50 matches per query. After one warmup, 30 queries measured nearest-rank P50
  1.359 ms and P95 2.024 ms, below 100 ms. This excludes UI debounce and rendering.
  Representative user workloads, interrupted migration and active RAM purge remain pending.
* All three external asset SHA-256 values matched ModelManager pins. No AC, USB or
  wireless power was present and the display was awake. No automatic or manual ASR
  was initiated. The cache filename scan passed. No matching log samples were available.
  Privileged permissions, Doze exemption and hook heartbeat were unverified.
* The native capture spool can contain private plaintext before sealing. Overwriting
  and unlinking files cannot guarantee flash block erasure. A snapshot cannot rule out
  plaintext left by a crash. No live recordings, user transcripts or V1 data were tested.

---

## Production `com.melonhu.echovault` `V2-11` Real-Device Verification · 2026-12-13

Executed on physical Xiaomi `23078RKD5C` (`corot`, Android 13 SDK 33, MIUI 14 `V140`, KernelSU + LSPosed, serial `192.168.31.180:5554`) running unified `main` `v0.3.0-v3` (`versionCode=3`):

1. **Privileged Mount & SHA-256 Parity**: `/system/priv-app/EchoVault/EchoVault.apk`, `/data/adb/modules/echovault/system/priv-app/EchoVault/EchoVault.apk`, and active `/data/app/.../base.apk` shared SHA-256 `d3ef0e73d42ddcd0a6df82a994e4a03e0caebbe95a3fe233b17891ceec0aaea1` (`19,988,464` bytes). `PRIVILEGED` flag plus `CAPTURE_AUDIO_OUTPUT`, `CONTROL_INCALL_EXPERIENCE`, `START_FOREGROUND_SERVICES_FROM_BACKGROUND`, `RECORD_AUDIO`, and `POST_NOTIFICATIONS` all `granted=true`.
2. **Post-Reboot Auto-Start & Doze/AppOps**: `service.sh` executed on boot; `dumpsys deviceidle whitelist` listed `system-excidle,com.melonhu.echovault,10828` and `system,com.melonhu.echovault,10828`; `appops` granted `RUN_IN_BACKGROUND`, `RUN_ANY_IN_BACKGROUND`, and `START_FOREGROUND`. `:guardian` `EchoKeepAliveService` (`PID 3286`, `oom_score_adj=0`, `isForeground=true`) launched on boot without manual tap.
3. **Live `SwipeUpClean` Anti-Kill Survival**: Recents swipe-up at `22:41:29.819` terminated main UI process `com.melonhu.echovault` (`pid=17073`, `ApplicationExitInfo reason=13 description=SwipeUpClean`), while `:guardian` (`pid=3286`) stayed alive without restart and immediately completed `.opus.enc` segment #228 (`22:41:31.332 EchoVaultCapture: Opus completed durationMs=2600 indexed=true`), feeding encrypted SQLCipher `vault.db` (`444 KB`).
4. **Minimal Notification & Self-Only Mic Dot Stealth**: `dumpsys notification` showed `channel=echovault_guardian_minimal`, `pri=-2`, `vis=SECRET`, `groupKey=...|g:silent`, `showWhen=false`, `vibrate=null sound=null`. `/proc/<system_server>/maps` and `/proc/<systemui>/maps` both mapped `EchoVault` APK; Console displayed `LSPosed 系统钩子 = API 102 已连接`. While AudioFlinger session `81` actively read PCM (`StreamInHalHidl::read`), SystemUI `privacy_dot_image`, `flaresGroup`, `OngoingPrivacyChip`, and `StatusBarIconView(slot=microphone/micphone)` were all `GONE (0,0-0,0)`.
5. **Security & Remaining Hardware Checks**: `scripts/verify_v1_device.sh --serial 192.168.31.180:5554` passed (`0` phone-number leaks) and shell `content call` to `acquire_system_bridge` / `query_stealth_state` returned `Result: null`. Live cellular `InCallService`, 5x-power SOS, Vol-Down RAM freeze, and multi-day battery drain remain `PENDING_PRIV_DEVICE` / `PENDING_DEVICE`.
