package com.campuseats.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class CatalogImportSuccessGuideUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveGoal_neverSelectsGroupBuyWhenNoGroupBuyMerchants() {
        val goal = resolveImportGuideGoal(
            enabledScenes = setOf(MealPlanningScene.GROUP_BUYS, MealPlanningScene.DELIVERY),
            draftScenes = setOf(MealPlanningScene.GROUP_BUYS),
            hasGroupBuyMerchants = false,
        )
        assertThat(goal).isEqualTo(ImportGuideGoal.BROWSE)

        val flipFallback = resolveImportGuideGoal(
            enabledScenes = setOf(MealPlanningScene.GROUP_BUYS, MealPlanningScene.DELIVERY),
            draftScenes = emptySet(),
            hasGroupBuyMerchants = false,
        )
        assertThat(flipFallback).isEqualTo(ImportGuideGoal.FLIP)
    }

    @Test
    fun resolveGoal_prioritizesGroupBuyWhenMerchantsPresentAndGoalMatches() {
        val goal = resolveImportGuideGoal(
            enabledScenes = setOf(MealPlanningScene.DELIVERY),
            draftScenes = setOf(MealPlanningScene.GROUP_BUYS),
            hasGroupBuyMerchants = true,
        )
        assertThat(goal).isEqualTo(ImportGuideGoal.GROUP_BUY)
    }

    @Test
    fun zeroNewImportMessage_distinguishesExistingAndSupplemented() {
        val allExisting = CatalogImportSuccessState(
            listName = "大学城食单",
            subtitle = "广工 · 大学城",
            newlyAddedCount = 0,
            updatedExistingCount = 0,
            skippedCount = 3,
            items = emptyList(),
        )
        assertThat(zeroNewImportMessage(allExisting)).contains("未新增")
        assertThat(zeroNewImportMessage(allExisting)).contains("3")

        val supplementedOnly = allExisting.copy(updatedExistingCount = 2, skippedCount = 1)
        assertThat(zeroNewImportMessage(supplementedOnly)).contains("未新增")
        assertThat(zeroNewImportMessage(supplementedOnly)).contains("补充 2 家已有商家")
        assertThat(zeroNewImportMessage(supplementedOnly)).contains("跳过 1 家")

        val skippedAll = allExisting.copy(skippedCount = 0)
        assertThat(zeroNewImportMessage(skippedAll)).isEqualTo("已跳过全部商家")
    }

    @Test
    fun guideWithGroupBuys_distinguishesNewAndExisting_andSupportsSingleAndBatchLink() {
        val state = CatalogImportSuccessState(
            listName = "大学城食单",
            subtitle = "广工 · 大学城校区",
            newlyAddedCount = 2,
            updatedExistingCount = 1,
            skippedCount = 1,
            items = listOf(
                ImportedMerchantItem(
                    localId = "m1",
                    name = "老王黄焖鸡",
                    supplyModeCode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                    locationSummary = "广工三饭 · 南门",
                    isNew = true,
                    hasContact = true,
                ),
                ImportedMerchantItem(
                    localId = "m2",
                    name = "青禾轻食",
                    supplyModeCode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                    locationSummary = "广工南门",
                    isNew = false,
                    hasContact = false,
                ),
                ImportedMerchantItem(
                    localId = "m3",
                    name = "泰岛蛋",
                    supplyModeCode = SupplyMode.ON_SITE.code,
                    locationSummary = "三饭二楼",
                    isNew = true,
                    hasContact = false,
                ),
            ),
        )
        var linkedId: String? = null
        var openedId: String? = null
        var batchClicked = false
        var skipped = false

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                CatalogImportSuccessGuide(
                    state = state,
                    goal = ImportGuideGoal.GROUP_BUY,
                    boundMerchantIds = setOf("m2"),
                    onLinkMerchant = { linkedId = it },
                    onBatchLink = { batchClicked = true },
                    onOpenMerchant = { openedId = it },
                    onStartFlipping = {},
                    onBrowseList = {},
                    onSkipLater = { skipped = true },
                )
            }
        }

        composeRule.onNodeWithTag("catalog_import_success_guide").assertIsDisplayed()
        composeRule.onNodeWithText("新收录 2 家", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("补充已有 1 家", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("catalog_import_group_section").assertIsDisplayed()
        composeRule.onNodeWithText("已关联", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("catalog_import_link_m1").performClick()
        assertThat(linkedId).isEqualTo("m1")

        composeRule.onNodeWithTag("catalog_import_merchant_row_m1").performClick()
        assertThat(openedId).isEqualTo("m1")

        composeRule.onNodeWithTag("catalog_import_batch_link").performClick()
        assertThat(batchClicked).isTrue()

        composeRule.onNodeWithTag("catalog_import_skip_later").performClick()
        assertThat(skipped).isTrue()
    }

    @Test
    fun guideWithoutGroupBuys_doesNotShowGroupLinking() {
        val state = CatalogImportSuccessState(
            listName = "食堂好店",
            subtitle = "东区",
            newlyAddedCount = 2,
            updatedExistingCount = 0,
            skippedCount = 0,
            items = listOf(
                ImportedMerchantItem("m1", "泰岛蛋", SupplyMode.ON_SITE.code, "三饭二楼", isNew = true, hasContact = false),
                ImportedMerchantItem("m2", "西北面馆", SupplyMode.DELIVERY.code, "二饭一楼", isNew = true, hasContact = false),
            ),
        )
        var flipped = false
        var browsed = false

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                CatalogImportSuccessGuide(
                    state = state,
                    goal = ImportGuideGoal.FLIP,
                    boundMerchantIds = emptySet(),
                    onLinkMerchant = {},
                    onBatchLink = {},
                    onOpenMerchant = {},
                    onStartFlipping = { flipped = true },
                    onBrowseList = { browsed = true },
                    onSkipLater = {},
                )
            }
        }

        composeRule.onNodeWithTag("catalog_import_group_section").assertDoesNotExist()
        composeRule.onNodeWithTag("catalog_import_batch_link").assertDoesNotExist()
        composeRule.onNodeWithText("关联群", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("入群", substring = true).assertDoesNotExist()

        composeRule.onNodeWithTag("catalog_import_primary_action").performClick()
        assertThat(flipped).isTrue()

        composeRule.onNodeWithTag("catalog_import_secondary_action").performClick()
        assertThat(browsed).isTrue()
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi", fontScale = 1.4f)
    fun guideNarrowScreenLargeFontDarkMode_rendersReachableActions() {
        val state = CatalogImportSuccessState(
            listName = "超长食单名称测试大学城周边美食团餐合集",
            subtitle = "广工 · 大学城校区",
            newlyAddedCount = 1,
            updatedExistingCount = 0,
            skippedCount = 0,
            items = listOf(
                ImportedMerchantItem(
                    localId = "m1",
                    name = "老王超长名称黄焖鸡米饭校园团餐专门店",
                    supplyModeCode = SupplyMode.CAMPUS_GROUP_MEAL.code,
                    locationSummary = "广工三饭一楼东侧南门",
                    isNew = true,
                    hasContact = true,
                ),
            ),
        )

        composeRule.setContent {
            CampusEatsTheme(darkTheme = true) {
                CatalogImportSuccessGuide(
                    state = state,
                    goal = ImportGuideGoal.GROUP_BUY,
                    boundMerchantIds = emptySet(),
                    onLinkMerchant = {},
                    onBatchLink = {},
                    onOpenMerchant = {},
                    onStartFlipping = {},
                    onBrowseList = {},
                    onSkipLater = {},
                )
            }
        }

        composeRule.onNodeWithTag("catalog_import_success_guide").assertIsDisplayed()
        composeRule.onNodeWithTag("catalog_import_primary_action").assertIsDisplayed()
        composeRule.onNodeWithTag("catalog_import_skip_later").assertIsDisplayed()
    }

    @Test
    fun primaryBatchLinkCta_updatesLiveAsMerchantsAreLinked() {
        val state = CatalogImportSuccessState(
            listName = "大学城食单",
            subtitle = "广工",
            newlyAddedCount = 3,
            updatedExistingCount = 0,
            skippedCount = 0,
            items = listOf(
                ImportedMerchantItem("m1", "晴日饭堂", SupplyMode.CAMPUS_GROUP_MEAL.code, "三饭", true, true),
                ImportedMerchantItem("m2", "云杉食坊", SupplyMode.CAMPUS_GROUP_MEAL.code, "西门", true, true),
                ImportedMerchantItem("m3", "南风手作", SupplyMode.CAMPUS_GROUP_MEAL.code, "东门", true, true),
            ),
        )
        val boundState = androidx.compose.runtime.mutableStateOf(emptySet<String>())
        var doneClicked = false

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                CatalogImportSuccessGuide(
                    state = state,
                    goal = ImportGuideGoal.GROUP_BUY,
                    boundMerchantIds = boundState.value,
                    onLinkMerchant = {},
                    onBatchLink = {},
                    onOpenMerchant = {},
                    onStartFlipping = {},
                    onBrowseList = {},
                    onSkipLater = { doneClicked = true },
                )
            }
        }

        composeRule.onNodeWithText("批量关联 3 家团餐店").assertIsDisplayed()
        composeRule.runOnIdle { boundState.value = setOf("m1") }
        composeRule.onNodeWithText("批量关联 2 家团餐店").assertIsDisplayed()
        composeRule.runOnIdle { boundState.value = setOf("m1", "m2") }
        composeRule.onNodeWithText("关联 南风手作").assertIsDisplayed()
        composeRule.runOnIdle { boundState.value = setOf("m1", "m2", "m3") }
        composeRule.onNodeWithText("完成，去看看").assertIsDisplayed().performClick()
        assertThat(doneClicked).isTrue()
        composeRule.onNodeWithTag("catalog_import_batch_link").assertDoesNotExist()
    }
}
