# 今吃 (Jinchi / Campus Eats) Architecture Map

Gradle multi-module repository (`:app` Android client + `:release-tools` distribution generator/verifier), accompanied by the optional `campus_service/` Python standard-library catalog backend and `design/site-433/` static website. The Android app uses Kotlin + Jetpack Compose Material 3 + Room + DataStore (`minSdk = 29`, `targetSdk = 35`). See `docs/adr/` for architectural decisions and `GLOSSARY.md` for domain terms.

## Package layout (`app/src/main/java/com/campuseats/`)

| Package | Responsibility |
|---|---|
| `core/` | Manual DI container (`AppContainer.kt`), `Clock`, `Money`, `ChannelLauncher`, `PlatformBridge` |
| `storage/` | Domain models (`DomainModels`, `MealModels`, `GroupBuyModels`, `PriceCheckModels`) and repositories (`Merchant`, `MealRecord`, `GroupBuy`, `CaptureLead`, `PriceCheckPlan`, `CaptureAuditLog`, `UserPreferences`) |
| `storage/db/` | Room `CampusEatsDatabase` + entities + DAOs + `RoomConverters`; exported schemas live in `app/schemas/` |
| `storage/backup/` | Dual-mode JSON export/import (`BackupService`, `BackupDtos`, `BackupStore`, `AndroidBackupDocumentStore`) |
| `capture/` | Local text/rule extraction & authorized AI vision routing (`SmartCaptureRouter`, `BillParser`, `MealCaptureService`, `GroupBuyCaptureService`, `FavoritesImportService`, `GroupListImportService`, `MenuRecognitionService`, `ShareTextParser`, `MerchantShareImporter`, `L2AssistedParseService`, `MealPhotoStore`) |
| `parser/` | Pure-Kotlin L1 rules (`GroupBuyL1Parser`, `GroupBuyTimeParser`, `MerchantMatcher`, `MessageAggregator`, `SoftDeduplicator`, `Redactor`) + optional BYOK L2 (`OpenAiCompatibleL2Client`, `AndroidSecretStore`) |
| `recommend/` & `groupbuy/` | Flip-card recommendation engine (`RecommendationEngine`, `RecommendationService`) and urgent group-meal banner provider |
| `reminder/` | Price-check & group-buy `AlarmManager` schedulers, triggers, receivers, and `CalendarContract` fallback |
| `notify/` | `CampusEatsNotificationListenerService`, default-capture + source-blocklist `NotificationChannelPolicy`, `NotificationOrchestrator`, `NotificationGateway` |
| `ui/` | Root shell & routes (`CampusEatsApp.kt`), adaptive five-tab `home/HomeScreen.kt` + `home/ProfileTab.kt`, feature screens (`merchant/`, `eat/`, `meal/`, `groupbuy/`, `pricecheck/`, `capture/`, `share/`, `settings/`), shared `components/` & `theme/` |

## Injectable seams (`core/AppContainer.kt`)

All external side effects are injected through `AppContainer` constructor parameters and have deterministic doubles in `app/src/test/java/com/campuseats/testutil/`:
- `Clock` (`FakeClock`)
- `ExternalLaunchPort` (`FakeExternalLaunchPort`)
- `ReminderPort` / `GroupBuyReminderPort` / `CalendarPort` (`FakeReminderPort`, `FakeGroupBuyReminderPort`, `FakeCalendarPort`)
- `ExpiryAlarmPort` / `AdviceAlarmPort` (`FakeExpiryAlarmPort`, `FakeAdviceAlarmPort`)
- `NotificationGateway` (`FakeNotificationGateway`)
- `VisionOverrideStore` / `VisionProbeCache` (`FakeVisionOverrideStore`, `FakeVisionProbeCache`) — image recognition is strictly authorized AI vision only (ADR-0028; local OCR was removed)
- `SecretStore` / `L2Transport` / `L2ParserClient` (`FakeSecretStore`, `FakeL2Transport`, `FakeL2ParserClient`)
- `MealPhotoPort` / `BackupFileStore` / `AndroidBackupDocumentStore` / `LocalKeywordStore` (implemented by `UserPreferencesRepository`, in-memory double `InMemoryLocalKeywordStore`)

## UI routing & slots

- `ui/CampusEatsApp.kt` owns `AppRoutes` and the `NavHost`, passing `HomeScreenSlots` into `ui/home/HomeScreen.kt`.
- A single `NavHost` uses one shared back stack. The root registers home as the start destination. Four feature graphs own the remaining 28 of 29 destinations.
  - `ui/groupbuy/GroupBuyNavGraph.kt` (5)
  - `ui/merchant/MerchantNavGraph.kt` (7)
  - `ui/settings/SettingsNavGraph.kt` (10)
  - `ui/meal/MealAndPantryNavGraph.kt` (6)
