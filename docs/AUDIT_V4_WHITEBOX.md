# EchoVault V4 全量功能覆盖与白盒缺陷审计报告 (`AUDIT_V4_WHITEBOX.md`)

> **基线提交**: `50adca2` (`IA-05`, `0.4.0-v4`, `versionCode=4`)
> **审计范围**: `:app`（`audio/`、`boot/`、`core/`、`crypto/`、`ipc/`、`playback/`、`service/`、`sos/`、`storage/`、`ui/`、`aidl/`、`segment_schema.sql`、`AndroidManifest.xml`）、`:native-audio-engine`、`:xposed-module`、`magisk-module/` 及全部单元测试套件。
> **门禁约束**: 零新增重型依赖；`x86_64` Debug APK `< 20,000,000` 字节；每批次修复后实跑 `bash scripts/verify_v4_device.sh`，更新本表状态与 `docs/PROGRESS.md` 后提交。

---

## 一、底层能力 ↔ 3-Tab UI 全量覆盖矩阵

| 领域 | 底层能力 | UI 控件 | ViewModel / IPC / Store | 状态回显 / 持久化 | 初始状态 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 采集与仲裁 | 7 态 `AudioArbitrator` | `LiveGuardianPill` / `QuickSheet` / `采集与场景` | `DiagnosticsViewModel` ← `snapshots()` | 7 态文案映射完整；`foreground` 字段未使用 | 已完整接线 |
| 采集与仲裁 | 24h vs 仅内存 30m 回溯 | `Onboarding` / `LiveGuardianPill` / `QuickSheet` / `采集与场景` | `setDashcam` / `freeze` → `setRamMode` / `requestRamFreeze` | DE `dashcam/enabled`；IPC 返回值与 `nativeFreezeRamFlashback` 失败被吞 | 部分缺失 |
| 采集与仲裁 | 外放防污染 | `Onboarding` Step 3 / `采集与场景` | `setSpeakerAntiPollution` → `arbitrator.signals` | 仅内存未持久化；`pid<=0` 时未禁用 | 部分缺失 |
| 采集与仲裁 | 低打扰通知 | `采集与场景` | `setMinimalNotification` → DE `minimal_notification` | 未刷新活跃 `EchoInCallService`；`startService` 失败仍返 `true` | 部分缺失 |
| 采集与仲裁 | 隐藏自身绿点 | `Onboarding` Step 4 / `采集与场景` | `setStealthMode` → DE `stealth_mode` → `SystemUiPrivacyHook` | 关闭不即时中断阻塞读；缓存断连不失效 | 部分缺失 |
| 采集与仲裁 | `HOTWORD` 互斥前提与回退 | `采集与场景` | `setPreferHotword` → `AndroidMicCaptureSource` | `preferHotword=true` 时反向开 `stealth`/`minimal` 无提示 | 部分缺失 |
| 采集与仲裁 | 蜂窝 `InCallService` | 状态展示（`LiveGuardianPill` / 诊断） | `EchoInCallService` → `VoiceCallRecorder` | Telecom 自动绑定；`peer_number_hash` 未被检索/UI 利用 | 已完整接线 |
| 采集与仲裁 | VoIP 白名单 | `系统与诊断 → VoipHookPanel` | `get/setVoipHookPackages` → DE `voip_hooks` | 漏掉第 5 包 `org.telegram.messenger.web`；移出不即时停播 | 部分缺失 |
| 采集与仲裁 | 快捷磁贴 | `EchoGuardianTileService` | `snapshots()` / `setArmed(false)` / `GuardianArmActivity` | `onStartListening` 闪 `UNAVAILABLE` | 已完整接线 |
| 采集与仲裁 | 近 15 分钟粉碎 | `QuickSheet` / `Conversation` / `采集与场景` / 通知 | `RecentAudioShredder` → `shredActiveCapture` | 首页吞失败文案；静默 VoIP 超时；漏清 `completed_` 与 `classroom_notes` | 部分缺失 |
| 场景与时空 | `SceneAutomationEngine` | `SceneSettingsSheet` | `load()/save()` → DE `config/scenes` | 未传 `stealthMode` 提醒；断开 Wi-Fi 误静音 | 部分缺失 |
| 场景与时空 | `SoundMapScreen` | 首页「地点」Chip | `vm.places()` / `filters.atPlace()` | 1/7/30 天联动完整；Wi-Fi 序号未独立从 1 计数 | 已完整接线 |
| 记忆与播放 | FTS5 + BGE Hybrid RRF | 首页搜索框 + 「筛选」 | `debouncedSearch()` → `timeline()` + `embedQuery()` | `<7.5 GB` 误拦 24 MB BGE；`!hybrid` 计入 `筛选(1)` | 已完整接线 |
| 记忆与播放 | 64 档 Opus RMS 波形与拖动 | `WaveformBar` / `Slider` | `WaveformEnvelopeExtractor` + `EncryptedOpusPlayer` | `AudioTrack` 硬编码 16000 缓冲未调用 `getMinBufferSize()` | 部分缺失 |
| 记忆与播放 | 冷归档 `HTTP Range` 播放 | `RecoveryButton` + `EscrowButton` | `ColdKeyCustody` + `ColdPlayback` | 缺 `cold.wrap` 已托管状态指示 | 已完整接线 |
| 记忆与播放 | `SegmentRecord` 全部 flags/元数据 | 卡片 + `Conversation` 详情条 | `SegmentRecord` ← `audio_segments` | 全部 6 flag 与 5 项上下文已展示；缺 `1`/`4` 常量 | 已完整接线 |
| AI 与洞察 | 14 模型资产（7 组） | `ModelsSection` / `Onboarding` | `ModelDownloadManager` + `ModelManager` | 全局单槽下载可误取消；`Silero` URL 未锁 SHA | 部分缺失 |
| AI 与洞察 | `wifiOnlyDownload` / `kwsPhrase` | `ModelsSection` | CE `model_prefs`/`kws`、DE `live_kws` | `customKeywords=""` 断链；不热重载；双源分叉 | 存在断链 |
| AI 与洞察 | `ExobrainRagSheet` | 首页「问回响」Chip | `RagQueryEngine` → `generateForeground` | 提交即清输入；`LIMIT 100` 后过滤时间 | 部分缺失 |
| AI 与洞察 | `Classroom` 实时字幕/提纲/自测 | `洞察` → Sheet | `setClassroomMicActive` + `caption` + `generateForeground` | 缺 `NonCancellable`/死亡监听可永久静音；`id=0` 不可取消 | 存在断链 |
| AI 与洞察 | `DailyDigest` + 待办 + 导出 | `洞察`「昨日简报」/ 全文 Sheet | `DailyDigestWorker` + `DigestStore` | 待办 `.take(5)` 截断；勾选失败无回滚；依赖 SenseVoice | 部分缺失 |
| AI 与洞察 | `CommunicationCoach` | `洞察` 概览 + 子页 | `DailyDigestWorker` → `DigestStore` | 错绑 Qwen 3B + 误纳全量环境段 | 部分缺失 |
| AI 与洞察 | `HealthAnalyticsCharts` | `洞察` + 7/14 天子页 | `HealthTelemetryStore` | 视图漏 `(flags & 4)=0` | 已完整接线 |
| AI 与洞察 | `BriefingSync` (Obsidian/日历) | `AI 模型与同步` | `MarkdownVaultSync` + `CalendarTodoSync` | HTML 实体过度转义破坏 Markdown；仅查 `ACCOUNT_TYPE_LOCAL` | 部分缺失 |
| 安全与引导 | `AppLockGate` / `FLAG_SECURE` | `LockOverlay` / `安全与隐私` | `AppLockGate` + CE `vault_lock` | `gate.message` 未渲染；`skipNextStopLock` 残留绕过锁屏 | 部分缺失 |
| 安全与引导 | 桌面伪装 | `安全与隐私` | `LauncherDisguiseManager` | 正常切换；擦除后不复位 | 已完整接线 |
| 安全与引导 | `DuressWipeManager` 3 进程擦除 | `LockOverlay` / `安全与隐私` | `executeDuressWipe` + `stopAndWipeForDuress` | 取消名错配、未停 `:ai`/`InCallService`、顺序倒置、漏删文件与 prefs | 存在断链 |
| 安全与引导 | RFC 3161 存证 | `Conversation` `•••` → `EvidenceSheet` | `EvidenceAnchorManager` + `EvidenceToken` | 缺 EKU/KeyUsage/Content-Type；`submitOnline` 可覆写旧 TSR | 部分缺失 |
| 安全与引导 | BIP-39 / QR / `ColdConfig` | `安全与隐私` | `ColdKeyCustody` + `OfflineQrMatrix` + `ColdConfig` | `region` 未随 `base` 锁定 | 部分缺失 |
| 安全与引导 | 5 连按 `SosActivity` | `QuickSheet` / `安全与隐私` → `SosActivity` | `SosCoordinator` + `SosShareProvider` | `online` 仅测一次；`linkToDeath` 未保护；通知英文 | 部分缺失 |
| 安全与引导 | 5 步 `OnboardingFlow` | 首启 / `系统与诊断` 重看 | DE `onboarding_prefs` / `armOnLaunch` | `replayOnboarding` 旋转丢失；`ramModeChoice` 初始失步；首启抢跑 | 部分缺失 |

