package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OrderPantryImportRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var activities: GroupBuyRepository
    private lateinit var orders: GroupBuyOrderRepository
    private lateinit var pantry: PantryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        activities = GroupBuyRepository(database, clock)
        orders = GroupBuyOrderRepository(database, clock)
        pantry = PantryRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun setupMerchantActivityAndOrder(): Pair<GroupBuyActivity, GroupBuyOrder> {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "线上面包房",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            )
        )
        val activity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "冷冻贝果团",
                disposition = GroupBuyDisposition.JOINED,
            )
        )
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(
                    GroupBuyOrderItem("原味贝果", quantity = 2, unitPriceCents = 900),
                    GroupBuyOrderItem("碱水面包", quantity = 3, unitPriceCents = 1200),
                ),
                courier = CourierType.SF_EXPRESS_COLD,
                origin = "广州",
            )
        )
        return activity to order
    }

    private fun draftsOf(activity: GroupBuyActivity, order: GroupBuyOrder): List<PantryItemDraft> =
        order.items.map { item ->
            PantryItemDraft(
                merchantId = activity.merchantId,
                itemName = item.name,
                quantity = item.quantity,
                unit = "份",
                storageType = PantryStorageType.FREEZER,
                referencePriceCents = item.unitPriceCents,
            )
        }

    @Test
    fun importFromOrder_stampsSameSourceOrderId_andPreservesNameQuantityAndPrice() = runTest {
        val (activity, order) = setupMerchantActivityAndOrder()

        val imported = pantry.importOrderItems(order.id, draftsOf(activity, order))

        assertThat(imported).hasSize(2)
        assertThat(imported.map { it.sourceOrderId }).containsExactly(order.id, order.id)
        assertThat(imported.map { it.merchantId }.toSet()).containsExactly(activity.merchantId)

        val byName = imported.associateBy { it.itemName }
        val bagel = byName["原味贝果"]!!
        val pretzel = byName["碱水面包"]!!
        assertThat(bagel.quantity).isEqualTo(2)
        assertThat(bagel.referencePriceCents).isEqualTo(900)
        assertThat(pretzel.quantity).isEqualTo(3)
        assertThat(pretzel.referencePriceCents).isEqualTo(1200)

        val linked = pantry.observeImportedOrderIds().first()
        assertThat(linked).containsExactly(order.id)
    }

    @Test
    fun recountPreservesConsumptionOrderAndMealEvenWhenRemainingReturnsToInitialQuantity() = runTest {
        val (activity, seed) = setupMerchantActivityAndOrder()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(seed.items.first().copy(quantity = 10)),
            ),
        )
        val draft = draftsOf(activity, order).single().copy(
            allocatedPaidCents = 9000, sourceScreenshotHash = "a".repeat(64),
        )
        val saved = pantry.importOrderItems(order.id, listOf(draft)).single()
        repeat(3) { pantry.consumeOne(saved.id) }
        val meals = MealRecordRepository(database, clock)
        val meal = meals.upsert(
            MealRecordDraft(merchantId = activity.merchantId, itemNames = listOf(saved.itemName), paidPriceCents = 2700),
        )
        val original = pantry.observeStock().first().single()
        assertThat(original.quantity).isEqualTo(7)
        val change = draft.copy(
            id = saved.id, quantity = 8, itemName = "芝麻贝果", unit = "个",
            storageType = PantryStorageType.FRIDGE, producedOnEpochDay = 20000, expiresOnEpochDay = 20007,
            referencePriceCents = 850, merchantId = null, sourceLabel = " 朋友送的 ",
            sourceScreenshotHash = null, purchasedQuantity = 12, allocatedPaidCents = null,
        )
        pantry.editStock(original, change)
        assertThat(pantry.undoLastConsumption(saved.id)).isFalse()
        val reopened = PantryRepository(database, clock)
        val corrected = reopened.observeAll().first().single()
        assertThat(corrected).isEqualTo(
            saved.copy(
                quantity = 8, consumedQuantity = 3, initialStockQuantity = 10, purchasedQuantity = 12,
                itemName = "芝麻贝果", unit = "个",
                storageType = PantryStorageType.FRIDGE, producedOnEpochDay = 20000, expiresOnEpochDay = 20007,
                referencePriceCents = 850, merchantId = null, sourceLabel = "朋友送的",
            ),
        )
        assertThat(database.pantryItemDao().getById(saved.id)?.sourceScreenshotHash).isEqualTo(draft.sourceScreenshotHash)
        assertThat(reopened.importOrderItems(order.id, listOf(draft))).containsExactly(corrected)
        assertThat(orders.getOrder(order.id)).isEqualTo(order)
        assertThat(meals.allRecords()).containsExactly(meal)

        reopened.editStock(corrected, change.copy(quantity = 10))
        assertThat(runCatching { orders.setReceived(order.id, false, removeStock = true) }.isFailure).isTrue()
        assertThat(reopened.observeStock().first().single().consumedQuantity).isEqualTo(3L)
    }

    @Test
    fun repeatedOrderImport_isIdempotentAndDoesNotOverwriteExistingPantryItems() = runTest {
        val (activity, order) = setupMerchantActivityAndOrder()
        val firstImport = pantry.importOrderItems(order.id, draftsOf(activity, order))
        val edited = firstImport.first().copy(quantity = 1, itemName = "用户修改后的贝果")
        pantry.upsert(
            PantryItemDraft(
                id = edited.id,
                merchantId = edited.merchantId,
                itemName = edited.itemName,
                quantity = edited.quantity,
                unit = edited.unit,
                storageType = edited.storageType,
                referencePriceCents = edited.referencePriceCents,
                sourceOrderId = edited.sourceOrderId,
            ),
        )

        val repeated = pantry.importOrderItems(
            order.id,
            draftsOf(activity, order).map { it.copy(itemName = "不应覆盖现有库存", quantity = 99) },
        )

        assertThat(repeated).hasSize(2)
        assertThat(repeated.single { it.id == edited.id }.itemName).isEqualTo("用户修改后的贝果")
        assertThat(repeated.single { it.id == edited.id }.quantity).isEqualTo(1)
        assertThat(pantry.observeStock().first()).hasSize(2)
    }

    @Test
    fun editStockRecalculatesReferencePriceFromAllocatedPaidWhenPurchasedQuantityChanges() = runTest {
        val intake = PantryItemDraft(
            itemName = "贝果", quantity = 4, unit = "个", storageType = PantryStorageType.FREEZER,
            referencePriceCents = 225, purchasedQuantity = 4, allocatedPaidCents = 900,
        )
        val saved = pantry.upsert(intake)

        val updated = pantry.editStock(
            saved,
            intake.copy(id = saved.id, purchasedQuantity = 6, referencePriceCents = saved.referencePriceCents),
        )

        assertThat(updated.purchasedQuantity).isEqualTo(6)
        assertThat(updated.allocatedPaidCents).isEqualTo(900L)
        assertThat(updated.referencePriceCents).isEqualTo(150L)
    }

    @Test
    fun editStockKeepsExplicitlyEditedReferencePriceWhenPurchasedQuantityAlsoChanges() = runTest {
        val intake = PantryItemDraft(
            itemName = "贝果", quantity = 4, unit = "个", storageType = PantryStorageType.FREEZER,
            referencePriceCents = 225, purchasedQuantity = 4, allocatedPaidCents = 900,
        )
        val saved = pantry.upsert(intake)

        val updated = pantry.editStock(
            saved,
            intake.copy(id = saved.id, purchasedQuantity = 6, referencePriceCents = 300),
        )

        assertThat(updated.referencePriceCents).isEqualTo(300L)
    }

    @Test
    fun invalidBatchImport_writesNothingAndCanBeRetriedAfterCorrection() = runTest {
        val (activity, order) = setupMerchantActivityAndOrder()
        val invalid = draftsOf(activity, order).toMutableList().also {
            it[1] = it[1].copy(itemName = "   ")
        }

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { pantry.importOrderItems(order.id, invalid) }
        }
        assertThat(pantry.observeStock().first()).isEmpty()

        val retried = pantry.importOrderItems(order.id, draftsOf(activity, order))
        assertThat(retried).hasSize(2)
        assertThat(pantry.observeStock().first()).hasSize(2)
    }

    @Test
    fun pantryConsumeEditUndoDelete_doesNotReverseWriteOrderRecord() = runTest {
        val (activity, order) = setupMerchantActivityAndOrder()
        val beforeImport = requireNotNull(orders.getOrder(order.id))

        val imported = pantry.importOrderItems(order.id, draftsOf(activity, order))
        val first = imported.first()

        // 扣减
        val snapshot = pantry.consumeOne(first.id)
        requireNotNull(snapshot)
        // 编辑囤货条目：改名、改数量
        pantry.upsert(
            PantryItemDraft(
                id = first.id,
                merchantId = activity.merchantId,
                itemName = "改名后的贝果",
                quantity = 5,
                unit = "份",
                storageType = PantryStorageType.FRIDGE,
                referencePriceCents = 800,
                sourceOrderId = order.id,
            )
        )
        // 撤销扣减
        pantry.undoConsumption(snapshot)
        // 删除囤货条目
        pantry.delete(imported.last().id)

        val afterMutations = requireNotNull(orders.getOrder(order.id))
        // 逐字段比对：原跟团订单记录不被任何囤货操作反向修改。
        assertThat(afterMutations).isEqualTo(beforeImport)
    }

    @Test
    fun importedOrderIds_clearAfterAllLinkedPantryItemsAreDeleted() = runTest {
        val (activity, order) = setupMerchantActivityAndOrder()
        val imported = pantry.importOrderItems(order.id, draftsOf(activity, order))

        assertThat(pantry.observeImportedOrderIds().first()).containsExactly(order.id)

        imported.forEach { pantry.delete(it.id) }

        assertThat(pantry.observeImportedOrderIds().first()).isEmpty()
    }

    @Test
    fun importRejectsBlankOrderIdAndEmptyDrafts() = runTest {
        val (activity, order) = setupMerchantActivityAndOrder()
        val drafts = draftsOf(activity, order)

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { pantry.importOrderItems(" ", drafts) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { pantry.importOrderItems(order.id, emptyList()) }
        }
    }
}
