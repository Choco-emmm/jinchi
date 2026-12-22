# A01 全局导航验收

[ADR-0026](../adr/0026-app-navigation-and-page-hierarchy.md) 修订合并导航。这里核对应用外壳，页面内容分别在所属画面验收。

| 原入口 | 现入口与条件 | 应用宿主或页面用例 |
| --- | --- | --- |
| 开团·囤货 → 开团 | 开团场景开启后，今日右侧直接进入 | HomeHierarchyUiTest.groupOnlyKeepsOnlineMerchantsEvenWhenHomeSectionsAreHidden |
| 开团·囤货 → 囤货 | 囤货场景开启后，商家左侧直接进入 | HomeHierarchyUiTest.pantryOnlyShowsStockBetweenTodayAndMerchants |
| 原合并页两个子页签 | 都开启时按今日、开团、囤货、商家、我的排列，都关闭时保留今日、商家、我的及取餐待办 | CampusEatsUiTest.lightNavigation、HomeHierarchyUiTest.disablingAllScenesKeepsPickupAndHomeSettingsButRemovesFeatureEntrances |
| 我的 → 首页模块和显示顺序 | 沿用现有场景开关和首页偏好。关闭当前模块回今日，其他页按身份保存 | CampusEatsUiTest.disabledScenesHideOnlyRelatedQuickAddEntriesAndCanReopen、profileRemainsScrolledWhenDisabledTabsDisappearAndStateRestores、UserPreferencesRepositoryTest.existingPreferencesSilentlySkipMealPlanningOnboarding |
| 开团分区、囤货搜索、我的滚动 | 普通切换和保存实例状态恢复时保留 | CampusEatsUiTest.tabSwitchAndRestorationKeepIndependentGroupSegmentAndPantryQuery、profileRemainsScrolledWhenDisabledTabsDisappearAndStateRestores |
| 今日 → 待核实、现货 | 从今日直达目标页，旧筛选不遮挡 | CampusEatsUiTest.todayPendingShortcutOverridesPreviousGroupSelection、PantryEndToEndUiTest.homeCard_clickOpensPantryTabAndShowsBatch |
| 今日顶栏、我的 → 用餐复盘 | 日常场景启用时保留双入口与详情返回 | CampusEatsUiTest.homeShell_showsFiveTabsAndMealRecordsDualEntry |
| 合并页采购建议、智能捕获 | 开团和囤货各保留原采购建议和加号，取消不保存。监听异常时修复入口改为通知图标 | PurchaseAdviceUiTest.purchaseAdviceEntry_isSingleTopBarActionOnBothTabsWithoutBanners、CampusEatsUiTest.groupAndPantryPlusOfferExplicitPurposesWithoutSavingOnCancel |

## 视觉记录

CampusEatsUiTest.lightNavigation 和 narrowDarkNavigation 使用 Robolectric API 35 原生绘制，空库、已完成引导，分别为 360 × 800 dp 浅色常规字号和 320 × 720 dp 深色 1.5 倍字号。运行后查看 app/build/reports/navigation。两组截图可见笑脸碗、系统粗体标题和笔触、橘色描边加号、五个端正图标及文字，选中底完整。深色的碗沿与蒸汽使用暖白。CampusEatsThemeTest 单独检查主题与对比度。

顶栏加号在本批沿用智能捕获和授权流程。今日仍显示旧业务布局，页面操作与翻牌顺序由后续画面调整。实例恢复由 StateRestorationTester 模拟。系统旋转、正式升级和真实屏幕视觉留到同版 APK 验收。
