# A14 「我的」与设置重组

对应 [#491](https://github.com/Choco-emmm/jinchi/issues/491) 和 [#475](https://github.com/Choco-emmm/jinchi/issues/475) 画面 10。把「我的」页按原型重排：橘饱问候与真实概览在上，快捷入口按当前启用场景显示，「用餐复盘 / 饮食偏好 / 常用取餐点」同排且饮食偏好居中；「我的清单」与「常用管理」分区。原有模型、通知、后台保活、来源、省份、外链、权限、备份恢复、停止分享请求、关于等入口全部保留可达，不丢入口；未登录仍可保存与修改饮食偏好。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 偏好入口整卡（`taste_profile_entry`） | 快捷入口中间瓦片「饮食偏好」，仅日常选餐场景启用。副标题显示「忌口 N 项 · 偏好 N 项」或空状态提示「还没设置长期偏好」；可更新 AI 推测时保留更新提示。完整长期状态仍在偏好页。 | ProfileTabUiTest.greetingShortcutsAndSectionsWithEmptyHistoryKeepNoSampleStats、TasteProfileUiTest.entryCard_emptyState_navigatesToProfileAndPersistsManualPreferences |
| 用餐复盘卡片（`profile_meal_ledger`） | 快捷入口「用餐复盘」，仅日常选餐场景启用；与今日顶栏复盘图标构成双入口。 | ProfileTabUiTest.ledgerAndBackupOpenFromProfileAndReturnBack、CampusEatsUiTest.homeShell_showsFiveTabsAndMealRecordsDualEntry |
| 常用取餐点卡片（`profile_pickup_points`） | 快捷入口「常用取餐点」，仅团购场景启用；不再在「常用管理」列表重复出现。 | ProfileTabUiTest.greetingShortcutsAndSectionsWithEmptyHistoryKeepNoSampleStats |
| 创作中心（`profile_creator`） | 「我的清单」分区「创作中心」，进入同校清单创作草稿（campus-lists creator）。 | ProfileTabUiTest.greetingShortcutsAndSectionsWithEmptyHistoryKeepNoSampleStats、CampusEatsUiTest.guestCanStartCampusListFromMerchantsAndResumeLocalDraftFromProfile |
| 作者账号入口（`author_account`） | 「我的清单」分区，沿用 `AuthorAccountSection` 与 `AuthorFeedbackSection`，未改动。 | AuthorAccountUiTest、AuthorFeedbackUiTest |
| 新增「发现同校清单」入口（`profile_my_lists`） | 「我的清单」分区首项，进入同校清单发现页；文案为「浏览、导入与关注同校清单，制作本机草稿」，与备份用途区分。`myListsEntry` slot 签名保留稳定，供 #492 接入内联清单。 | ProfileTabUiTest.greetingShortcutsAndSectionsWithEmptyHistoryKeepNoSampleStats |
| 今吃帮助（`profile_help`） | 「常用管理」分区，弹窗内模型 / 通知入口保留。 | ModelGettingStartedUiTest.freshInstallCanReadLocalHelpSkipAndReturnViaProfile |
| 从图文补充联系人（`profile_contact_extraction`） | 「常用管理」分区，条件不变。 | ProfileTabUiTest.greetingShortcutsAndSectionsWithEmptyHistoryKeepNoSampleStats |
| 商家停止分享请求（`profile_contact_report`） | 「常用管理」分区，文案为「按清单和商家提交，管理员核实」。 | ProfileTabUiTest.greetingShortcutsAndSectionsWithEmptyHistoryKeepNoSampleStats、ContactReportUiTest.guestCanSubmitAppReportCheckSupplementAndViewVerifiedResultWithoutAuthorLogin |
| 隐私与权限说明（`profile_privacy`） | 「常用管理」分区，点击打开既有隐私弹窗，弹窗内通知 / 模型入口不变。 | PrivacyDisclosureUiTest、ProfileTabUiTest.greetingShortcutsAndSectionsWithEmptyHistoryKeepNoSampleStats |
| 默认收货省份（`profile_province`） | 「常用管理」分区，仅团购场景启用；副标题显示当前省份或「未设置」。 | ProfileTabUiTest.deliveryOnlyHidesGroupAndPantryEntriesButKeepsMealAndPreferenceEntries、KeepAliveUiTest.profileShowsPendingBadge |
| 推荐候选池规则（`profile_pool_rules`） | 「常用管理」分区，仅日常选餐场景启用。 | ProfileTabUiTest.deliveryOnlyHidesGroupAndPantryEntriesButKeepsMealAndPreferenceEntries |
| 首页模块和显示顺序（`profile_meal_planning`） | 「常用管理」分区，条件不变。 | HomeHierarchyUiTest.disablingAllScenesKeepsPickupAndHomeSettingsButRemovesFeatureEntrances |
| 常用来源（`profile_sources`） | 「常用管理」分区，仅未启用团购场景时显示，跳通知与来源设置。 | HomeHierarchyUiTest.disablingAllScenesKeepsPickupAndHomeSettingsButRemovesFeatureEntrances |
| 群消息识别（`profile_notify`） | 「常用管理」分区，仅团购场景启用；后台保活待处理时显示错误色徽标（`profile_keepalive_badge`）。 | KeepAliveUiTest.profileShowsPendingBadge、ProfileTabUiTest.deliveryOnlyHidesGroupAndPantryEntriesButKeepsMealAndPreferenceEntries |
| AI 模型设置（`profile_byok`） | 「常用管理」分区，条件不变。 | ModelGettingStartedUiTest.presetGuidesKeyCreationAndSaveLeavesSourceLocal |
| 定时与提醒（`profile_schedule_reminder`） | 「常用管理」分区，仅囤货场景启用。 | ProfileTabUiTest.pantryOnlyHidesMealAndPreferenceEntriesButKeepsReminderEntry |
| 外链跳转引导（`profile_copy_guide`） | 「常用管理」分区，开关与「恢复每次引导」复位逻辑不变。 | ProfileTabUiTest.greetingShortcutsAndSectionsWithEmptyHistoryKeepNoSampleStats |
| 个人备份与恢复（`profile_backup`） | 「常用管理」分区，文案为「备份本机资料、规则包，可清空数据」；与同校清单的分享 / 导入用途分别表述。 | ProfileTabUiTest.ledgerAndBackupOpenFromProfileAndReturnBack、NavigationBaselineUiTest |
| 关于 / 更新入口（`profileUpdateEntry`） | 「关于」分区，沿用既有 `ProfileUpdateEntry`。 | CampusEatsUiTest、NavigationBaselineUiTest |

## 视觉与业务边界

ProfileVisualProofTest 使用 Robolectric API 35 原生绘制，在 `app/build/reports/profile` 输出 `light-360-empty.png`、`dark-320-empty.png`、`light-360-history.png`、`dark-320-history.png`。360dp 浅色与 320dp 深色分别检查问候卡、三格快捷入口、分区标签与入口排列；历史样例检查餐数、支出、店数三项真实概览。

问候概览只展示真实用餐记录派生的餐数、支出与店数；没有记录时不填示例统计，页面只保留问候与快捷入口。记录统计口径：餐数为记录条数，支出为已填价格记录合计，店数为绑定商家或未归属商家名快照的去重数量。

模块开关仍然只调整入口可见性，不删除业务数据：日常选餐场景关闭时隐藏复盘、偏好与候选池规则；团购场景关闭时隐藏省份、取餐点与群消息识别；囤货场景关闭时隐藏定时与提醒。场景全开时上述入口按分区显示。

未登录不弹作者登录窗，可直接进入饮食偏好页保存忌口、偏好、阶段性状态与预算；偏好数据落本地仓库，与作者账号相互独立。复盘从今日顶栏与「我的」快捷入口均可进入，二级页返回回到「我的」页。

## 局部业务差异（相对旧版页面）

- 偏好入口由整宽卡片压缩为快捷瓦片：长期状态 chips 不再在入口罗列，完整状态在偏好页查看；入口副标题只保留数量或空状态提示。
- 常用取餐点从「常用管理」列表移到快捷入口同排，避免重复。
- 「我的清单」首项为本次新增的发现 / 导入 / 关注入口；创作中心与作者账号保留在同一分区。`myListsEntry` slot 与 `authorAccountEntry` slot 签名保持稳定，#492 接入内联清单时不需要改动既有页面挂载。
- 本次未新增导航路由，`NavigationBaseline.kt` 与 `NavigationBaselineUiTest` 无需变更；既有 campus-lists 发现 / 创作路由复用。
