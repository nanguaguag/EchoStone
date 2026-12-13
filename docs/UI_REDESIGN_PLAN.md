# EchoVault Material 3 UI 重构总计划（`docs/UI_REDESIGN_PLAN.md`）

> **基线版本**：`v0.4.0-v4`（`versionCode = 4`，V1–V4 功能闭环已就绪）
> **配套 Skill**：[.agents/skills/echovault-m3-redesign/SKILL.md](../.agents/skills/echovault-m3-redesign/SKILL.md)
> **核心铁律**：
> 1. **100% 真实接线**：每个按钮、开关、Chip、输入框都必须严格绑定真实 ViewModel / IPC / 存储 / 权限逻辑，严禁出现"点完不生效"或"纯装饰状态"。
> 2. **底层能力全量显性化**：把 V1–V4 已实现的音频旗标、上下文标签、安全锁/伪装/胁迫擦除、SOS 应急、冷热归档与约束诊断完整且有层次地呈现给用户。
> 3. **严守工程红线**：`x86_64` Debug APK 严格 `< 20,000,000` 字节（当前 `19,890,608` 字节，禁止引入重型 UI/动效/图片库），主线程零阻塞 I/O，`V4UiStateTest` / `V3UiStateTest` / `PlaybackAndSearchUiTest` 全量通过。

---

## 一、全量代码审计：当前"接线断点"与"隐藏能力"清单

在动手改美观之前，以下是在现有代码逐行核查后确认必须一并修补的问题与补齐点：

### A. 必须修复的"交互不生效 / 状态不回显 / 约束隐藏"断点

| 所在文件 | 现状问题 | 重构时必须落地的真实闭环 |
|---|---|---|
| `MemoryScreen.kt` + `TimelineViewModel.kt` | **KWS 唤醒词无当前选中态回显**：点击 `"关闭"` / `"小爱同学"` 等按钮写入 SharedPreferences `"kws"` 与 IPC `setLiveKwsPhrase`，但 `TimelineState` 没有读取并回显当前生效的 `kwsPhrase`，用户重进页面不知道当前启用了哪个词 | 在 `TimelineState` 新增 `kwsPhrase: String = ""`，进入模型页时从 `"kws"` prefs 加载并回显，Chip/标签清晰高亮当前已激活的唤醒词与状态开关 |
| `MemoryScreen.kt` + `TimelineViewModel.kt` | **Wi-Fi 下载开关状态不持久化**：`var wifi by remember { mutableStateOf(true) }` 切 Tab 即重置 | 上提至 `TimelineState` + SharedPreferences 持久化，切换后再次进入依然生效 |
| `Briefing.kt` | **回顾页无显式刷新触发**：仅在首次挂载 `LaunchedEffect(Unit)` 查询一次数据库 | 增加 Pull-to-Refresh 或顶栏刷新按钮并绑到 `reload()`，修改待办/夜间任务完成后可即时重载 |
| `VaultSettings.kt` + `ColdConfig.kt` | **远端冷备 `base` 不可更改但输入框仍可改写导致静默失败**：`ColdConfig.save` 校验 `prior == null \|\| prior.base == destination.base` | 若已绑定 `base`，将地址字段锁定为只读展示"已绑定归档地址（不可变更）"并显示已配置状态徽章；仅密码/Secret 留空重填并提示原因 |
| `ReadinessChecklist.kt` | **就绪度列表存在静态写死项**：`"LSPosed · 系统界面"` 恒定返回 `null`（待核对）；`"VoIP · 通话作用域"` 绑定瞬时 `voipActive`，平时未打通话永远显示 `"待核对"` | 保持 `SetupTarget` 与 `readiness()` 单测契约不变，在 UI 行副标题清楚说明检测方式（如"仅通话激活时上报"、"需在 LSPosed 中手工勾选作用域"），并补充跳转到对应设置/说明弹窗的明确指引 |
| `DebugConsoleScreen.kt` + `SosActivity.kt` | **前提冲突禁用态缺少原因说明**：`dashcam`、`sosEnabled` 需先停守护才可切；`preferHotword` 需关闭隐身与低打扰且有特权；开关灰色时用户不知道为什么点不动 | 为每个受前置条件制约的 `Switch` 在副标题展示实时阻塞原因徽章（例如："需先暂停录音守护"、"需先关闭隐身绿点与低打扰"） |
| `VaultSettings.kt` (`VoipHookPanel`) | **勾选 VoIP 白名单无保存反馈**：写入 `GuardianControlClient.setVoipHookPackages` 无状态回执 | 切换后展示保存确认或错误提示，并在卡片头部显示当前已勾选数量与 `:guardian` 连接状态 |

