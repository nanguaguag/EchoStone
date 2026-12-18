# 发布说明

- [v1.0.1](v1.0.1.md)：新增「近 30 日数据统计与 52 周热力图」、「主题与外观（Monet/配色/洞察模块自定义）」与「隐藏守护通知」，修复灵感唤醒词中文拼音编码、通知删除近 15 分钟、内存回溯展示与首页滚动记忆。
- [v1.0.0](v1.0.0.md)：EchoStone（回响之石）首个正式版本发布，整合静默录音守护、加密时间线与混合语义搜索、离线 AI（SenseVoice / CAM++ / BGE / Qwen 3B / CED / KWS）、课堂实时笔记、声音地图、零知识冷归档、应用锁/伪装/胁迫销毁与 Magisk + LSPosed 特权架构。

Release 工作流 `.github/workflows/tag-release.yml` 按 Tag 从 `docs/release-notes/<版本号>.md` 读取发布正文，若无对应文件则回退到 Tag 附注消息。最新工程进度见 [PROGRESS.md](../PROGRESS.md)。
