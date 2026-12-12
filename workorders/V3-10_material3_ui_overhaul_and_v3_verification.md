# Work Order `V3-10`: Full Material 3 UI Overhaul & V3 End-to-End Verification Harness

* **Status**: `TODO`
* **Modules**: `:app` (`ui/`, `sos/`, `playback/`), `scripts/`, `docs/`
* **Depends On**: `V3-01` .. `V3-09`

---

## 1. Objective

Execute the comprehensive **Material 3** UI overhaul across all EchoVault screens once V1–V3 backend foundations are complete, unifying language/design hierarchy and surfacing all V3 capabilities (`CAM++` real speaker chat bubbles, hybrid semantic search, `HTTP Range` cold playback + BIP-39 onboarding, daily LLM digest/todos, classroom notes, acoustic health radar, sound map, TSA evidence, and MIUI/HyperOS keep-alive diagnostics), followed by full V3 binary/security/device verification.

---

## 2. Deliverables

1. **Cohesive Material 3 Expressive UI Overhaul (`ui/`, strict M3 + Dynamic Color, zero Material 2)**:
   - Eliminate prototype roughness (remove nested `Scaffold`s, unify Chinese/English localization cleanly via `strings.xml`, adopt cohesive M3 navigation rail/bar + smooth transitions + pull-to-refresh + proper waveform/scrubbing states).
   - **Memory Timeline & Hybrid Search**: Toggle/merge exact `FTS5` + `sqlite-vec` semantic search, source/emotion/speaker/anchor/location chips, conflict radar badges (`🔥`), and seamless local vs `HTTP Range` cold-vault playback.
   - **Real Speaker-Diarized Chat-Bubble Detail ("微信气泡式对话流")**: Align `Self` right and `CAM++` identified speakers left with voiceprint avatars/labels, emotion/event chips, millisecond jump-to-play, and RFC 3161 TSA evidence export button.
   - **Digest, Todos & Classroom Hub**: Daily LLM briefing cards, interactive verbal todo checklist (with source audio jump & Calendar/Markdown share), and foreground Classroom Live Captions + outline/quiz view.
   - **Health Radar & Sound Map**: Sleep snoring/apnea/bruxism/cough trends, daily `>85 dB` noise dosimeter gauge, and coarse spatiotemporal location filter.
   - **Vault, Security & Diagnostics Console**: Cold backup S3/WebDAV config + BIP-39 mnemonic/QR wizard, App Lock & launcher disguise controls, Duress PIN setup, `ModelManager` hub (`SenseVoice`, `Silero`, `CAM++`, `CED`, `bge-small-zh`, `3B LLM`), and MIUI/HyperOS Recents-lock / Autostart / `OomAdjuster` health check.
2. **V3 Device Verification Harness (`scripts/verify_v3_device.sh`, `docs/V3_DEVICE_VERIFICATION.md`)**:
   - Extend verification checks to cover: PC `age`/CLI cold archive decryption check, S3/WebDAV `HTTP Range` playback, VoIP hook + `IVoipStreamSink`, BT mic routing, `CAM++` + `sqlite-vec` + 3B LLM memory peak (`< LMK`) under `Charging + Idle`, `llvm-readelf -lW` `0x4000` on **all** `.so` binaries, `< 20 MB` per-ABI APK check, and zero PII/plaintext leaks.
3. **UI & Regression Tests (`app/src/test/kotlin/com/melonhu/echovault/V3UiStateTest.kt`)**:
   - Verify immutable UI states, hybrid search filter composition, speaker-bubble alignment logic (`Self` right vs others left), cold-playback unlock state transitions, and zero blocking work on Main thread.

---

## 3. Acceptance & Verification Commands

```bash
bash -n scripts/verify_v3_device.sh
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
cmake -S native-audio-engine -B build-host -G Ninja && cmake --build build-host && ctest --test-dir build-host --output-on-failure --verbose
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon
python3 scripts/verify_v2_apks.py
```

## 4. Commit Standard

Update `docs/ARCHITECTURE.md`, `docs/INTERFACES.md`, `docs/ROADMAP.md`, `docs/PROGRESS.md` & `docs/V3_DEVICE_VERIFICATION.md`, then commit:
`feat(ui,v3): overhaul Material 3 product UI and add V3 end-to-end verification [V3-10]`
