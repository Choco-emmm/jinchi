# 参与贡献 (Contributing)

感谢你对 **今吃 (Jinchi)** 的关注！无论是报告问题、改进文档、完善测试还是提交功能 PR，都非常欢迎。

## 开始之前先看这些文档

为了减少返工与术语分歧，建议动手前先快速浏览：

- [README.md](README.md) — 产品定位、隐私边界与仓库模块总览
- [GLOSSARY.md](GLOSSARY.md) — 领域统一词汇表（代码命名、界面文案与测试命名请保持一致）
- [docs/architecture.md](docs/architecture.md) — 包结构、`AppContainer` 依赖注入接缝与导航路由
- [CODING_STANDARDS.md](CODING_STANDARDS.md) — 代码审查标准与架构护栏
- [docs/adr/](docs/adr/) — 重大架构与产品边界决策记录

## 设计与隐私硬边界

提交代码或方案前，请确认不违背以下核心约束：

1. **本地优先与离线可用**：不强制登录即可使用全部核心功能；除用户显式触发/授权的 BYOK AI 请求、应用内更新检查（可关闭）与可选的同校清单目录接口外，不得引入后台外发或遥测上报。
2. **不做违规抓取与代操作**：不做外卖/团购平台爬虫、不自动抢单、不代发微信消息或自动下单。
3. **密钥与隐私隔离**：BYOK API Key 仅存放在 `SecretStore`（生产环境为 Android Keystore），绝不进入 Room、DataStore、个人备份或日志；通知捕获保持严格只读（不调用 `cancelNotification`）。
4. **图片识别策略（ADR-0028）**：图片内容识别仅由用户明确配置并授权的视觉模型完成，不引入本地 OCR 依赖，失败时不静默切换模型。
5. **可确定性测试**：所有 Android 系统与外部 I/O 副作用都应通过 `AppContainer` 端口接缝注入，并在 `app/src/test/java/com/campuseats/testutil/` 提供对应假实现。

## 本地开发与验证

### 环境要求

- **JDK 17**（Gradle 8.13）
- **Android SDK**（`compileSdk = 35`、`targetSdk = 35`、`minSdk = 29`）
- **Python 3.10+**（仅改动 `campus_service/` 或 `design/site-433/` 时需要）

### 常用校验命令

Windows（PowerShell）：

```powershell
# 全量验证（App 单测 + release-tools 单测 + Lint + Debug APK）
.\scripts\gradle.ps1

# 单类快速回归
.\scripts\gradle.ps1 testDebugUnitTest --tests "com.campuseats.ui.MealCaptureUiTest"

# 同校清单后端测试
python -B -m unittest discover -s campus_service -v
```

Linux / macOS：

```bash
./gradlew verifyCampus --console=plain
python3 -B -m unittest discover -s campus_service -v
```

更多 Windows CLI、ADB 调试、Robolectric / Compose 测试技巧见 [docs/agents/android-dev.md](docs/agents/android-dev.md) 与 [docs/agents/android-testing.md](docs/agents/android-testing.md)。

### 官网与同校清单改动

- 修改 `design/site-433/` 时，请先阅读 [design/site-433/README.md](design/site-433/README.md)，运行 `python build.py` 重新组装 `index.html`，并跑通对应 `check.py` 及 `:release-tools:test`。
- 修改 `campus_service/` 时，请先阅读 [campus_service/README.md](campus_service/README.md)，确保只依赖 Python 标准库并通过全套 `unittest`。

## 提交 PR 流程

1. 较大功能或架构改动建议先开 Issue 讨论，确认方向与边界后再编码。
2. 从最新的 `master` 切出短期分支，保持改动聚焦、提交记录清晰。
3. 新功能与缺陷修复尽量附带可复现的单元测试或 Compose UI 测试；若改动 Room Schema，请一并提交导出的 `app/schemas/` JSON 与迁移测试。
4. 运行对应校验命令确认全部通过，检查 `git diff` 确认无个人密钥、私有设备地址或未脱敏样本数据，再按 PR 模板发起 Pull Request。