---

## 二、分批修复追踪表

### 批次 A（P0 严重 · 安全边界、系统防崩与数据彻底性）— `DONE`

| 编号 | 状态 | 级别 | 问题摘要 | 涉及文件 | 回归测试目标 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| A-1 | `DONE` | P0 | 胁迫擦除修复：对齐 `RetentionCleaner` 任务名常量、停/杀 `:ai` 与 `EchoInCallService`/`VoipCaptureReceiver`/重置 `SosCoordinator`、先销毁 Keystore（逐别名隔离）与密钥/DB 再擦除音频与空目录、清 `call-peer-salt`/`scenes`/CE & DE prefs/SAF 授权/`SosShareProvider.grants`、`DE_STAGING` 不虚报全清、`AppLockGate` 校验返回值 | `RetentionCleaner.kt`, `DuressWipeManager.kt`, `GuardianControlService.kt`, `EchoInCallService.kt`, `VoipCaptureReceiver.kt`, `SosCoordinator.kt`, `SosShareProvider.kt`, `AppLockGate.kt` | `EvidenceAndDuressTest` 覆盖任务名、擦除顺序、失败返回、prefs/salt/grants 清理 |
| A-2 | `DONE` | P0 | Xposed 防崩边界：将 `findClass` 改 `findClassIfExists`，在 `guardCallback`/`safeHookInstall`/`SystemUiPrivacyHook` 捕获 `Exception`、`LinkageError`、`ClassNotFoundError`（放行 `VirtualMachineError`） | `SystemServerHook.kt`, `SystemUiPrivacyHook.kt` | `CallbackGuardTest` 覆盖 `IllegalAccessException`、`InvocationTargetException`、`ClassNotFoundError` |
| A-3 | `DONE` | P0 | 粉碎与脱敏彻底性：`shred_recent_and_reset()` 清空并删毁未取走 `completed_` 队列与 `RamFlashbackRing::packets_`；`AudioPrivacyRedactor.recoverReplacement()` 改用 `RecentAudioShredder.wipe()`；脱敏提交同步清除旧明文转写/FTS/向量；捕获 `AEADBadTagException` 隔离单段损坏 | `audio_pipeline.cpp`, `ram_flashback_ring.hpp`, `AudioPrivacyRedactor.kt`, `SenseVoiceAsrEngine.kt`, `SqlcipherSegmentStore.kt` | Host C++ 测试含未消费 `completed_` 粉碎；JVM 测试 `AEADBadTagException` 隔离与转写失效 |
| A-4 | `DONE` | P0 | `AppLockGate` 防绕过与 fail-closed：`suppressNextStopLock()` 加 5s TTL 并在 `onResume()`/跳转失败清理；读取锁状态异常 fail-closed | `AppLockGate.kt`, `ReadinessChecklist.kt`, `OnboardingFlow.kt` | 新增 `AppLockGate` TTL 与 fail-closed 单测（纯逻辑可测方法） |

