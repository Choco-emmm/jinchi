# A09 食品柜与库存交互

对应 [#486](https://github.com/Choco-emmm/jinchi/issues/486) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 05 囤货、01 今日。囤货页重做双列插画网格与紧凑列表切换，批次卡片提供相邻加减控件；扣减后以非阻断短反馈给出撤回与记一笔，不遮挡连续操作。真实确认、批次快照、记餐草稿与商家跳转仍沿用既有业务契约，不引入模拟库存或假入口。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 扣减后阻断式「消耗结果」弹窗 | 改为非阻断浮条 `PantryConsumeResultBar`：扣减事务提交后短时显示，约 3.5 秒自动收起；保留「撤回」「记一笔」「关闭」。撤回仍按批次快照单次恢复 | PantryEndToEndUiTest.consume_toZero_persistsDepletion_andUndoRestoresSnapshot、homePantryQuantityRequiresConfirmationAndOffersUndoAndEdit、homeFlipPantryConsume_showsUndoAndLogDialog、merchantDetail_showsEmbeddedPantrySectionAndQuickAddEntry |
| 囤货批次单一列表 | 顶部「网格 / 列表」切换，双列插画网格与紧凑行互切，布局选择持久化到偏好；网格卡片合并语义内保留纯温区文本，来源行可点跳商家 | PantryEndToEndUiTest.previewCancelConfirmAndResetAcrossPantryLayouts、PantryVisualProofTest.pantryGrid_visualProof、pantryList_visualProof |
| 品名下方来源与到期信息 | 品名下显示温区 · 商家（无商家时显示私人来源）；临期 / 过期以状态 pill 加相对到期标签突出 | PantryEndToEndUiTest.homeCard_clickOpensPantryTabAndShowsBatch、merchantDetail_showsEmbeddedPantrySectionAndQuickAddEntry |
| 批次加减数量控件 | 相邻「− 数量 ＋」：减号仅在余量大于 0 时可用，归零后不可再点，避免连点误触下一项；加号打开既有现货编辑 | PantryEndToEndUiTest.consecutiveDecrement_depletesOnlyTargetAndLeavesNextBatchUntouched、homePantryQuantityRequiresConfirmationAndOffersUndoAndEdit |
| 温区查看 | 「全部温区 / 常温 / 冷藏 / 冷冻」筛选芯片，同时过滤现货与历史批次；各温区折叠状态沿用空间概览条 | PantryEndToEndUiTest 现货 / 历史批次切换、pantry_zone_* 标签 |
| 历史批次、搜索、补货、截图入库、常回购 | 全部保留。耗尽批次卡片显示「补货入库」「加入常回购」；搜索按品名、商家、别名或私人来源匹配；截图识别与手动入库表单沿用既有入口 | PantrySearchUiTest、PantryScreenshotImportUiTest、OrderPantryImportUiTest、TrackedPantryStapleUiTest、PantryRestockDialogUiTest |
| 首页食品柜紧凑行 | 插画 + 品名 + 来源 + 到期行，右侧相邻加减；扣减仍走既有明确确认对话框，加号打开现货编辑，不在行内伪造库存变化 | PantryEndToEndUiTest.homePantryQuantityRequiresConfirmationAndOffersUndoAndEdit、homeCard_clickOpensPantryTabAndShowsBatch |
| 今日首页食品卡同步 | 归零批次移出现货后不再出现在今日首页食品卡；首页行与囤货页共享同一仓储状态 | PantryEndToEndUiTest.depletedBatchDropsOutOfTodayHomeCardAfterConsume |
| 关闭囤货模块 | 关闭 PANTRY 场景后，底部囤货 Tab 与智能捕获里的囤货入口一并隐藏；重新开启后恢复 | CampusEatsUiTest.disabledScenesHideOnlyRelatedQuickAddEntriesAndCanReopen |

## 视觉与业务边界

`PantryVisualProofTest` 使用 Robolectric API 35 原生绘制，在 `app/build/reports/pantry` 输出 8 张证据图：网格 / 列表 × 浅色 / 深色 × 360dp / 320dp，即 `grid-`、`list-` 前缀的 `light-360`、`dark-360`、`light-320`、`dark-320`，并已复制到 `s475-proof/486/`。检查项包括双列插画、品名、温区与来源、临期 pill、相邻加减控件、耗尽批次的补货与常回购按钮，以及深色下文字与卡片对比度。

确认边界：囤货页内扣减为非阻断短反馈；首页翻牌与首页食品柜的扣减仍先经既有 `PantryEatConfirmDialog` 明确确认，不绕过确认直接改库存。撤回只恢复最近一次扣减的批次快照；跨批整组撤销留给后续阶段。记一笔沿用既有跨页草稿传参（商家、品名、参考价），商家详情内嵌现货区行为不变。

存放空间入口沿用 `SpaceInflightOverviewBar` 标题栏折角展开，未新增假入口；该概览条与在途、整单入库相关的对外签名保持稳定，供 #487 对接。主分类选中态沿用 Material `FilterChip` 选中底色，未叠加独立下划线，以免破坏芯片点击语义。