### B. 底层已实现、当前 UI 未完全展现的功能清单（必须纳入视觉信息架构）

| 底层模块与真实能力 | 当前 UI 覆盖情况 | 重构后展现在哪一页 |
|---|---|---|
| `SegmentRecord` 完整标记位：`FLAG_REDACTED (64)`、`FLAG_SLEEP (16)`、`FLAG_RAM_FLASHBACK (8)`、`FLAG_INSPIRATION (32)`、`FLAG_PINNED (2)` | 列表只显示了收藏星标和 `💡 灵感` Emoji；**已抹除、睡眠时段、内存转存、冷热态**基本不可见 | 时间轴卡片 & 详情页头部用 M3 Icon + Tonal 标签芯片清晰区分（灵感 / 收藏 / 睡眠 / 内存转存 / 已声纹抹除 / 已冷归档 / 待转写或已跳过），并用矢量图标替代 Emoji |
| `SegmentRecord` 捕获上下文：`btDeviceName`、`peerDisplayRedacted`、`foregroundAppPkg`、`wifiSsid`、`cellId`、`asrStatus` | 仅藏在深层 `DeveloperDiagnosticsSheet` 内 | 在 `Conversation` 详情页顶部折叠/紧凑展示本条录音真实采集来源与脱敏上下文徽章（如蓝牙耳机名、脱敏通话对象、所在隐私网络分组） |
| `Guardian` 运行细节：`activeMode` 7 种仲裁状态、`foregroundPackage`、`littleCoresPinned`、`dozeExempt`、`backgroundRestricted`、`lastExitSummary` | 主控制台只用单个小徽章显示 `modeLabel`，很多真实运行时遥测不可见 | 控制台 Hero 卡片展示实时仲裁器状态与脉冲视觉，并将保活健康摘要（Doze / 后台限制 / 上次异常退出）前置为简明健康胶囊，详细帧计数保留在 `DeveloperDiagnosticsSheet` |
| `SosActivity` 电源键五连按应急与两分钟音频缓冲 | 仅有顶栏一个小 `"SOS"` 按钮，功能入口极易被忽略 | 在控制台 Hero 快捷栏与保险库安全区提供明确“SOS 求助与配置”入口（显示 `sosEnabled` 当前开/关状态），并独立美化 `SosActivity` 全流程 |
| 夜间 AI / 冷归档调度前提：`AiBatchPolicy` / `LlmPolicy`（充电、熄屏、Wi-Fi、温控、`>=8GB RAM`、模型齐全度） | 仅在报错或静默文本里提了一句 | 在 `Models` 页与 `Briefing` 页顶部提供真实的模型组就绪进度卡（按能力分组展示 10 个校验资产：转写 / RAG 向量 / 3B 大模型 / 声学健康 / 声纹 / VAD / KWS 5 件套）与本机算力前提提示 |
| 场景规则详情：`SceneRules`（每周课表条数、隐私基站区数、隐私 Wi-Fi / 课堂 Wi-Fi / 课堂蓝牙摘要是否已设定） | 点开 Dialog 前完全看不见已配置几项规则 | 在时间轴/控制台顶栏旁显示场景自动化摘要徽章（已激活蓝牙优先/省电/声音地图/N 个隐私区/M 节课程） |
| `EchoGuardianTileService` 快捷磁贴能力 | 底层完整但 UI 未告知用户 | 在控制台「系统就绪度与保活」区补充提示可从系统下拉控制中心添加「录音守护」磁贴 |

---

## 二、视觉系统与信息架构总设计（Quiet Acoustic Vault · Material 3 Expressive）