### 批次 B1（P1 高 · App / UI 状态回显、KWS、Classroom、播放器、下载、存证）— `DONE`

| 编号 | 状态 | 级别 | 问题摘要 | 涉及文件 | 回归测试目标 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| B1-1 | `DONE` | P1 | 自定义 KWS 断链修复：基于 `kws.tokens.txt` 或有效 `keywords.txt` 校验并传给 `SherpaLiveKwsBackend`/`AudioHealthTagger`；`setLiveKwsPhrase` 返回 `Boolean` 并触发活跃 sink 热重载；统一 CE/DE 偏好同步与 `TimelineViewModel` 失败回滚；`KwsTriggerDetector` 命中绑定活跃段 | `KwsTriggerDetector.kt`, `AudioHealthTagger.kt`, `EchoKeepAliveService.kt`, `NativeCaptureSink.kt`, `GuardianControlService.kt`, `IGuardianControl.aidl`, `TimelineViewModel.kt` | `HealthRadarAndKwsTest` 覆盖自定义关键词与段绑定复位 |
| B1-2 | `DONE` | P1 | `Classroom` 麦克风租约与取消安全：`setClassroomMicActive` 改用 `IBinder` 死亡监听租约（兼容新增 `acquireClassroomMic`/`releaseClassroomMic`）；`finally` 全部包 `withContext(NonCancellable)`；`generateForeground` 使用非零 `requestId` 并轮询 `foregroundEligible` | `IGuardianControl.aidl`, `GuardianControlService.kt`, `Classroom.kt` | `GuardianProcessControlTest` 覆盖租约死亡清理 |
| B1-3 | `DONE` | P1 | 消除静默失败：`EchoHome` 展示所有错误 `state.status`（不再仅匹配 `"暂时"`）；`DiagnosticsViewModel` 捕获 IPC 返回值并输出错误提示/回显真实快照；`SecurityAndDisguisePanel` 渲染 `gate.message`；`Briefing` 待办勾选失败回滚且展示 `TimelineState.status` | `MemoryScreen.kt`, `DiagnosticsViewModel.kt`, `VaultSettings.kt`, `Briefing.kt`, `MainActivity.kt` | `UiDesignSystemTest` / `V4UiStateTest` 覆盖错误状态逻辑 |
| B1-4 | `DONE` | P1 | `SceneAutomationEngine` 区分「未连 Wi-Fi」与「已连但 SSID 不可读」；`EncryptedOpusPlayer` 使用 `maxOf(16000, getMinBufferSize)` + `STATE_INITIALIZED` + 无符号 `playbackHeadPosition` + 写循环 `ensureActive()` | `SceneAutomationEngine.kt`, `EncryptedOpusPlayer.kt` | `ContextAnchorAndSoundMapTest`、`PlaybackAndSearchUiTest` 回归 |
| B1-5 | `DONE` | P1 | `VoipHookPanel` 补齐 `org.telegram.messenger.web`（复用 `SUPPORTED_VOIP_PACKAGES`）；`setVoipHookPackages` 返回 `Boolean` 并即时停止已移出包名的活跃会话 | `VaultSettings.kt`, `EchoBridgeProvider.kt`, `GuardianControlService.kt`, `IGuardianControl.aidl`, `VoipCaptureReceiver.kt` | `EchoBridgeProviderTest` / `VoipArbitrationTest` |
| B1-6 | `DONE` | P1 | RFC 3161 强化：`EvidenceToken.verify` 校验 EKU `id-kp-timeStamping` 与 `KeyUsage`；`submitOnline` 校验证书 URL `userInfo == null` 与 `Content-Type` 且拒绝静默覆盖已验签 TSR | `EvidenceAnchorManager.kt`, `SqlcipherSegmentStore.kt` | `EvidenceAndDuressTest` 覆盖 EKU/覆盖拒绝 |
| B1-7 | `DONE` | P1 | `Silero` URL 锁 commit SHA `57053ec6ef95ab4704d380e3ff5b98c2f093586c` + 同步 `MemoryScreen.officialModelUrl`；`TimelineViewModel` 改为按 payload key 管理下载任务/暂停与 `.part` 续传字节初始化；`ModelDownloadManager` 抛明确重定向超限错误 | `ModelDownloadManager.kt`, `TimelineViewModel.kt`, `MemoryScreen.kt` | `WaveformAndDownloaderTest` 覆盖 SHA 钉死与多任务隔离 |

