# A04 今日首页与紧急待办

对应 [#481](https://github.com/Choco-emmm/jinchi/issues/481) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 01。首页仍使用 [ADR-0022](../adr/0022-home-priorities-and-meal-planning.md) 的餐次范围与履约规则。首次使用按默认模块顺序显示，之后继续读取本人保存的顺序、智能排序和翻牌置顶。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 可订团餐下方的今日待办 | 待取餐移到普通模块之前。点提醒进详情，已取餐沿用原完成操作。即使关闭场景、改选下一餐或已截团仍然可见 | HomeHierarchyUiTest.actionHome_placesTodosBeforeDecisionThenOverview、disablingAllScenesKeepsPickupAndHomeSettingsButRemovesFeatureEntrances、HomeBookableMealsUiTest.pendingPickup_campusEntryRendersWithoutOrderAndCompletesOnButtonClick |
| 截单、待核实、待收货 | 有事项时在选餐前显示。待核实直达开团相应分区，已收到货按订单处理 | CampusEatsUiTest.todayPendingShortcutOverridesPreviousGroupSelection、GroupBuyActivityDetailUiTest.homeReceiptOnlyCompletesOneOfTwoOrders |
| 可订团餐常驻日期和餐段 | 开团速览的餐次按钮打开底部面板。选具体餐次同步翻牌，全部只清除团餐条件。无活动时收起，筛选无匹配时可改选 | HomeBookableMealsUiTest.selectingCampusMealChangesDeckButDeckAndAllHaveIndependentScopes、HomeHierarchyUiTest.actionHome_hidesEmptyOverview |
| 展开全部再去管理 | 开团速览横滑看各场次，点卡片进详情，查看全部直达校园团餐可订中。线上团购保持独立开关及排序 | HomeBookableMealsUiTest.viewAllMealsOpensBookableCampusFilter、onlineGroupBuysHaveIndependentHorizontalCardsWithoutMealLabels |
| 临期清单 | 开启囤货且有现货时，食品柜只显示优先一件。点行或查看全部进囤货并清空旧筛选。减号先确认，扣减后可撤回或记餐。加号打开现货编辑，取消不改库存 | PantryEndToEndUiTest.homeCard_clickOpensPantryTabAndShowsBatch、homePantryQuantityRequiresConfirmationAndOffersUndoAndEdit |
| 翻牌无候选 | 保留添加商家等入口 | HomeHierarchyUiTest.whatToEat_emptyMerchantPoolShowsGuide |

## 视觉与业务边界

HomeHierarchyUiTest.lightToday 和 narrowToday 使用 Robolectric API 35 原生绘制。360 × 800 dp 浅色常规字号与 320 × 720 dp 深色 1.5 倍字号在 app/build/reports/today 输出首屏及滚至食品柜的截图。测试数据含一场待取餐、两场可订和两批非临期现货。通知缺摘要时省略该行，不从历史订单推断菜单或价格。估算截单保留“预计”标识，取餐点优先已匹配名称。

食品柜沿用现货排序和临期优先级，按囤货场景开关显示，未增加新的可拖动模块。消耗需要真实确认，增加数量需要保存批次编辑。翻牌主体和共用餐次面板由 A05 继续调整，整合后的真机画面对照留到 A16。

浅色常规字号时速览标题、餐次和查看全部同排。深色大字时查看全部换行，待取餐让出缩略图位置显示时间，食品柜仍保留缩略图、名称、来源、到期和数量操作。两种尺寸下检查了首屏和食品柜，按钮均可见。
