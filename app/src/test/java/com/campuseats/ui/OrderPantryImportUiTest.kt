package com.campuseats.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import com.campuseats.testutil.waitForNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrderDraft
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.PantryZoneHistory
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class OrderPantryImportUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer
    private var activityId: String = ""
    private var orderId: String = ""
    private var merchantId: String = ""

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = tempFolder.newFolder("import_prefs")
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
            scope = prefsScope,
        )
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
            val profile = container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "线上面包房",
                    supplyMode = SupplyMode.ONLINE_BAKERY,
                    channels = emptyList(),
                ),
            )
            merchantId = profile.merchant.id
            val activity = container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    summary = "冷冻贝果团",
                    activityMode = com.campuseats.storage.GroupBuyActivityMode.ONLINE_GROUP_BUY,
                    disposition = GroupBuyDisposition.JOINED,
                    // 跟团即结束：与 setDisposition(JOINED) 落库口径一致，归入历史分区。
                    isClosed = true,
                )
            )
            activityId = activity.id
            val order = container.groupBuyOrderRepository.upsert(
                GroupBuyOrderDraft(
                    activityId = activity.id,
                    items = listOf(GroupBuyOrderItem("冷冻贝果", 2, 1200)),
                )
            )
            orderId = order.id
        }
    }

    private fun allPantryItems() = runBlocking { database.pantryItemDao().getAll() }

    // 弹窗要等温区历史首次就绪才渲染表单；直接挂弹窗的用例显式给一份空历史，避免按帧等异步 Flow。
    private val zoneHistory = PantryZoneHistory(emptyList(), PantryStorageType.physicalZones.toSet())

    @Test
    fun importedOrderShowsLinkedBadge_andPantryItemsCarrySourceOrderId() {
        runBlocking {
            val order = container.groupBuyOrderRepository.getOrder(orderId)!!
            val drafts = order.items.map { item ->
                PantryItemDraft(
                    merchantId = merchantId,
                    itemName = item.name,
                    quantity = item.quantity,
                    unit = "份",
                    storageType = PantryStorageType.FREEZER,
                    referencePriceCents = item.unitPriceCents,
                    sourceOrderId = orderId,
                )
            }
            container.pantryRepository.importOrderItems(orderId, drafts)
        }

        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")

        composeRule.onNodeWithTag("tab_GROUP_BUYS").performClick()
        composeRule.waitForIdle()
        composeRule.waitForTag("segment_HISTORY").performScrollTo().performClick()
        val summary = hasText("已跟团 · 1 笔 2 件 ¥24.00 · 已入库", substring = true)
        composeRule.waitForNode(summary)
        composeRule.onNode(summary).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("order_summary_${activityId}_0").assertDoesNotExist()
        composeRule.onNodeWithTag("card_main_joined_$activityId").performScrollTo().performClick()
        composeRule.waitForTag("activity_detail_title").assertIsDisplayed()
        composeRule.waitForTag("detail_order_imported_badge_0").assertExists()
        composeRule.waitForTag("detail_import_order_0").assertTextContains("已入库").assertIsNotEnabled()
        composeRule.onAllNodesWithText("已入库").assertCountEquals(2)

        val imported = allPantryItems().single { it.sourceOrderId == orderId }
        assertThat(imported.itemName).isEqualTo("冷冻贝果")
        assertThat(imported.quantity).isEqualTo(2)
        assertThat(imported.referencePriceCents).isEqualTo(1200)
        assertThat(imported.merchantId).isEqualTo(merchantId)

        // 原跟团订单记录不被入库流程反向修改。
        val order = runBlocking { container.groupBuyOrderRepository.getOrder(orderId)!! }
        assertThat(order.items.single().name).isEqualTo("冷冻贝果")
        assertThat(order.items.single().quantity).isEqualTo(2)
        assertThat(order.items.single().unitPriceCents).isEqualTo(1200)
    }
    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun orderChecklistAllowsQuantityAdjustment() {
        val order = runBlocking { container.groupBuyOrderRepository.getOrder(orderId)!! }
        var saved = emptyList<PantryItemDraft>()
        composeRule.setThemedContent {
            val density = androidx.compose.ui.platform.LocalDensity.current.density
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density, 1.5f),
            ) {
                com.campuseats.ui.groupbuy.OrderPantryImportDialog(order, merchantId, "店", 20000, false, {}, { saved = it }, zoneHistory = zoneHistory)
            }
        }
        composeRule.onNodeWithTag("pantry_import_minus_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("import_order_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertThat(saved.single().quantity).isEqualTo(1)
        assertThat(saved.single().sourceOrderId).isEqualTo(orderId)
        assertThat(saved.single().merchantId).isEqualTo(merchantId)
    }

    @Test
    fun multiItemOrder_confirmsAllRowsInOneDraftBatch() {
        val order = runBlocking { container.groupBuyOrderRepository.getOrder(orderId)!! }.copy(
            items = listOf(GroupBuyOrderItem("甲", 2, 900), GroupBuyOrderItem("乙", 1, 1200)),
            totalPaidCents = 3000, totalManuallyOverridden = true,
        )
        var saved = emptyList<PantryItemDraft>()
        composeRule.setThemedContent {
            com.campuseats.ui.groupbuy.OrderPantryImportDialog(order, merchantId, "店", 20000, false, {}, { saved = it }, zoneHistory = zoneHistory)
        }
        composeRule.onNodeWithTag("import_order_confirm").performClick()
        composeRule.waitForIdle()
        assertThat(saved).hasSize(2)
        assertThat(saved.map { it.itemName }).containsExactly("甲", "乙")
        assertThat(saved.all { it.sourceOrderId == orderId }).isTrue()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun confirmedSplitUsesEachRowsOwnRemainder() {
        val order = runBlocking { container.groupBuyOrderRepository.getOrder(orderId)!! }.copy(
            items = listOf(GroupBuyOrderItem("甲", 2, 0), GroupBuyOrderItem("乙", 1, 0)),
            totalPaidCents = 1000, totalManuallyOverridden = true,
        )
        var saved = emptyList<PantryItemDraft>()
        composeRule.setThemedContent {
            com.campuseats.ui.groupbuy.OrderPantryImportDialog(order, merchantId, "店", 20000, false, {}, { saved = it }, zoneHistory = zoneHistory)
        }
        composeRule.onNodeWithText("确认按件均摊").performScrollTo().performClick()
        composeRule.onNodeWithTag("import_order_confirm").performClick()
        composeRule.waitForIdle()
        assertThat(saved.map { it.referencePriceCents }).containsExactly(334L, 333L).inOrder()
    }

    @Test
    fun orderImportDialogShowsAlreadyStockedQuantityForLinkedBatches() {
        val order = runBlocking { container.groupBuyOrderRepository.getOrder(orderId)!! }
        val existing = runBlocking {
            container.pantryRepository.upsert(
                PantryItemDraft(
                    merchantId = merchantId,
                    itemName = "冷冻贝果",
                    quantity = 2,
                    unit = "份",
                    storageType = PantryStorageType.FREEZER,
                    sourceOrderId = orderId,
                ),
            )
        }
        var saved = emptyList<PantryItemDraft>()
        composeRule.setThemedContent {
            com.campuseats.ui.groupbuy.OrderPantryImportDialog(
                order, merchantId, "店", 20000, true, {}, { saved = it }, listOf(existing), zoneHistory = zoneHistory,
            )
        }
        composeRule.onNodeWithText("已入库 2 份", substring = true).performScrollTo().assertIsDisplayed()
        // 全部已入库时默认入库数量为 0，直接确认会被校验拦下避免重复入库。
        composeRule.onNodeWithTag("import_order_confirm").performClick()
        composeRule.waitForText("第 1 条入库数量需大于 0")
        assertThat(saved).isEmpty()
        composeRule.onNodeWithTag("pantry_import_plus_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("import_order_confirm").performClick()
        composeRule.waitForIdle()
        assertThat(saved.single().sourceOrderId).isEqualTo(orderId)
    }
}

