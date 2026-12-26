# Spec 2（#476）集成验收 #534 最终报告

- 验收日期：2026-12-25 ~ 2026-12-26
- 集成分支：`codex/s476`（含 B01–B39、C01 #559、#560–#565、第 89 条多食堂翻牌范围与分层权重、囤货转用餐防二次扣减与撤销保评价、Room 58→59 迁移及官网目录修复）
- 设备：USB 备用机 `66J0218B29010907`（HUAWEI HMA-AL00，Android 10，1080×2244 @480dpi，包名 `cn.choconote.jinchi.debug`，versionName `1.0.12` / versionCode `14`）
- 最终门禁 APK：`app/build/outputs/apk/debug/app-debug.apk`（`87,921,905` 字节，SHA-256 `45faf41fe4539451a4a1f61a9ba82ffdc96fa6ca2f2ac5487c3ffcae82dcb411`）
- 数据声明：**本目录所有真机截图与备份文件均使用 100% 合成数据，零真实个人隐私或第三方真实平台通知样本**。

---

## 一、全量构建与自动化门禁结果

1. **Android 全量门禁**（`.\scripts\gradle.ps1 verifyCampus :release-tools:test --rerun-tasks`，耗时 8m33s，61/61 executed）：
   - `:app:testDebugUnitTest`：`unique=3494`，`first-pass=3487`，`retry-pass=2`，`failed=0`，`skipped=5`（含新增 `MultiCanteenDeckScopeTest` 4 例及 `PantryConsumeGroupTest` / `Migration57To58Test` / `RulePackImportUiTest` / `PantryEndToEndUiTest` / `MealReviewScreenUiTest` / `MultiSourceImportUiTest` 全绿）。
   - `:release-tools:test`：`28 / 28` 通过，0 失败。
   - `:app:lintDebug`：通过，0 Error。
   - `:app:assembleDebug`：通过，产出 SHA-256 `45faf41fe4539451a4a1f61a9ba82ffdc96fa6ca2f2ac5487c3ffcae82dcb411`。
2. **服务端（`campus_service`）**：
   - `python -m unittest discover -s . -v`：`70 / 70` 通过（覆盖投稿校验、隐私隔离、仅单品推荐不冒充整店推荐、停用联系复核、多来源聚合与旧版本兼容）。
3. **官网与审核台（`design/site-433`）**：
   - `build.py` 成功；6 套 Playwright 校验全绿：`check.py`（22 项响应式与减动效）、`guide/check.py`（240 项）、`download/check.py`、`catalog/check.py`（修复 `work.items` / `work.recommendations` 推荐菜渲染后 `13 / 13`）、`admin/check.py`（`14 / 14`）、`privacy/check.py`（24 布局 + 同源 + 空存储）。
4. **「食单」文案统一核对（#562 / #563）**：
   - `app/src/main/`、`design/site-433/`（排除历史 changelog）、`campus_service/`（排除测试）中当前用户可见文案已无残留「同校清单 / 我的清单」，全部统一为「食单 / 我的食单」。

---

## 二、USB 备用机真机全矩阵验收记录

> 说明：`01`–`20` 采集于 `10647fe1`（APK `f18d3573`），`21`–`74` 采集于同分支备份/首启/囤货修复轮次（APK `376a8acd`），`75`–`86b` 采集于集成多食堂权重与 UI 修复后的候选/终版 APK（`98202b40` / 终版 `45faf41f`，`82`–`82b` 在终版 `45faf41f` 上复验修复档口商家误入食堂范围问题）。