- Registration interleaves segments from these files. Follow `registerDestinations` in the root for the actual order. `NavigationBaselineUiTest` checks it and the arguments against `NavigationBaseline.kt`.
- `ui/home/DefaultHomeSlots.kt` assembles default tab content with `ui/groupbuy/GroupBuyHomeSlots.kt`. Keep both in the app composition so filters and lead drafts survive navigation. The root retains external input handling, shared state, calendar permission, insets and messages, with a 1,200-line limit.
- Root navigation is `今日` / `开团` / `囤货` / `商家` / `我的` (`HomeTab` in `ui/home/HomeScreen.kt`; ADR-0026 修订 ADR-0017、ADR-0022). 用餐记录不再独占底部 Tab，经今日顶栏图标与我的页「用餐复盘」卡片双入口进入 `AppRoutes.MEAL_LEDGER`。The `商家` tab body is mounted through the `merchantManagementBody` slot and owned by `ui/merchant/MerchantManagementTab.kt` (filter state stays in the merchant feature package); the `MERCHANTS` sub-route reuses the same tab composable for entries reached from home / group-buy banners.
- Keep new feature state and route subgraphs extracted into their feature packages rather than growing `CampusEatsApp.kt`.
- 原「开团·囤货」页内两个页签分别移至底栏，按已有开团、囤货场景开关独立显示。任一模块开启时可在对应顶栏打开采购建议。今日、商家、我的始终保留。关闭当前业务页回今日，详情返回原页。普通切换按页名保存筛选和滚动位置。今日的查看全部、待核实、食品柜直达会清除对应目标页的旧筛选和位置，避免遮住指定内容。
- 开团页在「列表」「团餐日历」「团购日历」之间切换。三种视图共用一个选择状态。列表保留关键词、餐次与标签，两个日历分别保存选中日期和查看模式。浏览不改变首页翻牌目标，仅主动选择「为这顿」时回传餐次。
- 商家页先按供给形态筛选，实体店可进一步选择场所类型。多选期间保留筛选结果并收起筛选区。场所编辑页在有修改时拦截取消与系统返回，用户可继续编辑或放弃修改。
- Incoming `ACTION_SEND` / `ACTION_SEND_MULTIPLE` images 与顶栏常驻「+」、各 Tab 快捷识图统一交给 `capture/SmartCaptureRouter`（意图判定 + `ContextHint` 先验），再由它分派到 `capture/`（开团活动 / 用餐记录）、`order/` 或 `favorites/import`；UI 侧状态由 `ui/capture/SmartCaptureHost` 持有。`ui/share/ShareImportScreen.kt` 与 `ShareOrderPickScreen.kt` 仅作旧系统分享链路/测试直挂保留，生产不再直接绑定单一识别流程。
- `TodayActionHomeBody` fixes the 今日 action-home first-screen order: 单行异常 / 紧急状态条（仅在出现时占位）→ 此刻能跟的团（无团折叠为单行）→ 今日待办（待取餐 + 临期囤货合区，无事项整区隐藏）→ 下一顿吃什么（`ui/eat/WhatToEatSection` 宿主，预留规则按钮槽位）。Secondary sections stay on `surfaceContainer` without elevation; only the flip card uses `surface` + outline + elevation.
- Theme tokens live in `ui/theme/`: warm light scheme plus a warm roasted-coffee dark scheme following `isSystemInDarkTheme()` (`CampusEatsTheme(darkTheme = …)` pins it for tests). Prices, countdowns and counters use `TextStyle.tabularNumerals()`.

## Merchant contacts

商家详情通过 `AppContainer.merchantContactRepository` 独立读写 `merchant_contacts`。Room 43 → 44 为旧商家新增空联系人表，保留现有规则和绑定。商家联系方式不进入 `MerchantProfile`、商家备注或推荐上下文。复制号码和打开微信通过 `ExternalLaunchPort` 完成，不修改渠道、通知权限或发团来源。

选择联系人二维码时仅保存最长边 1024 像素、最大 256 KiB 的 JPEG，以 Base64 编码随联系人保存。个人备份的 JSON、ZIP 与回滚快照均保留这些资料，增量合并保留同一联系人在本机的修改。旧版同校模板不携带联系人。

## 同校清单目录

新手引导和商家页都进入 `CampusListsHost`。发现页匿名获取目录，搜索及校区筛选留在本机，选校结果保存在应用私有的 `catalog` 偏好中。`CampusListService.select` 只提交作品 ID、内容版本和所选公开条目 ID。升级后从「发现」继续时，先校验本机待办完整性，再核对同一版次并重新预览。

Room 44 → 45 新增空表 `catalog_imports`。目录导入通过 `AppContainer.commitCatalog` 在同一事务内保存增量变更和条目记录。每个作品与条目组合对应实际写入的本机商家、已采用版次和公开规则快照。跳过的条目不写入。已有商家和离线文件导入不自动推断目录出处。

## Room schema rule for parallel branches

Parallel feature branches must not pre-allocate competing final `CampusEatsDatabase` version numbers. When merging branches that both alter Room tables, the integrator assigns `version = max + 1` once on the integration branch and exports a single consolidated schema JSON under `app/schemas/com.campuseats.storage.db.CampusEatsDatabase/`.

## Historical design artifacts

- Anonymized device samples: `docs/samples/device-capture-samples.md`
- Approved home-screen HTML prototype: git branch `prototype/home-interaction` (`prototypes/home-interaction-prototype.html`)
- Feasibility research notes: git branches `research/wechat-capture-feasibility` and `research/meituan-taobao-deals-feasibility`
