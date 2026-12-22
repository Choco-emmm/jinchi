# A12 商家详情与编辑

对应 [#489](https://github.com/Choco-emmm/jinchi/issues/489) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 07 延伸。沿用现有商家档案、联系人、渠道、群规则、来源检查、智能配置、评价反馈、收藏/归档恢复与草稿能力，只重构详情头部、信息分层与编辑器表单，不新增模型字段，也不接新的 AI 下单或记餐流程。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 详情顶栏归档图标 + 底部删除按钮 | 顶栏常驻「编辑」；归档/取消归档与删除收进「更多」菜单（`detail_more_menu_button`）。归档先弹二次确认，已归档直接恢复；删除弹确认后才软删除。归档与删除各自在菜单内唯一入口。 | MerchantDetailLayoutUiTest.moreMenu_holdsArchiveAndDelete_archiveConfirms_deleteConfirms、MerchantDetailArchiveUiTest.archivedMerchant_topBarEntryRestoresWithoutConfirmation、MerchantArchiveListFullShellUiTest.archivingFromDetail_thenIncludeArchivedChip_revealsBadgedCardWithRestore |
| 概览头部（头像、名称、类型、收藏、主要操作） | 概览卡内紧凑头部：头像 64dp，名称加粗，供给形态/印象/归档/分组胶囊一行折叠；别名、外卖入口、印象切换、菜单与链接依次排列。 | MerchantDetailLayoutUiTest.overviewRecordsContactsConfig_sectionsAndCompactHeaderRender |
| 散列在详情中的历史区块（活动、囤货、关注单品、用餐记录） | 独立「记录」层，按既有槽位顺序展示：进行中的团、囤货、关注单品、用餐记录。 | MerchantDetailArchiveUiTest.archiveEntry_staysVisibleWithLongHistoryAndPantrySections、MerchantDraftPreserveRoundtripUiTest |
| 联系人区块 | 独立「联系人」层；无联系方式时显示既有空态，不提供新的外部联系人授权。 | MerchantDetailArchiveUiTest（空联系人档案首屏）、MerchantContacts 相关断言沿用详情宿主 |
| 配置与规则区块（评价反馈、消息建议、智能配置、运行画像、预订窗口、渠道、群规则、来源检查） | 独立「配置」层，内部顺序与既有能力一致：反馈、消息建议、智能配置、运行画像（锁定规则 + 推测规律 + 取餐点）、常用预订窗口、渠道入口、参考群规则、发团来源。 | MerchantDetailOperatingProfileUiTest、SourceCheckupUiTest、SmartConfigUiTest、MerchantListScreen258UiTest |
| 编辑器顶栏保存按钮 + 单页长表单 | 长表单分为三张分组卡：「商家资料（对外展示）」（主名、供给形态、出摊节奏、印象、别名、分组、菜单、链接、渠道）、「私人备注（仅自己可见）」（商家备注、发团规律说明）、「菜单与渠道（对外展示）」。保存按钮固定在底部栏并 `imePadding` 避让键盘；校验错误随固定底栏提示。 | MerchantEditorLayoutUiTest.groupedForm_fixedBottomSaveButton_privateNotesSeparatedFromExternalProfile、MerchantEditorLayoutUiTest.blankName_validationErrorStaysOnFixedBottomBar、MerchantNotesUiTest、MerchantRetailBrandUiTest |
| 草稿恢复 / 离开确认 / 授权边界 | 沿用宿主既有行为：重新进入编辑时按档案恢复；未保存草稿的保留与离开确认维持现有流程，本票不新增中断弹窗。渠道、群规则、联系人、来源检查、收藏、归档恢复、评价等授权边界不变。 | MerchantDraftPreserveRoundtripUiTest、CampusEatsUiTest.guestCanStartCampusListFromMerchantsAndResumeLocalDraftFromProfile |

## 视觉与业务边界

MerchantDetailVisualProofTest 使用 Robolectric API 35 原生绘制，在 `app/build/reports/merchant-detail/` 输出 `detail-light-360`、`detail-dark-360`、`detail-light-320`、`detail-dark-320`、`editor-light-360`、`editor-dark-360`、`editor-light-320`、`editor-dark-320` 八张 PNG，并复制到 `s475-proof/489/`。360dp 与 320dp 两档宽度下，详情四层标题与紧凑头部不被记录区块推走；编辑器分组卡片在窄屏纵向堆叠，底部保存按钮始终可见、不被键盘遮挡。

详情仍是本地档案视图：渠道点击走既有启动/反馈流程，囤货走既有确认，记录走既有回写，不会因浏览自动下单或记餐。不同商家类型（常驻外卖、校园团餐、线上团购、零售品牌、线上烘焙）沿用既有供给形态胶囊与外卖入口；无联系方式显示空态；群规则与来源检查保留既有绑定开关与空态。归档商家在默认列表隐藏，勾选「含已归档」后可见并可当场恢复；删除后可在列表提示中一键撤销。

相对旧入口的局部差异：归档/删除不再常驻顶栏和底部，统一收进更多菜单；编辑器保存从顶栏移到底部固定栏；私人备注与对外资料分组展示，但数据模型、字段语义与可见性标签（`MERCHANT_PRIVATE`）不变。本票未改动路由参数 `merchantId` + `smart`，也未改动 `onOpenDetail(id)`、`onLaunchPreferred(profile)`、`onOpenCampusLists()` 等列表回调签名。

## 回归与适配记录

- 基线（`20cf766b`，#488 已合入）上 `CampusEatsUiTest.guestCanStartCampusListFromMerchantsAndResumeLocalDraftFromProfile` 仍按旧「更多菜单 → 同校清单」入口断言；#488 列表已把同校清单入口改为筛选行展开 chip（`merchant_campus_expand`）+ 清单横幅（`merchant_campus_open`）。本票将该用例同步到当前列表 UI，草稿保留与恢复链路未改。
- 归档/删除相关用例改为先展开更多菜单再点击对应项；`detail_archive_button`、`detail_delete_button` tag 与确认弹窗 tag 保持不变。
- 服务层用例（`SourceSmartConfigTest`、`MerchantOperatingProfileServiceTest` 等）不经 Compose 宿主，不受本次布局重构影响。