### 1. Design Token 升级（`ui/theme/`）
- 保留 `EchoVaultTheme` 的动态取色（Android 12+）及高质量 Fallback 调色板（`VaultLightColors` / `VaultDarkColors`），补齐 `errorContainer` / `onErrorContainer` / `outlineVariant` 的柔和分隔对比。
- 补全 `VaultTypography` 全 15 档位或核心 8 档位，明确为时长/帧数/字节数提供 `tnum` 等宽数字样式工具函数，消除播放/下载时数字抖动。
- 引入统一语义组件库（如 `ui/components/VaultComponents.kt`）：
  - `TonalSectionCard`（基于 `surfaceContainerLow` / `surfaceContainer` 分级）
  - `StatusBadge`（纯矢量图标 + `labelSmall`，彻底替换 `🔥`、`💡`、`●`）
  - `SettingSwitchRow`（统一开关行、支持内置前置条件禁用原因说明与点击反馈）
  - `SectionHeader`（统一标题节奏与右侧操作槽位）

### 2. 五大主导航 + 详情/弹窗/独立页的架构重塑
- **Tab 0 · 时间线（`MemoryScreen.kt` + `ExobrainRagSheet` + `SoundMapScreen` + `SceneSettings`）**：
  - 顶部精致双行 Header + 场景自动化状态入口 + 应用锁快速切换 + SOS 快捷入口。
  - 搜索栏内置"语义关联（Hybrid）"切换胶囊与一键清空；将原本横滑超长的 10+ Chip 收敛为：**功能入口胶囊（外挂大脑问答 / 声音地图）+ 最多 3~4 个高频快捷筛选项（全部 / 灵感 / 来源 / 冲突）+ 「筛选」BottomSheet**（容纳完整说话人、情绪、时空锚点、地点分组、来源多选，全部真实绑定 `SearchFilters`）。
  - 录音卡片展示：时间 + 来源矢量标 + 时长（`tnum`）+ 转写摘要 + 真实标记徽章（收藏 / 灵感 / 睡眠 / 内存转存 / 已声纹抹除 / 冷归档）+ 右侧轻量声学波形提示或播放触发器。
- **详情页 · 对话与声学播放器（`Conversation`）**：
  - 顶部 M3 `TopAppBar`（返回、来源与日期、收藏切换、RFC 3161 时间戳证据、声纹登记、删除近 15 分钟）。
  - 紧凑的上下文标签条：展示真实 `btDeviceName`、`peerDisplayRedacted`、`foregroundAppPkg`、网络/基站脱敏分组、冷归档恢复操作区。
  - 聊天气泡区优化对比度与说话人头像层级，点击气泡精确 `seekTo(turn.startMs)`。
  - 底部固定半浮层「声学控制台」：大号播放/暂停 FAB 或 Tonal 按钮 + 高对比度交互式 `WaveformBar` + 精密刻度 `Slider` + `tnum` 进度时间。
- **Tab 1 · 回顾（`Briefing.kt` + `Classroom.kt` + `BriefingSync.kt` + `HealthAnalyticsCharts.kt`）**：
  - 顶栏含手工刷新按钮；顶部先置「课堂实时字幕与笔记」实时工作台卡片（状态指示灯 + 实时转写滚动区 + 提纲/自测生成与保存）。
  - 「每日 AI 简报 & 外挂海马体」支持折叠阅读、Markdown / `.ics` 导出；「本地同步」明确显示当前已选 Obsidian 目录状态与系统日历写入进度。
  - 「待办清单」与「沟通教练」采用 M3 `ListItem` 与内联“回听”按钮；「声学健康雷达」重构 `HealthAnalyticsCharts`：加上圆角柱状图、坐标轴基线、清晰图例（无 Emoji）与 94 dB 参考偏移量噪声剂量弧形/线性仪表。
- **Tab 2 · 保险库（`VaultSettings.kt` + `OfflineQrMatrix` + `AppLockGate`）**：
  - 按风险与功能分为 5 个视觉分明的区组：
    1. **物理访问防护**（应用锁、系统诊断桌面伪装、`Argon2id` 正常与胁迫销毁双口令状态管理）；
    2. **冷归档密钥托管（BIP-39）**（生成 24 词离线二维码卡片 + 复制保护提示 + Tier 2 硬件生物识别托管状态）；
    3. **远端加密冷备（S3 / WebDAV）**（明确提示已绑定 `base` 地址的不可变性与 30 天本地回收策略）；
    4. **VoIP 通话接入白名单（LSPosed）**（4 款应用开关 + 实时保存确认）；
    5. **授权声纹与夜间脱敏（CAM++）**（声纹库列表、仅转写已登记开关、高危原声抹除双重确认卡片）。
