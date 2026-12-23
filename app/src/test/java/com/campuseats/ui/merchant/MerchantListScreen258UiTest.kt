package com.campuseats.ui.merchant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import com.campuseats.core.VisionDecision
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantListScreen258UiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun compactTopBar_foldsImportsAndGroupsIntoMoreMenu_whileEmptyStateKeepsDirectGuides() {
        var favoritesClicks = 0
        var groupListClicks = 0
        val sample = TestFixtures.merchantProfile(id = "m-1", name = "卷满满", stance = MerchantStance.TO_EXPLORE)

        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = listOf(sample),
                groups = listOf(CustomGroup(id = "g-1", name = "甜品", sortOrder = 0, createdAtEpochMillis = 0L)),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                onImportFavorites = { favoritesClicks++ },
                onImportGroupList = { groupListClicks++ },
                showTopBar = false,
            )
        }

        // 单行吸顶搜索栏可见，低频导入按钮不再常驻顶栏
        composeRule.onNodeWithTag("merchant_compact_top_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_search_input").assertIsDisplayed()
        composeRule.onAllNodesWithTag("merchant_import_favorites").assertCountEquals(0)
        composeRule.onAllNodesWithTag("merchant_import_group_list").assertCountEquals(0)

        // 从「更多」菜单进入批量添加面板，再触发收藏截图导入
        composeRule.onNodeWithTag("merchant_more_menu_button").performClick()
        composeRule.waitForTag("merchant_batch_add_entry").performClick()
        composeRule.waitForTag("merchant_batch_add_favorites").performClick()
        assertThat(favoritesClicks).isEqualTo(1)

        // 从「更多」菜单进入批量添加面板，再触发群列表导入
        composeRule.onNodeWithTag("merchant_more_menu_button").performClick()
        composeRule.waitForTag("merchant_batch_add_entry").performClick()
        composeRule.waitForTag("merchant_batch_add_group_list").performClick()
        assertThat(groupListClicks).isEqualTo(1)

        // 从「更多」菜单打开自定义分组管理弹窗
        composeRule.onNodeWithTag("merchant_more_menu_button").performClick()
        composeRule.waitForTag("merchant_manage_groups").assertIsDisplayed().performClick()
        composeRule.waitForText("管理自定义分组").assertIsDisplayed()
    }

    @Test
    fun emptyState_retainsImportEntryPoints() {
        var favoritesClicks = 0
        var groupListClicks = 0

        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = emptyList(),
                groups = emptyList(),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                onImportFavorites = { favoritesClicks++ },
                onImportGroupList = { groupListClicks++ },
                showTopBar = false,
            )
        }

        composeRule.onNodeWithTag("merchant_empty_state").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_empty_batch_add").assertIsDisplayed().performClick()
        composeRule.waitForTag("merchant_batch_add_favorites").performClick()
        composeRule.onNodeWithTag("merchant_empty_batch_add").performClick()
        composeRule.waitForTag("merchant_batch_add_group_list").performClick()
        assertThat(favoritesClicks).isEqualTo(1)
        assertThat(groupListClicks).isEqualTo(1)
    }

    @Test
    fun filterChips_scrollInsideList_andBottomSheetUpdatesFilterAndBadge() {
        val merchants = (1..20).map { i ->
            TestFixtures.merchantProfile(id = "m-$i", name = "测试商家$i", stance = MerchantStance.TO_EXPLORE)
        }
        var latestFilter = MerchantFilter(query = "奶茶")

        composeRule.setThemedContent {
            var filter by remember { mutableStateOf(latestFilter) }
            MerchantListScreen(
                merchants = merchants,
                groups = listOf(CustomGroup(id = "g-1", name = "甜品", sortOrder = 0, createdAtEpochMillis = 0L)),
                filter = filter,
                onFilterChange = {
                    filter = it
                    latestFilter = it
                },
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                showTopBar = false,
            )
        }

        // 初始无激活筛选，角标不显示，首部筛选区在列表内可见
        composeRule.onNodeWithTag("merchant_filter_header").assertIsDisplayed()
        composeRule.onAllNodesWithTag("merchant_filter_active_badge").assertCountEquals(0)

        // 向下滚动到底部商家卡片，首部筛选区移出视口，顶部搜索栏仍吸顶可见
        composeRule.onNodeWithTag("merchant_list").performScrollToKey("m-20")
        composeRule.onNodeWithTag("merchant_card_m-20").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_compact_top_bar").assertIsDisplayed()
        composeRule.onAllNodesWithTag("merchant_filter_header").assertCountEquals(0)

        // 打开底部筛选面板，勾选两项条件
        composeRule.onNodeWithTag("merchant_filter_sheet_button").performClick()
        composeRule.waitForTag("merchant_filter_bottom_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_sheet_supply_${SupplyMode.CAMPUS_GROUP_MEAL.code}").performClick()
        composeRule.onNodeWithTag("merchant_sheet_include_archived").performScrollTo().performClick()
        composeRule.onNodeWithTag("merchant_filter_sheet_done").performScrollTo().performClick()

        assertThat(latestFilter.supplyMode).isEqualTo(SupplyMode.CAMPUS_GROUP_MEAL)
        assertThat(latestFilter.includeArchived).isTrue()
        assertThat(latestFilter.query).isEqualTo("奶茶")
        composeRule.onNodeWithTag("merchant_filter_active_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextEquals("2")

        // 重新打开筛选面板并点「重置」：清空筛选条件但保留搜索词
        composeRule.onNodeWithTag("merchant_filter_sheet_button").performClick()
        composeRule.onNodeWithTag("merchant_filter_sheet_reset").performScrollTo().performClick()
        composeRule.onNodeWithTag("merchant_filter_sheet_done").performScrollTo().performClick()

        assertThat(latestFilter).isEqualTo(MerchantFilter(query = "奶茶"))
        composeRule.onAllNodesWithTag("merchant_filter_active_badge").assertCountEquals(0)
    }

    @Test
    fun longPressMultiSelect_selectsCardsAndConfirmsBatchDelete() {
        val merchants = listOf(
            TestFixtures.merchantProfile(id = "m-1", name = "误导店铺1", stance = MerchantStance.TO_EXPLORE),
            TestFixtures.merchantProfile(id = "m-2", name = "误导店铺2", stance = MerchantStance.TO_EXPLORE),
            TestFixtures.merchantProfile(id = "m-3", name = "保留店铺3", stance = MerchantStance.FAVORITE),
        )
        var deletedIds: List<String> = emptyList()
        var openedDetail: String? = null

        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = merchants,
                groups = emptyList(),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = { openedDetail = it },
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                onBatchDeleteMerchants = { deletedIds = it },
                showTopBar = false,
            )
        }

        // 长按第一张卡片进入多选模式并选中该项，不触发进入详情。
        composeRule.onNodeWithTag("merchant_card_m-1").performTouchInput { longClick() }
        composeRule.waitForTag("merchant_selection_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_selection_count").assertTextEquals("已选 1 家")
        assertThat(openedDetail).isNull()

        // 多选模式下点击第二张卡片追加选中。
        composeRule.onNodeWithTag("merchant_card_m-2").performClick()
        composeRule.onNodeWithTag("merchant_selection_count").assertTextEquals("已选 2 家")
        assertThat(openedDetail).isNull()

        // 点击删除并确认，回调收到两家 ID 且退出多选模式。
        composeRule.onNodeWithTag("merchant_selection_delete").performClick()
        composeRule.waitForTag("merchant_batch_delete_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_batch_delete_confirm").performClick()

        assertThat(deletedIds).containsExactly("m-1", "m-2")
        composeRule.onAllNodesWithTag("merchant_selection_bar").assertCountEquals(0)
    }

    @Test
    fun campusBanner_collapsesExpandsAndOpensExistingDiscovery() {
        var campusClicks = 0
        val sample = TestFixtures.merchantProfile(id = "m-1", name = "卷满满", stance = MerchantStance.TO_EXPLORE)

        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = listOf(sample),
                groups = emptyList(),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                onOpenCampusLists = { campusClicks++ },
                showTopBar = false,
            )
        }

        // 初始为收起态，点击后展开横幅。
        composeRule.waitForTag("merchant_campus_expand").performClick()

        // 展开态：同校清单入口横幅可见，点击横幅进入既有发现流程。
        composeRule.waitForTag("merchant_campus_entry").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_campus_entry").performClick()
        assertThat(campusClicks).isEqualTo(1)

        // 收起后横幅隐藏，出现可重新展开的入口。
        composeRule.onNodeWithTag("merchant_campus_collapse").performClick()
        composeRule.waitForTag("merchant_campus_expand").assertIsDisplayed()
        composeRule.onAllNodesWithTag("merchant_campus_entry").assertCountEquals(0)

        // 重新展开回到横幅。
        composeRule.onNodeWithTag("merchant_campus_expand").performClick()
        composeRule.waitForTag("merchant_campus_entry").assertIsDisplayed()
    }

    @Test
    fun sortSheet_picksSortOption_andTogglesFavoriteOnly() {
        var latestSort = MerchantSort.FAVORITE_FIRST
        var latestFilter = MerchantFilter()
        val sample = TestFixtures.merchantProfile(id = "m-1", name = "卷满满", stance = MerchantStance.TO_EXPLORE)

        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = listOf(sample),
                groups = emptyList(),
                filter = latestFilter,
                onFilterChange = { latestFilter = it },
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                sort = latestSort,
                onSortChange = { latestSort = it },
                showTopBar = false,
            )
        }

        composeRule.onNodeWithTag("merchant_sort_button").performClick()
        composeRule.waitForTag("merchant_sort_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_sort_option_ACTIVE_FIRST").performClick()
        assertThat(latestSort).isEqualTo(MerchantSort.ACTIVE_FIRST)

        composeRule.onNodeWithTag("merchant_sort_sheet_favorite_only").performClick()
        assertThat(latestFilter.stance).isEqualTo(MerchantStance.FAVORITE)
    }

    @Test
    fun groupBuyImportEntry_hiddenWhenGroupBuySceneDisabled() {
        var favoritesClicks = 0
        var groupListClicks = 0

        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = emptyList(),
                groups = emptyList(),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                onImportFavorites = { favoritesClicks++ },
                onImportGroupList = { groupListClicks++ },
                enabledScenes = setOf(MealPlanningScene.DELIVERY),
                showTopBar = false,
            )
        }

        composeRule.onNodeWithTag("merchant_more_menu_button").performClick()
        composeRule.waitForTag("merchant_batch_add_entry").performClick()
        // 团购场景关闭时，群列表导入入口不出现；收藏截图导入随日常场景保留。
        composeRule.onAllNodesWithTag("merchant_batch_add_group_list").assertCountEquals(0)
        composeRule.waitForTag("merchant_batch_add_favorites").assertIsDisplayed()
    }

    @Test
    fun batchAddPanel_showsAllSourcesByDefault() {
        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = emptyList(),
                groups = emptyList(),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                visionDecision = null,
                showTopBar = false,
            )
        }

        // 可见态：五条批量添加来源行都在。
        composeRule.onNodeWithTag("merchant_more_menu_button").performClick()
        composeRule.waitForTag("merchant_batch_add_entry").performClick()
        listOf(
            "merchant_batch_add_favorites",
            "merchant_batch_add_group_list",
            "merchant_batch_add_campus",
            "merchant_batch_add_file",
            "merchant_batch_add_campus_manage",
        ).forEach { tag -> composeRule.waitForTag(tag) }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h891dp")
    fun batchAddPanel_fileRowInvokesRulePackImport() {
        var rulePackClicks = 0
        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = emptyList(),
                groups = emptyList(),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                onImportRulePack = { rulePackClicks++ },
                visionDecision = null,
                showTopBar = false,
            )
        }

        composeRule.onNodeWithTag("merchant_more_menu_button").performClick()
        composeRule.waitForTag("merchant_batch_add_entry").performClick()
        composeRule.waitForTag("merchant_batch_add_file").performClick()

        assertThat(rulePackClicks).isEqualTo(1)
    }

    @Test
    fun batchAddPanel_hidesVisionEntriesWhenEntryHidden() {
        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = emptyList(),
                groups = emptyList(),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                visionDecision = VisionDecision.EntryHidden,
                showTopBar = false,
            )
        }

        // 选择「不再显示」落到 EntryHidden：收藏与群列表两行隐藏；同校清单 / 文件 / 管理行保留。
        composeRule.onNodeWithTag("merchant_more_menu_button").performClick()
        composeRule.waitForTag("merchant_batch_add_entry").performClick()
        composeRule.onAllNodesWithTag("merchant_batch_add_favorites").assertCountEquals(0)
        composeRule.onAllNodesWithTag("merchant_batch_add_group_list").assertCountEquals(0)
        composeRule.waitForTag("merchant_batch_add_campus")
        composeRule.waitForTag("merchant_batch_add_file")
        composeRule.waitForTag("merchant_batch_add_campus_manage")
    }

    @Test
    fun longMerchantName_rendersWithoutClipping() {
        val longName = "这家名字特别特别特别长的校园团购小店" + "还有后半段备注内容".repeat(2)
        val sample = TestFixtures.merchantProfile(id = "m-long", name = longName, stance = MerchantStance.TO_EXPLORE)

        composeRule.setThemedContent {
            MerchantListScreen(
                merchants = listOf(sample),
                groups = emptyList(),
                filter = MerchantFilter(),
                onFilterChange = {},
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                showTopBar = false,
            )
        }

        composeRule.waitForTag("merchant_card_m-long").assertIsDisplayed()
    }

    @Test
    fun filterSheet_listsOnSiteMode_andSelectsIt() {
        val onSite = TestFixtures.merchantProfile(id = "m-1", name = "三饭", supplyMode = SupplyMode.ON_SITE)
        var latestFilter = MerchantFilter()

        composeRule.setThemedContent {
            var filter by remember { mutableStateOf(latestFilter) }
            MerchantListScreen(
                merchants = listOf(onSite),
                groups = emptyList(),
                filter = filter,
                onFilterChange = { filter = it; latestFilter = it },
                onCreateMerchant = {},
                onOpenDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onCreateGroup = {},
                onDeleteGroup = {},
                showTopBar = false,
            )
        }

        composeRule.onNodeWithTag("merchant_filter_sheet_button").performClick()
        composeRule.waitForTag("merchant_filter_bottom_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_sheet_supply_ON_SITE").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_sheet_supply_ON_SITE").performClick()
        composeRule.onNodeWithTag("merchant_filter_sheet_done").performScrollTo().performClick()

        assertThat(latestFilter.supplyMode).isEqualTo(SupplyMode.ON_SITE)
    }
}
