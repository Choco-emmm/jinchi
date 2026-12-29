package com.campuseats.storage

import android.content.Context
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PantrySpaceInflightServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var activities: GroupBuyRepository
    private lateinit var orders: GroupBuyOrderRepository
    private lateinit var pantry: PantryRepository
    private lateinit var prefs: UserPreferencesRepository
    private lateinit var service: PantrySpaceInflightService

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

        val prefsDir = tempFolder.newFolder("space_prefs")
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
        )
        prefs = UserPreferencesRepository(dataStore)
        service = PantrySpaceInflightService(
            pantry = pantry,
            orders = orders,
            activities = activities,
            merchants = merchants,
            preferences = prefs,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun createMerchant(name: String): String {
        val profile = merchants.createMerchant(
            MerchantDraft(
                name = name,
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        )
        return profile.merchant.id
    }

    private suspend fun stockItem(merchantId: String, name: String, quantity: Int, zone: PantryStorageType) {
        pantry.upsert(
            PantryItemDraft(
                merchantId = merchantId,
                itemName = name,
                quantity = quantity,
                unit = "份",
                storageType = zone,
            ),
        )
    }

    private fun snapshotZone(snapshot: PantrySpaceSnapshot, zone: PantryStorageType): ZoneSpaceSummary =
        snapshot.zones.single { it.storageType == zone }

    @Test
    fun defaults_allZonesUnsetAndInflightEmpty() = runTest {
        val snapshot = service.observeSnapshot().first()

        assertThat(snapshot.zones).hasSize(3)
        snapshot.zones.forEach { zone ->
            assertThat(zone.manualStatus).isEqualTo(PantrySpaceStatus.UNSET)
            assertThat(zone.effectiveStatus).isEqualTo(PantrySpaceStatus.UNSET)
            assertThat(zone.softItemCap).isNull()
            assertThat(zone.capacityNote).isNull()
            assertThat(zone.currentItemCount).isEqualTo(0)
            assertThat(zone.remainingAgainstCap).isNull()
        }
        assertThat(snapshot.inflightOrders).isEmpty()
        assertThat(snapshot.inflightItemCount).isEqualTo(0)
    }

    @Test
    fun zoneCounts_sumUndepletedQuantityByStorageType() = runTest {
        val merchantId = createMerchant("囤货店")
        stockItem(merchantId, "常温面", 2, PantryStorageType.ROOM_TEMP)
        stockItem(merchantId, "冷藏奶", 3, PantryStorageType.FRIDGE)
        stockItem(merchantId, "冷冻饺", 5, PantryStorageType.FREEZER)
        // 归零耗尽批次不计入现货件数。
        val depleted = pantry.upsert(
            PantryItemDraft(
                merchantId = merchantId,
                itemName = "耗尽面包",
                quantity = 0,
                unit = "份",
                storageType = PantryStorageType.FRIDGE,
            ),
        )
        pantry.consumeOne(depleted.id)

        val snapshot = service.observeSnapshot().first()

        assertThat(snapshotZone(snapshot, PantryStorageType.ROOM_TEMP).currentItemCount).isEqualTo(2)
        assertThat(snapshotZone(snapshot, PantryStorageType.FRIDGE).currentItemCount).isEqualTo(3)
        assertThat(snapshotZone(snapshot, PantryStorageType.FREEZER).currentItemCount).isEqualTo(5)
    }

    @Test
    fun manualStatusTakesPrecedenceOverCapDerivation() = runTest {
        val merchantId = createMerchant("手动优先店")
        stockItem(merchantId, "冷藏货", 8, PantryStorageType.FRIDGE)
        prefs.setPantrySoftItemCap(PantryStorageType.FRIDGE, 5)
        // 即便件数已超上限，手动标记「充裕」应覆盖按上限推导的「已满」。
        prefs.setPantrySpaceStatus(PantryStorageType.FRIDGE, PantrySpaceStatus.PLENTY)

        val snapshot = service.observeSnapshot().first()
        val fridge = snapshotZone(snapshot, PantryStorageType.FRIDGE)

        assertThat(fridge.manualStatus).isEqualTo(PantrySpaceStatus.PLENTY)
        assertThat(fridge.effectiveStatus).isEqualTo(PantrySpaceStatus.PLENTY)
        assertThat(fridge.remainingAgainstCap).isEqualTo(-3)
    }

    @Test
    fun capComparison_reportsRemainingAndDerivesLevel() = runTest {
        val merchantId = createMerchant("上限对比店")
        stockItem(merchantId, "常温面", 2, PantryStorageType.ROOM_TEMP)
        stockItem(merchantId, "冷藏奶", 6, PantryStorageType.FRIDGE)
        stockItem(merchantId, "冷冻饺", 8, PantryStorageType.FREEZER)
        prefs.setPantrySoftItemCap(PantryStorageType.ROOM_TEMP, 10)
        prefs.setPantrySoftItemCap(PantryStorageType.FRIDGE, 8)
        prefs.setPantrySoftItemCap(PantryStorageType.FREEZER, 8)

        val snapshot = service.observeSnapshot().first()

        val room = snapshotZone(snapshot, PantryStorageType.ROOM_TEMP)
        assertThat(room.effectiveStatus).isEqualTo(PantrySpaceStatus.PLENTY)
        assertThat(room.remainingAgainstCap).isEqualTo(8)

        val fridge = snapshotZone(snapshot, PantryStorageType.FRIDGE)
        assertThat(fridge.effectiveStatus).isEqualTo(PantrySpaceStatus.GETTING_FULL)
        assertThat(fridge.remainingAgainstCap).isEqualTo(2)

        val freezer = snapshotZone(snapshot, PantryStorageType.FREEZER)
        assertThat(freezer.effectiveStatus).isEqualTo(PantrySpaceStatus.FULL)
        assertThat(freezer.remainingAgainstCap).isEqualTo(0)
    }

    @Test
    fun unsetStorageType_isExcludedFromPhysicalZoneCounts() = runTest {
        val merchantId = createMerchant("未归位店")
        stockItem(merchantId, "未归位干货", 2, PantryStorageType.UNSET)
        stockItem(merchantId, "冷藏奶", 1, PantryStorageType.FRIDGE)

        val snapshot = service.observeSnapshot().first()

        // 未设置不属于任何物理温区，三温区汇总只覆盖常温 / 冷藏 / 冷冻。
        assertThat(snapshot.zones.map { it.storageType })
            .containsExactly(PantryStorageType.ROOM_TEMP, PantryStorageType.FRIDGE, PantryStorageType.FREEZER)
        assertThat(snapshotZone(snapshot, PantryStorageType.ROOM_TEMP).currentItemCount).isEqualTo(0)
        assertThat(snapshotZone(snapshot, PantryStorageType.FRIDGE).currentItemCount).isEqualTo(1)
        assertThat(snapshotZone(snapshot, PantryStorageType.FREEZER).currentItemCount).isEqualTo(0)
    }

    @Test
    fun zoneCountsRefreshAfterImportConsumeRezoneUndoAndCapClear() = runTest {
        val merchantId = createMerchant("联动汇总店")
        val saved = pantry.upsert(
            PantryItemDraft(
                merchantId = merchantId,
                itemName = "冷藏奶",
                quantity = 2,
                unit = "份",
                storageType = PantryStorageType.FRIDGE,
            ),
        )

        // 入库后：冷藏 2 件。
        var snapshot = service.observeSnapshot().first()
        assertThat(snapshotZone(snapshot, PantryStorageType.FRIDGE).currentItemCount).isEqualTo(2)

        // 扣减一件：冷藏 1 件。
        pantry.consumeOne(saved.id)
        snapshot = service.observeSnapshot().first()
        assertThat(snapshotZone(snapshot, PantryStorageType.FRIDGE).currentItemCount).isEqualTo(1)

        // 恢复（撤销扣减）：冷藏回到 2 件。
        pantry.undoLastConsumption(saved.id)
        snapshot = service.observeSnapshot().first()
        assertThat(snapshotZone(snapshot, PantryStorageType.FRIDGE).currentItemCount).isEqualTo(2)

        // 换温区到常温：冷藏清零，常温 2 件。
        val current = pantry.observeStock().first().single()
        pantry.editStock(
            current,
            PantryItemDraft(
                id = current.id,
                merchantId = current.merchantId,
                itemName = current.itemName,
                quantity = current.quantity,
                unit = current.unit,
                storageType = PantryStorageType.ROOM_TEMP,
            ),
        )
        snapshot = service.observeSnapshot().first()
        assertThat(snapshotZone(snapshot, PantryStorageType.FRIDGE).currentItemCount).isEqualTo(0)
        assertThat(snapshotZone(snapshot, PantryStorageType.ROOM_TEMP).currentItemCount).isEqualTo(2)

        // 设上限后给出剩余件数；清除上限后剩余与推导状态一并回退为未设置。
        prefs.setPantrySoftItemCap(PantryStorageType.ROOM_TEMP, 5)
        snapshot = service.observeSnapshot().first()
        val roomWithCap = snapshotZone(snapshot, PantryStorageType.ROOM_TEMP)
        assertThat(roomWithCap.softItemCap).isEqualTo(5)
        assertThat(roomWithCap.remainingAgainstCap).isEqualTo(3)

        prefs.setPantrySoftItemCap(PantryStorageType.ROOM_TEMP, null)
        snapshot = service.observeSnapshot().first()
        val roomCleared = snapshotZone(snapshot, PantryStorageType.ROOM_TEMP)
        assertThat(roomCleared.softItemCap).isNull()
        assertThat(roomCleared.remainingAgainstCap).isNull()
        assertThat(roomCleared.effectiveStatus).isEqualTo(PantrySpaceStatus.UNSET)
    }

    @Test
    fun capacityNoteFlowsThroughToZoneSummary() = runTest {
        val merchantId = createMerchant("备注店")
        stockItem(merchantId, "冷藏货", 1, PantryStorageType.FRIDGE)
        prefs.setPantryCapacityNote(PantryStorageType.FRIDGE, "两层搁架，勿叠高")

        val snapshot = service.observeSnapshot().first()

        assertThat(snapshotZone(snapshot, PantryStorageType.FRIDGE).capacityNote).isEqualTo("两层搁架，勿叠高")
    }

    @Test
    fun inflight_listsOnlyOnlineGroupBuyNotImported() = runTest {
        val onlineMerchantId = createMerchant("线上面包房")
        val campusMerchantId = createMerchant("食堂团餐")

        val onlineActivity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = onlineMerchantId,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                summary = "冷冻贝果团",
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        val onlineOrder = orders.upsert(
            GroupBuyOrderDraft(
                activityId = onlineActivity.id,
                items = listOf(
                    GroupBuyOrderItem("原味贝果", 2, 900),
                    GroupBuyOrderItem("碱水面包", 3, 1200),
                ),
                courier = CourierType.SF_EXPRESS_COLD,
                origin = "广州",
                shipDateEpochDay = 19_750L,
            ),
        )

        val campusActivity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = campusMerchantId,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                summary = "今日团餐",
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        orders.upsert(
            GroupBuyOrderDraft(
                activityId = campusActivity.id,
                items = listOf(GroupBuyOrderItem("便当", 1, 1500)),
            ),
        )

        val snapshot = service.observeSnapshot().first()

        assertThat(snapshot.inflightOrders).hasSize(1)
        val entry = snapshot.inflightOrders.single()
        assertThat(entry.orderId).isEqualTo(onlineOrder.id)
        assertThat(entry.merchantId).isEqualTo(onlineMerchantId)
        assertThat(entry.merchantName).isEqualTo("线上面包房")
        assertThat(entry.itemNames).containsExactly("原味贝果", "碱水面包")
        assertThat(entry.totalItemCount).isEqualTo(5)
        assertThat(entry.shipLabel).contains("顺丰特快/冷链")
        assertThat(entry.shipLabel).contains("发货地 广州")
        assertThat(snapshot.inflightItemCount).isEqualTo(5)
    }

    @Test
    fun receivedNotImportedOrder_listsInReceivedPendingImport() = runTest {
        val merchant = createMerchant("待入库店")
        val activity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        val transit = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("贝果", 2, 1000)),
                shipDateEpochDay = 20_000L,
            ),
        )
        val received = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("吐司", 1, 800)),
            ),
        )
        orders.setReceived(received.id, true)

        val snapshot = service.observeSnapshot().first()

        assertThat(snapshot.inflightOrders.map { it.orderId }).containsExactly(transit.id)
        assertThat(snapshot.receivedOrders.map { it.orderId }).containsExactly(received.id)
        assertThat(snapshot.pendingShipmentOrders).isEmpty()
        assertThat(snapshot.inflightItemCount).isEqualTo(2)
        assertThat(snapshot.awaitingImportItemCount).isEqualTo(1)
        assertThat(snapshot.receivedOrders.single().awaitingImport).isTrue()
        assertThat(snapshot.inflightOrders.single().awaitingImport).isFalse()
    }

    @Test
    fun threeGroups_splitByEvidenceAndCarryNotes() = runTest {
        val merchant = createMerchant("三态订单店")
        val activity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        val pending = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("待定款", 1, 800)),
                notes = "还没发货",
            ),
        )
        val transit = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("在途款", 2, 900)),
                shipDateEpochDay = 20_000L,
                notes = "放自提柜",
            ),
        )
        val received = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("已收款", 1, 700)),
            ),
        )
        orders.setReceived(received.id, true)

        val snapshot = service.observeSnapshot().first()

        assertThat(snapshot.pendingShipmentOrders.map { it.orderId }).containsExactly(pending.id)
        assertThat(snapshot.inflightOrders.map { it.orderId }).containsExactly(transit.id)
        assertThat(snapshot.receivedOrders.map { it.orderId }).containsExactly(received.id)

        val pendingEntry = snapshot.pendingShipmentOrders.single()
        assertThat(pendingEntry.state).isEqualTo(OrderFulfillmentState.PENDING_SHIPMENT)
        assertThat(pendingEntry.notes).isEqualTo("还没发货")
        val transitEntry = snapshot.inflightOrders.single()
        assertThat(transitEntry.state).isEqualTo(OrderFulfillmentState.IN_TRANSIT)
        assertThat(transitEntry.notes).isEqualTo("放自提柜")
        assertThat(snapshot.receivedOrders.single().state).isEqualTo(OrderFulfillmentState.AWAITING_IMPORT)

        assertThat(snapshot.pendingShipmentItemCount).isEqualTo(1)
        assertThat(snapshot.inflightItemCount).isEqualTo(2)
        assertThat(snapshot.awaitingImportItemCount).isEqualTo(1)
    }

    @Test
    fun onlyExplicitlyReceivedOrderLeavesInflightEvenIfMerchantClosed() = runTest {
        val merchant = createMerchant("两笔订单")
        val activity = activities.upsert(GroupBuyActivityDraft(merchantId = merchant, isClosed = true))
        val draft = GroupBuyOrderDraft(
            activityId = activity.id,
            items = listOf(GroupBuyOrderItem("吐司", 2, 1000)),
            shipDateEpochDay = 20_000L,
        )
        val a = orders.upsert(draft)
        val b = orders.upsert(draft)
        orders.setReceived(a.id, true)
        assertThat(service.observeSnapshot().first().inflightOrders.map { it.orderId }).containsExactly(b.id)
        orders.setReceived(a.id, false)
        assertThat(service.observeSnapshot().first().inflightItemCount).isEqualTo(4)
    }

    @Test
    fun importedOrder_dropsOutOfInflightAfterImport() = runTest {
        val merchantId = createMerchant("入库后移出店")
        val activity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = merchantId,
                summary = "冷冻贝果团",
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("冷冻贝果", 2, 1200)),
                shipDateEpochDay = 20_000L,
            ),
        )

        assertThat(service.observeSnapshot().first().inflightOrders.map { it.orderId })
            .containsExactly(order.id)

        pantry.importOrderItems(
            sourceOrderId = order.id,
            drafts = order.items.map { item ->
                PantryItemDraft(
                    merchantId = merchantId,
                    itemName = item.name,
                    quantity = item.quantity,
                    unit = "份",
                    storageType = PantryStorageType.FREEZER,
                    referencePriceCents = item.unitPriceCents,
                )
            },
        )

        val snapshot = service.observeSnapshot().first()
        assertThat(snapshot.inflightOrders).isEmpty()
        assertThat(snapshot.receivedOrders).isEmpty()
        assertThat(snapshot.pendingShipmentOrders).isEmpty()
        assertThat(snapshot.inflightItemCount).isEqualTo(0)
    }

    @Test
    fun preferences_persistStatusCapAndNoteRoundTrip() = runTest {
        prefs.setPantrySpaceStatus(PantryStorageType.FRIDGE, PantrySpaceStatus.GETTING_FULL)
        prefs.setPantrySoftItemCap(PantryStorageType.FRIDGE, 6)
        prefs.setPantryCapacityNote(PantryStorageType.FRIDGE, "剩一格冷藏层")

        val stored = prefs.observePreferences().first().pantrySpace

        val fridge = stored[PantryStorageType.FRIDGE]!!
        assertThat(fridge.status).isEqualTo(PantrySpaceStatus.GETTING_FULL)
        assertThat(fridge.softItemCap).isEqualTo(6)
        assertThat(fridge.capacityNote).isEqualTo("剩一格冷藏层")

        // 清除手动状态不影响上限与备注。
        prefs.setPantrySpaceStatus(PantryStorageType.FRIDGE, PantrySpaceStatus.UNSET)
        val afterClear = prefs.observePreferences().first().pantrySpace[PantryStorageType.FRIDGE]!!
        assertThat(afterClear.status).isEqualTo(PantrySpaceStatus.UNSET)
        assertThat(afterClear.softItemCap).isEqualTo(6)
        assertThat(afterClear.capacityNote).isEqualTo("剩一格冷藏层")
    }

    @Test(expected = IllegalArgumentException::class)
    fun preferences_rejectsNonPositiveCap() = runTest {
        prefs.setPantrySoftItemCap(PantryStorageType.FREEZER, 0)
    }

    @Test
    fun partialReceipt_roundOneConsumeDoesNotOverImportInRoundTwo() = runTest {
        val merchantId = createMerchant("甜橙手作")
        val activity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = merchantId,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(
                    GroupBuyOrderItem("贝果", 3, 900),
                    GroupBuyOrderItem("可颂", 2, 1100),
                ),
                shipDateEpochDay = 20_000L,
            ),
        )

        val round1Entry = service.observeSnapshot().first().inflightOrders.single { it.orderId == order.id }
        orders.receiveIntoPantry(round1Entry, listOf(2, 2), pantry)

        // 部分收货后原订单仍留在在途，剩余 1 件。
        val afterRound1 = service.observeSnapshot().first()
        val remainingEntry = afterRound1.inflightOrders.single { it.orderId == order.id }
        assertThat(remainingEntry.totalItemCount).isEqualTo(1)
        assertThat(afterRound1.importedOrders.map { it.orderId }).doesNotContain(order.id)

        // 第一轮收货后先消耗 1 个贝果，第二轮不能因此多入库。
        val bagelBatch = pantry.itemsForOrder(order.id).single { it.itemName == "贝果" }
        pantry.consumeOne(bagelBatch.id)

        val round2Entry = service.observeSnapshot().first().inflightOrders.single { it.orderId == order.id }
        orders.receiveIntoPantry(round2Entry, listOf(1, 0), pantry)

        val afterRound2 = service.observeSnapshot().first()
        assertThat(afterRound2.inflightOrders).isEmpty()
        assertThat(afterRound2.importedOrders.map { it.orderId }).containsExactly(order.id)

        val batches = pantry.itemsForOrder(order.id)
        assertThat(batches.sumOf { it.importedQuantity }).isEqualTo(5)
        assertThat(batches.single { it.itemName == "贝果" }.importedQuantity).isEqualTo(3)
        assertThat(batches.single { it.itemName == "可颂" }.importedQuantity).isEqualTo(2)
        assertThat(batches.single { it.itemName == "贝果" }.quantity).isEqualTo(2)
    }

    @Test(expected = IllegalArgumentException::class)
    fun receiveIntoPantry_rejectsStaleSnapshot() = runTest {
        val merchantId = createMerchant("快照校验店")
        val activity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = merchantId,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                disposition = GroupBuyDisposition.JOINED,
            ),
        )
        val order = orders.upsert(
            GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("贝果", 2, 900)),
                shipDateEpochDay = 20_000L,
            ),
        )
        val staleEntry = service.observeSnapshot().first().inflightOrders.single { it.orderId == order.id }
        orders.recordReceipt(order.id, listOf(1))
        orders.receiveIntoPantry(staleEntry, listOf(1), pantry)
    }
}
