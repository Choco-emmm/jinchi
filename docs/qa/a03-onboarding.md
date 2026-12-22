# A03 新手引导验收

对应 A 版画面 12、13。首次使用判定保留旧版偏好回退及已有商家、活动、餐记、库存检查。

| 原入口 | 现入口及条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 今日内嵌引导卡 | 新装空库先显示独立欢迎页，隐藏顶栏和底栏。已有数据或旧设置直接进首页 | CampusEatsUiTest.freshInstallCanSkipOnboardingAndHomeSettingsStayAvailable、upgradeWithMerchantsAndNoPriorSettingsSilentlyCompletesOnboarding、UserPreferencesRepositoryTest.existingPreferencesSilentlySkipMealPlanningOnboarding |
| 设置习惯 | 开始使用今吃 → 场景多选。日常或追团启用时可选常用餐段。返回保留本次选择，完成才提交 | CampusEatsUiTest.chooseDeliveryAndMealsOfflineThenReplayWithoutReactivatingStartup |
| 已有个人备份 | 欢迎页 → 去恢复 → 数据备份与清单。主动选择恢复模式前不导入，不需要通知权限 | CampusEatsUiTest.backupReturnsToWelcomeAndPantryOnlySkipsShopsAndNotification、HomeHierarchyUiTest.startChoicesKeepRestoreIndependentOfNotificationAccess |
| 添加第一家店、在线选校 | 日常或追团启用时可手动加店或主动打开同校清单，离线可返回继续。返回和翻步不发起导入 | DiscoveryUiTest.offlineOnboardingCanBeSkippedAndContinuedLaterFromMerchantsTab |
| 接入群通知 | 仅启用追团才显示通知步骤，沿用群消息识别设置。未授权也可完成，不绑定来源 | NotifySettingsUiTest.inaccessibleSettingsOfferManualPathAndAllowReturn |
| 今吃帮助、模型配置 | 完成页 → 今吃帮助，保留我的 → 今吃帮助。无需配置模型 | ModelGettingStartedUiTest.freshInstallCanReadLocalHelpSkipAndReturnViaProfile |
| 先逛逛、首页设置 | 先逛逛跳过引导，不提交草稿。我的 → 首页模块和显示顺序 → 重看新手引导，退出回设置，不重置完成标记或重新提示 | CampusEatsUiTest.chooseDeliveryAndMealsOfflineThenReplayWithoutReactivatingStartup、freshDeliveryOnlyHasManualNextStepAndPermanentDismissal |

## 局部业务差异

原型五个场景对应正式偏好的三个开关。校园团餐与线上团购共用开团，日常翻牌与外卖共用日常，囤货单独开关。没有可独立保存的到店开关。常用餐段沿用现有偏好，夜宵仍是翻牌固定可选餐段。只选囤货或全关直接到完成页。保留首页排序、隐藏区块和来源设置。恢复、加店、同校清单和通知授权仍在原页面明确操作，跳过不会撤销用户已在这些页面完成的操作。

## 视觉记录

CampusEatsUiTest.lightGuide 和 narrowDarkGuide 使用 Robolectric API 35 原生绘制，输出至 app/build/reports/guide。浅色为 390 × 844 dp 常规字号，深色为 320 × 720 dp 1.5 倍字号。橘饱来自 A 版 prototype-pick.svg、prototype-loaf.svg，食物图沿用应用资源。主按钮在滚动区外，随安全区和输入法边距调整。真机输入法切换、系统返回手势、实际备份导入及升级安装留到同版 APK 验收。
