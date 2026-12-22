# A11 商家列表与管理

对应 [#488](https://github.com/Choco-emmm/jinchi/issues/488) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 07。商家一级页与既有详情、分组、导入、批量智能配置、来源检查等子流程沿用正式业务与授权契约，未引入原型假数据。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 更多菜单里的「同校清单」 | 改为列表顶部可收起入口：收起态是次级筛选排上的「同校清单 ⌄」chip；展开态是 sage 横幅（星标 + 标题 + 副标题 + 右箭头），点横幅进入既有发现流程 `CampusListsHost`，收起按钮回退收起态。展开/收起状态随页面保存 | MerchantListScreen258UiTest.campusBanner_collapsesExpandsAndOpensExistingDiscovery |
| 供给形态 chips 与印象/分组/归档混排 | 主要分类单排横向滚动：全部形态、常驻外卖、校园团餐、线上团购、零售品牌。次级筛选与排序分层到同一条横向滚动排：排序入口、只看收藏、印象、分组、含已归档 | MerchantListScreen258UiTest.filterChips_scrollInsideList_andBottomSheetUpdatesFilterAndBadge、MerchantArchiveFilterUiTest、MerchantArchiveListFullShellUiTest |
| 无排序入口 | 新增排序弹层：收藏置顶（默认）、正在开团优先、按名称排序。排序只重排现有筛选集合，不改动搜索、印象、分组或归档条件；「正在开团优先」依据团餐活动未关闭且截单/取餐时间未过期计算 | MerchantListScreen258UiTest.sortSheet_picksSortOption_andTogglesFavoriteOnly |
| 收藏筛选（印象=收藏） | 保留为次级排「只看收藏」chip，与排序入口同排；弹层内另有独立勾选，不与列表 chip 共用节点 | MerchantListScreen258UiTest.sortSheet_picksSortOption_andTogglesFavoriteOnly |
| 收藏截图导入 / 群列表导入（更多菜单与空态） | 保留两处入口并按场景门控：团购场景关闭时隐藏群列表导入；收藏截图导入随日常外卖或团购场景保留。关闭模块后不出现重复或无效入口 | MerchantListScreen258UiTest.groupBuyImportEntry_hiddenWhenGroupBuySceneDisabled、emptyState_retainsImportEntryPoints、MerchantTakeoutEntryUiTest、GroupListImportUiTest |
| 管理自定义分组、多选批量选择删除、批量智能配置、来源检查、归档与恢复 | 行为与原契约一致：长按进多选，选择栏可全选/删除，删除前确认；智能配置横幅、一键配置、全部忽略与来源检查流程未改；归档商家在「含已归档」下可见，卡片名旁保留「已归档」标签，恢复入口不变 | MerchantQuickAddEntryUiTest、SmartConfigUiTest、SourceCheckupUiTest、MerchantDetailArchiveUiTest、MerchantArchiveListFullShellUiTest |
| 商家卡片 | 插画 48dp + 名称（长店名最多两行、不截断）+ 备注或别名摘要 + 形态/印象 pill + 首选渠道行；常规字号首屏目标四至五家，窄屏横向滚动排不换行挤压 | MerchantListScreen258UiTest.longMerchantName_rendersWithoutClipping、MerchantDraftPreserveRoundtripUiTest |

## 视觉与业务边界

MerchantVisualProofTest 使用 Robolectric API 35 原生绘制，在 `app/build/reports/merchants/` 输出 360 × 800 dp 浅色/深色与 320 × 720 dp 浅色/深色四张首屏截图，并复制到 `s475-proof/488/`。测试数据含收藏、待探、一般三种印象与四种供给形态；截图中 360 dp 首屏可见四张整卡加第五张露头，320 dp 长店名自然换行，未出现裁切或按钮溢出。

筛选保留与返回位置沿用既有语义：从商家卡进详情后返回列表，搜索词、形态、印象、分组、归档条件与滚动位置保持；草稿新建在退出/返回后回填，不丢输入。排序状态独立保存，不随筛选切换重置。

场景门控映射与捕获路由一致：团购/下单场景对应团购模块，餐次场景对应日常外卖；团购关闭时群列表导入入口不渲染，收藏截图导入仍可在日常外卖场景使用。本票未改动详情路由参数（`merchantId` + `smart`）、`onOpenDetail`、`onLaunchPreferred`、`onOpenCampusLists` 的回调签名；新增的 `sort`、`onSortChange`、`enabledScenes` 参数只在商家列表屏与管理 Tab 内部使用，供 #489（商家详情与编辑）、#490（同校清单发现与导入）继续对接。

全量构建与同版真机验收统一在 A16 完成；本票未做真机操作、未推送分支、未在 issue 上留言或关闭工单。