- **Tab 3 · 模型（`Models` in `MemoryScreen.kt`）**：
  - 顶部「离线 AI 能力总览 + Wi-Fi 开关（持久化）+ KWS 灵感唤醒词（回显当前激活词）」。
  - 将 10 个底层 `ModelManager.assets` 按 **7 大能力模块** 分组渲染（SenseVoice 语音转写、BGE 中文向量、Qwen 3B 本地大模型、CED 声学健康标签、CAM++ 声纹、Silero VAD 端点检测、KWS 唤醒词 5 件套），每组折叠/展开内部所有真实文件资产，各自保留独立「下载/暂停/继续/取消/官方源/本地导入/删除」与精确字节进度条。
- **Tab 4 · 控制台（`DebugConsoleScreen.kt` + `ReadinessChecklist.kt` + `DeveloperDiagnosticsSheet.kt`）**：
  - 遵守 `V4UiStateTest` 约束：主控制台仅依赖 `DiagnosticsUiState`，严禁直接引用 `NativeStats` / `state.events` / `state.vault`。
  - **Hero 守护总览卡**：大号守护开关 + 动态声学脉冲状态指示 + 当前 7 态仲裁模式中文解释 + Doze/后台受限健康提醒胶囊。
  - **采集与隐私策略分组列表**：外放避让、低打扰通知、LSPosed 隐藏自身绿点、HOTWORD 优先（含前置互斥提示）、删除近 15 分钟危险操作独立确认卡。
  - **极简内存回溯卡** + **系统就绪度清单**（10 项体检清晰分为绿/橙/灰三态）+ 底部入口打开完整的 `DeveloperDiagnosticsSheet`（含 JNI/OPUS 探针、存储统计、最近 8 段索引、LSPosed 与权限审计、运行事件流）+ 提示系统控制中心快捷磁贴。
- **独立系统安全页（`LockOverlay`、`DecoyEmptyScreen`、`SosActivity`）**：
  - 统一升级为与主应用一致的 Material 3 视觉语言，保持 `FLAG_SECURE` 与极简安全感。

---

## 三、分步原子化重构工单路线（每步一单，闭环验证）

> **执行节奏要求**：严格按顺序一次只做一个工单，每个工单都必须完成：**读源码核对逻辑 → 代码实现 → 单测/APK大小门禁 → 真机安装 + 浅/深色双模截图检查 → 至少 1 轮视觉打磨**。

