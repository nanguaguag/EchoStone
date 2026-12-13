# V3 验收记录与设备检查

本轮仅执行主机校验。测试身份固定为 EchoDebug（`com.melonhu.echodebug`）。
未连接设备，未安装软件，未启动录音服务。浸泡机不用于以下功能测试。

## 主机

使用 JDK 21。逐单构建命令、计时、单测数量和包体积见 [PROGRESS.md](PROGRESS.md)。
在根目录运行以下命令：

```bash
bash -n scripts/verify_v3_device.sh
bash scripts/verify_v3_device.sh
```

默认路径不调用 ADB。脚本检查 `gradle.properties` 中的 EchoDebug 身份，审计两份本地分包 APK，
并验证 PC 端 `scripts/read_cold_archive.mjs --public` 派生向量。检查项包括包名、签名、三进程边界、
非导出控制面和推理服务、零内置模型文件、每包严格小于 `20,000,000` 字节、16KB ZIP 对齐、
全部 8 个 ELF `LOAD` 为 `0x4000`、以及 `dexdump` 同时保留 `SystemServerHook` 与 `VoipAudioHook` 的
`beforeHookedMethod` / `afterHookedMethod` 回调。

PC 恢复使用项目的 `EVCOLD01` 读取器（向标准输入提供 24 词及可选第二行口令，避免密码进入命令参数/历史）：

```bash
set -o pipefail
node scripts/read_cold_archive.mjs "$archive" "$uuid" <&3 | shasum -a 256
```

## 独立测试机 · `PENDING_DEVICE` / `PENDING_PRIV_DEVICE`

仅对已授权、已安装 EchoDebug 的独立测试机，可使用以下只读命令检查静止或运行快照（严禁在浸泡机运行）：

```bash
bash scripts/verify_v3_device.sh --inspect-idle "$serial"
bash scripts/verify_v3_device.sh --inspect-device "$serial"
```

| 场景 | 状态 | 独立设备通过条件 |
| --- | --- | --- |
| 数据迁移与隐私 | `PENDING_DEVICE` | 合成旧库升级至 `v10`（含 `bruxism`、`digest_action_items`、`communication_coach_metrics`、`classroom_notes`），删除来源级联清理；检查测试包私有目录与 UID 日志无明文音频/密钥/凭据/转写泄露。 |
| 冷备与 Range 点播 | `PENDING_DEVICE` | 一次性 S3/WebDAV 测试桶验证断网保留热数据、上传校验后回收、HTTP 206 范围播放、篡改拒播与生物识别托管 (`ColdKeyCustody`)。 |
| 物理防护与时间戳 | `PENDING_DEVICE` | 验证 `androidx.biometric` + PIN 应用锁（不打断 SAF 选文件）、`LauncherDisguiseAlias` 图标切换、胁迫口令全量清除并进入空白页、在线/离线 RFC 3161 TSA 验签与导出。 |
| 蓝牙、场景与实时 KWS | `PENDING_DEVICE` | 专用录音机验证 BT SCO/BLE 路由及断连回退、隐私 Wi-Fi 静音、场景热更新不丢失 RAM 回溯、实时 KWS 唤醒打标 `💡灵感` 与近 15 分钟粉碎重置。 |
| 夜间 AI 与 3B LLM | `PENDING_DEVICE` | 8GB+ 设备外置校验模型验证 `CAM++`、`CED`、`BGE`、`Qwen2.5-3B` 峰值 PSS（无 LMK）、充电熄屏 Wi-Fi 门控、亮屏/拔电中止、缓存模型复用、沟通教练与前台课堂字幕/提纲生成。 |
| 混合检索与 M3 UI | `PENDING_DEVICE` | 1 万条 SQLCipher 混合检索 P95 `< 150 ms`（含前台 `embedQuery`）、真声纹头像气泡、波形拖动、冲突雷达、持久化待办 `.md`/`.ics` 导出、`>85 dB` 噪声剂量计与 MIUI 保活体检。 |
| 特权集成与 VoIP | `PENDING_PRIV_DEVICE` | 独立特权机验证 `SystemServerHook` 心跳、蜂窝 `InCallService`、白名单 `VoipAudioHook` + `IVoipStreamSink` UID 校验管道与 `VOIP_BYPASS` 仲裁。 |