| 验收维度 | 实测操作与验证点 | 结果 | 现场证据 |
| --- | --- | --- | --- |
| 首次配置与 AI 授权 | 清空数据首启欢迎页 → 场景/校区/餐次/AI 授权分步引导 → 跳过通知权限 → 首建商家与记餐 → 升级保留数据 | 通过 | `45-first-run.png`～`62-upgraded-meal-retained.png` |
| 翻牌与推荐理由 | 首页翻牌 `TestStall`，展开推荐理由 | 通过 | `01-deck.png` |
| 多食堂翻牌范围、权重与分餐默认（第 89 条） | 首页本餐条件展开「食堂范围」：仅展示食堂场所（`SanFan / 广工三饭 / 广工二饭`，不混入档口商家）；多选 `广工三饭 + 广工二饭` 面板不折叠；点「设为早餐默认」弹出保存提示并切换「已设为早餐默认」；单测证实 10 档口食堂与 1 档口食堂 50/50 分层均衡 | 通过（终版复验） | `82-multi-canteen-panel.png`、`82b-multi-canteen-default-saved.png`、`MultiCanteenDeckScopeTest` |
| 食堂—档口—商家—单品全链路（#559 / #560） | 建食堂 `SanFan` → 建二楼档口 `TaiDaoDan`（自动关联商家）→ 建单品 `PadKrapow` ¥12 → 食堂汇总可见；食堂独立记餐（不选商家/菜品）成功；无菜单商家（`阿姨厨房`）正常展示并可记餐 | 通过 | `05-places.png`～`20-canteen-after-record.png` |
| 单品规格、参考价历史与单品/整餐评价分离（#561 / #564） | 打开 `泰岛蛋 → 泰式打抛饭`：展示两种规格（标准份 ¥12 / 加溏心蛋 ¥14）、参考价历史（¥11→¥12）、实付 ¥14、单品短评「好评 · 打抛肉咸香下饭，溏心蛋火候刚好」与「用作推荐理由」入口；整餐评价「一般 · 午高峰排队略久」完全隔离不混入单品区 | 通过 | `02-merchant-detail.png`、`03-menu-item.png`、`86-item-detail-top.png`、`86b-item-review-isolation.png` |
| 跨日跟团与多点配送（B18 / B19 / B29 / B30） | 开团「我跟的」展示 `阿姨厨房`（12/26 22:00 截单 → 12/27 08:00 早餐）；详情展示实选取餐点 `广工三饭`、本场变动「改点 · 雨天改为三饭门口遮雨棚下」、配送进展「已到 华工二饭（他校不误标本人已到）」与「出发 广工三饭」 | 通过 | `27-groupbuy-calendar.png`、`28-groupbuy-calendar-list.png`、`83-crossday-groupbuy-card.png`、`84-multipoint-delivery-detail.png` |
| 外卖待办（美团 / 淘宝闪购，B32–B34） | 首页展开外卖待办：`美团` 待取餐（`某某轻食`、未确认归属含「本人这餐 / 他人的 / 饮料」切换、`阿梅煲仔饭` 已确认本人餐次）与 `淘宝闪购`（`鲜果茶铺` 饮品待取）均正常展示（合成样本） | 通过（合成样本） | `79-today-takeout-todos.png`、`79b-takeout-taobao-and-receipt.png` |
| 订单部分收货与撤销（B24 / B25） | `某某面包房` 3 黑芝麻贝果 + 2 原味可颂：先测全收后「已收货 · 撤销」回退运输中；再测「记收货」实收 2 贝果 + 2 可颂，订单显示「黑芝麻贝果 ×3 · 已收 2」「原味可颂 ×2 · 已收 2」并保留「补收货」与「已收货 · 撤销」；一键入库落库一致 | 通过 | `80-partial-receipt-dialog.png`、`81-partial-receipt-done.png` |
| 囤货连减转用餐不二次扣减 + 撤销库存保留用餐与评价（B23） | 食品柜扣减现货 → 转记用餐记录（不重复扣减库存、不把库存消耗重复记为现金实付）→ 编辑记录点击「撤销库存扣减，保留用餐记录」→ 提示「已恢复库存并解除关联，用餐记录和评价已保留」 | 通过 | `29-pantry.png`～`38-meal-item-detail-undo.png`、`63-newapk-pantry.png`～`74-newapk-undo-consumption-result.png` |
| 商家联系方式仅文字、清除旧二维码（ADR-0032） | 导入含旧 `qrBase64` 的 `阿姨厨房` 联系人后查看详情：显示「不支持联系人二维码」、保留 `ayi_kitchen_demo` / `13800000001` / `加微信备注大学城三饭取餐`，无任何二维码图或入口 | 通过 | `85-contact-text-only-no-qr.png`、`backup-contact-qr-legacy.json` |
| 备份增量合并、清空恢复回滚与旧版升级（B39 / ADR-0030） | 个人全量备份独立成页、显示最近成功时间；增量合并保留本地编辑并跳过重复项；清空恢复自动生成 `rollback-*.json` 本地回滚快照；导出纯文本 JSON / `.zip` 内 `backup.json` 为明文不加密结构化 JSON，不含 AI 密钥或设备权限 | 通过 | `21-backup-entry.png`～`25-v1-backup-upgrade.png`、`76-incremental-merge-seed.png`、`campus-eats-spec2-1226.zip` |
| 文件版本升级守卫与食单预览取消不写入（B15） | 导入 `schemaVersion=99` 未来格式文件弹窗「暂不支持此规则包格式，请更新今吃后重试」不改库；导入合法食单模板文件弹窗用途确认后点「取消」零写入；App 内统一「食单」文案 | 通过 | `75-profile-shidan-copy.png`、`77-file-upgrade-guard.png`、`78-template-preview-cancel.png` |
| 去本地 OCR 与 AI 关闭手动可用（ADR-0028） | 记餐页在 AI 图片识别关闭时提示「AI 图片识别已关闭，可在 AI 设置中开启」，手动录入与保存完全可用 | 通过 | `18-canteen-meal-editor.png` |

