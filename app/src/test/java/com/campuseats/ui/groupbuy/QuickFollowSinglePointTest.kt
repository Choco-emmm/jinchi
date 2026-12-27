package com.campuseats.ui.groupbuy

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.toCampusJoinUndoSnapshot
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QuickFollowSinglePointTest {

    private val now = 1_760_000_000_000L
    private val zone = ZoneId.of("Asia/Shanghai")
    private lateinit var db: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchantRepo: MerchantRepository
    private lateinit var groupBuyRepo: GroupBuyRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = TestFixtures.newInMemoryDb(context)
        clock = FakeClock(now, zone)
        merchantRepo = MerchantRepository(db, clock)
        groupBuyRepo = GroupBuyRepository(db, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun point(id: String, name: String) =
        PickupPoint(id = id, name = name, aliases = emptyList(), sortOrder = 0, createdAtEpochMillis = now, updatedAtEpochMillis = now)

    private fun sampleActivity(
        id: String = "a1",
        providedIds: List<String> = emptyList(),
        pickupPointId: String? = null,
    ) = GroupBuyActivity(
        id = id,
        merchantId = "m1",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = null,
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = now + 7_200_000L,
        summary = "午餐",
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        mealSlot = CampusMealSlot.LUNCH,
        providedPickupPointIds = providedIds,
        pickupPointId = pickupPointId,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    @Test
    fun singleConfirmedPickupPoint_resolvesOnlyWhenExactlyOneValidPointExists() {
        val p1 = point("p1", "三饭")
        val p2 = point("p2", "南门")

        // 0 points
        assertThat(singleConfirmedPickupPoint(sampleActivity(), emptyList())).isNull()
        // 1 explicit point among multiple global points
        assertThat(singleConfirmedPickupPoint(sampleActivity(providedIds = listOf("p1")), listOf(p1, p2))).isEqualTo(p1)
        // 2 explicit points
        assertThat(singleConfirmedPickupPoint(sampleActivity(providedIds = listOf("p1", "p2")), listOf(p1, p2))).isNull()
        // 1 valid + 1 stale/deleted id leaves 1 valid point
        assertThat(singleConfirmedPickupPoint(sampleActivity(providedIds = listOf("p1", "gone")), listOf(p1, p2))).isEqualTo(p1)
        // No explicit points, falls back to supported list: 1 -> match, 2 -> null
        assertThat(singleConfirmedPickupPoint(sampleActivity(), listOf(p1))).isEqualTo(p1)
        assertThat(singleConfirmedPickupPoint(sampleActivity(), listOf(p1, p2))).isNull()
    }

    @Test
    fun undoCampusJoin_restoresOnlyTargetActivity_leavingOtherJoinedActivityAndOrdersUntouched() = runTest {
        val m1 = merchantRepo.createMerchant(MerchantDraft(name = "一饭小厨", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()))
        val m2 = merchantRepo.createMerchant(MerchantDraft(name = "南门饮品", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()))
        val a1 = groupBuyRepo.upsert(
            GroupBuyActivityDraft(
                merchantId = m1.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                openAtEpochMillis = now - 1_800_000L,
                cutoffAtEpochMillis = now + 3_600_000L,
                bookingState = BookingState.ACCEPTING,
                mealSlot = CampusMealSlot.LUNCH,
            ),
        )
        val a2 = groupBuyRepo.upsert(
            GroupBuyActivityDraft(
                merchantId = m2.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                openAtEpochMillis = now - 1_800_000L,
                cutoffAtEpochMillis = now + 3_600_000L,
                bookingState = BookingState.ACCEPTING,
                mealSlot = CampusMealSlot.LUNCH,
            ),
        )

        val snap1 = a1.toCampusJoinUndoSnapshot()
        val snap2 = a2.toCampusJoinUndoSnapshot()

        // Join both consecutively
        groupBuyRepo.joinCampusActivity(a1.id, "p1", null)
        groupBuyRepo.joinCampusActivity(a2.id, "p1", null)
        // Repeat join on a1 should not add extra JOINED events
        groupBuyRepo.joinCampusActivity(a1.id, "p1", null)

        assertThat(groupBuyRepo.getActivity(a1.id)?.disposition).isEqualTo(GroupBuyDisposition.JOINED)
        assertThat(groupBuyRepo.getActivity(a2.id)?.disposition).isEqualTo(GroupBuyDisposition.JOINED)
        assertThat(db.groupBuyOrderDao().getAllOrders()).isEmpty()
        assertThat(db.mealRecordDao().getAllRecords()).isEmpty()
        assertThat(db.pantryItemDao().getAll()).isEmpty()
        val a1JoinEvents = groupBuyRepo.listActivityChanges(a1.id)
            .count { it.kind == ActivityChangeKind.JOINED }
        assertThat(a1JoinEvents).isEqualTo(1)

        // Undo only a2
        val reverted = groupBuyRepo.undoCampusJoin(snap2)
        assertThat(reverted.disposition).isEqualTo(snap2.previousDisposition)
        assertThat(reverted.actualPickupPointId).isNull()
        assertThat(reverted.isClosed).isFalse()

        // a1 remains joined untouched
        val a1After = requireNotNull(groupBuyRepo.getActivity(a1.id))
        assertThat(a1After.disposition).isEqualTo(GroupBuyDisposition.JOINED)
        assertThat(a1After.actualPickupPointId).isEqualTo("p1")
        // Verify snap1 is unused except to ensure field equality
        assertThat(snap1.previousDisposition).isEqualTo(GroupBuyDisposition.PENDING)
    }
}
