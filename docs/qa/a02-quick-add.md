# A02 全局快捷添加与识图入口

对应 [#479](https://github.com/Choco-emmm/jinchi/issues/479) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 01、03、05、07、10 与「所有页面共用的设计」。五个主页右上角橘色圆形「+」保持统一位置，点开后按当前页与已启用模块给出优先快捷条目；识图、导入、拍照、粘贴文本全部复用既有智能捕获路由与微信分享契约，不新增平行识别流程或假入口。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 顶栏「+」旧智能捕获面板（用途芯片 + 选图/拍照/粘贴） | 顶栏「+」快捷添加面板：页内优先条目在上，既有选图、拍照、粘贴文本入口在下。面板内长列表可滚动，每条触控区不小于 48dp。 | CampusEatsUiTest.topBarQuickAddEntryOpensActionSheetWithCaptureRows、HomeHierarchyUiTest.quickAddGroupTabPrioritizesCaptureAndKeepsFortyEightDpTargets |
| 旧面板用途芯片预选择 | 由各页显式快捷条目替代：今日优先「记一餐 / 识图记餐」；开团优先「识图记开团 / 记录开团 / 记订单」；囤货优先「手动入库 / 截图入库」；商家优先「添加商家 / 导入收藏商家 / 群列表导入」；我的页给出当前场景相关条目。 | QuickAddMenuTest.merchantsPagePrioritizesAddMerchantAndImports、pantryPagePrioritizesPantryStock、groupPagePrioritizesCaptureAndRecordActivity、todayPagePrioritizesMealQuickAdd |
| 商家页手动建档与来源绑定 | 「添加商家」走既有新建商家路由；「导入收藏商家」走收藏截图多图识别，仅日常选餐（外卖）或团购场景启用，仅开囤货时隐藏；「群列表导入」仅团购场景启用，走既有发团来源绑定；「同校清单」走既有清单页。 | CampusEatsUiTest.disabledScenesHideOnlyRelatedQuickAddEntriesAndCanReopen |
| 囤货页入库与补货 | 「手动入库」复用囤货入库确认对话框（空行手填）；「截图入库」复用既有截图识别入库契约，确认后才写库并可撤回。 | QuickAddMenuTest.pantryPagePrioritizesPantryStock、closedScenesHideRelatedEntries |
| 开团页识别与记录 | 「识图记开团」选群消息/活动截图先验「开团活动」进入智能捕获路由；「记录开团」走既有新建活动路由；「记订单」走既有订单记录路由。 | HomeHierarchyUiTest.quickAddGroupTabPrioritizesCaptureAndKeepsFortyEightDpTargets |
| 关闭模块的相关入口 | 仅开启日常场景时，开团、囤货、订单、群列表相关条目不出现；收藏截图导入在日常或团购场景保留，仅开囤货时随囤货页入口一并隐藏；关闭的模块不展示无效入口。 | CampusEatsUiTest.disabledScenesHideOnlyRelatedQuickAddEntriesAndCanReopen、QuickAddMenuTest.closedScenesHideRelatedEntries、favoritesImportHiddenWhenOnlyPantrySceneEnabled、favoritesImportShownInDailyOrGroupBuyScene |
| 取消与重复点击 | 面板「取消」或外部返回只关闭面板，不写库；从各页启动后取消仍回到原上下文；重复打开面板不会重复创建记录。 | CampusEatsUiTest.groupAndPantryQuickAddCancelKeepsContextAndWritesNothing |

## 识图与分享契约保护

收藏商家、群列表、开团活动、订单、餐次、囤货入库的单图 / 多图 / 文本分类仍由 `SmartCaptureRouter` 与 `SmartCaptureHostState` 统一分发；快捷条目只把既有入口按页排序，不另起识别流程。选图复用既有图片选择器，拍照复用相机捕获，粘贴文本复用 `QuickImportDialog`；确认解析、手动新建、取消改选用途的既有分支保持不变。分享到应用的图文仍走原有 `receiveSharedImages` / `receiveSharedText` 路径。

## 视觉证据

QuickAddVisualProofTest 使用 Robolectric API 35 原生绘制，在 `app/build/reports/quickadd` 输出 `light-360.png`、`dark-360.png`、`light-320.png`、`dark-320.png`，再归档到 `s475-proof/479/`。360dp 常规字号检查浅色与深色面板；320dp 宽加 1.6 倍字号检查条目与按钮不被裁切、可点。证据以开团页为例（识图记开团优先），其余页条目顺序由 `QuickAddMenuTest` 单元用例覆盖。

## 局部业务差异与限制

- 旧面板的用途芯片预选择被显式条目替代；离线或无先验时粘贴文本先进入既有用途选择面板，选择用途后再进入识别编辑，与原分享回退路径一致。
- 囤货页正文头部的「入库 / 截图识别」按钮保留；顶栏快捷面板是统一入口，二者共用同一入库确认契约，不重复写库。
- 本次未做真机验收；浅色/深色、窄屏、大字下的可点性由上述 Robolectric 证据与 48dp 触控区用例覆盖。