### 批次 B2（P1 高 · C++20 DSP / JNI / `llm.cpp` / `search.cpp` / `:ai` 服务与批任务）— `DONE`

| 编号 | 状态 | 级别 | 问题摘要 | 涉及文件 | 回归测试目标 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| B2-1 | `DONE` | P1 | `OggOpusMuxer` 引入 `failed_` 防止写失败/4 MiB 溢出后写出伪造 EOS 页并在 `abort_and_wipe()` 清零状态与 `memory_`；`AudioPipeline` 解耦 `SoftAgc`（仅单声道环境且门限后处理）、空 `source_tag` 视为环境声、解耦 `EnergyGate` hangover 与 Silero 最终判定、非候选静默间断复位 Silero、`"sos"` 限制 `flashback_duration_ms <= 120000`；`jni_bridge.cpp` 钳制 `pre_skip_48k` 与帧长校验 | `ogg_opus_muxer.hpp/.cpp`, `audio_pipeline.hpp/.cpp`, `energy_gate.hpp/.cpp`, `jni_bridge.cpp` | `dsp_pipeline_tests.cpp` 新增溢出 `close()`、拒判 VAD 不开 hangover 及静默复位回归 |
| B2-2 | `DONE` | P1 | `llm.cpp` 返回 `std::optional`（失败返 `nullptr`）、模型缓存校验 `size+mtime`、`<|im_start|>`/`<|im_end|>` 分段禁用正文 `parse_special`、`int64_t` 判 `INT32_MIN`、拒收 `>1536` token、动态 `piece` 与 UTF-8 安全截断；`vec_distance.c` 零范数与 `[0,2]` 限幅；`search.cpp` 改为可重试 `dlopen`、判空 `get_api()`/`inputs[i]`、补 `ExceptionCheck()` 与 `token_type_ids`/维度校验 | `llm.cpp`, `vec_distance.c`, `search.cpp` | Host/NDK CMake 编译与 `verify_v4_device.sh` 全量门禁 |
| B2-3 | `DONE` | P1 | `NightlyAiBatchWorker` 阶段解耦（无/坏 SenseVoice 仍跑向量/简报/同步）、`blockedAsrIds` 防队头阻塞、重抛 `CancellationException`、中断/失败仍返 `Result.retry()`；`AiInferenceService.onTrimMemory` 后台加 `synchronized(binder)` 释放空闲 `live` 与 `LocalLlmEngine`、`abortInference` 保护 `foreground>0`、`transcribe` 捕获 `LinkageError`；排除未用 `kotlin.kotlin_builtins` 与 androidx `LICENSE.txt` 回收 ~26.8 KB | `NightlyAiBatchWorker.kt`, `AiInferenceService.kt`, `app/build.gradle.kts` | `verify_v4_device.sh`（CTest + 106/15 单测 + 体积门禁） |

