package com.campuseats.ui.merchant

import com.campuseats.ui.components.FoodArtTags
import androidx.compose.ui.test.hasTestTag
import com.campuseats.testutil.waitForNode
import android.content.Context
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.ui.CampusEatsApp
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 整壳回归：在真实 Room + `CampusEatsApp(container)` 里走「详情归档 → 返回列表 →
 * 只切「含已归档」Chip（不输入搜索词）→ 归档商家带「已归档」徽标与「恢复」按钮出现」。
 *
 * 不直接挂 `MerchantDirectory`、不在测试里伪造过滤，以覆盖 `MerchantManagementTab`
 * 的 filter 状态、仓库 Flow 重订阅与详情归档写库后的整条链路。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class MerchantArchiveListFullShellUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer
    private lateinit var targetId: String
    private val targetName = "Arch Me"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = TestFixtures.newTestDataStore(tempFolder.newFolder("archive_shell_prefs"), prefsScope)
        container = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope

        runBlocking {
            container.preferencesRepository.completeMealPlanningOnboarding()
            repeat(21) { index ->
                container.merchantRepository.createMerchant(
                    MerchantDraft(
                        name = "Active $index",
                        supplyMode = SupplyMode.DELIVERY,
                        stance = MerchantStance.TO_EXPLORE,
                        channels = emptyList(),
                    ),
                )
            }
            clock.advanceByMillis(60_000)
            val target = container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = targetName,
                    supplyMode = SupplyMode.ONLINE_BAKERY,
                    stance = MerchantStance.TO_EXPLORE,
                    channels = emptyList(),
                ),
            )
            targetId = target.merchant.id
        }
    }

    @Test
    fun merchantChoiceFromDetailUpdatesLibrary() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")
        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("merchant_card_$targetId").performClick()
        composeRule.waitForText("商家选图").performScrollTo().performClick()
        composeRule.waitForTag(FoodArtTags.pick("food_b01_rice_bread_plain")).performClick()
        composeRule.onNodeWithText("确认选图").performClick()
        val tag = FoodArtTags.image("food_b01_rice_bread_plain")
        composeRule.waitForNode(hasTestTag(tag), useUnmergedTree = true)
        composeRule.onNodeWithTag("merchant_detail_back").performClick()
        composeRule.waitForTag("merchant_card_$targetId")
        composeRule.waitForNode(hasTestTag(tag), useUnmergedTree = true)
        composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun archivingFromDetail_thenIncludeArchivedChip_revealsBadgedCardWithRestore() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")

        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForText("Active 0")

        // 从列表进入详情，归档并二次确认，再返回列表。
        composeRule.onNodeWithTag("merchant_card_$targetId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_more_menu_button").performClick()
        composeRule.onNodeWithTag("detail_archive_button").performClick()
        composeRule.onNodeWithTag("merchant_archive_confirm_button").performClick()
        composeRule.waitUntil(10_000L) {
            runBlocking { container.merchantRepository.getMerchant(targetId)?.merchant?.isArchived == true }
        }
        composeRule.waitForTag("merchant_detail_back").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        // 返回后保留滚动位置。筛选行在 LazyColumn 顶部，可能尚未进入组合。
        composeRule.waitForTag("merchant_list").performScrollToIndex(0)
        composeRule.waitForTag("merchant_filter_sheet_button")

        // 默认列表：归档商家被隐藏，也没有恢复入口。
        assertThat(
            composeRule.onAllNodesWithTag("merchant_card_$targetId").fetchSemanticsNodes()
        ).isEmpty()
        assertThat(
            composeRule.onAllNodesWithTag("merchant_restore_$targetId").fetchSemanticsNodes()
        ).isEmpty()

        // 只切筛选面板里的「含归档」，不输入任何搜索词。
        composeRule.onNodeWithTag("merchant_filter_sheet_button").performClick()
        composeRule.waitForText("含归档").performClick()
        composeRule.waitForIdle()

        composeRule.waitForTag("merchant_card_$targetId")
        // 不允许再用 performScrollTo() 兜底：只切 Chip 之后，被筛选进来的归档商家必须已经在视口内。
        // LazyColumn 会以「当前首个可见项」为锚点保持滚动位置，若筛选变化不回顶，归档项会插到
        // 视口上方，用户看到的就是「点了 Chip 但列表没变」（#178）。
        composeRule.onNodeWithTag("merchant_card_$targetId").assertIsDisplayed()
        composeRule.onAllNodesWithText("已归档").onFirst().assertExists()
        composeRule.onNodeWithTag("merchant_restore_$targetId").assertExists()
    }

    @Test
    fun includeArchivedChip_withQuery_keepsArchivedMerchantVisible() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")

        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForText("Active 0")

        // 先在详情里归档目标商家并返回。
        composeRule.onNodeWithTag("merchant_card_$targetId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_more_menu_button").performClick()
        composeRule.onNodeWithTag("detail_archive_button").performClick()
        composeRule.onNodeWithTag("merchant_archive_confirm_button").performClick()
        composeRule.waitUntil(10_000L) {
            runBlocking { container.merchantRepository.getMerchant(targetId)?.merchant?.isArchived == true }
        }
        composeRule.waitForTag("merchant_detail_back").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        // 返回后保留滚动位置。筛选行在 LazyColumn 顶部，可能尚未进入组合。
        composeRule.waitForTag("merchant_list").performScrollToIndex(0)
        composeRule.waitForTag("merchant_filter_sheet_button")

        composeRule.onNodeWithTag("merchant_filter_sheet_button").performClick()
        composeRule.waitForText("含归档").performClick()
        composeRule.waitForTag("merchant_card_$targetId")

        // 对照：Chip 打开后再输入商家名，归档商家仍可见、恢复入口仍在。
        composeRule.onNodeWithTag("merchant_search_input").performTextInput("Arch")
        composeRule.waitForTag("merchant_card_$targetId")
        composeRule.onNodeWithText(targetName).assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_restore_$targetId").assertExists()
    }

    @Test
    fun foodArtUpdatesWhenThirdIndependentMealArrivesAndMatchesDetail() {
        fun recordMeal() = runBlocking {
            container.mealRecordRepository.upsert(
                MealRecordDraft(merchantId = targetId, itemNames = listOf("蓝莓贝果")),
            )
        }
        repeat(2) { recordMeal() }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")
        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("merchant_list").performScrollToNode(hasTestTag("merchant_card_$targetId"))
        composeRule.waitForTag("merchant_card_$targetId").assertIsDisplayed()
        val art = FoodArtTags.image("food_b03_bagel_plain")
        composeRule.onNodeWithTag(art, useUnmergedTree = true).assertDoesNotExist()
        recordMeal()
        composeRule.waitForTag("merchant_list").performScrollToNode(hasTestTag("merchant_card_$targetId"))
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodesWithTag(art, useUnmergedTree = true).fetchSemanticsNodes().size == 1
        }
        composeRule.onNodeWithTag(art, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_card_$targetId").performClick()
        composeRule.waitForTag("merchant_detail_back")
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodesWithTag("merchant_list").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag(art, useUnmergedTree = true).fetchSemanticsNodes().size == 1
        }
        composeRule.onNodeWithTag(art, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h900dp")
    fun foodArtFromAliasFollowsMerchantThroughScrollAndDetail() {
        clock.advanceByMillis(60_000)
        val id = runBlocking {
            container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "小店",
                    aliases = listOf("小店贝果"),
                    supplyMode = SupplyMode.ONLINE_BAKERY,
                    stance = MerchantStance.TO_EXPLORE,
                    channels = emptyList(),
                ),
            ).merchant.id
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")
        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        val art = FoodArtTags.image("food_b03_bagel_plain")
        composeRule.waitForTag("merchant_list")
            .performScrollToNode(hasTestTag("merchant_card_$id"))
        composeRule.waitForTag("merchant_card_$id")
        composeRule.waitForNode(hasTestTag(art), useUnmergedTree = true)
        composeRule.onNodeWithTag(art, useUnmergedTree = true).assertIsDisplayed()
        // 小店排在列表靠前：滚到列表末尾后离屏，再滚回它仍显示同一张贝果插画。
        composeRule.onNodeWithTag("merchant_list").performScrollToIndex(25)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(art, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("merchant_list")
            .performScrollToNode(hasTestTag("merchant_card_$id"))
        composeRule.waitForNode(hasTestTag(art), useUnmergedTree = true)
        composeRule.onNodeWithTag(art, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_card_$id").performClick()
        composeRule.waitForTag("merchant_detail_back")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(art, useUnmergedTree = true).assertIsDisplayed()
    }
}
