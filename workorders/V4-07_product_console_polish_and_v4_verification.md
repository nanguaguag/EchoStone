# Work Order `V4-07`: Product Console Polish, Developer Diagnostics Isolation & V4 Verification Suite

* **Status**: `DONE` (host, PENDING_DEVICE / PENDING_PRIV_DEVICE)
* **Modules**: `:app` (`ui/`, `res/values/strings.xml`), `scripts/`, `docs/`
* **Depends On**: `V4-01` .. `V4-06`

---

## 1. Objective

Finalize EchoVault as a clean daily-driver product by separating engineering debug utilities from the primary Console tab, adding an interactive system-readiness checklist (Priv-app, LSPosed scopes, Doze/AppOps, Usage Access, Bluetooth, AI models), polishing Material 3 consistency across all screens, and delivering a V4 end-to-end verification harness.

---

## 2. Deliverables

1. **Productized Guardian Console & Secondary Developer Diagnostics (`ui/DebugConsoleScreen.kt`, `ui/DeveloperDiagnosticsSheet.kt`)**:
   - Streamline the primary **控制台** tab around daily-driver actions:
     - Top **守护总览** card (live capture mode badge, Guardian switch, minimal notification switch, stealth green-dot switch, speaker anti-pollution switch, quick 15-min shred button);
     - **系统就绪度清单** card summarizing actionable states (特权 `/system/priv-app`, LSPosed 系统框架 + 系统界面 + VoIP 作用域, 电池优化白名单, 使用情况访问, 蓝牙连接权限, 外部模型就绪计数) with direct one-tap settings links (`gate?.suppressNextStopLock()` preserved);
     - **极简内存回溯模式** card.
   - Move raw engineering items ("测试 Opus 写入", "测试内存回溯", raw JNI frame counters, SQL vault totals, and live `Storage · Segment stored` event log stream) into a secondary **开发者诊断** modal/screen opened from a subtle top-bar/footer entry.
2. **Material 3 & Localization Hygiene (`ui/`, `res/values/strings.xml`)**:
   - Audit all 5 tabs (`时间线` / `回顾` / `保险库` / `模型` / `控制台`), `SosActivity`, and `SoundMapScreen` for Material 3 compliance (`material3` 1.4.0 only, dynamic color, `WindowInsets`, dark/light contrast, consistent Chinese localization).
   - Remove any remaining unused/hardcoded test strings and verify accessibility `contentDescription` labels.
3. **V4 Verification Harness & Tests (`app/src/test/kotlin/com/melonhu/echovault/V4UiStateTest.kt`, `scripts/verify_v4_device.sh`, `docs/V4_DEVICE_VERIFICATION.md`)**:
   - Add `V4UiStateTest.kt` covering readiness-checklist state derivation, RAG + Sound Map filter composition, real-waveform fallback states, and zero main-thread blocking.
   - Create `scripts/verify_v4_device.sh` & `docs/V4_DEVICE_VERIFICATION.md` auditing production Magisk ZIP (`com.melonhu.echovault`, `< 20 MB`, all `.so` `0x4000`, `dexdump` all hooks), host CTest, JVM tests, `lintDebug`, and on-device read-only verification.

---

## 3. Acceptance & Verification Commands

```bash
bash -n scripts/verify_v4_device.sh
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew -PechoInstallId=com.melonhu.echovault :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-0.3.0-v3.zip
```
*(Update `--module` path to match current `versionName` in `app/build.gradle.kts` if bumped.)*

## 4. Commit Standard

Update `docs/ARCHITECTURE.md`, `docs/INTERFACES.md`, `docs/ROADMAP.md`, `docs/PROGRESS.md` & `docs/V4_DEVICE_VERIFICATION.md`, then commit:
`feat(ui,v4): polish product console, isolate developer diagnostics, and verify V4 suite [V4-07]`