### 批次 B3（P1 高 · Xposed / `VoipCaptureReceiver` 并发与热路径）— `DONE`

| 编号 | 状态 | 级别 | 问题摘要 | 涉及文件 | 回归测试目标 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| B3-1 | `DONE` | P1 | `VoipCaptureReceiver`：独立 `PipeSession` 防重入反杀、`linkToDeath` 失败拒收会话、`PcmFrameAligner` 保留 `carry` 帧对齐字节、`Os.poll(50ms)` + `NativeCaptureSink.handlePendingShred()` 支持静默管道立即中断并消除跨线程并发 `close` FD 竞态 | `VoipCaptureReceiver.kt`, `NativeCaptureSink.kt` | `VoipArbitrationTest` 新增 `frameAlignerPreservesSplitPcmCarryAcrossReads` |
| B3-2 | `DONE` | P1 | `VoipAudioHook`：仅挂主/`:voip`/`:call`/`:video` 进程、上下行分环并独立维护采样率/声道与 `resampleAndMixToMono16k` 混音、`offerShorts`/`offerByteBuffer` 零热路径堆分配、`ThreadLocal` 快照 `ByteBuffer.position()`、`WeakHashMap` 实例集合、按帧对齐丢弃、`onVoipCallStateChanged` 失败回滚与退避、`elapsedRealtime` 计时 | `VoipAudioHook.kt` | `VoipAudioHookTest` 新增进程过滤、帧对齐/ByteBuffer 位置保持与 48k/16k 混音测试 |
| B3-3 | `DONE` | P1 | `IpcBridgeClient`：`DeadObjectException` 刷 Binder 重试一次、无条件启动低频保底轮询、断连/死亡/连续失败清除策略缓存、`startShortcuts` 防重入与非 VM `Throwable` 防护；`SystemServerHook`/`SystemUiPrivacyHook` 反射缓存与惰性列表过滤、`SystemUiPrivacyHook` 限主进程、`extractReason` 精确取因与包级 `forceStop` 不猜原因、`appDiedLocked` 校验 PID 清理 `guardianPid`、`skipWithSafeReturn` 返回 `emptyList()`；`AntiKillPolicy` 补停止标记与主 UI 冻结放行 | `IpcBridgeClient.kt`, `SystemServerHook.kt`, `SystemUiPrivacyHook.kt`, `AntiKillPolicy.kt` | `AsyncHeartbeatTest` / `AntiKillPolicyTest` 回归 |

