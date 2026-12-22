# A15 清单管理与创作中心

对应 [#492](https://github.com/Choco-emmm/jinchi/issues/492) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 10–11、08–09。在 #490 同校清单发现与导入预览、#491 我的与设置重组之上，让「我的 → 我的清单」承接已导入管理并与发现页互通；创作中心按真实账号与作品状态展示草稿、已发布作品和收到的反馈。本机草稿免登录可继续编辑，采纳反馈只改草稿，保存草稿不投稿、不发布。本票不新增消费者订阅、跨作者聚合或新的合并协议。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 「我的清单」首项「发现同校清单」卡片，只跳到发现页 | 改为「已导入与关注」入口（`profile_my_lists`），进入清单宿主的已导入/关注分区；发现、已导入、创作中心三个分区在同一宿主内互通，返回时回到进入前的页面。 | ListsAuthorCenterUiTest.myListsAndCreatorEntriesReturnToProfileAfterBack、DiscoveryUiTest（发现目录与导入预览返回） |
| 创作中心卡片常驻作者账号、投稿与审核、反馈区块，访客无草稿也展示占位 | 无创作经历（访客且无本机草稿）时收为单一「制作清单」入口，保留可选登录；不渲染作品/反馈占位，也不制造未读数字角标。访客即使有本机草稿，也只挂本机草稿续编、来源标注与差异合并，不挂载投稿、已发布作品与读者反馈区块；登录作者才展示待同步修改、本机草稿、已发布作品与反馈。 | ListsAuthorCenterUiTest.guestEmptyCreatorCollapsesToCreateEntryWithoutFabricatedBadge、RuleSyncUiTest.creatorCenterSelectsTwoOfThreeWorksCutoffTimeStagesBatchSubmitsAndSkipsWithoutRevertingLocal |
| 本机草稿可见性与续编 | 访客离线草稿保留在本机，免登录可见并可继续编辑；草稿归属按 `owner` 过滤，未登录草稿与登录作者草稿互不串扰。再次进入按草稿恢复勾选、取餐点与对外资料。投稿、修订与读者反馈需登录后再挂载，本机草稿不会自动发布。 | ListsAuthorCenterUiTest.guestOfflineDraftKeepsEditableAndSavingDoesNotPublish、CampusEatsUiTest.guestCanStartCampusListFromMerchantsAndResumeLocalDraftFromProfile |
| 复制副本、来源标注与原作修订合并 | 复制原清单生成的草稿保留来源作者、出处与开始版次；原作有更新时进入差异合并对话框，逐条勾选才并入草稿，冲突字段保留本机修改；取消或跳过不写入。复制不等于关注或导入。 | DraftMergeSection 相关用例、DiscoveryUiTest.selectsSchoolLocallySearchesPreviewsCancelsThenImportsThreeOfTwentyIntoImportedTab |
| 反馈处理 | 作者在创作中心看到收到的反馈；「采纳到草稿」只把反馈说明写入本机草稿并幂等追加，不自动投稿或发布；忽略只更新反馈状态。联系方式等变化仍按既有审核规则处理。 | AuthorFeedbackUiTest.authorSeesScopedFeedbackAdoptsToDraftAndIgnoresOthers、AuthorFeedbackUiTest.adoptFeedbackAppendsOnceAndKeepsDraftLink、PublicationUiTest |
| 作者账号登录 / 取消登录 | 沿用 `AuthorAccountSection`：登录后拉取作品与反馈；取消登录在本机即可完成，离线不阻塞。账号入口仍保留在「我的」内联区块。 | AuthorAccountUiTest、PublicationUiTest |
| 草稿编辑器 / 规则包导出 | 沿用 `RulePackExportScreen`：选择商家、对外资料、取餐点与联系方式分层编辑；「保存草稿」只写本机草稿，预览规则包与分享不改变线上版本。 | RulePackExportUiTest、RulePackImportUiTest |

## 视觉与业务边界

ListsAuthorCenterVisualProofTest 使用 Robolectric API 35 原生绘制，在 `app/build/reports/a15-lists-author/` 输出 `creator-light-360`、`creator-dark-360`、`creator-light-320`、`creator-dark-320`、`imported-light-360`、`imported-dark-360`、`imported-light-320`、`imported-dark-320`、`draft-light-360`、`draft-dark-360`、`draft-light-320`、`draft-dark-320`、`feedback-light-360`、`feedback-dark-360` 共十四张 PNG，并复制到 `s475-proof/492/`。360dp 与 320dp 两档宽度下，创作中心入口、已导入分区、草稿编辑器与反馈区块不被长内容推走，按钮可达；深色下对比正常。

清单宿主仍是本机视图：发现、导入、关注与草稿都不触发下单或记餐。反馈采纳只落到本机草稿，投稿/修订需作者明确操作并走既有审核规则；本票未改动作品状态机、联系方式审核阈值或跨作者数据聚合。无未读状态字段时，不在「我的」或创作中心展示反馈/作品数字角标。

相对旧入口的局部差异：「我的清单」首项由「发现同校清单」改为「已导入与关注」，发现页作为宿主首分区互通；访客（无论是否有本机草稿）创作中心都不挂载投稿与审核、已发布作品与反馈占位，仅登录作者可见。路由模式 `campus-lists/{section}` 保持不变，`section` 取值为 `discover`、`imported`、`create`；`DiscoverLists(...)`、`ImportedLists(...)`、`RulePackImportPreviewScreen(...)`、`PublicationSection(...)`、`RulePackExportScreen(...)`、`DraftMergeSection(...)` 既有签名未改。

## 回归与适配记录

- #491 预留的 `myListsEntry` 槽位由「发现同校清单」卡片改为「已导入与关注」入口；`profile_creator` 创作中心入口标签不变。`ProfileTabUiTest` 中对应副标题断言已同步到新文案。
- 清单宿主新增 `startSection` 入参解析 `imported` / `create`；既有 `startInCreator` 入参保留，`RuleSyncUiTest`、`CatalogDeliveryUiTest`、`DiscoveryUiTest`、`CampusListsVisualProofTest` 等既有宿主用例调用方式不变。
- 服务层与直接挂载区块的用例（`AuthorAccountUiTest`、`AuthorFeedbackUiTest`、`PublicationUiTest`、`RulePackExportUiTest`、`RulePackImportUiTest`、`RuleSyncUiTest`）不经宿主重组，签名与断言沿用。
