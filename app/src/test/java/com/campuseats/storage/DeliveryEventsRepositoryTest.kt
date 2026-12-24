package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.delivery.DeliveryClassification
import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryPointMatch
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B30（#524）配送进展记录：同场同阶段同点位同证据形态同说明重复到达按指纹去重；
 * 不同阶段 / 点位各记一条；配送记录只反映证据，不改动实选点与完成状态；删除活动级联清理。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeliveryEventsRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var repository: GroupBuyRepository
    private lateinit var pickupPoints: PickupPointRepository

    private val now: Long get() = clock.nowEpochMillis()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        repository = GroupBuyRepository(database, clock)
        pickupPoints = PickupPointRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seedPoints() {
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
    }

    private suspend fun createJoinedActivity(): GroupBuyActivity {
        seedPoints()
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "配送馆",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "campus-eats://group/配送馆",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        val activity = repository.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
                openAtEpochMillis = now - 60_000L,
                cutoffAtEpochMillis = now + 10 * 60_000L,
                providedPickupPointIds = listOf("pp-1", "pp-2"),
            ),
        )
        repository.joinCampusActivity(activity.id, "pp-2", null)
        return requireNotNull(repository.getActivity(activity.id))
    }

    private fun classification(
        stage: DeliveryStage,
        pointMatch: DeliveryPointMatch,
        pointId: String? = "pp-2",
        detail: String,
    ) = DeliveryClassification(
        stage = stage,
        pointMatch = pointMatch,
        matchedPointId = pointId,
        matchedAlias = "南门",
        evidenceKind = DeliveryEvidenceKind.TEXT,
        remindUser = pointMatch == DeliveryPointMatch.OWN_POINT &&
            (stage == DeliveryStage.ARRIVED || stage == DeliveryStage.NEAR),
        preserveOriginal = pointMatch != DeliveryPointMatch.OWN_POINT,
        reason = detail,
    )

    @Test
    fun freshActivityHasNoDeliveryEvents() = runTest {
        val activity = createJoinedActivity()
        assertThat(repository.listDeliveryEvents(activity.id)).isEmpty()
    }

    @Test
    fun repeatedSameEvidenceIsMergedIntoOneRecord() = runTest {
        val activity = createJoinedActivity()
        val record = classification(DeliveryStage.ARRIVED, DeliveryPointMatch.OWN_POINT, detail = "南门已到")

        repository.recordDeliveryEvent(activity.id, record, "src-1", "阿强", "南门已到")
        clock.advanceByMillis(60_000L)
        repository.recordDeliveryEvent(activity.id, record, "src-1", "阿强", "南门已到")

        val events = repository.listDeliveryEvents(activity.id)
        assertThat(events).hasSize(1)
        assertThat(events.first().stage).isEqualTo(DeliveryStage.ARRIVED)
        assertThat(events.first().pointId).isEqualTo("pp-2")
        assertThat(events.first().sourceKey).isEqualTo("src-1")
        assertThat(events.first().senderName).isEqualTo("阿强")
    }

    @Test
    fun differentStageOrPointKeepsSeparateRecord() = runTest {
        val activity = createJoinedActivity()

        repository.recordDeliveryEvent(
            activity.id,
            classification(DeliveryStage.EN_ROUTE, DeliveryPointMatch.OWN_POINT, detail = "已出发"),
            "src-1", "阿强", "已出发",
        )
        repository.recordDeliveryEvent(
            activity.id,
            classification(DeliveryStage.ARRIVED, DeliveryPointMatch.OWN_POINT, detail = "南门已到"),
            "src-1", "阿强", "南门已到",
        )
        repository.recordDeliveryEvent(
            activity.id,
            classification(DeliveryStage.ARRIVED, DeliveryPointMatch.OTHER_POINT, pointId = "pp-1", detail = "三饭先到"),
            "src-1", "阿强", "三饭先到",
        )

        val events = repository.listDeliveryEvents(activity.id)
        assertThat(events.map { it.stage }).containsExactly(
            DeliveryStage.EN_ROUTE,
            DeliveryStage.ARRIVED,
            DeliveryStage.ARRIVED,
        )
        assertThat(events.distinctBy { it.fingerprint() }).hasSize(events.size)
    }

    @Test
    fun deliveryRecordDoesNotChangeJoinedPointOrCompletion() = runTest {
        val activity = createJoinedActivity()
        val before = requireNotNull(repository.getActivity(activity.id))

        repository.recordDeliveryEvent(
            activity.id,
            classification(DeliveryStage.ARRIVED, DeliveryPointMatch.OWN_POINT, detail = "南门已到"),
            "src-1", "阿强", "南门已到",
        )

        val after = requireNotNull(repository.getActivity(activity.id))
        assertThat(after.actualPickupPointId).isEqualTo(before.actualPickupPointId)
        assertThat(after.disposition).isEqualTo(before.disposition)
        assertThat(after.bookingState).isEqualTo(before.bookingState)
    }

    @Test
    fun deletingActivityRemovesDeliveryEvents() = runTest {
        val activity = createJoinedActivity()
        repository.recordDeliveryEvent(
            activity.id,
            classification(DeliveryStage.ARRIVED, DeliveryPointMatch.OWN_POINT, detail = "南门已到"),
            "src-1", "阿强", "南门已到",
        )
        assertThat(repository.listDeliveryEvents(activity.id)).isNotEmpty()

        repository.delete(activity.id)

        assertThat(repository.listDeliveryEvents(activity.id)).isEmpty()
    }

    @Test
    fun listAllDeliveryEventsAggregatesAcrossActivities() = runTest {
        val first = createJoinedActivity()
        val second = createJoinedActivity()
        repository.recordDeliveryEvent(
            first.id,
            classification(DeliveryStage.ARRIVED, DeliveryPointMatch.OWN_POINT, detail = "南门已到"),
            "src-1", "阿强", "南门已到",
        )
        repository.recordDeliveryEvent(
            second.id,
            classification(DeliveryStage.EN_ROUTE, DeliveryPointMatch.OWN_POINT, detail = "已出发"),
            "src-1", "阿强", "已出发",
        )

        val all = repository.listAllDeliveryEvents()
        assertThat(all.map { it.activityId }).containsExactly(first.id, second.id)
    }

    @Test
    fun hasOwnReminderTrueOnlyAfterOwnNearOrArrivedEvent() = runTest {
        val activity = createJoinedActivity()
        repository.recordDeliveryEvent(
            activity.id,
            classification(DeliveryStage.EN_ROUTE, DeliveryPointMatch.OWN_POINT, detail = "已出发"),
            "src-1", "阿强", "已出发",
        )

        assertThat(repository.hasOwnReminderEvent(activity.id, "pp-2")).isFalse()

        repository.recordDeliveryEvent(
            activity.id,
            classification(DeliveryStage.ARRIVED, DeliveryPointMatch.OWN_POINT, detail = "南门已到"),
            "src-1", "阿强", "南门已到",
        )

        assertThat(repository.hasOwnReminderEvent(activity.id, "pp-2")).isTrue()
        // 其他点位的到餐不构成本人点位提醒证据。
        assertThat(repository.hasOwnReminderEvent(activity.id, "pp-1")).isFalse()
    }
}