### 批次 C（P2/P3 · 体验、一致性、硬化与死代码清理）— `DONE`

| 编号 | 状态 | 级别 | 问题摘要 | 涉及文件 |
| :--- | :--- | :--- | :--- | :--- |
| C-1 | `DONE` | P2 | `Briefing` 展开全文展示全部待办并共用 `toggleAction` 回滚；`DigestStore.save()` 保留已完成态、`utterancesForCoaching` 排除睡眠/空文本、新增 `deleteClassroomNote`；`CommunicationCoach` 解耦 Qwen 3B（`NightlyAiBatchWorker` 独立调用 `DailyDigestWorker.analyzeCoaching`）；`daily_health_metrics` 补 `(flags & 4)=0`；`SpeakerProfileStore.queue()` 检 `executeUpdateDelete()==1` 且 `remove()` 清队列；`RecentAudioShredder.purgeFiles()` 隔离损坏 `.meta`；`RagQueryEngine`/`SqlcipherSegmentStore.timeline()` 时间下推 SQL、`AiInferenceService.embedQuery` 解耦 7.5 GB（保留 `generateForeground` 7.5 GB 门禁）；`ExobrainRagSheet` 仅非 `unavailable` 清空提问 | `Briefing.kt`, `DigestStore.kt`, `DailyDigestWorker.kt`, `NightlyAiBatchWorker.kt`, `segment_schema.sql`, `SpeakerProfileStore.kt`, `RecentAudioShredder.kt`, `RagQueryEngine.kt`, `SqlcipherSegmentStore.kt`, `AiInferenceService.kt`, `ExobrainRagSheet.kt` |
| C-2 | `DONE` | P2 | `OnboardingFlow` 与 `MainActivity` 修复：`replayOnboarding` 改 `rememberSaveable`、`ramModeChoice` 在未手动修改时同步 `:guardian` 快照、仅点击「开启守护并进入」才落盘 `dashcam`、`tokens` 完后自动续下 `sense`、首启引导未完成前不抢跑弹权限 | `MainActivity.kt`, `OnboardingFlow.kt` |
| C-3 | `DONE` | P2 | `ColdConfig.region` 随 `base` 锁定并补 EOF 校验；`MarkdownVaultSync` 仅转义 `<`/`>`/`&`/`![`（改 `!\[`）与分隔线 `---`（保留 `-`/`.`/`#`）且兼容 `.md.md` 查询；`service.sh` 兼容短名组件匹配与 XML 引号/空白正则 | `ColdConfig.kt`, `VaultSettings.kt`, `MarkdownVaultSync.kt`, `service.sh` |
| C-4 | `DONE` | P2 | `BluetoothMicRouter` `rejected` 改 `ConcurrentHashMap.newKeySet<Int>()` 并记录异常事件与 `notifyScenesUpdated()`；`PlaceSampler` 加 `@Synchronized` 与 `isLocationEnabled()`；`AndroidMicCaptureSource` 移出睡眠至锁外并等待 `routedDevice == device.id`；`NativeCaptureSink` 记录 Silero/freeze 失败事件；`EchoKeepAliveService` 增加 `activeOwner` 守卫与通知刷新失败 `stopSelf()`；`SosActivity` 后台初始化 + `NetworkCallback` 动态监听网络；`SosCoordinator` 保护 `linkToDeath` 并本地化中文通知；`SosShareProvider.query` 校验过期 | `BluetoothMicRouter.kt`, `PlaceSampler.kt`, `AndroidMicCaptureSource.kt`, `NativeCaptureSink.kt`, `EchoKeepAliveService.kt`, `SosActivity.kt`, `SosCoordinator.kt`, `SosShareProvider.kt` |
| C-5 | `DONE` | P3 | 清除双口令与已安装大文件模型（≥10 MB）删除二次确认、`SceneSettingsSheet` 感知 `stealthMode` 并提示声音地图停用、`DebugConsoleScreen` 外放开关 `pid<=0` 禁用、`ColdKeyCustody.isEscrowed()` 与 `EscrowButton` 显示 Tier 2 托管状态、`Classroom` 历史笔记支持删除、清理孤立死代码（`EvidenceActions`/`SceneSettings`/`Panel`/`shouldNeverSuppressNotification`）；保留 `NoOpFuturePorts`（ADR/V2 抽象端口红线要求） | `VaultSettings.kt`, `ColdKeyCustody.kt`, `SceneSettings.kt`, `SettingsHub.kt`, `DebugConsoleScreen.kt`, `MemoryScreen.kt`, `Classroom.kt`, `EvidenceActions.kt`, `Briefing.kt`, `AntiKillPolicy.kt`, `AntiKillPolicyTest.kt` |

