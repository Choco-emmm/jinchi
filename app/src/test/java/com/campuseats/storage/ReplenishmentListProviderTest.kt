package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReplenishmentListProviderTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var pantry: PantryRepository
    private lateinit var tracked: TrackedItemRepository
    private lateinit var provider: ReplenishmentListProvider

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        pantry = PantryRepository(database, clock)
        tracked = TrackedItemRepository(database, clock)
        provider = ReplenishmentListProvider(tracked, pantry, merchants)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun trackedItem(
        id: String,
        merchantId: String,
        name: String,
        tag: TrackedItemTag,
        updatedAt: Long = 1L,
        linkedOrderId: String? = null,
    ) = TrackedItem(
        id = id,
        merchantId = merchantId,
        itemName = name,
        tag = tag,
        targetPriceNote = null,
        linkedOrderId = linkedOrderId,
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = updatedAt,
    )

    private fun inflight(
        orderId: String,
        merchantId: String,
        itemNames: List<String>,
    ) = InflightOrderEntry(
        activityId = "a-$orderId",
        orderId = orderId,
        merchantId = merchantId,
        merchantName = null,
        itemNames = itemNames,
        totalItemCount = itemNames.size,
        shipLabel = null,
    )

    private fun stockItem(merchantId: String, name: String, depleted: Boolean = false) = PantryItem(
        id = "p-$merchantId-$name",
        merchantId = merchantId,
        itemName = name,
        quantity = if (depleted) 0 else 2,
        unit = "袋",
        storageType = PantryStorageType.FREEZER,
        producedOnEpochDay = null,
        expiresOnEpochDay = null,
        referencePriceCents = null,
        sourceOrderId = null,
        note = null,
        depletedAtEpochMillis = if (depleted) 1L else null,
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    @Test
    fun aggregate_stapleInStockExcluded_stapleOutOfStockIncluded() {
        val profiles = listOf(TestFixtures.merchantProfile(id = "m-1", channels = emptyList()))
        val items = listOf(
            trackedItem("t-1", "m-1", "有货的常回购", TrackedItemTag.STAPLE),
            trackedItem("t-2", "m-1", "断货的常回购", TrackedItemTag.STAPLE),
        )
        val stock = listOf(stockItem("m-1", "有货的常回购"))

        val entries = provider.aggregate(items, stock, profiles)

        assertThat(entries.map { it.tracked.itemName }).containsExactly("断货的常回购")
        assertThat(entries.first().reason).isEqualTo(ReplenishmentReason.STAPLE_OUT_OF_STOCK)
    }

    @Test
    fun aggregate_wantToTryIncluded_avoidNeverAppears() {
        val profiles = listOf(TestFixtures.merchantProfile(id = "m-1", channels = emptyList()))
        val items = listOf(
            trackedItem("t-1", "m-1", "想尝尝", TrackedItemTag.WANT_TO_TRY),
            trackedItem("t-2", "m-1", "避雷单品", TrackedItemTag.AVOID),
        )

        val entries = provider.aggregate(items, emptyList(), profiles)

        assertThat(entries.map { it.tracked.itemName }).containsExactly("想尝尝")
        assertThat(entries.first().reason).isEqualTo(ReplenishmentReason.WANT_TO_TRY)
    }

    @Test
    fun aggregate_sameMerchantSameName_deduplicated() {
        val profiles = listOf(TestFixtures.merchantProfile(id = "m-1", channels = emptyList()))
        val items = listOf(
            trackedItem("t-1", "m-1", "重复单品", TrackedItemTag.WANT_TO_TRY),
            trackedItem("t-2", "m-1", "重复单品", TrackedItemTag.STAPLE),
        )

        val entries = provider.aggregate(items, emptyList(), profiles)

        assertThat(entries).hasSize(1)
        assertThat(entries.first().tracked.id).isEqualTo("t-1")
    }

    @Test
    fun aggregate_restockEntriesListedBeforeWishlist() {
        val profiles = listOf(TestFixtures.merchantProfile(id = "m-1", channels = emptyList()))
        val items = listOf(
            trackedItem("t-1", "m-1", "想买A", TrackedItemTag.WANT_TO_TRY, updatedAt = 10L),
            trackedItem("t-2", "m-1", "待补货B", TrackedItemTag.STAPLE, updatedAt = 1L),
        )

        val entries = provider.aggregate(items, emptyList(), profiles)

        assertThat(entries.map { it.tracked.itemName }).containsExactly("待补货B", "想买A").inOrder()
    }

    @Test
    fun aggregate_missingProfileTolerated() {
        val items = listOf(trackedItem("t-1", "m-gone", "想买", TrackedItemTag.WANT_TO_TRY))

        val entries = provider.aggregate(items, emptyList(), emptyList())

        assertThat(entries).hasSize(1)
        assertThat(entries.first().profile).isNull()
    }

    @Test
    fun aggregate_archivedMerchant_droppedFromRestockList() {
        val active = TestFixtures.merchantProfile(id = "m-active", channels = emptyList())
        val archived = TestFixtures.merchantProfile(id = "m-archived", channels = emptyList(), isArchived = true)
        val items = listOf(
            trackedItem("t-1", "m-active", "在营店的常回购", TrackedItemTag.STAPLE),
            trackedItem("t-2", "m-archived", "归档店的常回购", TrackedItemTag.STAPLE),
            trackedItem("t-3", "m-archived", "归档店的想买", TrackedItemTag.WANT_TO_TRY),
        )

        val entries = provider.aggregate(items, emptyList(), listOf(active, archived))

        assertThat(entries.map { it.tracked.itemName }).containsExactly("在营店的常回购")
    }

    @Test
    fun observeReplenishmentList_dropsItemsOfMerchantsArchivedInRepository() = runTest {
        val profile = merchants.createMerchant(
            MerchantDraft(
                name = "待归档品牌",
                supplyMode = SupplyMode.RETAIL_BRAND,
                channels = emptyList(),
            )
        )
        val mid = profile.merchant.id
        tracked.upsert(TrackedItemDraft(merchantId = mid, itemName = "常回购面", tag = TrackedItemTag.STAPLE))
        assertThat(provider.observeReplenishmentList().first().map { it.tracked.itemName })
            .containsExactly("常回购面")

        merchants.setArchived(mid, archived = true)

        assertThat(provider.observeReplenishmentList().first()).isEmpty()
    }

    @Test
    fun observeReplenishmentList_combinesTrackedStockAndMerchants() = runTest {
        val profile = merchants.createMerchant(
            MerchantDraft(
                name = "品牌店",
                supplyMode = SupplyMode.RETAIL_BRAND,
                channels = emptyList(),
            )
        )
        val mid = profile.merchant.id
        tracked.upsert(TrackedItemDraft(merchantId = mid, itemName = "常回购面", tag = TrackedItemTag.STAPLE))
        tracked.upsert(TrackedItemDraft(merchantId = mid, itemName = "想尝零食", tag = TrackedItemTag.WANT_TO_TRY))

        val entries = provider.observeReplenishmentList().first()

        assertThat(entries.map { it.tracked.itemName })
            .containsExactly("常回购面", "想尝零食")
            .inOrder()
        assertThat(entries.first().profile?.merchant?.id).isEqualTo(mid)
    }

    @Test
    fun aggregate_inflightMatchedItem_excludedFromWishlist() {
        val profiles = listOf(TestFixtures.merchantProfile(id = "m-1", channels = emptyList()))
        val items = listOf(
            trackedItem("t-1", "m-1", "在途的想尝", TrackedItemTag.WANT_TO_TRY),
            trackedItem("t-2", "m-1", "清单上的想尝", TrackedItemTag.WANT_TO_TRY),
        )
        val orders = listOf(inflight("o-1", "m-1", listOf("在途的想尝")))

        val entries = provider.aggregate(items, emptyList(), profiles, orders)

        assertThat(entries.map { it.tracked.itemName }).containsExactly("清单上的想尝")
    }

    @Test
    fun aggregate_inflightRemovedAfterCancellation_itemReturnsToWishlist() {
        val profiles = listOf(TestFixtures.merchantProfile(id = "m-1", channels = emptyList()))
        val items = listOf(trackedItem("t-1", "m-1", "在途的想尝", TrackedItemTag.WANT_TO_TRY))
        val orders = listOf(inflight("o-1", "m-1", listOf("在途的想尝")))

        assertThat(provider.aggregate(items, emptyList(), profiles, orders)).isEmpty()
        // 订单取消 / 撤销后离开在途快照：单品随现货与在途快照自动恢复回清单。
        assertThat(provider.aggregate(items, emptyList(), profiles, emptyList()))
            .hasSize(1)
    }

    @Test
    fun aggregate_linkedOrderStillInFlight_excludedByOrderId() {
        val profiles = listOf(TestFixtures.merchantProfile(id = "m-1", channels = emptyList()))
        val items = listOf(
            trackedItem("t-1", "m-1", "品名不同但关联了订单", TrackedItemTag.WANT_TO_TRY, linkedOrderId = "o-1"),
        )
        val orders = listOf(inflight("o-1", "m-1", listOf("另一笔单品")))

        val entries = provider.aggregate(items, emptyList(), profiles, orders)

        assertThat(entries).isEmpty()
    }

    @Test
    fun aggregate_avoidItemNeverAppearsEvenWhenInFlight() {
        val profiles = listOf(TestFixtures.merchantProfile(id = "m-1", channels = emptyList()))
        val items = listOf(
            trackedItem("t-1", "m-1", "避雷单品", TrackedItemTag.AVOID),
        )
        val orders = listOf(inflight("o-1", "m-1", listOf("避雷单品")))

        assertThat(provider.aggregate(items, emptyList(), profiles, orders)).isEmpty()
    }

    @Test
    fun aggregate_includeAll_exposesStockQuantityAndIsolatesSameNameMerchant() {
        val profiles = listOf(
            TestFixtures.merchantProfile(id = "m-1", name = "山野面包房", channels = emptyList()),
            TestFixtures.merchantProfile(id = "m-2", name = "麦田贝果", channels = emptyList()),
        )
        val items = listOf(
            trackedItem("t-1", "m-1", "蓝莓贝果", TrackedItemTag.STAPLE),
            trackedItem("t-2", "m-2", "蓝莓贝果", TrackedItemTag.WANT_TO_TRY, linkedOrderId = "o-2"),
        )
        val stock = listOf(stockItem("m-1", "蓝莓贝果"))
        val orders = listOf(inflight("o-2", "m-2", listOf("蓝莓贝果")))

        val entries = provider.aggregate(items, stock, profiles, orders, includeAll = true)
        val m1 = entries.single { it.tracked.merchantId == "m-1" }
        val m2 = entries.single { it.tracked.merchantId == "m-2" }

        assertThat(m1.stockQuantity).isEqualTo(2)
        assertThat(m1.hasInTransitCandidate).isFalse()
        assertThat(m1.inTransit).isFalse()

        assertThat(m2.stockQuantity).isEqualTo(0)
        assertThat(m2.hasInTransitCandidate).isTrue()
        assertThat(m2.inTransit).isTrue()
    }
}
