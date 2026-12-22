# A13 同校清单发现与导入预览

对应 [#490](https://github.com/Choco-emmm/jinchi/issues/490) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 08–09。本票只做消费者侧的目录发现、清单详情勾选与导入预览；清单管理与创作中心由后续 #492 接续。宿主接入沿用 #488 已落地的商家列表顶部横幅 / chip，点击 `onOpenCampusLists()` 进入 `CampusListsHost`，入口与回调契约保持不变。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 发现页学校 / 校区级联按钮，条目标签为「选择商家 · 清单名」 | 目录顶部用学校 / 校区 chip 做本地筛选；chip 仅列出目录已加载的学校与非空白校区。无校区字段不渲染「全校」占位，也不推测校区 | DiscoveryUiTest.selectsSchoolLocallySearchesPreviewsCancelsThenImportsThreeOfTwentyIntoImportedTab、emptySearchResultShowsFallbackAndBackReturnsToDirectory |
| 旧清单条目直接列出学校、校区、导入次数、更新日期 | 清单卡片按原型 08 展示插画封面、标题、作者 · 第 X 版 · N 家、备注与关注 / 有更新角标；导入次数与更新日期不在目录卡片呈现 | CampusListsVisualProofTest.discoveryLight360_andDark360、discoveryLight320_andDark320 |
| 目录搜索框提示「搜索学校、校区、清单或商家」 | 搜索框提示「搜清单、作者、商家或美食」，只在已加载目录内匹配标题、作者、备注、学校、校区与商家名；无匹配时显示「没找到相关内容，换个词试试。」 | DiscoveryUiTest.emptySearchResultShowsFallbackAndBackReturnsToDirectory |
| 原型中的「找商家 / 找美食」聚合切换 | 当前后端没有跨清单聚合能力，不渲染空切换；目录只展示清单卡片，不提供商家 / 美食聚合入口 | DiscoveryUiTest.emptySearchResultShowsFallbackAndBackReturnsToDirectory |
| 导入预览顶部直接列商家差异 | 预览按原型 09 分层：顶部来源与版本头（清单名、作者、第 X 版、备注），其后是保护说明、可选商家内容与逐条差异、确认 / 取消操作 | CampusListsVisualProofTest.previewLight360_andDark360、previewLight320_andDark320；RulePackImportUiTest.olderReceiverSeesBothVersionNamesAndCanOpenOfficialUpdatesWithoutImporting |
| 预览列出联系方式计数行 | 预览不展示任何联系方式（微信号、电话、二维码、入群说明）；联系方式仍只在确认导入后按已选范围单独获取，重复命中本机商家时保留「联系方式相同」核对提示 | RulePackImportUiTest.sharedContactReviewChecksOnlySelectedRowsCancelLeavesNothingAndSupportsMergeOrSeparate、CatalogDeliveryUiTest.confirmationFetchesOnlySelectedContactsThenLocalDuplicateNeedsDecisionAndKeepsLocalUntouched |

## 视觉与业务边界

- **沿用既有契约**：商家逐条勾选粒度、停用联系方式提醒、版本升级拦截、规则包兼容性拦截、微信 / 文件分享导入流程保持不变；取消导入不写本机、重复导入走「新增 / 补缺 / 无需变更 / 匹配不确定」差异判定、合并到本机商家时保留本机姓名与资料、详情返回目录后回到来源页。这些场景由 `CatalogDeliveryUiTest`、`RulePackImportUiTest` 与 `DiscoveryUiTest` 回归。
- **不新增消费者订阅 / 合并逻辑**：关注只记录本机已采用版次并用于「有更新」提示；作者草稿合并（`DraftMergeSection`）属于创作侧，本票未把作者草稿当作消费者追更，也未新增订阅、自动合并或后台拉取。
- **离线与空结果**：目录加载失败保留原有错误提示与重试路径；离线场景在商家页重新进入后可继续加载。搜索无结果只展示空态文案，不触发联网请求。
- **证据截图**：`CampusListsVisualProofTest` 用 Robolectric API 35 原生绘制，浅色 / 深色、360 / 320 dp 共 8 张，输出到 `app/build/reports/campus-lists/`，再复制到 `s475-proof/490/`：发现页 `discovery-light-360 / discovery-dark-360 / discovery-light-320 / discovery-dark-320`，导入预览 `preview-light-360 / preview-dark-360 / preview-light-320 / preview-dark-320`。测试数据为两条校园清单与两条待导入商家，预览头展示清单名、作者与版本。

## 局部业务差异

目录卡片不再展示导入次数与更新日期；预览移除联系方式计数行；「找商家 / 找美食」聚合切换因缺少后端聚合能力而不渲染。学校 / 校区筛选仍是本机本地筛选，不向服务端传条件；清单详情页保留关注 / 取消关注、复制为我的清单、商家勾选与预览差异入口。`CampusListsHost`、`DiscoverLists`、`ImportedLists` 与预览屏的 composable 签名与 slot 未改，#492 接入创作中心时可直接复用现有入口。
