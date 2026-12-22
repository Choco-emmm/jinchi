# A16 真机全量验证与 A 版视觉验收

对应 [#493](https://github.com/Choco-emmm/jinchi/issues/493) 与父规格 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 01–13。在集成分支 `codex/s475` 提交 `26975e0d` 上取同一 debug 包做真机采集，未重新打包。

## 验收对象与环境

- 提交：`26975e0d`（Merge code review fixes (#475)）；全量 `verifyCampus`：单测 2802 unique / failed 0 / skipped 4，lintDebug 通过，assembleDebug 产出 APK。
- APK：`app/build/outputs/apk/debug/app-debug.apk`，SHA-256 `713758915d109f0432aec46f6adb86e5b20bb8df39f85a37afbe500603a31643`，包名 `cn.choconote.jinchi.debug`，versionName `1.0.7` / versionCode `9`。
- 设备：备用机 HUAWEI HMA-AL00，Android 10，物理 1080×2244 @480dpi（≈360dp 宽）。采集后已恢复字号 `font_scale 1.0`、屏幕 `wm size/density reset`、夜间模式关闭；未触碰主力机。
- 数据条件：`pm clear` 后经 App「备份恢复 → 导入全量备份 → 增量合并」导入 `seed-refreshed.json`（proof 目录，未改原始种子）。导入结果：新增商家 6、入口 3、分组 2、记录 3、计划 0、活动 4、订单 2；跳过 0、冲突 0。种子覆盖：可订中校园团餐 ×2、已截单已跟团 ×1、线上团购待核实 ×1；囤货 4（冷藏临期/冷冻正常/冷藏过期/已入库关联）；商家含团餐/外卖/线上团购、收藏 ×3、待探 ×1；分组 2、渠道 3、群规则 1、用餐记录 3。
- 证据目录：`s475-proof/device-a16-20261222/`（截图与 `ui-*.xml` 控件转储）。

## 13 组画面逐项对照

| # | A 版画面 | 浅色截图 | 深色截图 | 结果 | 对照依据与备注 |
| --- | --- | --- | --- | --- | --- |
| 01 | 今日默认（翻牌优先） | `01-today-light.png`、`01-today-deck-light.png` | `01-today-dark.png`、`01-today-deck-dark.png`、`01-today-deck-buttons-dark.png` | 通过 | 紧急待办窄条在上；翻牌卡有序号、空心心、点纹盘、名称与依据；按钮行 换一个 / AI 帮我选 / 就吃这个。深色下按钮行需上滑一小段入屏。对照 spec 画面 01、A04/A05。 |
| 02 | 今日单餐制（切餐/切餐保留） | `02-today-meal-light.png` | `02-today-meal-dark.png` | 通过（观察项） | 7 天日期行 + 早/午/晚/夜宵四餐段完整可见，夜宵不裁切。观察：面板内点选晚餐后按返回，首页餐次标签未随动；餐次持久化与确认语义以单测/Robolectric 为准。对照 spec 画面 04、A05。 |
| 03 | AI 帮我选底部面板 | `03-ai-panel-light.png` | `03-ai-panel-dark.png` | 通过 | 偏好入口、单次要求输入、离线提示、两张推荐卡、换一批 / 配置 AI 助手入口齐备；本地翻牌不发起模型请求。对照 spec 画面 02、A06。 |
| 04 | 开团列表与筛选 | `04-groupbuy-list-light.png` | `04-groupbuy-list-dark.png` | 通过 | 可订中 / 待核实 / 全部 / 历史分区；类型、餐段、标签筛选与搜索可达；卡片突出商家、时间、地点与主要动作。对照 spec 画面 03、A07。 |
| 05 | 开团详情（待核实/跟团动作） | `05-groupbuy-detail-light.png`、`05b-online-detail-light.png` | `05-groupbuy-detail-dark.png`、`05b-online-detail-dark.png` | 通过 | 可订中详情含场次、取餐点、发团群、跟团动作区；线上待核实详情含黄色核实横幅（确认无误 / 编辑补全）与已入库订单卡（瑞士卷 ¥68、麻薯 ¥36、实付 ¥104、已收货·撤销）。对照 spec 画面 03、A08。 |
| 06 | 食品柜（网格/列表） | `06-pantry-list-light.png`、`06-pantry-grid-light.png` | `06-pantry-list-dark.png`、`06-pantry-grid-dark.png` | 通过 | 网格双列与列表单行可互切；温区筛选、当前现货/历史批次、搜索、截图识别、入库与数量控件可见。观察：网格卡仅显示名称与插画，到期/数量细节在列表完整。对照 spec 画面 05、A09。 |
| 07 | 在途 / 订单整单入库入口 | `07-order-inflight-light.png` | `07-order-inflight-dark.png` | 通过（业务差异） | 已截单已跟团详情：实选取餐点、取餐速记、去记一餐 / 记入囤货 / 确认取餐可达。业务差异：种子无「已收货待入库」独立订单；整单入库、撤销与重复点击不重复写入由 Robolectric 487 证据覆盖。对照 spec 画面 06、A10。 |
| 08 | 商家列表 | `08-merchants-light.png` | `08-merchants-dark.png` | 通过 | 搜索、新建商家、形态 chips、排序与只看收藏、商家卡（形态/收藏/分组/渠道行）齐备。观察：筛选 chips 横向排列，窄屏末项部分出屏，属可横滑。对照 spec 画面 07、A11。 |
| 09 | 商家详情 / 编辑 | `09-merchant-detail-light.png` | `09-merchant-detail-dark.png` | 通过 | 选图、形态/收藏/分组徽章、别名、印象 chips、本期菜单、备注、正在开的团可见；右上铅笔为编辑入口。未保存编辑往返（取消不误写）由 Robolectric 489 `MerchantDraftPreserveRoundtripUiTest` 覆盖。对照 spec 画面 07、A12。 |
| 10 | 发现同校清单（发现 + 导入预览） | `10-lists-mine-light.png`、`10-lists-discovery-light.png` | `10-lists-mine-dark.png`、`10-lists-discovery-dark.png` | 真机部分通过 | 已导入空态正确；发现页因后端目录不可达显示网络错误横幅与搜索框，目录列表与导入预览无法真机演练，由 Robolectric 490 `discovery-*.png`、`preview-*.png` 覆盖。对照 spec 画面 08/09、A13。 |
| 11 | 清单管理与创作中心 | `11-lists-creator-light.png` | `11-lists-creator-dark.png` | 通过 | 作者账号入口、制作清单、本机草稿说明可见；访客未登录态，草稿保存不投稿/发布。对照 spec 画面 11、A15。 |
| 12 | 我的与设置 | `12-profile-light.png` | `12-profile-dark.png` | 通过 | 问候与吉祥物、统计 3 / ¥41.90 / 3、用餐复盘 / 饮食偏好 / 常用取餐点、我的清单两区入口齐备；提醒、模型、备份、隐私等设置在页内列表可达。对照 spec 画面 10、A14。 |
| 13 | 首次欢迎 / 引导 | `13-welcome-light.png`（首启捕获） | 未真机采集 | 替代佐证 | 首启欢迎仅在无数据时出现；设置内「重看新手引导」进入的是分步引导 MealGuide，不回放全屏欢迎。深色欢迎以 Robolectric 480 `welcome-dark-320.png`、`check-welcome-dark-320.png` 佐证；分步引导场景由 480 `scenes/meals` 与上一轮 `device-20261222` 02–06 覆盖。对照 spec 画面 12/13、A03。 |

## 补充验证覆盖

- **360dp 真机**：13 组浅深截图均在设备原生 1080×2244 @480dpi 采集，逐张目视无空白、无加载中、无深色不可读，核心入口（加号、底栏、返回、AI 按钮、筛选）可见或由 `ui-*.xml` 佐证。
- **320dp**：`wm size 960x1994` 真机采集 `narrow-home.png`（今日首页）。观察：开团速览双卡窄屏横向溢出，第二卡右侧被裁，其余入口完整；其余 320dp 页面由 Robolectric 320 证据（481/483/484/486/487/488/489/490 等目录）覆盖。
- **大字号**：`font_scale 1.3` 真机采集 `bigfont-home.png`、`bigfont-gb.png`；核心入口、按钮与卡片信息可读，速览双卡右缘略挤。1.5 倍字号页面由 Robolectric `DeckVisualProofTest` 等证据覆盖。
- **模块开关**：真机关闭「囤货与临期管理」后，底栏移除囤货页（`module-off-home.png`：今日 / 开团 / 商家 / 我的），恢复后五页回来；其余模块组合由单测/Robolectric 覆盖（`HomeHierarchyUiTest.disablingAllScenesKeepsPickupAndHomeSettingsButRemovesFeatureEntrances` 等）。
- **返回 / 取消 / 切餐**：抽查餐次面板切换（见 02 观察项）；筛选保留、取消不改库存、整单入库与重复点击不重复写入由对应 Robolectric 用例覆盖（`PantryEndToEndUiTest`、`OrderPantryImportUiTest`、`MerchantDraftPreserveRoundtripUiTest`）。
- **空数据 / 离线**：发现页网络错误横幅真机可见；翻牌无候选、空模块收起、离线 AI 失败回退由 Robolectric / `HomeHierarchyUiTest` 覆盖。

## 遗留与后续阶段事项

1. 同校清单发现目录与导入预览需在后端目录可达环境复验；本次真机不可达，相关页面状态仅由 Robolectric 佐证。
2. 种子缺口：无归档商家、无「已收货待入库」独立订单、无清单作者/草稿记录；对应页面状态未在真机覆盖。
3. 深色欢迎页真机未采集，替代依据见 13 行；分步引导本身未在本轮真机走查。
4. 观察项（不阻断）：320dp 速览双卡横向溢出；商家/开团筛选 chips 横滑末项窄屏出屏；深色翻牌按钮行需上滑入屏。建议第三阶段最终页面复审时一并复核窄屏排版。
5. 首页常驻「后台保活未完成」横幅为设备环境状态（通知捕获权限/自启未完成），不属于 A 版视觉问题。