---

## 三、移除本地 OCR 与包体基线对比

- **依赖核查**：`gradle/libs.versions.toml`、`app/build.gradle.kts` 及 `app/src/main/` 已无任何 ML Kit / Tesseract 本地 OCR 依赖；识图统一走用户授权的视觉模型，未开启时保留提示词复制与手动录入。
- **发布包体对比（arm64-v8a release APK）**：
  - 移除本地 OCR 前基线（`v1.0.10`，见 `docs/qa/v1.0.10-release-verification.md`）：**`25,541,124` 字节**（约 24.36 MB）。
  - 移除本地 OCR 后基线（`v1.0.12`，`release-447/app/build/outputs/apk/release/app-release.apk`）：**`11,420,956` 字节**（约 10.89 MB），缩减 **`14,120,168` 字节（-55.28%）**。
  - 当前 `codex/s476` 终版 debug APK 为 `87,921,905` 字节（较昨日 `10647fe1` 的 `97,010,260` 字节减少约 9.1 MB）；本会话未加载本机正式签名 keystore 环境变量，待合入 `master` 发版签名打包时补充同提交 release 精确字节数。

---

## 四、App / 官网 / 服务端兼容、隐私与交付物（供 #494 与 #477）

1. **隐私与兼容口径**：
   - 结构化个人备份（纯 JSON）明文不加密、含文字联系方式与结构化个人资料，不含 AI API 密钥、设备权限或本机图片；Android 端沿用 B39 契约保留 `watchSources` 供 Android 换机恢复，食单模板严格剥离全部私字段、备注、评价、库存与群绑定。
   - 公开食单目录概览不暴露联系方式与群消息建议；停用联系方式在交付阶段二次过滤；仅推荐单品不增加整店推荐人数。
2. **交付样例**：
   - 脱敏真机截图全集：`docs/qa/spec2/01-deck.png`～`86b-item-review-isolation.png`（覆盖空态、多食堂、多取餐点、多单外卖、部分收货、连减撤销、异常文件升级拒绝、回滚快照）。
   - 合成备份/旧数据样例：`docs/qa/spec2/jinchi-s475-device-seed.json`、`docs/qa/spec2/backup-contact-qr-legacy.json`、`docs/qa/spec2/campus-eats-spec2-1226.zip`。
3. **已知限制与留待后续阶段事项**：
   - **视觉留待 #477**：档口编辑页滚动后顶部内容会穿入透明状态栏下方（`10b-stall-editor-filled.png`）；320dp 窄屏下开团速览双卡及筛选 chips 末项略挤（沿用 #493 A16 观察项）。
   - **平台真机环境边界**：美团/淘宝闪购外卖待办、微信多点配送通知与线上食单目录追更本轮在备用机以合成样本 + 单元/Robolectric + 服务端 70 测覆盖；真实第三方通知格式与线上目录联调需在真实通知流/线上服务环境补充记录，本报告不将合成样本计作真实平台通知实测。
   - **历史旧记录归属（Q124）**：缺少可靠商家/档口归属的旧用餐记录保持原文本快照可读，不自动猜测或补造单品关联与金额。
   - **Room Schema**：`codex/s476` 当前位于 v59（`app/schemas/.../59.json`），合回 `master` 前需确认主干无并发 schema 版本冲突。
