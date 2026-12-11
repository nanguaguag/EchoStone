# EchoVault V1 device verification

Test the signed Debug APK bundled with the Magisk ZIP. Keep the device build, root manager, and EchoVault build identifiable in the report. Record outcomes and counts, with audio and unredacted peer details kept on the device.

## Device preflight

```bash
scripts/verify_v1_device.sh
```

Use `--serial` when multiple devices are attached. The script checks the system package flag, call recording grants, Doze, Direct Boot declarations and the current user state. It scans EchoVault Logcat tags and reports only the outcome.

### Observations on 2026-12-12

- On an Android 13 device, the V1-07 debug build reported `PCM burst bytes=16000 nativeFrames=25`. The short sampling window produced zero finalized segments.
- The V1-12 verifier initially returned exit 2 for the ordinary debug installation. The package declared Direct Boot aware components and both privileged call grants were unavailable in that installation.
- KernelSU 2.0.0 accepted the 4.37 MB ZIP and staged the 11.30 MB APK. The host and device SHA-256 hashes of the ZIP matched. ADB accepted the authorized reboot command. Post-reboot evidence is recorded separately from installer success.
- After ADB was restored, the changed boot ID confirmed a reboot. The package had the privileged system flag, both Telecom capture grants and the Doze allowlist entry. The system overlay and the active updated-system APK matched the verified build SHA-256. The primary user was already unlocked when ADB returned.
- The final build passed on-device **Test Opus write** and **Test RAM freeze**. The shell UID got `Result: null` when it requested the system bridge.
- A temporary test app held and released another microphone recording. Guardian logged external busy and release, then delivered another `PCM burst bytes=16000 nativeFrames=25`. The timestamps from test-source release to the arbiter clearing backoff differ by 130 ms. The first full PCM burst followed 814 ms after that transition. The test did not timestamp the HAL reopening itself. The temporary test app was removed.
- The device verifier returned 0 on the final privileged installation. It detected no phone-number-like values in the available EchoVault tags. The live cellular call was unavailable during this session.

## Live checks

| Scenario | Evidence to record | Current status |
| --- | --- | --- |
| Ambient capture and segment output | A 500 ms read yields 25 native frames. A controlled sound produces a playable indexed Opus segment. | 500 ms ingress passed. A live ambient segment remains PENDING_DEVICE. |
| Cellular recording | An agreed test call activates VOICE_CALL. Verify the negotiated channel count, playable output and masked metadata. | PENDING_DEVICE |
| Competing microphone | Open and release another recording app. Measure from its release callback to Guardian reopening. The target is at most 150 ms. | Yield and resume observed. HAL reopen timing remains PENDING_DEVICE. |
| Speaker pollution | Compare entertainment speaker playback, headset playback, and an allowlisted meeting with Usage Access granted. | PENDING_DEVICE |
| Pocket test | Compare the gate during pocket movement with a short recorded speech test. | PENDING_DEVICE |
| Direct Boot | Record the state before first unlock, the active storage tier and any subsequent DE-to-CE migration. Test the Android 14–16 notification recovery on a device in that range. | PENDING_DEVICE |

Run **Test Opus write** and **Test RAM freeze** in the diagnostics console to exercise encoding, the JNI completion event and Ogg output with a synthetic signal. These checks use app-private cache.

## Seven-day power and stability soak

```bash
scripts/verify_v1_device.sh --soak /path/to/new-report-directory
```

Start with Guardian armed for the test, and keep ADB connected. The script records UTC timestamps, battery level, charge counter, power/source flags, Guardian service presence and uptime. The default interval is 900 seconds. Blank samples mark missing telemetry. Calculate battery drain using comparable unplugged intervals and record charge cycles, missing samples and restarts separately.

Status **SOAK_RUNNING**. With device-owner approval, the launchd job `com.melonhu.echovault.v1-soak` started sampling on 2026-12-12 at 02:19:46 Asia/Shanghai with Guardian running. The first sample recorded 83% and 3,744,000 µAh with AC, USB and wireless power all false. Local samples are under `.gradle/v1-device-soak/20261211T181944Z/samples.tsv`. The 900-second interval uses UTC timestamps in the TSV. Battery drain and seven-day stability are **PENDING_DEVICE** until the full window can be evaluated.