| 工单 | 范围与核心交付 | 重点解决的接线/展示问题 | 必跑验证门禁 |
|---|---|---|---|
| **UI-01** | **Design System 底座 & 共享视觉组件**：完善 `Theme.kt` 全阶排版（含 `tnum`），新建 `ui/components/VaultComponents.kt`（分组卡、Tonal 状态徽章、带前置原因说明的开关行、矢量状态标签，彻底清除 Emoji 图标）。 | 建立全 App 一致的高级质感与设计语言；零新增重型依赖。 | `:app:testDebugUnitTest`, `:app:lintDebug`, `verify_v2_apks.py` |
| **UI-02** | **导航外壳与安全门禁页面**：重构 `MemoryScreen` 外壳（`NavigationBar` / `NavigationRail` + `AnimatedContent` 优雅转场）、`LockOverlay`、`DecoyEmptyScreen`、`SosActivity` 全流程视觉。 | 确保锁屏生物识别/PIN/胁迫密码、SOS 缓冲/位置/短信草稿/五连按开关（含守护停机约束提示）交互流畅。 | 同上 + 真机亮/暗锁屏与 SOS 页面截图 |
| **UI-03** | **记忆流与对话播放详情（Timeline & Conversation）**：重构列表筛选收敛（抽屉/分组筛选）、卡片语义徽章（补充抹除/睡眠/内存转存/冷归档标记）、`Conversation` 上下文元信息条、交互式 `WaveformBar` 声学控制台、以及 `ExobrainRagSheet`、`SoundMapScreen`、`SceneSettings`、`EvidenceActions` 的 M3 BottomSheet/Dialog 化。 | 收敛顶部筛选拥挤；全面展示 `SegmentRecord` 真实上下文和 Flags；修复场景规则摘要不可见问题。 | `V3UiStateTest`, `PlaybackAndSearchUiTest` + 真机双模截图 |
| **UI-04** | **控制台与开发者诊断（Console & Diagnostics）**：重构 `DebugConsoleScreen` Hero 守护脉冲卡 + 分组设置 + 独立危险操作区、`ReadinessChecklist` 三态美化、`DeveloperDiagnosticsSheet` 诊断看板。 | 明确展示 `preferHotword` / `dashcam` 互斥前提；保留 `V4UiStateTest.consoleUsesStateOnly` 全量断言零破坏。 | `V4UiStateTest` 严格通过 + 真机双模截图 |
| **UI-05** | **模型管理与 KWS 唤醒词（Models & KWS）**：按 7 大 AI 能力分组重构 `Models` 页面；修复 `kwsPhrase` 当前激活词回显与 `wifi` 仅非计费下载偏好持久化。 | **修复原 UI 点选 KWS 无高亮、Wi-Fi 开关切页丢失状态**的真实逻辑漏洞；10 个资产字节校验/断点下载清晰呈现。 | `WaveformAndDownloaderTest` + 新增 ViewModel 状态测试 + 真机截图 |
| **UI-06** | **回顾工作台与健康雷达（Briefing, Classroom, Sync, Charts）**：重构 `Briefing` 顶部刷新的实装、课堂字幕/笔记卡片、日历与 Obsidian 同步状态呈现、重新绘制无 Emoji 的 `HealthAnalyticsCharts`（圆角柱图 + 噪声剂量条 + 夜间热力矩阵）。 | 修复 `Briefing` 无手动刷新；图例、图注与 `AiBatchPolicy` 运行前提一目了然。 | `CalendarAndAnalyticsTest` + 真机截图 |
| **UI-07** | **保险库与全量端到端自查（VaultSettings & Full QA）**：重构 `VaultSettings` 五大安全分区（应用锁与伪装、BIP-39 二维码托管、远端冷备、`VoipHookPanel` 反馈、CAM++ 声纹与脱敏）；锁定已绑定的 `ColdConfig.base` 输入框防止误改静默失败；全 App 按钮接线与真机亮/暗色全页面走查，更新 `PROGRESS.md`。 | 消除全部"静默失败 / 无反馈开关"，完成 99+ 单测与 `x86_64 < 20 MB` 终验。 | `bash scripts/verify_v4_device.sh` 全绿 + 全屏截图归档 |

---

## 四、严格不可破坏的契约清单（每次改动后必查）

1. **包体硬上限**：`app-arm64-v8a-debug.apk` 与 `app-x86_64-debug.apk` 都必须通过 `python3 scripts/verify_v2_apks.py`（每 ABI `< 20,000,000` 字节，8 个 `.so` `0x4000` 对齐）。
2. **`V4UiStateTest.consoleUsesStateOnly` 源码静态检查**：
   - `DebugConsoleScreen.kt`、`DeveloperDiagnosticsSheet.kt`、`ReadinessChecklist.kt` 均不得出现 `runBlocking`、`Thread.sleep`、`File(`、`getSystemService(`、`NativeAudioEngine.`；
   - `DebugConsoleScreen.kt` 绝对不得出现 `NativeStats(`、`state.events`、`state.vault`。
3. **测试可访问内部符号**：保留 `SearchFilters`、`TimelineState`、`waveformBars`、`debouncedSearch`、`selfBubble`、`recoveryWords`、`dosimeterFraction`、`sourceDisplayLabel`、`emotionDisplayLabel`、`OfflineQrMatrix`、`SetupTarget`、`DiagnosticsUiState`、`PrivilegeSnapshot`、`readiness()` 签名兼容。
4. **安全与直启合规**：`FLAG_SECURE` 保留、`gate?.suppressNextStopLock()` 在所有外部弹窗/Intent 前保留、日志禁止打印音频/转写/手机号等 PII。
