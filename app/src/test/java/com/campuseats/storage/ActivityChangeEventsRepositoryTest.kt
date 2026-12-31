package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
 * B29（#523）本场变动记录：跟团 / 改点 / 速记 / 延迟 / 取消 / 完成 / 停接各自落一条，
 * 重复到达按指纹去重；旧活动默认无记录；越界失败不产生半截变动；删除活动级联清理。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivityChangeEventsRepositoryTest {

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

    private suspend fun createCampusActivity(
        provided: List<String> = listOf("pp-1", "pp-2"),
        merchantName: String = "校园馆",
    ): GroupBuyActivity {
        seedPoints()
        val merchant = createMerchant(merchantName)
        return repository.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
                openAtEpochMillis = now - 60_000L,
                cutoffAtEpochMillis = now + 10 * 60_000L,
                providedPickupPointIds = provided,
            ),
        )
    }

    private suspend fun seedPoints() {
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
    }

    private suspend fun createMerchant(name: String): MerchantProfile =
        merchants.createMerchant(
            MerchantDraft(
                name = name,
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "campus-eats://group/$name",
                        isPreferred = true,
                    ),
                ),
            ),
        )

    @Test
    fun freshActivityHasNoChangeEvents() = runTest {
        val activity = createCampusActivity()
        assertThat(repository.listActivityChanges(activity.id)).isEmpty()
    }

    @Test
    fun missingCutoffIsNotInferredFromHistory() = runTest {
        seedPoints()
        val merchant = createMerchant("无截单证据馆")
        val activity = repository.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
                openAtEpochMillis = now - 60_000L,
                // 未提供截单时刻：历史与邻近时刻不得回填一个截止时间。
            ),
        )
        assertThat(activity.cutoffAtEpochMillis).isNull()
        assertThat(repository.listActivityChanges(activity.id)).isEmpty()
    }

    @Test
    fun joinRecordsJoinedPointAndNoteOnceOnRepeat() = runTest {
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        val activity = createCampusActivity()

        repository.joinCampusActivity(activity.id, "pp-2", "12点取")
        repository.joinCampusActivity(activity.id, "pp-2", "12点取")

        val events = repository.listActivityChanges(activity.id)
        assertThat(events.map { it.kind }).containsExactly(
            ActivityChangeKind.JOINED,
            ActivityChangeKind.PICKUP_POINT_CHANGED,
            ActivityChangeKind.NOTE_CHANGED,
        )
        assertThat(events.first { it.kind == ActivityChangeKind.PICKUP_POINT_CHANGED }.pointId)
            .isEqualTo("pp-2")
        assertThat(events.first { it.kind == ActivityChangeKind.NOTE_CHANGED }.detail)
            .isEqualTo("12点取")
        assertThat(events.distinctBy { it.fingerprint() }).hasSize(events.size)
    }

    @Test
    fun changingPointRecordsAnotherPointChange() = runTest {
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        val activity = createCampusActivity()

        repository.joinCampusActivity(activity.id, "pp-1", null)
        clock.advanceByMillis(60_000L)
        repository.joinCampusActivity(activity.id, "pp-2", null)

        val pointEvents = repository.listActivityChanges(activity.id)
            .filter { it.kind == ActivityChangeKind.PICKUP_POINT_CHANGED }
        assertThat(pointEvents.map { it.pointId }).containsExactly("pp-1", "pp-2")
    }

    @Test
    fun completionAndReceiptEachRecordCompletionOnce() = runTest {
        val activity = createCampusActivity()
        repository.joinCampusActivity(activity.id, null, null)

        repository.completeCampusActivity(activity.id)
        repository.completeCampusActivity(activity.id)

        val completed = repository.listActivityChanges(activity.id)
            .filter { it.kind == ActivityChangeKind.COMPLETED }
        assertThat(completed).hasSize(1)
    }

    @Test
    fun pickupUndoRestoresOnlyThisReceiptAndPreservesEarlierHistory() = runTest {
        val id = createCampusActivity().id
        assertThat(repository.completePendingCampusPickup(id)).isNull()
        val joined = repository.joinCampusActivity(id, "pp-2", "少辣")
        val history = repository.listActivityChanges(id)
        val undo = requireNotNull(repository.completePendingCampusPickup(id))
        assertThat(repository.completePendingCampusPickup(id)).isNull()
        assertThat(HomeGroupSummary.isPendingCampusPickup(requireNotNull(repository.getActivity(id)))).isFalse()

        assertThat(repository.undoCampusPickup(undo)).isTrue()
        assertThat(repository.undoCampusPickup(undo)).isFalse()
        val restored = requireNotNull(repository.getActivity(id))
        assertThat(HomeGroupSummary.isPendingCampusPickup(restored)).isTrue()
        assertThat(restored.bookingState).isEqualTo(joined.bookingState)
        assertThat(restored.actualPickupPointId).isEqualTo("pp-2")
        assertThat(restored.pickupNote).isEqualTo("少辣")
        assertThat(repository.listActivityChanges(id)).isEqualTo(history)

        // 同一毫秒再次完成，旧撤销动作也不能撤销新的一次。
        val second = requireNotNull(repository.completePendingCampusPickup(id))
        assertThat(repository.undoCampusPickup(undo)).isFalse()
        assertThat(repository.undoCampusPickup(second)).isTrue()
    }

    @Test
    fun pickupUndoDoesNotReopenAnActivityEditedAfterPickup() = runTest {
        val id = createCampusActivity().id
        repository.joinCampusActivity(id, null, null)
        val undo = requireNotNull(repository.completePendingCampusPickup(id))
        clock.advanceByMillis(1000)
        repository.setDisposition(id, GroupBuyDisposition.SKIPPED)
        assertThat(repository.undoCampusPickup(undo)).isFalse()
        assertThat(repository.getActivity(id)?.disposition).isEqualTo(GroupBuyDisposition.SKIPPED)
        assertThat(repository.listActivityChanges(id).map { it.kind }).contains(ActivityChangeKind.COMPLETED)
    }

    @Test
    fun skipRecordsCancelAndManualCloseRecordsClosed() = runTest {
        val skipped = createCampusActivity(merchantName = "取消场")
        val closed = createCampusActivity(merchantName = "停接场")

        repository.setDisposition(skipped.id, GroupBuyDisposition.SKIPPED)
        repository.setClosed(closed.id, true)

        assertThat(repository.listActivityChanges(skipped.id).map { it.kind })
            .containsExactly(ActivityChangeKind.CANCELED)
        assertThat(repository.listActivityChanges(closed.id).map { it.kind })
            .containsExactly(ActivityChangeKind.CLOSED)
    }

    @Test
    fun providedPointsAndMemoryDoNotBecomeActualSelection() = runTest {
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        val activity = createCampusActivity()

        // 未执行跟团：提供点 / 历史记忆不能顶替本场实选点，也不产生变动记录。
        assertThat(activity.actualPickupPointId).isNull()
        assertThat(activity.providedPickupPointIds).containsExactly("pp-1", "pp-2")
        assertThat(repository.listActivityChanges(activity.id)).isEmpty()
    }

    @Test
    fun failedJoinRollsBackWithoutPartialEvent() = runTest {
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        val activity = createCampusActivity(provided = listOf("pp-1"))

        assertThat(runCatching {
            repository.joinCampusActivity(activity.id, "pp-2", "越界点")
        }.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)

        val stored = repository.getActivity(activity.id)
        assertThat(stored?.disposition).isEqualTo(GroupBuyDisposition.PENDING)
        assertThat(stored?.actualPickupPointId).isNull()
        assertThat(repository.listActivityChanges(activity.id)).isEmpty()
    }

    @Test
    fun deletingActivityRemovesItsEvents() = runTest {
        val activity = createCampusActivity()
        repository.joinCampusActivity(activity.id, null, null)
        assertThat(repository.listActivityChanges(activity.id)).isNotEmpty()

        repository.delete(activity.id)

        assertThat(repository.listActivityChanges(activity.id)).isEmpty()
    }
}