---

## 三、变更日志

- **2026-12-14**：完成基线提交 `50adca2` 全量只读白盒审计并建立本分批追踪文档（`dcfbb50`）。
- **2026-12-14（批次 A · P0 `DONE`）**：完成 `A-1`~`A-4` 修复与单测回归；`bash scripts/verify_v4_device.sh` 通过（CTest `1/1` `0.08s`、`app [105, 0, 0, 0]`、`xposed-module [15, 0, 0, 0]`、`PASS Xposed runtime`、`arm64-v8a 18639278`、`x86_64 19986838`、`module 18340404`）。
- **2026-12-14（批次 B1 · App/UI P1 `DONE`）**：完成 `B1-1`~`B1-7`（含实测钉死 `silero_vad.onnx` 上游提交 `57053ec6ef95ab4704d380e3ff5b98c2f093586c`）；`bash scripts/verify_v4_device.sh` 通过（CTest `1/1` `0.08s`、`app [106, 0, 0, 0]`、`xposed-module [15, 0, 0, 0]`、`PASS Xposed runtime`、`arm64-v8a 18647470`、`x86_64 19995030`、`module 18347136`）。
- **2026-12-14（批次 B2 · Native/AI P1 `DONE`）**：完成 `B2-1`~`B2-3`（含回收 `kotlin.kotlin_builtins` 与 androidx `LICENSE.txt` 约 26.8 KB 及 `NightlyAiBatchWorker` 失败/中断重调度、`AiInferenceService.onTrimMemory` 同步释放）；`bash scripts/verify_v4_device.sh` 通过（CTest `1/1` `0.08s`、`app [106, 0, 0, 0]`、`xposed-module [15, 0, 0, 0]`、`PASS Xposed runtime`、`arm64-v8a 18609934`、`x86_64 19957494`、`module 18329139`）。
- **2026-12-14（批次 B3 · Xposed/VoIP P1 `DONE`）**：完成 `B3-1`~`B3-3`；`bash scripts/verify_v4_device.sh` 通过（CTest `1/1` `0.08s`、`app [107, 0, 0, 0]`、`xposed-module [18, 0, 0, 0]`、`PASS Xposed runtime`、`arm64-v8a 18622222`、`x86_64 19969782`、`module 18339712`）。
- **2026-12-14（批次 C · P2/P3 `DONE`）**：完成 `C-1`~`C-5` 全部修复与死代码清理；`bash scripts/verify_v4_device.sh` 通过（CTest `1/1` `0.08s`、`app [107, 0, 0, 0]`、`xposed-module [17, 0, 0, 0]`、`PASS Xposed runtime`、`arm64-v8a 18638606`、`x86_64 19990262`、`module 18359809`）。全部审计批次（A / B1 / B2 / B3 / C）均已闭环。
