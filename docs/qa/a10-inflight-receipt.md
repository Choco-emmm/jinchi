# A10 在途与整单入库

对应 [#487](https://github.com/Choco-emmm/jinchi/issues/487) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 06。沿用既有跟团订单、收货、一键入库与库存一致契约，把「仍在途」与「已收货待入库」分组呈现，订单抬头显示商家与真实状态，按行核对数量，长单可展开，确认动作易达；不引入部分收货、余量结转或送人追问，也不改库存模型。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 囤货页「空间与在途排单」概览条，在途与待收货混在同一组 | 概览条分「在途（N）」「待入库（M）」两组；抬头汇总「现货 X 件 · 在途 Y 件 · 待入库 Z 件」；每张订单卡片带状态角标，点击直达对应开团活动详情。 | SpaceInflightOverviewBarUiTest.splitGroups_showInTransitAndAwaitingImportSectionsWithStatusPills、PantrySpaceInflightServiceTest.receivedNotImportedOrder_listsInReceivedPendingImport |
| 首页「待收货 · N 单」只列等待确认收货的订单 | 拆为「待收货 · N 单」（在途待确认收货）与「待入库 · N 单」（已收货、等待一键入库）；待入库行按钮直达订单详情承载入库动作，不在首页逐件重复收货。 | GroupBuyActivityDetailUiTest.homeReceiptsSplit_pendingReceiptsAndAwaitingImportEntries、homeReceiptOnlyCompletesOneOfTwoOrders |
| 团购详情订单卡片直接列出全部商品行与收货 / 入库按钮 | 卡片抬头显示商家名与真实状态角标（在途 / 已收货 · 待入库 / 已入库）；按行核对品名 × 数量与小计；超过 3 行的长单默认收起，「查看全部商品 ›」展开、「收起」收回；在途订单先确认收货，待入库订单一键入库为主动作，保留按单收货与撤销。 | GroupBuyActivityDetailFlowUiTest.longOrder_collapsesToThreeItems_expandToggleRevealsRest、receivedOrder_showsAwaitingImportPill_andImportActionPrimary、onlineOrder_cardActionsAndReceiptToggleAreReachable |
| 一键入库清单弹窗：多商品清单一次确认落库 | 多商品在同一份草稿清单内一次确认；取消不写库；重复提交不重复建囤货条目；撤销收货可保留库存；囤货侧扣减、编辑、撤销、删除都不反向修改原跟团订单记录。 | OrderPantryImportUiTest.multiItemOrder_confirmsAllRowsInOneDraftBatch、orderChecklistAllowsQuantityAdjustment、OrderPantryImportRepositoryTest.repeatedOrderImport_isIdempotentAndDoesNotOverwriteExistingPantryItems、pantryConsumeEditUndoDelete_doesNotReverseWriteOrderRecord |
| 商家详情「正在开的团」角标按在途件数计数 | 在途与待入库分开计数：在途 N 件优先，否则待入库 N 件；角标文案跟随订单真实状态，不把已收货订单仍标为在途。 | GroupBuyActivityDetailUiTest（商家详情「正在开的团」入口回归） |
| AI 采购建议上下文只带在途排单 | 在途排单之外补「待入库」分组；本地面板与 AI 上下文共用同一份聚合口径，已购入未入库的商品不会被建议重复采购。 | PurchaseAdviceServiceTest（上下文与降级面板回归） |

## 视觉与业务边界

A10InflightReceiptVisualProofTest 使用 Robolectric API 35 原生绘制，在 `D:\coding\campus-eats-worktrees\s475-proof\487` 输出 `detail-light-360.png`、`detail-dark-360.png`、`detail-narrow-320.png`、`inflight-light-360.png`、`inflight-dark-360.png`、`inflight-narrow-320.png`。详情页证据覆盖商家抬头、在途 / 待入库状态角标、按行数量与收货 / 入库动作；概览条证据覆盖在途与待入库分组及抬头件数汇总。360dp 与 320dp 两种宽度下订单卡片、长单展开与分组标题均不被裁切。

本期不做部分收货：没有真实余量结转字段，清单内不显示「仍在途」余量调整，也不单独弹出送人或赠送追问。收货仍是整单确认，撤销沿用既有「撤销并保留库存 / 同时撤销入库」两档；一键入库复用既有批量确认、幂等落库与库存一致契约，囤货条目数量、单位、温区、参考单价与来源订单 ID 口径不变。校园团餐活动不新建跟团订单，旧版已入库但收货标记为空的记录仍按已入库兼容处理。
