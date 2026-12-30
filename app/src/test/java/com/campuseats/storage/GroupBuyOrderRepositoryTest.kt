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
class GroupBuyOrderRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var activities: GroupBuyRepository
    private lateinit var orders: GroupBuyOrderRepository
    private lateinit var pickupPoints: PickupPointRepository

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
        pickupPoints = PickupPointRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun activity(): GroupBuyActivity {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "吐司店",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WEIDIAN,
                        label = "微店",
                        rawTarget = "campus-eats://shop/toast",
                        isPreferred = true,
                    )
                ),
            )
        )
        return activities.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                summary = "周五吐司团",
                disposition = GroupBuyDisposition.JOINED,
            )
        )
    }

    @Test
    fun undoCanRetainLinkedStockButNeverDeleteConsumedStock() = runTest {
        val target = activity()
        val pantry = PantryRepository(database, clock)
        val order = orders.upsert(GroupBuyOrderDraft(activityId = target.id, items = listOf(GroupBuyOrderItem("吐司", 2, 900))))
        val drafts = listOf(PantryItemDraft(itemName = "吐司", quantity = 2, unit = "袋", storageType = PantryStorageType.FREEZER))
        pantry.importOrderItems(order.id, drafts)
        orders.setReceived(order.id, false, removeStock = true)
        assertThat(database.pantryItemDao().getAll()).isEmpty()
        val item = pantry.importOrderItems(order.id, drafts).single()
        orders.setReceived(order.id, true)
        pantry.consumeOne(item.id)
        assertThat(runCatching { orders.setReceived(order.id, false, removeStock = true) }.isFailure).isTrue()
        assertThat(orders.getOrder(order.id)!!.received).isTrue()
        orders.setReceived(order.id, false)
        assertThat(database.pantryItemDao().getAll().single().sourceOrderId).isEqualTo(order.id)
    }

    @Test
    fun receiptIsPerOrderAndSurvivesEditAndReopen() = runTest {
        val target = activity()
        val draft = GroupBuyOrderDraft(activityId = target.id, items = listOf(GroupBuyOrderItem("吐司", 1, 1800)))
        val a = orders.upsert(draft)
        val b = orders.upsert(draft)
        orders.setReceived(a.id, true)
        orders.upsert(draft.copy(id = a.id, notes = "补录"))
        val reopened = GroupBuyOrderRepository(database, clock)
        assertThat(reopened.getOrder(a.id)!!.awaitsReceipt(emptySet())).isFalse()
        assertThat(reopened.getOrder(b.id)!!.awaitsReceipt(emptySet())).isTrue()
        reopened.setReceived(a.id, false)
        assertThat(orders.getOrder(a.id)!!.awaitsReceipt(setOf(a.id))).isTrue()
    }

    @Test
    fun partialReceipt_accumulatesPerLineAndKeepsRemainderInTransit() = runTest {
        val target = activity()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(
                    GroupBuyOrderItem("贝果", 3, 900),
                    GroupBuyOrderItem("可颂", 2, 1200),
                ),
            ),
        )

        // 第一次实收 2 贝果 + 2 可颂：库存口径之外，原单仍余 1 贝果在途。
        orders.recordReceipt(order.id, listOf(2, 2))
        val first = requireNotNull(orders.getOrder(order.id))
        assertThat(first.receivedCount).isEqualTo(4)
        assertThat(first.remainingCount).isEqualTo(1)
        assertThat(first.partiallyReceived).isTrue()
        assertThat(first.fullyReceived).isFalse()
        assertThat(first.isReceived).isTrue()
        assertThat(first.items.map { it.receivedQuantity }).containsExactly(2, 2)

        // 第二次只补收剩余：贝果收齐，可颂仍有 2 件未收。
        orders.recordReceipt(order.id, listOf(1, 0))
        val second = requireNotNull(orders.getOrder(order.id))
        assertThat(second.items.map { it.receivedQuantity }).containsExactly(3, 2)
        assertThat(second.receivedCount).isEqualTo(5)
        assertThat(second.remainingCount).isEqualTo(0)
        assertThat(second.fullyReceived).isTrue()
        assertThat(second.partiallyReceived).isFalse()

        // 重启后实收量不丢。
        val reopened = GroupBuyOrderRepository(database, clock)
        val restored = reopened.getOrder(order.id)!!
        assertThat(restored.items.map { it.receivedQuantity }).containsExactly(3, 2)
        assertThat(restored.receivedCount).isEqualTo(5)
    }

    @Test
    fun partialReceipt_clampsOverQtyAndKeepsLinesMissingFromShortList() = runTest {
        val target = activity()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(
                    GroupBuyOrderItem("贝果", 3, 900),
                    GroupBuyOrderItem("可颂", 2, 1200),
                ),
            ),
        )
        orders.recordReceipt(order.id, listOf(1, 1))

        // 超量实收夹回到购买量；短于商品行的清单只补前列，后列保留既有实收。
        orders.recordReceipt(order.id, listOf(99, 5))
        val clamped = requireNotNull(orders.getOrder(order.id))
        assertThat(clamped.items.map { it.receivedQuantity }).containsExactly(3, 2)

        orders.recordReceipt(order.id, listOf(2))
        val shortList = requireNotNull(orders.getOrder(order.id))
        assertThat(shortList.items.map { it.receivedQuantity }).containsExactly(3, 2)
    }

    @Test
    fun undoReceipt_resetsReceivedQuantitiesWhileRetainingLinkedStock() = runTest {
        val target = activity()
        val pantry = PantryRepository(database, clock)
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("贝果", 3, 900)),
            ),
        )
        orders.recordReceipt(order.id, listOf(2))
        pantry.importOrderItems(
            order.id,
            listOf(PantryItemDraft(itemName = "贝果", quantity = 2, unit = "份", storageType = PantryStorageType.FREEZER)),
        )

        // 撤销收货但保留库存：实收量归零，囤货批次与来源关联保留。
        orders.setReceived(order.id, false, removeStock = false)
        val afterUndo = requireNotNull(orders.getOrder(order.id))
        assertThat(afterUndo.items.single().receivedQuantity).isEqualTo(0)
        assertThat(afterUndo.isReceived).isFalse()
        assertThat(pantry.itemsForOrder(order.id)).hasSize(1)
    }

    @Test
    fun partialReceipt_survivesOrderEditByMatchingLineName() = runTest {
        val target = activity()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(
                    GroupBuyOrderItem("贝果", 3, 900),
                    GroupBuyOrderItem("可颂", 2, 1200),
                ),
            ),
        )
        orders.recordReceipt(order.id, listOf(2, 1))

        // 补录备注后重存：同名同行的实收量保留，不被草稿清零。
        val edited = orders.upsert(
            GroupBuyOrderDraft(
                id = order.id,
                activityId = target.id,
                items = listOf(
                    GroupBuyOrderItem("贝果", 3, 900),
                    GroupBuyOrderItem("可颂", 2, 1200),
                ),
                notes = "补录",
            ),
        )
        assertThat(edited.items.map { it.receivedQuantity }).containsExactly(2, 1)
        assertThat(edited.receivedCount).isEqualTo(3)
    }

    @Test
    fun partialReceipt_unknownOrderFailsWithoutTouchingExistingRow() = runTest {
        val target = activity()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("贝果", 3, 900)),
            ),
        )
        orders.recordReceipt(order.id, listOf(2))

        assertThat(runCatching { orders.recordReceipt("missing", listOf(1)) }.isFailure).isTrue()
        val untouched = requireNotNull(orders.getOrder(order.id))
        assertThat(untouched.items.single().receivedQuantity).isEqualTo(2)
    }

    @Test
    fun legacyOrderLines_defaultToZeroReceivedQuantity() = runTest {
        val target = activity()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("贝果", 3, 900)),
            ),
        )
        val saved = requireNotNull(orders.getOrder(order.id))
        assertThat(saved.items.single().receivedQuantity).isEqualTo(0)
        assertThat(saved.receivedCount).isEqualTo(0)
        assertThat(saved.remainingCount).isEqualTo(3)
    }

    @Test
    fun upsertComputesTotalFromItemsWhenNotOverridden() = runTest {
        val target = activity()
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(
                    GroupBuyOrderItem("生吐司", quantity = 2, unitPriceCents = 1800),
                    GroupBuyOrderItem("贝果", quantity = 1, unitPriceCents = 900),
                )
            )
        )

        assertThat(order.autoTotalCents).isEqualTo(4500)
        assertThat(order.effectiveTotalCents).isEqualTo(4500)
        assertThat(order.totalManuallyOverridden).isFalse()
        assertThat(order.items.size).isEqualTo(2)
    }

    @Test
    fun manualTotalIsKeptAfterEditingItems() = runTest {
        val target = activity()
        val created = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("生吐司", 1, 1800)),
                totalPaidCents = 1500,
                courier = CourierType.SF_EXPRESS_COLD,
                origin = "杭州",
            )
        )
        assertThat(created.totalManuallyOverridden).isTrue()
        assertThat(created.effectiveTotalCents).isEqualTo(1500)

        val updated = orders.upsert(
            GroupBuyOrderDraft(
                id = created.id,
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("生吐司", 2, 1800)),
                totalPaidCents = 1500,
            )
        )
        assertThat(updated.items.single().quantity).isEqualTo(2)
        assertThat(updated.effectiveTotalCents).isEqualTo(1500)
        assertThat(updated.courier).isNull()
    }

    @Test
    fun ordersAreGroupedByActivityAndDeletedWithIt() = runTest {
        val target = activity()
        orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("贝果", 1, 900)),
            )
        )
        assertThat(orders.observeOrdersForActivity(target.id).first()).hasSize(1)

        activities.delete(target.id)

        assertThat(orders.observeOrders().first()).isEmpty()
    }

    @Test
    fun rejectsEmptyItemsAndUnknownActivity() = runTest {
        val target = activity()
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                orders.upsert(GroupBuyOrderDraft(activityId = target.id, items = emptyList()))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                orders.upsert(
                    GroupBuyOrderDraft(
                        activityId = "missing",
                        items = listOf(GroupBuyOrderItem("贝果", 1, 900)),
                    )
                )
            }
        }
    }

    @Test
    fun upsert_persistsSelectedPickupPointAndAllowsUnknownNullToSave() = runTest {
        val target = activity()
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))

        val withPoint = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("贝果", 1, 900)),
                pickupPointId = "pp-1",
            ),
        )
        assertThat(withPoint.pickupPointId).isEqualTo("pp-1")
        assertThat(orders.getOrder(withPoint.id)?.pickupPointId).isEqualTo("pp-1")

        // 未知取餐点（未匹配）：为空也能保存成功并落库，不抛错。
        val unmatched = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                pickupPointId = null,
            ),
        )
        assertThat(unmatched.pickupPointId).isNull()
        assertThat(orders.getOrder(unmatched.id)?.pickupPointId).isNull()
    }

    @Test
    fun orderPoint_outsideActivityProvidedSet_isRejected_andInsiderSavesWithReadBack() = runTest {
        val target = activity()
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-3", name = "东门"))
        activities.upsert(
            GroupBuyActivityDraft(
                id = target.id,
                merchantId = target.merchantId,
                pickupPointId = "pp-1",
                providedPickupPointIds = listOf("pp-1", "pp-2"),
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                orders.upsert(
                    GroupBuyOrderDraft(
                        activityId = target.id,
                        items = listOf(GroupBuyOrderItem("贝果", 1, 900)),
                        pickupPointId = "pp-3",
                    ),
                )
            }
        }

        val saved = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("贝果", 1, 900)),
                pickupPointId = "pp-2",
            ),
        )
        assertThat(saved.pickupPointId).isEqualTo("pp-2")
        assertThat(orders.getOrder(saved.id)?.pickupPointId).isEqualTo("pp-2")
    }

    @Test
    fun switchingOrderPickupPoint_recordsLatestChoiceWithoutTouchingOtherOrders() = runTest {
        val target = activity()
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        activities.upsert(
            GroupBuyActivityDraft(
                id = target.id,
                merchantId = target.merchantId,
                pickupPointId = "pp-1",
                providedPickupPointIds = listOf("pp-1", "pp-2"),
            )
        )

        val first = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("贝果", 1, 900)),
                pickupPointId = "pp-1",
            ),
        )
        val second = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                pickupPointId = "pp-1",
            ),
        )

        // 一键切换：同一活动的两笔订单各记各的实际取餐点。
        val switched = orders.upsert(
            GroupBuyOrderDraft(
                id = first.id,
                activityId = target.id,
                items = first.items,
                pickupPointId = "pp-2",
            ),
        )

        assertThat(switched.pickupPointId).isEqualTo("pp-2")
        assertThat(orders.getOrder(first.id)?.pickupPointId).isEqualTo("pp-2")
        assertThat(orders.getOrder(second.id)?.pickupPointId).isEqualTo("pp-1")
    }

    @Test
    fun legacyActivity_primaryPointAcceptedWithoutProvidedLinks() = runTest {
        val target = activity()
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        activities.upsert(
            GroupBuyActivityDraft(
                id = target.id,
                merchantId = target.merchantId,
                pickupPointId = "pp-1",
            )
        )

        val saved = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                pickupPointId = "pp-1",
            ),
        )
        assertThat(saved.pickupPointId).isEqualTo("pp-1")
    }

    private fun shipmentOrder(shipDay: Long, receivedQuantity: Int = 0) = GroupBuyOrder(
        id = "order",
        activityId = "activity",
        items = listOf(GroupBuyOrderItem("吐司", quantity = 2, receivedQuantity = receivedQuantity)),
        totalPaidCents = null,
        totalManuallyOverridden = false,
        shipDateEpochDay = shipDay,
        courier = null,
        origin = null,
        createdAtEpochMillis = 0L,
        updatedAtEpochMillis = 0L,
    )

    @Test
    fun fulfillmentState_futureShipmentWithEta_waitsForShipment() {
        val order = shipmentOrder(20_001L).copy(etaStartEpochDay = 20_003L)
        assertThat(order.fulfillmentState(emptySet(), 20_000L)).isEqualTo(OrderFulfillmentState.PENDING_SHIPMENT)
        assertThat(order.nextActionLabel(emptySet(), 20_000L)).isEqualTo("等待发货")
    }

    @Test
    fun fulfillmentState_onShipDay_isInTransit() {
        val order = shipmentOrder(20_000L)
        assertThat(order.fulfillmentState(emptySet(), 20_000L)).isEqualTo(OrderFulfillmentState.IN_TRANSIT)
        assertThat(order.nextActionLabel(emptySet(), 20_000L)).isEqualTo("等待收货")
    }

    @Test
    fun fulfillmentState_partialReceiptOverridesFutureShipDay() {
        val order = shipmentOrder(20_001L, receivedQuantity = 1)
        assertThat(order.partiallyReceived).isTrue()
        assertThat(order.fulfillmentState(emptySet(), 20_000L)).isEqualTo(OrderFulfillmentState.IN_TRANSIT)
    }

    @Test
    fun fulfillmentState_derivedFromRealEvidenceWithoutForwardJump() = runTest {
        val target = activity()
        suspend fun save(
            shipDate: Long? = null,
            eta: Long? = null,
            received: Boolean? = null,
            manualEta: Boolean = false,
        ): GroupBuyOrder {
            val saved = orders.upsert(
                GroupBuyOrderDraft(
                    activityId = target.id,
                    items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                    shipDateEpochDay = shipDate,
                    etaStartEpochDay = eta,
                    etaEndEpochDay = eta,
                    etaManuallyOverridden = manualEta,
                ),
            )
            return orders.getOrder(saved.id)!!.copy(received = received)
        }

        val none = save()
        assertThat(none.fulfillmentState(emptySet())).isEqualTo(OrderFulfillmentState.PENDING_SHIPMENT)
        assertThat(none.nextActionLabel(emptySet())).isEqualTo("等待发货")

        val shipOnly = save(shipDate = 20_000L)
        assertThat(shipOnly.fulfillmentState(emptySet())).isEqualTo(OrderFulfillmentState.IN_TRANSIT)

        val etaOnly = save(eta = 20_001L, manualEta = true)
        assertThat(etaOnly.fulfillmentState(emptySet())).isEqualTo(OrderFulfillmentState.IN_TRANSIT)

        val received = save(received = true)
        assertThat(received.fulfillmentState(emptySet())).isEqualTo(OrderFulfillmentState.AWAITING_IMPORT)
        assertThat(received.nextActionLabel(emptySet())).isEqualTo("一键入库")

        val imported = save(received = true)
        assertThat(imported.fulfillmentState(setOf(imported.id))).isEqualTo(OrderFulfillmentState.IMPORTED)
        assertThat(imported.nextActionLabel(setOf(imported.id))).isEqualTo("已入库")
    }

    @Test
    fun twoOrders_sameActivity_receiptUndoAndDeleteStayIsolated() = runTest {
        val target = activity()
        val a = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("贝果", 1, 900)),
                notes = "A 单备注",
            ),
        )
        val b = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                notes = "B 单备注",
            ),
        )

        // 收到 A 单：B 单保持未收货、明细与备注不变。
        orders.setReceived(a.id, true)
        val aAfter = orders.getOrder(a.id)!!
        val bAfter = orders.getOrder(b.id)!!
        assertThat(aAfter.isReceived).isTrue()
        assertThat(bAfter.isReceived).isFalse()
        assertThat(bAfter.items.single().name).isEqualTo("吐司")
        assertThat(bAfter.notes).isEqualTo("B 单备注")
        assertThat(aAfter.fulfillmentState(emptySet())).isEqualTo(OrderFulfillmentState.AWAITING_IMPORT)
        assertThat(bAfter.fulfillmentState(emptySet())).isEqualTo(OrderFulfillmentState.PENDING_SHIPMENT)

        // 撤销 A 单收货：不影响 B 单。
        orders.setReceived(a.id, false)
        assertThat(orders.getOrder(a.id)!!.isReceived).isFalse()
        assertThat(orders.getOrder(b.id)!!.isReceived).isFalse()

        // 删除 A 单：B 单仍在。
        orders.delete(a.id)
        assertThat(orders.getOrder(a.id)).isNull()
        val bSurvived = orders.getOrder(b.id)!!
        assertThat(bSurvived.items.single().name).isEqualTo("吐司")
        assertThat(bSurvived.notes).isEqualTo("B 单备注")
    }

    @Test
    fun lateUpsert_keepsTerminalReceiptAndDoesNotReviveFinishedOrder() = runTest {
        val target = activity()
        val existing = orders.upsert(
            GroupBuyOrderDraft(
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
                notes = "原始备注",
            ),
        )
        orders.setReceived(existing.id, true)

        // 迟到的重复更新：重写商品与备注，不能把已收货事实冲掉。
        val revived = orders.upsert(
            GroupBuyOrderDraft(
                id = existing.id,
                activityId = target.id,
                items = listOf(GroupBuyOrderItem("迟到商品", 1, 100)),
                notes = "迟到更新",
            ),
        )
        assertThat(revived.isReceived).isTrue()
        assertThat(revived.fulfillmentState(emptySet())).isEqualTo(OrderFulfillmentState.AWAITING_IMPORT)

        // 已删除订单按 id 迟到补录不会复活。
        orders.delete(existing.id)
        assertThat(runCatching {
            orders.upsert(
                GroupBuyOrderDraft(
                    id = existing.id,
                    activityId = target.id,
                    items = listOf(GroupBuyOrderItem("复活商品", 1, 100)),
                ),
            )
        }.isFailure).isTrue()
        assertThat(orders.getOrder(existing.id)).isNull()
    }
}
