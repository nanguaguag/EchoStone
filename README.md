<div align="center">
<picture>
<img alt="Icon" src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" height="150">
</picture>
<h1>回响之石 (EchoStone)</h1>

<p align="center">
<a href="https://modules.lsposed.org/module/com.melonhu.echovault/">
<img src="https://img.shields.io/badge/LSPosed-Module-green.svg">
</a>
<a href="https://github.com/nanguaguag/EchoStone/releases">
<img src="https://img.shields.io/github/v/release/nanguaguag/EchoStone?&sort=semver">
</a>
<a href="https://github.com/nanguaguag/EchoStone/releases">
<img src="https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/nanguaguag/EchoStone/badges/downloads.json" alt="Total Downloads (GitHub + LSPosed Repo)">
</a>
<a href="https://github.com/nanguaguag/EchoStone/blob/main/LICENSE">
<img src="https://img.shields.io/github/license/nanguaguag/EchoStone">
</a>
<a href="https://t.me/echostone_group">
<img src="https://img.shields.io/badge/telegram-blue?logo=telegram&logoColor=white">
</a>
</p>

</div>

**EchoStone（回响之石）** 是一款离线优先、本地加密的 Android 个人声学记忆库。它安静记录日常对话、课堂与通话，并将音频与转写文字保存在手机本地，帮你随时回听、检索、整理每日简报与灵感。

---

## 核心功能

- **静默录音守护**
  - 自动过滤环境静音与底噪，支持**蓝牙麦克风优先**、**外放媒体自动避让**（戴耳机豁免）与**其他应用占麦退避**。
  - 支持**隐私基站区 / 隐私 Wi-Fi 自动静音**，以及按**每周课表**自动切换至 32 kbps 课堂清晰模式。
  - 支持系统通话与常见网络通话自动接管（配合 LSPosed 模块自动同步已勾选的通话应用）。
- **可控的存储与抹除**
  - **24 小时静默记录**：本地加密滚动保存 30 天。
  - **仅内存 30 分钟回溯**：不自动写入硬盘，仅在你需要时手动保存最近 30 分钟。
  - **一键抹除最近 15 分钟**：立即永久清除近 15 分钟的音频、收藏、文本与内存缓冲。
- **全本地离线 AI**
  - **语音转写与情绪识别（SenseVoice）**：本地离线转文字，支持按说话人与情绪标签检索。
  - **声纹管理与路人脱敏（CAM++）**：长按对话气泡即可登记声纹或设为「我」，支持仅转写已登记声音与夜间抹除未登记路人原声。
  - **语义搜音与「问回响」（BGE + Qwen 3B）**：支持自然语言检索记忆并基于原声片段本地问答。
  - **每日简报与健康趋势**：夜间充电熄屏时自动提炼摘要与待办（支持写入本地系统日历或同步至本机 Obsidian 文件夹），并统计高噪声暴露与夜间鼾声/咳嗽等趋势（仅供参考，不作医疗诊断）。
  - **课堂实时笔记**：实时生成断句字幕，课后支持流式提纲与课后自测生成，独立加密保存并支持导出 Markdown。
  - **灵感唤醒词**：后台说出预设或自定义短语，自动标记「灵感」并收藏。
- **声音地图与应急求助（SOS）**
  - **声音地图**：按时间范围与地点回溯录音足迹（隐身模式开启时自动暂停位置记录）。
  - **SOS 应急导出**：开启 120 秒内存缓冲后，可通过电源键五连按（需 Xposed）快速留存现场录音并经系统分享面板主动发出。

---

## 使用方式

1. **安装与权限**
   - 普通安装即可体验环境录音、本地转写、课堂笔记、声纹检索与加密存储。
   - 如需**开机自启、双路通话录制、隐藏自身麦克风绿点、电源键五连按 SOS 及网络通话接入**：可在引导页或「设置」导出 `EchoStone-magisk-*.zip`，通过 **Magisk / KernelSU / APatch** 刷入并重启，并在 **LSPosed** 中启用本模块、勾选「系统框架」「系统界面」及需要接入的通话应用。
2. **初次配置**
   - 按引导流程授予麦克风、通知与电池优化豁免（MIUI / HyperOS 建议同时开启自启动并关闭后台省电限制）。
   - 选择「24 小时静默记录」或「仅内存 30 分钟回溯」。
3. **下载离线模型**
   - 前往 **设置 → AI 模型与同步** 按需下载转写、声纹、语义、简报与健康模型（默认仅在 Wi-Fi 下下载，校验通过后隔离存储）。
4. **日常使用**
   - **回响**：查看时间线、播放波形、关键词与语义检索、点选片段长按气泡登记声纹。
   - **洞察**：浏览每日简报、待办同步、课堂实时笔记与声学健康趋势。
   - **设置**：管理录音守护、场景规则、安全门禁、声纹与模型策略。

---

## 隐私与安全设计

- **数据不出本机**：录音与转写默认全部运行并加密保存在手机私有目录（SQLCipher 数据库 + AES-GCM 加密音频分片），无账号体系，不向第三方上传语音。
- **可选冷归档端到端加密**：支持将满 30 天档案加密备份至你自己的 S3 / WebDAV；采用 24 个英文恢复词（X25519 + ChaCha20-Poly1305）端到端加密，仅在充电、熄屏且连接 Wi-Fi 时自动上传。
- **应用锁、伪装与胁迫销毁**：
  - 切回后台自动上锁（生物识别 / 数字口令），界面默认防截屏（`FLAG_SECURE`）。
  - 支持将桌面图标与入口伪装成真实可用的「**备忘录**」（长按备忘录右下角「+」返回主应用）。
  - 在锁屏输入设定的「**胁迫口令**」将立即停止录音、销毁本机密钥、加密数据库及缓存，并直接切入空白备忘录。
- **电源与温控保护**：所有 AI 推理与归档均受电量、内存与温度门控保护，避免过热或异常耗电。
