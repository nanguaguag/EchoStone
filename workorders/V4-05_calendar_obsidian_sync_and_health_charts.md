# Work Order `V4-05`: System Calendar Todo Sync, Obsidian Vault Export & Health Analytics Charts

* **Status**: `DONE` (host, PENDING_DEVICE / PENDING_PRIV_DEVICE)
* **Modules**: `:app` (`core/ai/`, `storage/`, `ui/`, `AndroidManifest.xml`), `docs/`
* **Depends On**: `V3-07`, `V3-09`, `V3-10`

---

## 1. Objective

Upgrade EchoVault's daily briefing and health radar from static text lists + manual single-file SAF saves into automated local knowledge/calendar integration (System Calendar events + Obsidian-compatible SAF folder sync) and rich Material 3 Canvas visualizations (sleep snoring/apnea heatmap, daily emotion curve, respiratory trend, and `>85 dB` dosimeter history).

---

## 2. Deliverables

1. **System Calendar Sync (`core/ai/CalendarTodoSync.kt`, `AndroidManifest.xml`)**:
   - Declare `READ_CALENDAR` and `WRITE_CALENDAR` (requested strictly on explicit user tap in `Briefing`, never at startup).
   - Sync checked/selected `digest_action_items` into a user-selected local Android calendar via `CalendarContract.Events` with idempotent sync key (`echovault-todo-<segmentUuid>-<startOffsetMs>`) so repeated syncs update rather than duplicate events, carrying only the user-approved summary and `echo://segment/...` deep-link note.
2. **Obsidian / Local Markdown Vault Folder Sync (`core/ai/MarkdownVaultSync.kt`, `ui/Briefing.kt`)**:
   - Persist an opt-in SAF directory URI (`ACTION_OPEN_DOCUMENT_TREE`, `takePersistableUriPermission`) representing the user's local Markdown/Obsidian vault folder (zero network traffic).
   - Export structured daily Markdown notes (`YYYY-MM-DD-EchoVault.md`) containing YAML frontmatter, briefing summary, action-item checkboxes (`- [ ] ...`), coaching summary, and health telemetry using `androidx.documentfile` / `DocumentsContract` safely on `Dispatchers.IO`.
3. **Material 3 Health & Emotion Analytics Charts (`ui/HealthAnalyticsCharts.kt`, `ui/Briefing.kt`, `storage/HealthTelemetryStore.kt`)**:
   - Pure Jetpack Compose M3 `Canvas` visualizations (zero third-party bloated chart SDKs; strictly M3 dynamic color tokens):
     - **7/14-Day Acoustic Health Trend**: multi-series bar/line chart for `snore`, `bruxism`, `cough`, `sneeze`, `gaps`, and `>85 dB` exposure minutes (`exposureMs`).
     - **Daily Emotion ECG / Distribution Bar**: aggregates `transcript_segments.emotion_tag` (`ANGRY`/`HAPPY`/`SAD`/`NEUTRAL`) by hour/day with conflict spike markers (`🔥`).
     - **Sleep Nocturnal Heatmap**: hourly nocturnal activity blocks (`22:00–07:00`) from `health_events` timestamps.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/CalendarAndAnalyticsTest.kt`)**:
   - Test idempotent calendar event payload construction, Markdown frontmatter formatting (no unescaped Markdown/YAML injection), and emotion/health bucket aggregation functions.

---

## 3. Acceptance & Verification Commands

```bash
export JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(ui,ai): add system calendar sync, SAF Markdown vault export, and M3 health charts [V4-05]`
