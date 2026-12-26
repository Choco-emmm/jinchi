# 今吃 (Jinchi)

[![Android API 29+](https://img.shields.io/badge/Android-10%2B%20(API%2029%2B)-3DDC84)](app/version.properties)
[![Website](https://img.shields.io/badge/官网与下载-jinchi.choconote.cn-EA580C)](https://jinchi.choconote.cn/)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

**今吃**是一款面向大学城与个人日常场景的**本地优先 Android 选餐、限时团购追踪与囤货记餐助手**。它把「下一顿吃什么」「微信群校园团餐接龙」「线上烘焙 / 团购订单与囤货」「食堂与常驻外卖管理」以及「用餐复盘」收拢在一个离线可用的 App 里，并支持按需接入自己的 OpenAI 兼容模型（BYOK）增强通知解析、图片识别与选餐推荐，同时提供可选的「同校清单」目录分享。

> 仓库原名 `campus-eats`，现已更名为 `jinchi`。

## 界面预览

以下均为脱敏合成数据预览：

| 今日翻牌选餐 | 开团与跟团追踪 | 食品柜与临期囤货 | 商家库与分组筛选 |
| :---: | :---: | :---: | :---: |
| <img src="design/site-433/assets/today.webp" alt="今日翻牌选餐" width="200" /> | <img src="design/site-433/guide/shots/pickup.webp" alt="开团与跟团追踪" width="200" /> | <img src="design/site-433/guide/shots/pantry.webp" alt="食品柜与临期囤货" width="200" /> | <img src="design/site-433/guide/shots/shops.webp" alt="商家库与分组筛选" width="200" /> |

## 核心能力

- **今日行动与翻牌选餐（「今日」）**：
  - 首屏聚合此刻可订团餐、今日待办（待取餐 + 临期囤货 + 美团外卖待办）与餐次 / 七天选餐目标；
  - 内置 **80 张离线原创食物插画**，支持纯离线本地翻牌选店、单品详情与本餐备选（含无需建店的临时备选），也可按需唤起「AI 帮我选」底部面板。
- **微信群团购自动捕获与跟团（「开团」）**：
  - 通过本地 `NotificationListenerService` 监听已绑定的微信群 / 商家私聊通知，按纯本地规则解析开订、截单、取餐时刻与取餐点，**默认零 Token 消耗**；
  - 支持逐群收起、批量智能配置、对不规律来源单独开启 **AI 托管**，并持续沉淀**商家运行画像**（锁定预订窗口 + AI 推测规律）；
  - **校园团餐**走极轻「已跟团」闭环（选实选取餐点 + 一句速记 → 驱动待取餐与餐后记一餐）；**线上团购**支持完整订单、订单图回看、预计收货追踪与整单入库。
- **三温区食品柜与采购建议（「囤货」）**：管理常温 / 冷藏 / 冷冻现货批次，支持插画网格与紧凑列表双视图切换、连续扣减与整组撤销、保质期提醒、在途与待入库汇总及采购建议。
- **商家库、食堂到店与单品管理（「商家」）**：统一归档常驻外卖、校园团餐、线上团购、零售品牌与实体店（到店下细分食堂 / 普通餐厅 / 饮品店 / 通用实体店；食堂按概览、档口、推荐菜、记录分流），支持关注单品、批量添加与一键直达外部渠道。
- **本地规则解析与可选 AI 视觉识图**：离线支持粘贴文本、分享文案与本地规则抽取；图片内容识别仅由用户明确配置并授权的视觉模型完成（图片识别、文字解析、群消息识别与托管按用途独立开关，不内置本地 OCR、失败不静默切模型）。
- **带图全量备份与同校清单（「我的」）**：
  - 个人全量备份默认导出含回看图与商家运行画像的 `.zip` 归档（保留纯文本 JSON 选项），支持自动识别导入与清空恢复前的无损回滚快照，且 AI 模型配置不进入个人备份；
  - **同校清单**支持在官网或端内按学校/校区发现、预览后按所选商家子集确认交付联系方式、关注版本更新与向作者提交反馈，并内置面向清单作者的创作中心（亦保留纯离线文件导入导出）。

## 隐私与设计边界

**今吃做什么：**
- **个人数据完全本地优先**：用餐记录、商家库、开团订单、囤货批次、私人备注与个人备份全部保存在本机 Room 数据库与 DataStore 中，无遥测上报，**不登录即可完整使用核心功能**。
- **透明可控的可选 AI（BYOK）**：不填 API Key 也能正常使用；各项 AI 能力独立开关，开启前需显式授权，支持发送前本地脱敏与端内 7 天外发审计；API Key 仅保存在本机 Android Keystore，绝不写入个人备份。
- **边界清晰的可选同校清单服务**：同校清单在线目录（`campus_service/`）支持匿名浏览与去重导入计数，不上传个人商家库或用餐记录；仅清单作者投稿、管理修订与处理读者反馈时需邮箱验证码登录。

**今吃不做什么：**
- 不做平台爬虫、不自动抢单、不代发微信消息或自动下单。
- 当前仅支持 Android 10+（API 29+），暂无 iOS 版本。

## 快速上手（用户）

1. **下载安装**：前往 **[今吃官网下载页](https://jinchi.choconote.cn/)** 下载最新正式版 `arm64-v8a` APK（需 Android 10 及以上；端内「我的 → 版本与更新」支持检查更新与 SHA-256 校验安装）。[GitHub Releases](https://github.com/Choco-emmm/jinchi/releases) 仅作历史版本归档，更新可能滞后于官网。
2. **建立你的商家池**：在「商家」页手动添加常吃店铺，或通过「同校清单」按学校在线发现、预览并勾选要导入的商家；也可直接导入同学发来的清单 JSON 文件。
3. **开启团购通知捕获（可选）**：在「我的 → 通知捕获设置」授予通知使用权，从通知栏 / 最近群聊选择，或使用「批量添加」导入群列表绑定发团来源。
4. **配置 BYOK 模型（可选）**：如需使用 AI 视觉识图、对不规律发团群开启 AI 托管或体验「AI 帮我选」，在「我的 → AI 设置」填入自己的 OpenAI 兼容接口地址与 API Key，并按需开启对应能力开关。

> **旧内测版用户迁移提示**：早期内测版（包名 `com.campuseats`）与正式版（`cn.choconote.jinchi`）独立安装，迁移前请先阅读 [内测版迁移与回退说明](docs/first-install.md) 并保留原版带图个人 ZIP。

## 仓库结构

| 目录 | 说明 |
| --- | --- |
| `app/` | Android 客户端源码（Kotlin + Jetpack Compose M3 + Room + DataStore） |
| `release-tools/` | 清单生成器（`latest.json`）、下载页拼装与发布校验工具 |
| `campus_service/` | 同校清单轻量后端服务（Python 3.10+ 标准库，详见 [campus_service/README.md](campus_service/README.md)） |
| `design/site-433/` | 官网、同校清单目录、使用指南、更新日志与审核台静态源码（详见 [design/site-433/README.md](design/site-433/README.md)） |
| `docs/` | 架构说明、ADR 决策记录、发布指南与开发测试手册 |

## 从源码构建（开发者）

### 环境要求
- **JDK 17**（Gradle 8.13；Windows 上可通过 `scripts/gradle.ps1` 自动定位 JDK 17/21）
- **Android SDK**：`compileSdk = 35`、`targetSdk = 35`、`minSdk = 29`
- **Python 3.10+**（可选，用于运行 `campus_service/` 后端与官网拼装/回归脚本）

### 构建与验证命令

Windows（PowerShell）：

```powershell
# 全量验证（App 单测 + release-tools 单测 + Android Lint + Debug APK）
.\scripts\gradle.ps1

# 仅跑单个测试类
.\scripts\gradle.ps1 testDebugUnitTest --tests "com.campuseats.ui.MealCaptureUiTest"

# 仅打 Debug APK（可选传入同校清单服务根地址）
.\scripts\gradle.ps1 assembleDebug
# .\scripts\gradle.ps1 assembleDebug -PcampusListServiceUrl=https://your-host.example/v1

# 运行同校清单后端单元测试
python -B -m unittest discover -s campus_service -v
```

Linux / macOS：

```bash
./gradlew verifyCampus --console=plain
python3 -B -m unittest discover -s campus_service -v
```

### 技术栈概览
- **Android UI**：Kotlin + Jetpack Compose（Material 3），单 Activity + `NavHost`
- **持久化**：Room（SQLite + 导出的版本 Schema）+ Jetpack DataStore Preferences
- **AI 与解析**：纯 Kotlin 本地规则引擎 + 可选 OpenAI 兼容文本 / 视觉模型接口（BYOK）
- **同校清单服务**：Python 标准库 HTTP + SQLite（零第三方运行依赖）
- **测试**：JUnit 4 + Robolectric + Compose UI Testing（全部外部副作用经 `AppContainer` 注入确定性假实现）

## 文档导航

- [GLOSSARY.md](GLOSSARY.md) — 项目统一领域词汇表
- [docs/architecture.md](docs/architecture.md) — 包结构、依赖注入接缝与界面路由
- [docs/adr/](docs/adr/) — 架构决策记录（ADR-0001 起）
- [campus_service/README.md](campus_service/README.md) — 同校清单服务接口协议与本地运行说明
- [design/site-433/README.md](design/site-433/README.md) — 官网静态页组装与 Playwright 回归指南
- [docs/agents/android-dev.md](docs/agents/android-dev.md) — 构建、Windows CLI 与本地 ADB 调试指南
- [docs/agents/android-testing.md](docs/agents/android-testing.md) — 单元测试、Room 迁移与 Compose UI 测试指南
- [docs/release.md](docs/release.md) — 单源版本号、本机直传发布与静态分发说明
- [CHANGELOG.md](CHANGELOG.md) — 版本更新日志
- [CONTRIBUTING.md](CONTRIBUTING.md) — 参与贡献指南
- [SECURITY.md](SECURITY.md) — 隐私边界与安全问题反馈说明

## License

本项目基于 [MIT License](LICENSE) 开源。
