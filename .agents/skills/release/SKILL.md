---
name: release
description: >-
  EchoStone（回响之石）标准化版本发布流程。用于升级版本号与 Magisk 模块清单、生成规范化的 GitHub Release Notes
  （含 What's Changed、Full Changelog、New Contributors 与 Contributors 列表）、更新发布索引与交接文档、
  执行 C++20/Gradle/Xposed/APK 二进制安全门禁，以及提交 Release commit、打附注 Tag 并推送触发 GitHub Actions
  正式签名与 Release 发布。当用户要求「发布新版本」「发版」「打 tag」或「准备 release」时激活。
---

# EchoStone（回响之石）标准化版本发布指南

本 Skill 沉淀了 EchoStone 发布新版本（如 `v1.0.0`）所需的**修改文件清单、规范化 Release Notes 模板、多端质量门禁与 Git 发布操作**。

---

## 1. 发布前信息采集

执行以下只读命令，确认上一个版本 Tag、期间全部提交、合并的 PR 与贡献者：

```bash
# 1. 检查工作区干净程度与当前分支
git status -s && git branch --show-current

# 2. 找到上一个发布 Tag（首次发版时可能为空）
PREV_TAG=$(git describe --tags --abbrev=0 2>/dev/null || true)
echo "Previous tag: ${PREV_TAG:-<none>}"

# 3. 列出上一个 Tag 至今的所有提交与作者（首次发版则查看全量历史）
if [ -n "$PREV_TAG" ]; then
  git log "${PREV_TAG}..HEAD" --pretty=format:"%h | %an | %ae | %s"
  git log "${PREV_TAG}" --pretty=format:"%an <%ae>" | sort -u
else
  git log --pretty=format:"%h | %an | %ae | %s"
fi

# 4. 查询期间合并的 PR 及作者（用于标注 #PR 与 @github_login）
gh pr list --state merged --limit 30 --json number,title,author,mergedAt

# 5. 检查仓库正式签名 Secrets 是否已就绪
gh secret list
```

**识别规则**：
- **New Contributors**：仅统计在 `PREV_TAG..HEAD` 中有提交/合并 PR，但在 `PREV_TAG` 之前从未出现在仓库提交历史中的外部贡献者（排除 `github-actions[bot]` 等机器人）。若无首次贡献者或为首个正式版，则省略 `New Contributors` 小节（避免空章节）。
- **Contributors**：列出本版本参与代码/PR 贡献的真人 GitHub 账号（如 `@nanguaguag`），可附简要贡献方向。

---

## 2. 需要修改的文件清单

每次发版（设目标版本为 `X.Y.Z`，`versionCode` 为上个版本 `+1`，Tag 为 `vX.Y.Z`）需更新以下文件：

1. **`app/build.gradle.kts`**
   - 更新 `versionCode`（单调递增，例如 `4` → `5`）与 `versionName = "X.Y.Z"`（例如 `"1.0.0"`）。
2. **`magisk-module/module.prop`**
   - 更新 `version=vX.Y.Z` 与 `versionCode=<NEW_CODE>`，保持与 `app/build.gradle.kts` 完全一致。
3. **`scripts/verify_v4_device.sh`**
   - 同步默认模块路径 `module=app/build/outputs/magisk/EchoVault-magisk-X.Y.Z.zip`。
4. **`docs/release-notes/vX.Y.Z.md`**（新建）
   - GitHub Actions `.github/workflows/tag-release.yml` 会优先读取 `refs/tags/vX.Y.Z:docs/release-notes/vX.Y.Z.md` 作为 GitHub Release 与可选 `Xposed-Modules-Repo` 的发布正文。
   - 必须严格遵循下方「第 3 节：规范化 Release Notes 模板」。
5. **`docs/release-notes/README.md`**
   - 在版本列表最顶部新增一行 `- [vX.Y.Z](vX.Y.Z.md)：<一句话亮点摘要>`。
6. **知识库与状态文档**
   - 更新 `docs/PROGRESS.md`（新增版本发布条目、验证门禁结果与 Tag 记录）。
   - 如涉及基线版本说明，同步检查 `docs/ARCHITECTURE.md` 顶部状态说明。

---

## 3. 规范化 Release Notes 模板（`docs/release-notes/vX.Y.Z.md`）

按以下结构撰写，合并同类提交、突出用户可感知价值、关联 PR 与 Issue 编号：

