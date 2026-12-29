package com.campuseats.ui

import com.campuseats.ui.components.FoodArtTags
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.campuseats.testutil.TestFixtures
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.RecommendationPoolPolicy
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForNode
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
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
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class PantryEndToEndUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer
    private var merchantId: String = ""

    private companion object {
        const val ITEM_ID = "pantry-1"
        const val ITEM_NAME = "冷冻贝果"
    }

    private fun openContainer() {
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resourceRule.prefsScope = prefsScope
        container = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(tempFolder.root, prefsScope)),
            externalLaunchPort = FakeExternalLaunchPort(),
        )
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        resourceRule.database = database
        openContainer()

        runBlocking {
            val profile = container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "面包房",
                    supplyMode = SupplyMode.ONLINE_BAKERY,
                    channels = emptyList(),
                ),
            )
            merchantId = profile.merchant.id
            val today = clock.today().toEpochDay().toInt()
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = ITEM_ID,
                    merchantId = merchantId,
                    itemName = ITEM_NAME,
                    quantity = 1,
                    unit = "袋",
                    storageType = PantryStorageType.FREEZER,
                    producedOnEpochDay = today - 3,
                    expiresOnEpochDay = today + 1,
                    reminderDaysBefore = 7,
                    referencePriceCents = 1200,
                ),
            )
        }
    }

    private fun currentEntity() = runBlocking {
        database.pantryItemDao().getById(ITEM_ID)!!
    }

    private fun entity(id: String) = runBlocking {
        database.pantryItemDao().getById(id)!!
    }

    @Test
    fun previewCancelConfirmAndResetAcrossPantryLayouts() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("home_pantry_card").performClick()
        fun open() = composeRule.waitForTag("pantry_card_$ITEM_ID").performClick()
        fun preview() {
            composeRule.waitForText("商品选图").performScrollTo().performClick()
            composeRule.waitForTag(FoodArtTags.pick("food_b01_rice_bread_plain")).performClick()
            composeRule.waitForTag(FoodArtTags.preview("food_b01_rice_bread_plain"))
        }
        fun close() = composeRule.waitForTag("pantry_cancel_button").performClick()
        fun art(id: String) = composeRule.waitForNode(hasTestTag(FoodArtTags.image(id)), useUnmergedTree = true)
        open()
        preview()
        composeRule.onNodeWithTag(FoodArtTags.CANCEL).performClick()
        close()
        art("food_b03_bagel_plain")
        open()
        preview()
        composeRule.onNodeWithText("确认选图").performClick()
        composeRule.waitForNode(hasTestTag(FoodArtTags.chosen("food_b01_rice_bread_plain")), useUnmergedTree = true)
        close()
        art("food_b01_rice_bread_plain")
        composeRule.waitForText("列表").performScrollTo().performClick()
        composeRule.waitForText("食品架")
        art("food_b01_rice_bread_plain")
        composeRule.waitForText(ITEM_NAME).performClick()
        composeRule.waitForText("商品选图").performScrollTo().performClick()
        composeRule.waitForText("恢复自动").performClick()
        composeRule.onNodeWithText("确认选图").performClick()
        composeRule.waitForNode(hasTestTag(FoodArtTags.chosen(null)), useUnmergedTree = true)
        close()
        art("food_b03_bagel_plain")
    }

    @Test
    fun layout_gridShowsBatchAndSurvivesRestart() {
        val mounted = mutableStateOf(true)
        composeRule.setContent { if (mounted.value) CampusEatsApp(container = container) }
        composeRule.waitForTag("home_pantry_card").performClick()
        composeRule.waitForText("列表").performScrollTo().performClick()
        composeRule.waitForText("食品架")
        val listRow = hasAnyAncestor(hasTestTag("pantry_card_$ITEM_ID")) and
            hasText(ITEM_NAME) and hasText("冷冻 · 面包房")
        composeRule.waitForNode(listRow)
        composeRule.onNode(listRow).assertIsDisplayed()
        composeRule.onNodeWithText("食品架").performScrollTo().performClick()
        composeRule.waitForNode(hasTestTag("pantry_card_$ITEM_ID") and hasText("1 天后到期"))
        composeRule.waitForNode(hasTestTag(FoodArtTags.image("food_b03_bagel_plain")), useUnmergedTree = true)
        composeRule.onNodeWithTag("pantry_card_$ITEM_ID")
            .assert(hasText(ITEM_NAME) and hasText("1 天后到期"))
        composeRule.onNodeWithTag(FoodArtTags.merchant(ITEM_ID)).assert(hasText("面包房"))
        composeRule.onNodeWithTag(FoodArtTags.quantity(ITEM_ID), useUnmergedTree = true)
            .assert(hasText("1 袋"))
        composeRule.onNodeWithTag("tab_GROUP_BUYS").performClick()
        composeRule.onNodeWithTag("tab_PANTRY").performClick()
        composeRule.waitForText("列表").assertIsDisplayed()

        composeRule.runOnIdle { mounted.value = false }
        composeRule.waitForIdle()
        runBlocking { prefsScope.coroutineContext.job.cancelAndJoin() }
        openContainer()
        composeRule.runOnIdle { mounted.value = true }
        composeRule.waitForTag("home_pantry_card").performClick()
        composeRule.waitForText("列表").assertIsDisplayed()
        composeRule.waitForTag("pantry_card_$ITEM_ID").assert(hasText(ITEM_NAME) and hasText("1 天后到期"))
    }

    @Test
    fun depletedFilterKeepsNumberedBatchAndItsArtAcrossLayouts() {
        runBlocking {
            val pantry = container.pantryRepository
            pantry.upsert(
                PantryItemDraft(
                    id = "old", merchantId = merchantId, itemName = "111", quantity = 1,
                    unit = "份", storageType = PantryStorageType.FREEZER, recognizedSpec = "青苹果米堡",
                ),
            )
            pantry.consumeOne("old")
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("home_pantry_card").performClick()
        composeRule.waitForTag("pantry_partition_history").performClick()
        val oldBatch = hasAnyAncestor(hasTestTag("pantry_card_old"))
        composeRule.waitForNode(oldBatch and hasText("111"), useUnmergedTree = true)
        for (mode in listOf("按食品", "按商家")) {
            composeRule.onNodeWithText(mode, substring = true).performClick()
            composeRule.waitForNode(oldBatch and hasText("111"), useUnmergedTree = true)
            composeRule.onNodeWithTag("pantry_partition_history").assertIsSelected()
            composeRule.onNode(oldBatch and hasText("111"), useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("pantry_card_$ITEM_ID").assertDoesNotExist()
            composeRule.onNode(oldBatch and hasTestTag(FoodArtTags.image("food_b02_apple")), useUnmergedTree = true)
                .assertIsDisplayed()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun layout_searchKeepsExpiryOrderAndEditsOnlySelectedLongNamedBatch() {
        val longName = "手工烘焙低糖少油早餐家庭分享装独立包装每日现做限量供应".repeat(2) + "斑斓素米"
        runBlocking {
            val batch = PantryItemDraft(
                id = "later",
                merchantId = merchantId,
                itemName = longName,
                quantity = 6,
                unit = "个",
                storageType = PantryStorageType.FREEZER,
                expiresOnEpochDay = clock.today().toEpochDay().toInt() + 5,
            )
            container.pantryRepository.upsert(batch)
            container.pantryRepository.upsert(
                batch.copy(id = "first", quantity = 4, expiresOnEpochDay = clock.today().toEpochDay().toInt() + 2),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("home_pantry_card").performClick()
        composeRule.onNodeWithContentDescription("搜索囤货").performClick()
        composeRule.waitForTag("pantry_search_input").performTextReplacement("斑斓")
        composeRule.waitForNode(
            hasAnyAncestor(hasTestTag("pantry_group_first")) and hasText(longName),
            useUnmergedTree = true,
        )
        composeRule.onNodeWithTag("pantry_card_$ITEM_ID").assertDoesNotExist()
        // 同规格批次聚合进单层分组卡：插画仅在组头渲染一次，不再套卡重复。
        composeRule.onAllNodesWithTag(FoodArtTags.image("food_b01_rice_bread_pandan"), useUnmergedTree = true)
            .assertCountEquals(1)
        composeRule.onNodeWithTag("pantry_card_first").assertDoesNotExist()
        composeRule.waitForTag("pantry_group_expand_first").performClick()
        val first = composeRule.waitForTag("pantry_card_first")
        val later = composeRule.waitForTag("pantry_card_later")
        fun firstBounds() = first.fetchSemanticsNode().boundsInRoot
        fun laterBounds() = later.fetchSemanticsNode().boundsInRoot
        assertThat(firstBounds().top).isLessThan(laterBounds().top)
        composeRule.onNodeWithTag(FoodArtTags.quantity("first"), useUnmergedTree = true).assert(hasText("4 个"))
        first.performClick()
        val name = composeRule.waitForTag("pantry_name_input").assert(hasText(longName))
        val layouts = mutableListOf<TextLayoutResult>()
        name.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertThat(layout.lineCount).isGreaterThan(1)
        assertThat(layout.getLineEnd(layout.lineCount - 1)).isEqualTo(longName.length)
        assertThat(layout.hasVisualOverflow).isFalse()
        composeRule.onNodeWithTag("pantry_quantity_input").performTextReplacement("3")
        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForCondition("已保存该批数量") { entity("first").quantity == 3 }
        composeRule.onNodeWithText("列表").performClick()
        composeRule.waitForText("食品架")
        composeRule.onNodeWithTag("pantry_search_input").assert(hasText("斑斓"))
        composeRule.waitForText(longName).performClick()
        composeRule.waitForNode(hasTestTag(FoodArtTags.quantity("later")) and hasText("6 个"), useUnmergedTree = true)
        composeRule.onNodeWithTag(FoodArtTags.quantity("first"), useUnmergedTree = true).assert(hasText("3 个"))
        first.performClick()
        composeRule.waitForTag("pantry_quantity_input").assert(hasText("3"))
    }

    @Test
    fun homePantryQuantityRequiresConfirmationAndOffersUndoAndEdit() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("home_pantry_edit").performScrollTo().performClick()
        composeRule.waitForTag("pantry_quantity_input").assert(hasText("1"))
        composeRule.onNodeWithTag("pantry_cancel_button").performClick()
        composeRule.waitForTag("home_pantry_consume").performScrollTo().performClick()
        composeRule.waitForTag("pantry_eat_confirm").assertIsDisplayed()
        assertThat(currentEntity().quantity).isEqualTo(1)
        composeRule.onNodeWithTag("pantry_eat_confirm").performClick()
        composeRule.waitForTag("pantry_notice_undo").performClick()
        composeRule.waitForCondition("恢复现货") { currentEntity().quantity == 1 }
    }

    @Test
    fun homePantryConsumeResultBar_canBeClosedManually() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("home_pantry_consume").performScrollTo().performClick()
        composeRule.waitForTag("pantry_eat_confirm").performClick()
        composeRule.waitForTag("pantry_consume_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_notice_close").performClick()
        composeRule.onNodeWithTag("pantry_consume_notice").assertDoesNotExist()
    }

    @Test
    fun homeCard_clickOpensPantryTabAndShowsBatch() {
        composeRule.setContent { CampusEatsApp(container = container) }

        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.onNodeWithContentDescription("搜索囤货").performClick()
        composeRule.waitForTag("pantry_search_input").performScrollTo().performTextReplacement("无匹配现货")
        composeRule.onNodeWithTag("tab_TODAY").performClick()

        // 首页囤货卡的数据来自 Room Flow 首帧，慢机上首帧晚于 setContent：
        // 等真实终态出现再断言，避免在负载高的 runner 上把「还没渲染」读成「没显示」。
        composeRule.waitForTag("home_pantry_card").assertIsDisplayed()
        composeRule.onNodeWithTag("home_pantry_card").assert(hasText("1 袋"))

        composeRule.onNodeWithTag("home_pantry_card").performClick()

        composeRule.waitForTag("tab_PANTRY").assertIsDisplayed()
        composeRule.waitForTag("pantry_card_$ITEM_ID").assertIsDisplayed()
    }

    @Test
    fun fiveBottomTabs_switchDirectlyBetweenGroupAndPantry() {
        composeRule.setContent { CampusEatsApp(container = container) }

        // 应用首帧要等容器状态与首页绑定完成再断言底栏，避免在慢 runner 上读到尚未渲染的首帧。
        composeRule.waitForTag("tab_TODAY").assertIsDisplayed()
        // 五 Tab：今日 / 开团 / 囤货 / 商家 / 我的。
        listOf("tab_TODAY", "tab_GROUP_BUYS", "tab_PANTRY", "tab_MERCHANTS", "tab_PROFILE")
            .forEach { composeRule.onNodeWithTag(it).assertIsDisplayed() }

        composeRule.onNodeWithTag("tab_GROUP_BUYS").performClick()

        // 直接进入开团。
        composeRule.waitForNode(hasTestTag("home_top_bar_title") and hasText("开团"))
        composeRule.onNodeWithTag("tab_PANTRY").assertIsDisplayed()

        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_card_$ITEM_ID").assertIsDisplayed()

        composeRule.onNodeWithTag("tab_GROUP_BUYS").performClick()
        composeRule.onNodeWithTag("pantry_card_$ITEM_ID").assertDoesNotExist()
    }

    @Test
    fun editPantry_clearsProducedAndExpiryDates() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_card_$ITEM_ID").performScrollTo().performClick()
        composeRule.waitForText("编辑现货")

        composeRule.waitForTag("pantry_produced_clear").performScrollTo().performClick()
        composeRule.waitForTag("pantry_expires_clear").performScrollTo().performClick()
        composeRule.onNodeWithTag("pantry_produced_button").assert(hasText("生产日期"))
        composeRule.onNodeWithTag("pantry_expires_button").assert(hasText("到期日"))
        composeRule.onNodeWithTag("pantry_save_button").performClick()

        composeRule.waitForCondition("dates cleared") {
            currentEntity().producedOnEpochDay == null && currentEntity().expiresOnEpochDay == null
        }
        val saved = currentEntity()
        assertThat(saved.producedOnEpochDay).isNull()
        assertThat(saved.expiresOnEpochDay).isNull()
        assertThat(saved.quantity).isEqualTo(1)
    }

    @Test
    fun stockCard_correctsOnlyRemainingAndReopensWithConsumptionHistory() {
        runBlocking {
            container.pantryRepository.delete(ITEM_ID)
            container.pantryRepository.importOrderItems(
                "order-1",
                listOf(
                    PantryItemDraft(
                        id = ITEM_ID, merchantId = merchantId, itemName = ITEM_NAME,
                        quantity = 10, unit = "个", storageType = PantryStorageType.FREEZER,
                        referencePriceCents = 1200,
                    ),
                ),
            )
            repeat(3) { container.pantryRepository.consumeOne(ITEM_ID) }
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_card_$ITEM_ID").performScrollTo().performClick()
        composeRule.waitForText("编辑现货")
        composeRule.waitForNode(hasText("修改只影响本批现货", substring = true))
        composeRule.waitForTag("pantry_quantity_input").performScrollTo().assert(hasText("7"))
            .performTextReplacement("8")
        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForNode(hasTestTag(FoodArtTags.quantity(ITEM_ID)) and hasText("8 个"), useUnmergedTree = true)
        composeRule.onNodeWithTag("pantry_card_$ITEM_ID").performScrollTo().performClick()
        composeRule.waitForText("原入库 10 · 已消耗 3")
        composeRule.waitForNode(hasText("原入库量与已消耗历史只读", substring = true))
        composeRule.waitForTag("pantry_purchased_quantity_input").assert(hasText("10"))
        composeRule.waitForTag("pantry_quantity_input").assert(hasText("8"))
        composeRule.onNodeWithTag("pantry_cancel_button").performClick()
        val row = runBlocking { database.pantryItemDao().getAll().single() }
        assertThat(row.id).isEqualTo(ITEM_ID)
        assertThat(row.sourceOrderId).isEqualTo("order-1")
        assertThat(row.quantity).isEqualTo(8)
        assertThat(row.initialStockQuantity).isEqualTo(10)
        assertThat(row.consumedQuantity).isEqualTo(3L)

        // 从多批面板选择原批次记一笔，核对记餐不会再次扣减。
        composeRule.onNodeWithTag("pantry_log_$ITEM_ID").assertDoesNotExist()
        runBlocking {
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = "extra", merchantId = merchantId, itemName = ITEM_NAME,
                    quantity = 1, unit = "个", storageType = PantryStorageType.FREEZER,
                ),
            )
        }
        composeRule.waitForText("2 批 ›").performClick()
        composeRule.waitForTag("pantry_batch_sheet").assertIsDisplayed()
        composeRule.waitForTag("pantry_log_$ITEM_ID").performScrollTo().performClick()
        composeRule.waitForTag("meal_price_input").assert(hasText(""))
        composeRule.onNodeWithTag("pantry_editor_title").assertDoesNotExist()
        assertThat(currentEntity()).isEqualTo(row)
    }

    @Test
    fun editPantry_updatesPurchasedQuantityKeepsHistoryAndRejectsBelowInitialStock() {
        runBlocking {
            container.pantryRepository.delete(ITEM_ID)
            container.pantryRepository.importOrderItems(
                "order-purchased",
                listOf(
                    PantryItemDraft(
                        id = ITEM_ID, merchantId = merchantId, itemName = "蓝莓乳酪布朗尼",
                        quantity = 2, purchasedQuantity = 4, allocatedPaidCents = 900,
                        referencePriceCents = 225, unit = "份", storageType = PantryStorageType.FRIDGE,
                    ),
                ),
            )
            container.pantryRepository.consumeOne(ITEM_ID)
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_card_$ITEM_ID").performScrollTo().performClick()
        composeRule.waitForText("原入库 2 · 已消耗 1")
        val purchased = composeRule.waitForTag("pantry_purchased_quantity_input")
        purchased.performScrollTo().assert(hasText("4")).performTextReplacement("1")
        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForText("购买总份数不能少于原入库量")
        assertThat(currentEntity().purchasedQuantity).isEqualTo(4)
        purchased.performScrollTo().performTextReplacement("6")
        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForCondition("purchased quantity saved") {
            currentEntity().purchasedQuantity == 6
        }
        val row = currentEntity()
        assertThat(row.quantity).isEqualTo(1)
        assertThat(row.initialStockQuantity).isEqualTo(2)
        assertThat(row.consumedQuantity).isEqualTo(1L)
        assertThat(row.purchasedQuantity).isEqualTo(6)
        assertThat(row.allocatedPaidCents).isEqualTo(900L)
        assertThat(row.referencePriceCents).isEqualTo(150L)
        composeRule.waitForTag("pantry_card_$ITEM_ID").performScrollTo().performClick()
        composeRule.waitForTag("pantry_purchased_quantity_input").assert(hasText("6"))
        composeRule.waitForTag("pantry_price_input").performScrollTo().assert(hasText("1.50"))
            .performTextReplacement("3.50")
        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForCondition("reference price saved") {
            currentEntity().referencePriceCents == 350L
        }
        composeRule.waitForCondition("editor closed") {
            composeRule.onAllNodesWithTag("pantry_editor_title").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun editPantry_deleteRequiresConfirmationAndRemovesStock() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_card_$ITEM_ID").performScrollTo().performClick()
        composeRule.waitForTag("pantry_delete_button").performScrollTo().performClick()
        composeRule.waitForNode(hasText("删除后本批现货与消耗记录无法恢复", substring = true))
        composeRule.onNodeWithTag("pantry_delete_confirm").performScrollTo().performClick()
        composeRule.waitForCondition("stock deleted") {
            runBlocking { database.pantryItemDao().getById(ITEM_ID) == null }
        }
        composeRule.waitForCondition("editor closed") {
            composeRule.onAllNodesWithTag("pantry_editor_title").fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitForText("0 件 · 0 批")
        assertThat(runBlocking { database.pantryItemDao().getAll() }).isEmpty()
    }

    @Test
    fun invalidQuantityAndCancelWriteNothing_failedPrivateEditKeepsDraftForRetry() {
        val original = currentEntity()
        clock.advanceByMillis(100)
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_card_$ITEM_ID").performScrollTo().performClick()
        val quantity = composeRule.waitForTag("pantry_quantity_input")
        for (bad in listOf("0", "-1", "2.5", "2147483648")) {
            quantity.performScrollTo().performTextReplacement(bad)
            composeRule.onNodeWithTag("pantry_save_button").performClick()
            composeRule.waitForText("数量需大于 0")
        }
        quantity.performScrollTo().performTextReplacement("5")
        composeRule.onNodeWithTag("pantry_cancel_button").performClick()
        composeRule.waitForCondition("editor closed") {
            composeRule.onAllNodesWithTag("pantry_editor_title").fetchSemanticsNodes().isEmpty()
        }
        assertThat(currentEntity()).isEqualTo(original)

        composeRule.waitForTag("pantry_card_$ITEM_ID").performScrollTo().performClick()
        composeRule.waitForTag("pantry_private_source_chip").performScrollTo().performClick()
        composeRule.waitForTag("pantry_source_label_input").performScrollTo().performTextReplacement("老家寄的")
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_edit BEFORE UPDATE ON pantry_items BEGIN SELECT RAISE(ABORT, 'failure'); END",
        )
        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForText("保存失败，请重试")
        assertThat(currentEntity()).isEqualTo(original)
        composeRule.onNodeWithTag("pantry_source_label_input").assert(hasText("老家寄的"))
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_edit")
        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForCondition("private source saved") {
            composeRule.onAllNodesWithTag("pantry_editor_title").fetchSemanticsNodes().isEmpty()
        }
        assertThat(currentEntity()).isEqualTo(
            original.copy(merchantId = null, sourceLabel = "老家寄的", updatedAtEpochMillis = clock.nowEpochMillis()),
        )
    }

    @Test
    fun merchantDetail_showsEmbeddedPantrySectionAndQuickAddEntry() {
        // 同商家保留另一批现货：目标批次归零后记录区块不随唯一现货卸载，扣减反馈浮条与撤销入口可达。
        // 唯一批次归零时「原位短暂显示已用完 + 撤销」属 B23 连续扣减范围，不在本票断言。
        val today = clock.today().toEpochDay().toInt()
        runBlocking {
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = "pantry-keep",
                    merchantId = merchantId,
                    itemName = "原味吐司",
                    quantity = 2,
                    unit = "袋",
                    storageType = PantryStorageType.FRIDGE,
                    producedOnEpochDay = today - 2,
                    expiresOnEpochDay = today + 3,
                    referencePriceCents = 1000,
                ),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container) }

        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag(FoodArtTags.merchant(ITEM_ID)).performClick()

        composeRule.waitForTag("detail_pantry_section").assertIsDisplayed()
        composeRule.waitForTag("detail_pantry_card_$ITEM_ID").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_pantry_add").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_pantry_consume_$ITEM_ID").performScrollTo().performClick()
        composeRule.waitForTag("pantry_consume_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_notice_undo").assertIsDisplayed().performClick()
        composeRule.waitForCondition("merchant detail undo restored") {
            currentEntity().quantity == 1
        }
    }

    @Test
    fun consume_toZero_persistsDepletion_andUndoRestoresSnapshot() {
        composeRule.setContent { CampusEatsApp(container = container) }

        composeRule.waitForTag("tab_PANTRY").performClick()

        composeRule.waitForTag("pantry_consume_$ITEM_ID").performClick()
        composeRule.waitForTag("pantry_consume_notice").assertIsDisplayed()

        // 提示只会在扣减事务提交后出现；直接撤销提示，验证快照已可用。
        composeRule.onNodeWithTag("pantry_notice_undo").performClick()

        composeRule.waitForIdle()
        composeRule.waitUntil { currentEntity().quantity == 1 }
        val restored = currentEntity()
        assertThat(restored.quantity).isEqualTo(1)
        assertThat(restored.depletedAtEpochMillis).isNull()
    }

    @Test
    fun consecutiveDecrement_depletesOnlyTargetAndLeavesNextBatchUntouched() {
        val secondId = "pantry-second"
        val today = clock.today().toEpochDay().toInt()
        runBlocking {
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = secondId,
                    merchantId = merchantId,
                    itemName = "冷冻贝果",
                    quantity = 2,
                    unit = "袋",
                    storageType = PantryStorageType.FREEZER,
                    producedOnEpochDay = today - 2,
                    expiresOnEpochDay = today + 3,
                    referencePriceCents = 1200,
                ),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_PANTRY").performClick()

        // 第一次扣减 2 → 1；短时反馈不阻断连续操作。
        composeRule.waitForTag("pantry_group_expand_$ITEM_ID").performClick()
        composeRule.waitForTag("pantry_consume_$secondId").performClick()
        composeRule.waitForCondition("first decrement applied") { entity(secondId).quantity == 1 }
        composeRule.waitForTag("pantry_consume_notice").assertIsDisplayed()

        // 第二次扣减 1 → 0：目标批次归零进入历史批次，相邻条目不被误触。
        composeRule.waitForTag("pantry_group_expand_$ITEM_ID").performClick()
        composeRule.waitForTag("pantry_consume_$secondId").performClick()
        composeRule.waitForCondition("second decrement depletes target") { entity(secondId).quantity == 0 }
        assertThat(entity(secondId).depletedAtEpochMillis).isNotNull()
        assertThat(entity(ITEM_ID).quantity).isEqualTo(1)
    }

    @Test
    fun depletedBatchDropsOutOfTodayHomeCardAfterConsume() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("home_pantry_card").assertIsDisplayed()

        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_consume_$ITEM_ID").performClick()
        composeRule.waitForCondition("batch depleted") { entity(ITEM_ID).quantity == 0 }

        composeRule.onNodeWithTag("tab_TODAY").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_pantry_card").assertDoesNotExist()
    }

    @Test
    fun notice_logMeal_prefillsMerchantNameAndReferencePrice() {
        composeRule.setContent { CampusEatsApp(container = container) }

        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_consume_$ITEM_ID").performClick()

        composeRule.waitForTag("pantry_notice_log").performClick()

        // 记一餐页的品名来自跨页传参 + 草稿初始化，慢机上渲染晚于点击：
        // 先等品名节点出现，再断言预填结果。
        composeRule.waitForTag("meal_item_chip_0").performScrollTo().assertIsDisplayed().assertTextContains(ITEM_NAME)
        composeRule.onNodeWithTag("meal_price_input").assert(hasText(""))
    }

    @Test
    fun privatePantryConsume_dialogSupportsUndoAndLogMealToUnboundRecord() {
        val privateId = "pantry-private"
        runBlocking {
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = privateId,
                    merchantId = null,
                    sourceLabel = "家里寄来",
                    itemName = "手工饼干",
                    quantity = 1,
                    unit = "盒",
                    storageType = PantryStorageType.ROOM_TEMP,
                    referencePriceCents = 800,
                ),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container) }

        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_consume_$privateId").performScrollTo().performClick()
        composeRule.waitForTag("pantry_consume_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_notice_undo").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_notice_log").assertIsDisplayed().performClick()

        composeRule.waitForTag("meal_item_chip_0").performScrollTo().assertIsDisplayed().assertTextContains("手工饼干")
        // 新记录默认收起商家区，展开后名称快照应已预填「家里寄来」。
        composeRule.waitForTag("meal_merchant_toggle").performScrollTo().performClick()
        composeRule.waitForTag("meal_merchant_snapshot").assert(hasText("家里寄来"))
        composeRule.onNodeWithText("完成").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_price_input").assert(hasText(""))
    }

    @Test
    fun homeFlipPantryPoster_chooseOnlyMarksTentativeAndNeverDeductsStock() {
        runBlocking {
            container.preferencesRepository.updatePoolPolicy(
                RecommendationPoolPolicy.DEFAULT.copy(includePantryStock = true),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container) }

        // 新版翻牌海报把囤货也做成一张牌：「就吃这个」只记「暂定」，不扣库存、不弹扣减撤回条。
        composeRule.waitForTag("eat_recommendation_card")
        fun onPantryPoster() = composeRule.onAllNodes(
            hasAnyAncestor(hasTestTag("eat_recommendation_card")) and hasText(ITEM_NAME, substring = true),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().isNotEmpty()
        var flips = 0
        while (!onPantryPoster() && flips < 4) {
            composeRule.waitForTag("eat_next_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            flips++
        }
        assertThat(onPantryPoster()).isTrue()
        composeRule.onNodeWithTag("eat_choose_button").performScrollTo().performClick()
        composeRule.waitForTag("flip_tentative").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("暂定 · $ITEM_NAME", substring = true).assertExists()
        composeRule.onNodeWithTag("pantry_consume_notice").assertDoesNotExist()
        assertThat(currentEntity().quantity).isEqualTo(1)
    }

    @Test
    fun mealConditionsPanel_opensGlobalPoolRulesSheetEndToEnd() {
        runBlocking {
            container.preferencesRepository.updatePoolPolicy(
                RecommendationPoolPolicy.DEFAULT.copy(includePantryStock = true),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container) }

        composeRule.waitForTag("meal_conditions_toggle").performScrollTo().performClick()
        // 调整条件面板本身就是底部弹层里的滚动容器，不能再对面板节点 performScrollTo。
        composeRule.waitForTag("meal_conditions_panel").assertIsDisplayed()
        composeRule.waitForTag("meal_open_pool_rules").performScrollTo().performClick()
        composeRule.waitForTag("pool_rules_sheet").assertIsDisplayed()
    }
}
