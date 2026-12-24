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

    @Test
    fun receiptFirst_thenImportLater_linksStockAndWritesNoMealRecord() = runTest {
        val (activity, order) = setupMerchantActivityAndOrder()
        val meals = MealRecordRepository(database, clock)
        assertThat(meals.allRecords()).isEmpty()

        // 先收货：订单进入「已收货待入库」，此时还没有囤货条目。
        orders.setReceived(order.id, true)
        assertThat(orders.getOrder(order.id)!!.isReceived).isTrue()
        assertThat(pantry.observeStock().first()).isEmpty()
        assertThat(meals.allRecords()).isEmpty()

        // 稍后一键入库：整单商品一次性写入囤货，只打来源订单关联，不写用餐记录。
        val imported = pantry.importOrderItems(order.id, draftsOf(activity, order))

        assertThat(imported).hasSize(2)
        assertThat(imported.map { it.sourceOrderId }).containsExactly(order.id, order.id)
        assertThat(pantry.observeStock().first()).hasSize(2)
        assertThat(meals.allRecords()).isEmpty()
        assertThat(pantry.observeImportedOrderIds().first()).containsExactly(order.id)
    }

    @Test
    fun partialStocking_writesOnlyChosenQuantityAndLeavesRemainderOutOfMeals() = runTest {
        val (activity, order) = setupMerchantActivityAndOrder()
        val meals = MealRecordRepository(database, clock)
        // 本单 5 件：贝果 2 + 碱水 3；本次只存放 4 件（贝果 2 + 碱水 2）。
        val partial = draftsOf(activity, order).mapIndexed { index, draft ->
            if (index == 1) draft.copy(quantity = 2) else draft
        }

        val imported = pantry.importOrderItems(order.id, partial)

        assertThat(imported).hasSize(2)
        val byName = imported.associateBy { it.itemName }
        assertThat(byName["原味贝果"]!!.quantity).isEqualTo(2)
        assertThat(byName["碱水面包"]!!.quantity).isEqualTo(2)
        // 库存只加本次入库的 4 件，剩余不自动记餐。
        assertThat(pantry.observeStock().first().sumOf { it.quantity }).isEqualTo(4)
        assertThat(meals.allRecords()).isEmpty()
        // 整单退出运输：已入库订单不再进入在途 / 待入库分组。
        assertThat(pantry.observeImportedOrderIds().first()).containsExactly(order.id)
    }

    @Test
    fun multiRoundReceipt_importsOnlyUnimportedDelta_withoutDuplicatingBatches() = runTest {
        val (activity, _) = setupMerchantActivityAndOrder()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(
                    GroupBuyOrderItem("贝果", 3, 900),
                    GroupBuyOrderItem("可颂", 2, 1200),
                ),
            ),
        )
        val meals = MealRecordRepository(database, clock)
        assertThat(meals.allRecords()).isEmpty()

        // 第一轮：实收 2+2，入库 4（贝果 2 + 可颂 2）。
        orders.recordReceipt(order.id, listOf(2, 2))
        val freshOne = requireNotNull(orders.getOrder(order.id))
        pantry.importOrderItems(
            order.id,
            listOf(
                PantryItemDraft(merchantId = activity.merchantId, itemName = "贝果", quantity = 2, unit = "份", storageType = PantryStorageType.FREEZER, referencePriceCents = 900),
                PantryItemDraft(merchantId = activity.merchantId, itemName = "可颂", quantity = 2, unit = "份", storageType = PantryStorageType.FREEZER, referencePriceCents = 1200),
            ),
            freshOne.items,
        )
        assertThat(pantry.observeStock().first().sumOf { it.quantity }).isEqualTo(4)

        // 第二轮：补收 1 个贝果，只入库这 1 件；既有贝果批次补足，不新建重复批次。
        orders.recordReceipt(order.id, listOf(1, 0))
        val freshTwo = requireNotNull(orders.getOrder(order.id))
        pantry.importOrderItems(
            order.id,
            listOf(
                PantryItemDraft(merchantId = activity.merchantId, itemName = "贝果", quantity = 1, unit = "份", storageType = PantryStorageType.FREEZER, referencePriceCents = 900),
            ),
            freshTwo.items,
        )
        val stock = pantry.observeStock().first()
        assertThat(stock).hasSize(2)
        assertThat(stock.sumOf { it.quantity }).isEqualTo(5)
        val byName = stock.associateBy { it.itemName }
        assertThat(byName["贝果"]!!.quantity).isEqualTo(3)
        assertThat(byName["可颂"]!!.quantity).isEqualTo(2)

        // 重复提交第二轮：幂等，不再加库存，也不产生用餐记录。
        pantry.importOrderItems(
            order.id,
            listOf(
                PantryItemDraft(merchantId = activity.merchantId, itemName = "贝果", quantity = 1, unit = "份", storageType = PantryStorageType.FREEZER, referencePriceCents = 900),
            ),
            freshTwo.items,
        )
        assertThat(pantry.observeStock().first().sumOf { it.quantity }).isEqualTo(5)
        assertThat(meals.allRecords()).isEmpty()
    }

    @Test
    fun overQtyImport_isClampedToUnimportedDelta() = runTest {
        val (activity, _) = setupMerchantActivityAndOrder()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("贝果", 3, 900)),
            ),
        )
        orders.recordReceipt(order.id, listOf(2))
        val fresh = requireNotNull(orders.getOrder(order.id))

        // 超额草稿夹到本次实收未入库的 2 件，不能超量入库。
        pantry.importOrderItems(
            order.id,
            listOf(PantryItemDraft(merchantId = activity.merchantId, itemName = "贝果", quantity = 99, unit = "份", storageType = PantryStorageType.FREEZER, referencePriceCents = 900)),
            fresh.items,
        )
        val stock = pantry.observeStock().first()
        assertThat(stock).hasSize(1)
        assertThat(stock.single().quantity).isEqualTo(2)
    }

    @Test
    fun secondRoundFailure_leavesPriorBatchesAndReceiptIntact() = runTest {
        val (activity, _) = setupMerchantActivityAndOrder()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(
                    GroupBuyOrderItem("贝果", 3, 900),
                    GroupBuyOrderItem("可颂", 2, 1200),
                ),
            ),
        )
        orders.recordReceipt(order.id, listOf(2, 2))
        val freshOne = requireNotNull(orders.getOrder(order.id))
        pantry.importOrderItems(
            order.id,
            listOf(
                PantryItemDraft(merchantId = activity.merchantId, itemName = "贝果", quantity = 2, unit = "份", storageType = PantryStorageType.FREEZER, referencePriceCents = 900),
                PantryItemDraft(merchantId = activity.merchantId, itemName = "可颂", quantity = 2, unit = "份", storageType = PantryStorageType.FREEZER, referencePriceCents = 1200),
            ),
            freshOne.items,
        )

        // 第二轮夹带空白品名：事务整体回滚，第一轮批次与实收量都不丢。
        orders.recordReceipt(order.id, listOf(1, 0))
        val freshTwo = requireNotNull(orders.getOrder(order.id))
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                pantry.importOrderItems(
                    order.id,
                    listOf(
                        PantryItemDraft(merchantId = activity.merchantId, itemName = "   ", quantity = 1, unit = "份", storageType = PantryStorageType.FREEZER),
                    ),
                    freshTwo.items,
                )
            }
        }
        val stock = pantry.observeStock().first()
        assertThat(stock).hasSize(2)
        assertThat(stock.sumOf { it.quantity }).isEqualTo(4)
        val restored = requireNotNull(orders.getOrder(order.id))
        assertThat(restored.items.map { it.receivedQuantity }).containsExactly(3, 2)
    }

    @Test
    fun undoReceiptRetainingStock_receiptAndReimportKeepSingleBatch() = runTest {        val (activity, order) = setupMerchantActivityAndOrder()
        pantry.importOrderItems(order.id, draftsOf(activity, order))
        val beforeUndo = pantry.observeStock().first()

        // 撤销收货但保留库存：囤货批次保留，来源订单关联不丢。
        orders.setReceived(order.id, false, removeStock = false)
        assertThat(orders.getOrder(order.id)!!.isReceived).isFalse()
        val afterUndo = pantry.observeStock().first()
        assertThat(afterUndo.map { it.id }).containsExactlyElementsIn(beforeUndo.map { it.id })
        assertThat(afterUndo.sumOf { it.quantity }).isEqualTo(beforeUndo.sumOf { it.quantity })

        // 重新收货后再次入库：幂等返回既有批次，不多建任何批次。
        orders.setReceived(order.id, true)
        val reimported = pantry.importOrderItems(order.id, draftsOf(activity, order))
        val afterReimport = pantry.observeStock().first()
        assertThat(reimported.map { it.id }).containsExactlyElementsIn(beforeUndo.map { it.id })
        assertThat(afterReimport).hasSize(2)
        assertThat(afterReimport.sumOf { it.quantity }).isEqualTo(beforeUndo.sumOf { it.quantity })
    }

    @Test
    fun anotherOrderStaysUnaffectedByImportAndUndo() = runTest {
        val (activity, first) = setupMerchantActivityAndOrder()
        val second = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("可颂", 3, 1000)),
            ),
        )
        pantry.importOrderItems(first.id, draftsOf(activity, first))
        orders.setReceived(first.id, true)

        // 撤销第一单收货并删除其库存：第二单的收货状态、明细与库存都不被动到。
        orders.setReceived(first.id, false, removeStock = true)
        val secondOrder = orders.getOrder(second.id)!!
        assertThat(secondOrder.isReceived).isFalse()
        assertThat(secondOrder.items.single().name).isEqualTo("可颂")
        assertThat(pantry.itemsForOrder(second.id)).isEmpty()
        assertThat(pantry.observeImportedOrderIds().first()).doesNotContain(second.id)
    }

    @Test
    fun itemsForOrder_returnsOnlyLinkedBatches() = runTest {
        val (activity, order) = setupMerchantActivityAndOrder()
        pantry.importOrderItems(order.id, draftsOf(activity, order))
        // 一笔无关私人来源批次，不应计入本单核对。
        pantry.upsert(
            PantryItemDraft(itemName = "零散苹果", quantity = 1, unit = "个", storageType = PantryStorageType.FRIDGE),
        )

        val linked = pantry.itemsForOrder(order.id)
        assertThat(linked).hasSize(2)
        assertThat(linked.map { it.sourceOrderId }).containsExactly(order.id, order.id)
        assertThat(linked.map { it.itemName }).containsExactly("原味贝果", "碱水面包")
        assertThat(pantry.itemsForOrder("missing-order")).isEmpty()
    }
}