```markdown
相比 v<PREV>，本版带来了 <一句话核心亮点概述>。
<!-- 若为首个正式版 v1.0.0，可写：EchoStone（回响之石）首个正式版本发布，带来... -->

## What's Changed

### 🚀 新功能
- **<功能模块>**：<用户可感知的清晰描述>（by @<author> in #<pr> / #<issue>）
- ...

### 🐛 Bug 修复
- **<修复模块>**：<问题描述与修复效果>（Fixes #<issue> / by @<author> in #<pr>）
- ...

### ⚡ 性能优化
- **<优化模块>**：<优化内容与体验提升>（Refs #<discussion_or_issue>）
- ...

### 📝 文档与工程
- <CI/签名/文档等非业务改动，若无则省略本小节>

## 🎉 New Contributors
<!-- 仅在存在首次贡献者时保留本小节，否则整节省略 -->
- @<login> made their first contribution in #<pr>

## 👥 Contributors
感谢以下贡献者对本版本的付出：
- @nanguaguag

**Full Changelog**: https://github.com/nanguaguag/EchoStone/compare/v<PREV>...v<X.Y.Z>
<!-- 若为首个正式版无前置 Tag，改为：
**Full Changelog**: https://github.com/nanguaguag/EchoStone/commits/v<X.Y.Z>
-->
```

---

## 4. 发布前质量门禁（强制执行）

在创建 Release commit 和 Tag 之前，必须全部通过：

```bash
# 1. Magisk POSIX sh 语法检查
for f in magisk-module/*.sh; do sh -n "$f"; done

# 2. C++20 Host DSP 测试（含 libopus / libfvad）
cmake -S native-audio-engine -B build-host -G Ninja
cmake --build build-host
ctest --test-dir build-host --output-on-failure --verbose

# 3. Xposed 运行时依赖纯净度 + JVM 单元测试 + Lint + 生产版 Magisk ZIP 二进制审计
bash scripts/verify_v4_device.sh

# 4. 生产版 Release 变体构建与 16KB / Xposed / 签名审计（可选验证 Release R8 产物）
./gradlew -PechoInstallId=com.melonhu.echovault -PechoMagiskVariant=release -PechoMagiskAbi=arm64-v8a :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module app/build/outputs/magisk/EchoVault-magisk-X.Y.Z.zip --abi arm64-v8a
```

> 若有任一编译错误、单元测试失败、Xposed 类路径污染、16KB 对齐异常或 APK 体积越限（`>= 30 MB`），**必须先修复再发版**，禁止带红打 Tag。

---

## 5. Git 提交、打附注 Tag 与推送触发 CI/CD

> 注意：执行 `git commit` 与 `git push` 必须获得用户明确授权。
> 推送 Tag 前请务必确认 GitHub 仓库 Secrets 已配置完整签名凭据：`SIGNING_KEYSTORE_BASE64`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`（可选 `XPOSED_REPO_TOKEN`）。

```bash
# 1. 核对所有待提交文件
git status -s

# 2. 提交发布 commit
git add app/build.gradle.kts magisk-module/module.prop scripts/verify_v4_device.sh \
  docs/release-notes/vX.Y.Z.md docs/release-notes/README.md docs/PROGRESS.md
git commit -m "chore(release): release vX.Y.Z"

# 3. 创建附注 Tag（与 .github/workflows/tag-release.yml 触发条件 v* 匹配）
git tag -a "vX.Y.Z" -m "Release vX.Y.Z"

# 4. 推送 main 分支与新 Tag（触发签名构建、二进制审计与 GitHub Release 自动发布）
git push origin main --follow-tags
```

---

## 6. 发布后确认

推送后可通过以下命令确认 GitHub Actions 发布流水线已正常拉起：

```bash
gh run list --workflow=tag-release.yml --limit 3
```

CI 流水线 `.github/workflows/tag-release.yml` 会自动完成：
1. `sh -n`、Host C++20 `ctest`、`:xposed-module` + `:app` 单元测试与 `lintDebug` 门禁。
2. 解码官方正式 Release Keystore，构建 `com.melonhu.echovault` 的 `arm64-v8a` / `x86_64` Release APK 与 `EchoStone-magisk-vX.Y.Z-arm64-v8a.zip`。
3. 运行 `scripts/verify_v2_apks.py --module ...` 对生产版 Magisk 模块及内嵌 APK 执行 16KB 对齐、Xposed 回调留存、签名与体积审计。
4. 自动读取 `docs/release-notes/vX.Y.Z.md` 创建 GitHub Release 并上传全部构建产物；若已配置 `XPOSED_REPO_TOKEN`，同步更新 `Xposed-Modules-Repo/com.melonhu.echovault` 的 `README.md`、`SUMMARY`、`SOURCE_URL`、`appIcon/ic_launcher.png` 元文件并推送 `<versionCode>-<versionName>` Release。
