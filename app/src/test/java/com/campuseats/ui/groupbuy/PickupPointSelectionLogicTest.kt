package com.campuseats.ui.groupbuy

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.PickupPointDraft
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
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
class PickupPointSelectionLogicTest {

    private val now = 1_760_000_000_000L
    private val zone = ZoneId.of("Asia/Shanghai")
    private lateinit var db: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchantRepo: MerchantRepository
    private lateinit var groupBuyRepo: GroupBuyRepository
    private lateinit var watchSourceRepo: WatchSourceRepository
    private lateinit var pickupPointRepo: PickupPointRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = TestFixtures.newInMemoryDb(context)
        clock = FakeClock(now, zone)
        merchantRepo = MerchantRepository(db, clock)
        groupBuyRepo = GroupBuyRepository(db, clock)
        watchSourceRepo = WatchSourceRepository(db, clock)
        pickupPointRepo = PickupPointRepository(db, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun point(id: String, name: String, aliases: List<String> = emptyList()) = PickupPoint(
        id = id,
        name = name,
        aliases = aliases,
        sortOrder = 0,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    @Test
    fun preselectsRememberedPointWhenAvailableAndUnambiguous() {
        val p1 = point("p1", "三饭南门")
        val p2 = point("p2", "北门驿站")

        val result = resolveInitialPickupPointSelection(
            candidates = listOf(p1, p2),
            existingSelectedPointId = null,
            rememberedPointId = "p2",
        )

        assertThat(result.selectedPointId).isEqualTo("p2")
        assertThat(result.reason).isEqualTo(PreselectionReason.REMEMBERED)
    }

    @Test
    fun doesNotPreselectWhenRememberedPointIsOutsideActivityCandidates() {
        val p1 = point("p1", "三饭南门")
        val p2 = point("p2", "北门驿站")

        val result = resolveInitialPickupPointSelection(
            candidates = listOf(p1, p2),
            existingSelectedPointId = null,
            rememberedPointId = "stale-id",
        )

        assertThat(result.selectedPointId).isNull()
        assertThat(result.reason).isEqualTo(PreselectionReason.REMEMBERED_UNAVAILABLE)
    }

    @Test
    fun doesNotPreselectWhenRememberedPointHasSameNameAcrossCampuses() {
        val eastNorthGate = point("east-n", "北门", aliases = listOf("东校区"))
        val westNorthGate = point("west-n", " 北门 ", aliases = listOf("西校区"))

        val result = resolveInitialPickupPointSelection(
            candidates = listOf(eastNorthGate, westNorthGate),
            existingSelectedPointId = null,
            rememberedPointId = "east-n",
        )

        assertThat(result.selectedPointId).isNull()
        assertThat(result.reason).isEqualTo(PreselectionReason.AMBIGUOUS_NAME)
        assertThat(ambiguousPickupPointNames(listOf(eastNorthGate, westNorthGate))).containsExactly("北门")
    }

    @Test
    fun returnsNoCandidatesWhenActivityHasNoSupportedPoints() {
        val result = resolveInitialPickupPointSelection(
            candidates = emptyList(),
            existingSelectedPointId = null,
            rememberedPointId = "p1",
        )

        assertThat(result.selectedPointId).isNull()
        assertThat(result.reason).isEqualTo(PreselectionReason.NO_CANDIDATES)
    }

    @Test
    fun keepsExplicitActivitySelectionEvenWhenCandidateNameIsDuplicated() {
        val eastNorthGate = point("east-n", "北门", aliases = listOf("东校区"))
        val westNorthGate = point("west-n", "北门", aliases = listOf("西校区"))

        val result = resolveInitialPickupPointSelection(
            candidates = listOf(eastNorthGate, westNorthGate),
            existingSelectedPointId = "west-n",
            rememberedPointId = "east-n",
        )

        assertThat(result.selectedPointId).isEqualTo("west-n")
        assertThat(result.reason).isEqualTo(PreselectionReason.ACTIVITY_SELECTED)
    }

    @Test
    fun editingJoinedActivityDoesNotOverwriteGlobalSourceDefaultOrLastMemory() = runTest {
        pickupPointRepo.upsert(PickupPointDraft(id = "p1", name = "一饭南门"))
        pickupPointRepo.upsert(PickupPointDraft(id = "p2", name = "二饭北门"))
        val merchant = merchantRepo.createMerchant(
            MerchantDraft(
                name = "一饭团餐",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        )
        merchantRepo.replaceDefaultPickupPointIds(merchant.merchant.id, listOf("p1"))
        val source = watchSourceRepo.save(
            merchantId = merchant.merchant.id,
            sourceName = "一饭群",
            sourceType = WatchSourceType.GROUP_CHAT,
        )
        watchSourceRepo.replaceSupportedPointIds(source.id, listOf("p1", "p2"))
        val activity = groupBuyRepo.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                openAtEpochMillis = now - 1_800_000L,
                cutoffAtEpochMillis = now + 3_600_000L,
                bookingState = BookingState.ACCEPTING,
                mealSlot = CampusMealSlot.LUNCH,
                providedPickupPointIds = listOf("p1", "p2"),
            ),
        )

        // First join saves p1 on activity and remembers p1 on source.
        groupBuyRepo.joinCampusActivity(activity.id, "p1", "原备注", source.id)
        assertThat(watchSourceRepo.getLastPickupPointId(source.id)).isEqualTo("p1")

        // Editing this follow to p2 affects ONLY this activity.
        val edited = groupBuyRepo.joinCampusActivity(activity.id, "p2", "改到p2", source.id)
        assertThat(edited.disposition).isEqualTo(GroupBuyDisposition.JOINED)
        assertThat(edited.actualPickupPointId).isEqualTo("p2")
        assertThat(edited.pickupNote).isEqualTo("改到p2")
        assertThat(watchSourceRepo.getLastPickupPointId(source.id)).isEqualTo("p1")
        assertThat(watchSourceRepo.listSupportedPointIds(source.id)).containsExactly("p1", "p2").inOrder()
        assertThat(merchantRepo.getMerchant(merchant.merchant.id)?.merchant?.defaultPickupPointIds)
            .containsExactly("p1")
    }

    @Test
    fun joiningWithUnknownPointDoesNotEraseRememberedSourcePoint() = runTest {
        pickupPointRepo.upsert(PickupPointDraft(id = "p1", name = "二饭南门"))
        pickupPointRepo.upsert(PickupPointDraft(id = "p2", name = "二饭北门"))
        val merchant = merchantRepo.createMerchant(
            MerchantDraft(
                name = "二饭团餐",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        )
        val source = watchSourceRepo.save(
            merchantId = merchant.merchant.id,
            sourceName = "二饭群",
            sourceType = WatchSourceType.GROUP_CHAT,
        )
        watchSourceRepo.replaceSupportedPointIds(source.id, listOf("p1", "p2"))
        watchSourceRepo.setLastPickupPointId(source.id, "p1")

        val activity = groupBuyRepo.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                openAtEpochMillis = now - 1_800_000L,
                cutoffAtEpochMillis = now + 3_600_000L,
                bookingState = BookingState.ACCEPTING,
                mealSlot = CampusMealSlot.DINNER,
                providedPickupPointIds = listOf("p1", "p2"),
            ),
        )

        val joined = groupBuyRepo.joinCampusActivity(activity.id, null, "暂不确定地点", source.id)
        assertThat(joined.disposition).isEqualTo(GroupBuyDisposition.JOINED)
        assertThat(joined.actualPickupPointId).isNull()
        assertThat(watchSourceRepo.getLastPickupPointId(source.id)).isEqualTo("p1")
    }
}
