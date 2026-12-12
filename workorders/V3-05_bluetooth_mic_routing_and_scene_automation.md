# Work Order `V3-05`: Bluetooth SCO / BLE Mic Routing & Context-Aware Scene Automation

* **Status**: `TODO`
* **Modules**: `:app` (`audio/`, `storage/`, `ui/`)
* **Depends On**: `V2-10`

---

## 1. Objective

Enable external Bluetooth lapel/headset microphone capture (`source_type = "bt"`) via `AudioDeviceCallback` / SCO & BLE Audio routing with seamless built-in mic fallback, plus a low-power Scene Automation engine driven by Wi-Fi SSID, Bluetooth device, charging state, and optional privacy-zone rules.

---

## 2. Deliverables

1. **Bluetooth Mic Router (`audio/BluetoothMicRouter.kt`, `audio/AndroidMicCaptureSource.kt`)**:
   - Monitor input audio devices via `AudioManager.registerAudioDeviceCallback` (`AudioDeviceInfo.TYPE_BLUETOOTH_SCO`, `TYPE_BLE_HEADSET`, `TYPE_BLUETOOTH_A2DP`).
   - When user opts into external Bluetooth mic routing and a compatible input device connects, bind `AudioRecord.setPreferredDevice(device)` (managing SCO/communication device cleanly without breaking active calls) and switch `NativeAudioEngine` `sourceTag` to `"bt"` via `nativeSetMode`.
   - On BT disconnect, fall back cleanly to built-in mic (`"amb"`) with zero audio loop deadlock or dropped segment sealing.
2. **Scene Automation Engine (`audio/SceneAutomationEngine.kt`)**:
   - Evaluate low-power context rules (Bluetooth device name, hashed/opted Wi-Fi SSID, charging state, foreground allowlisted classroom/meeting app, and optional coarse geofence privacy blacklist):
     - **Geek / Power-Save (`16 kbps`)** vs **Daily (`24 kbps`)** vs **Classroom / Far-Field (`32 kbps`)** dynamic bitrate switch via `nativeSetMode`;
     - **Sleep High-Sensitivity Preset** (charging + night window + stationary/screen-off) tagging segments for nocturnal health radar (`V3-07`);
     - **Privacy Blacklist Auto-Mute**: automatically yield/pause ambient capture in user-marked private Wi-Fi SSIDs or coarse geofences (`AudioArbitrator` policy flag).
   - **Privacy Red Line**: Hash or obfuscate Wi-Fi SSIDs by default unless explicitly opted in; never log raw SSIDs or coordinates to Logcat.
3. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/BluetoothAndSceneTest.kt`)**:
   - Test BT device attach/detach transitions (`amb <-> bt`) and preference gating.
   - Test Scene Automation preset resolution (classroom Wi-Fi -> 32 kbps, privacy zone -> ambient capture paused, charging night -> sleep preset).

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(audio): add Bluetooth SCO/BLE mic routing and context-aware scene automation [V3-05]`
