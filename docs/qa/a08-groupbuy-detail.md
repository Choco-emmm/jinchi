# A08 开团详情与跟团操作

对应 [#485](https://github.com/Choco-emmm/jinchi/issues/485) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 03 延伸。沿用真实活动、既有订单、待核实流程、提醒与系统日历同步，按活动形态分流为校园团餐轻量闭环或线上团购跟团订单履约管理；记录跟团不替用户下单，确认取餐不自动记餐，不新增双日历，也不做跨来源订单聚合。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 列表卡片点商家进入详情 | 沿用 #484 的 `onOpenActivity: (GroupBuyActivity) -> Unit` 与路由 `AppRoutes.groupActivityDetail(activity.id)`；详情顶栏返回回到列表，列表筛选、餐段与滚动位置保留。 | GroupBuyActivityDetailUiTest.allNavigationEntriesOpenDetailScreen_andDetailEditNavigatesToEditor、homePendingPickupAndLaunchArgOpenDetailScreen、homeReceiptOnlyCompletesOneOfTwoOrders |
| 只读活动头部：商家 / 截止 / 取餐 | 头部卡片左侧为活动食绘，商家名以标题级加粗突出；下方为形态、阶段、处置、时刻来源、已停接等状态 pill；再往下是开团 · 截单 · 配送 · 取餐时刻行（空时段不补全）、用餐场次、提供取餐点（未匹配时原样保留并标红）、接龙摘要与标签。 | GroupBuyActivityDetailUiTest.onlineGroupBuyDetail_displaysOrdersAndOpensFullscreenPhotoPreview、compactCards_campusHasNoShippingCopy_andAssemblerUsesZone、GroupBuyActivityDetailFlowUiTest.campusNotJoined_showsJoinRecordAndHint_withoutPickupCompleteAction |
| 校园团餐 · 未跟团动作 | 「记跟团」只记录本人取餐点与单行速记，不替用户下单；旁边为「去记一餐」「记入囤货」。未跟团不出现取餐完成动作，并显示「请先在群里下单，今吃只记录跟团，不会替你下单。」 | GroupBuyActivityDetailFlowUiTest.campusNotJoined_showsJoinRecordAndHint_withoutPickupCompleteAction、campusJoinDialog_cancelDoesNotRecordJoin、campusJoinDialog_saveRecordsJoin_withoutPlacingOrder |
| 校园团餐 · 已跟团动作 | 主按钮「去记一餐」，次按钮「记入囤货」「修改取餐点 / 速记」；未停接时提供「确认取餐」结束本场。实选取餐点与取餐速记回显在卡片内。已停接活动隐藏取餐完成动作，仍可修改取餐点 / 速记。 | GroupBuyActivityDetailFlowUiTest.campusJoined_showsPickupEditAndRecordMealActions、campusClosedJoined_preservesEditActionAndHidesComplete、GroupBuyActivityDetailUiTest.campusMealDetail_closedActivityJoinEditPreservesClosedState、campusArtFollowsTheJoinedSessionFromGroupListToPickupAndCompletion |
| 历史跟团订单（校园团餐） | 已有订单单列「历史跟团订单」，每条可「去打卡」或「删除订单」；截单后仍能处理真实待取餐，不因活动停接而隐藏。 | GroupBuyActivityDetailUiTest.homeReceiptOnlyCompletesOneOfTwoOrders、campusArtFollowsTheJoinedSessionFromGroupListToPickupAndCompletion |
| 线上团购 · 跟团订单入口 | 头部一行左侧「跟团订单（N）」，右侧为「已收到货」（无单待核时）与「记跟团订单 / 再记一单」；空单显示空状态说明，不新建聚合订单。 | GroupBuyActivityDetailFlowUiTest.onlineEmpty_showsRecordOrderEntryAndEmptyState、onlineOrder_cardActionsAndReceiptToggleAreReachable |
| 线上团购 · 订单履约动作 | 订单卡按明细行展示商品与小计，实付加粗；已入库徽标；「已收到货 / 已收货 · 撤销」收货开关（撤销可选择是否同时撤销入库）；发货日、快递、发货地、ETA 与日历同步状态；备注；行内「编辑」「删除」「去打卡」「一键入库」。 | GroupBuyActivityDetailUiTest.onlineGroupBuyDetail_displaysOrdersAndOpensFullscreenPhotoPreview、GroupBuyUiTest.detailSavesNewOrderForOnlineActivity、editedOrderCanBeDeletedFromDialog、orderImportDialog_prefillsItemsAndConfirmsDraftsWithSourceOrderId、importedOrderShowsBadgeAndBackfillEntryLabel |
| 待核实快速确认条 | 处于待核实阶段时显示快速确认条：「确认无误」直接锁定活动，「编辑补全」进入活动编辑；缺信息可回到核实流程，不绕过人工核对。 | GroupBuyActivityDetailUiTest.pendingVerificationQuickConfirm_exitsPendingWithoutLearning、pendingVerificationEditComplete_navigatesToEditorAndPreservesDraft |
| 原消息 / 渠道入口 / 来源日志 | 保留活动群入口（专用态优先、其次引用态）、「查看商家详情」、复制群名并打开微信；最新捕获来源标题与命中开团词回显在详情内。 | GroupBuyActivityDetailUiTest.sameMerchantSessions_searchTheirOwnGroupOnClick_evenAfterReopening、ambiguousGroups_requireChoice_andDoNotPersistItWhenWechatIsUnavailable、miniProgramTitleAlone_keepsSessionAndMerchantAvailableWithoutInventingALink |
| 提醒与系统日历同步 | 沿用既有相对/绝对提醒、截单与开团提醒调度；订单日历同步状态逐单回显，收货或结束本场后解除对应提醒。不新增第二个日历写入通道。 | GroupBuyActivityDetailUiTest.campusArtFollowsTheJoinedSessionFromGroupListToPickupAndCompletion、homeReceiptOnlyCompletesOneOfTwoOrders |

## 视觉与业务边界

GroupBuyDetailVisualProofTest 使用 Robolectric API 35 原生绘制，输出到 `s475-proof/485/`：`detail-light-360.png`（浅色校园团餐）、`detail-dark-360.png`（深色校园团餐）、`detail-narrow-large-320.png`（320dp 宽 + 1.6 倍字号）、`detail-online-light-360.png`（浅色线上团购订单）。检查顶栏碗标标题、商家名突出、状态 pill、截止与取餐时刻、校园跟团动作与线上订单履约卡片在浅深色与窄屏大字下不裁切、不溢出。

- **记录跟团不替用户下单**：跟团对话框只落取餐点与速记；没有任何下单、接龙或代付动作。取消对话框不写入跟团信息。
- **确认取餐不自动记餐**：结束本场只解除提醒并标记活动结束，不创建一餐记录；记一餐走原有餐次记录入口。
- **截单后仍能处理真实待取餐**：活动停接只隐藏新的取餐完成入口，已有的待取餐订单打卡、历史订单处理仍可用。
- **缺信息回到核实流程**：待核实活动先出确认条；时间、取餐点、场次等可补全，不把待核实当成确定可订。
- **不做跨来源聚合**：订单只归属当前活动，不把其他群、其他渠道的订单并入本场；日历同步沿用既有单一通道。
- **编辑活动**：顶栏「编辑」进入既有活动编辑页；删除活动走既有删除确认，详情不重复提供删除入口。

## 回归场景

- 校园团餐与线上团购分别从列表进入详情；未跟团 / 已跟团 / 已停接三种状态动作可见性符合上表。
- 跟团对话框取消不落库；编辑订单对话框取消不产生草稿；收货确认重复点击不产生重复订单。
- 返回列表后筛选、餐段与位置保留；待核实、已跟团、已停接的活动在列表与详情之间状态一致。
