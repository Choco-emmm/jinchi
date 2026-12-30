package com.campuseats.delivery

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.parser.ParseMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.DeliveryReminderKind
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPointDraft
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSource
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeGroupBuyReminderPort
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B31 配送跟踪编排：本地规则优先，AI 仅在授权放行时辅助提取；
 * 关闭 / 失败 / 撤权 / 切换模型都保留事件；同场只提醒一次；不凭其他点位或间隔推断本人到餐。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeliveryTrackingServiceTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var watchSources: WatchSourceRepository
    private lateinit var pickupPoints: PickupPointRepository
    private lateinit var reminder: FakeGroupBuyReminderPort

    private val now: Long get() = clock.nowEpochMillis()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        groupBuys = GroupBuyRepository(database, clock)
        watchSources = WatchSourceRepository(database, clock)
        pickupPoints = PickupPointRepository(database, clock)
        reminder = FakeGroupBuyReminderPort()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun setupJoinedSource(
        parseMode: ParseMode = ParseMode.AI_ENHANCED,
    ): GroupBuyActivity {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "校园馆",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "campus-eats://group/校园馆",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        val source = watchSources.save(
            merchant.merchant.id,
            "午餐群",
            WatchSourceType.GROUP_CHAT,
        )
        watchSources.setParseMode(source.id, parseMode)
        watchSources.setDeliveryConvention(source.id, DeliveryMessageMode.TEXT, null)
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
                openAtEpochMillis = now - 60_000L,
                cutoffAtEpochMillis = now + 10 * 60_000L,
                providedPickupPointIds = listOf("pp-1", "pp-2"),
            ),
        )
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)
        return requireNotNull(groupBuys.getActivity(activity.id))
    }

    private fun buildService(
        resolver: FakeResolver? = null,
        assist: FakeAssist? = null,
        preferences: () -> UserPreferences = { UserPreferences() },
        remindersEnabled: suspend () -> Boolean = { true },
    ) = DeliveryTrackingService(
        activities = groupBuys,
        watchSources = watchSources,
        pickupPoints = pickupPoints,
        aiAssist = assist ?: NoOpDeliveryAiAssistPort,
        deliveryPreferences = { preferences() },
        remindersEnabled = remindersEnabled,
        permissionResolver = resolver ?: FakeResolver(DeliveryAiGateDecision(false, "未装配")),
    )

    private fun notice(
        body: String,
        sender: String? = null,
        epoch: Long = now,
    ) = DeliveryNotice(
        body = body,
        senderName = sender,
        attachments = emptySet(),
        epochMillis = epoch,
    )

    private class FakeResolver(
        var decision: DeliveryAiGateDecision,
    ) : DeliveryAiPermissionResolver {
        override suspend fun evaluate(source: WatchSource): DeliveryAiGateDecision = decision
    }

    private class FakeAssist(
        var result: DeliveryAssistResult? = null,
        var throwOnCall: Boolean = false,
    ) : DeliveryAiAssistPort {
        val calls = mutableListOf<DeliveryNotice>()
        override suspend fun assist(notice: DeliveryNotice, context: DeliveryAssistContext): DeliveryAssistResult? {
            calls += notice
            if (throwOnCall) throw IllegalStateException("模型不可用")
            return result
        }
    }

    @Test
    fun defaultNearSilent_thenArrivedNotifies() = runTest {
        val activity = setupJoinedSource()
        val service = buildService()

        service.handleDeliveryNotice("午餐群", notice("三饭快到了"), reminder)
        assertThat(reminder.notified).isEmpty()
        service.handleDeliveryNotice("午餐群", notice("三饭已到"), reminder)

        assertThat(reminder.notified).hasSize(1)
        val events = groupBuys.listDeliveryEvents(activity.id)
        assertThat(events).isNotEmpty()
    }

    @Test
    fun masterOff_recordsOwnArrivalWithoutNotification() = runTest {
        val activity = setupJoinedSource()
        var enabled = false
        val service = buildService(remindersEnabled = { enabled })

        service.handleDeliveryNotice("午餐群", notice("三饭已到"), reminder)

        assertThat(reminder.notified).isEmpty()
        assertThat(groupBuys.listDeliveryEvents(activity.id).single().pointId).isEqualTo("pp-1")
        enabled = true
        service.handleDeliveryNotice("午餐群", notice("三饭已到", epoch = now + 1), reminder)
        assertThat(reminder.notified).hasSize(1)
    }

    @Test
    fun merchantOverridesAndExceptionStages_areIndependent() = runTest {
        val id = setupJoinedSource().merchantId
        var prefs = UserPreferences(
            deliveryDelayCancelReminderEnabled = false,
            deliveryReminderMerchantOverrides = mapOf(
                DeliveryReminderKind.APPROACHING.key(id) to "ON",
                DeliveryReminderKind.ARRIVED.key(id) to "OFF",
            ),
        )
        val service = buildService(preferences = { prefs })
        val estimate = service.handleDeliveryNotice("午餐群", notice("三饭预计十分钟后送达"), reminder)
        assertThat(estimate!!.classification.stage).isNotEqualTo(DeliveryStage.ARRIVED)
        for (body in listOf("三饭快到了", "三饭已到", "配送延迟", "取消配送")) {
            service.handleDeliveryNotice("午餐群", notice(body), reminder)
        }
        assertThat(reminder.notified).hasSize(1)
        prefs = UserPreferences()
        repeat(2) {
            for (body in listOf("南门延迟", "三饭已到", "配送延迟", "取消配送")) {
                service.handleDeliveryNotice("午餐群", notice(body), reminder)
            }
        }
        assertThat(reminder.notified.map { it.payload["stage"] })
            .containsExactly("NEAR", "ARRIVED", "DELAYED", "CANCELLED").inOrder()
    }

    @Test
    fun samePointNameOnOtherCampus_onlyRecordsProgress() = runTest {
        val activity = setupJoinedSource()
        val service = buildService()
        service.handleDeliveryNotice("午餐群", notice("东校区三饭已到"), reminder)
        assertThat(reminder.notified).isEmpty()
        assertThat(groupBuys.listDeliveryEvents(activity.id).single().pointId).isNull()
        service.handleDeliveryNotice("午餐群", notice("三饭已到"), reminder)
        assertThat(reminder.notified).hasSize(1)
    }

    @Test
    fun otherPointArrival_recordsProgressWithoutReminder() = runTest {
        val activity = setupJoinedSource()
        val service = buildService()

        service.handleDeliveryNotice("午餐群", notice("南门已到"), reminder)

        assertThat(reminder.notified).isEmpty()
        val events = groupBuys.listDeliveryEvents(activity.id)
        assertThat(events).hasSize(1)
        assertThat(events.single().pointId).isEqualTo("pp-2")
    }

    @Test
    fun deniedAiSource_doesNotCallAssistButKeepsEvent() = runTest {
        setupJoinedSource()
        val assist = FakeAssist()
        val service = buildService(
            resolver = FakeResolver(DeliveryAiGateDecision(false, "AI 群消息识别开关关闭")),
            assist = assist,
        )

        service.handleDeliveryNotice("午餐群", notice("三饭那边妥了"), reminder)

        assertThat(assist.calls).isEmpty()
        // 事件仍然落库，本地不确定结果保留，不提醒。
        assertThat(groupBuys.listAllDeliveryEvents()).hasSize(1)
        assertThat(reminder.notified).isEmpty()
    }

    @Test
    fun arrivedWithoutPoint_doesNotAskAiToGuessTheLocation() = runTest {
        val activity = setupJoinedSource()
        val assist = FakeAssist(result = DeliveryAssistResult(normalizedText = "三饭已到"))
        val service = buildService(resolver = FakeResolver(DeliveryAiGateDecision(true, null)), assist = assist)
        service.handleDeliveryNotice("午餐群", notice("那边到了"), reminder)
        assertThat(assist.calls).isEmpty()
        assertThat(groupBuys.listDeliveryEvents(activity.id).single().pointId).isNull()
        assertThat(reminder.notified).isEmpty()
    }

    @Test
    fun allowedAndUncertain_invokesAssistAndReclassifies() = runTest {
        val activity = setupJoinedSource()
        val assist = FakeAssist(result = DeliveryAssistResult(normalizedText = "三饭已到"))
        val service = buildService(
            resolver = FakeResolver(DeliveryAiGateDecision(true, null)),
            assist = assist,
        )

        // 地点明确但阶段口语化；AI 授权放行后辅助归一，再交本地规则复核。
        service.handleDeliveryNotice("午餐群", notice("三饭那边妥了"), reminder)

        assertThat(assist.calls).hasSize(1)
        val events = groupBuys.listDeliveryEvents(activity.id)
        assertThat(events).hasSize(1)
        assertThat(events.single().pointId).isEqualTo("pp-1")
        assertThat(events.single().stage).isEqualTo(DeliveryStage.ARRIVED)
    }

    @Test
    fun assistFailure_fallsBackToLocalAndKeepsEvent() = runTest {
        val activity = setupJoinedSource()
        val assist = FakeAssist(throwOnCall = true)
        val service = buildService(
            resolver = FakeResolver(DeliveryAiGateDecision(true, null)),
            assist = assist,
        )

        service.handleDeliveryNotice("午餐群", notice("三饭那边妥了"), reminder)

        assertThat(assist.calls).hasSize(1)
        // 模型失败回退本地：事件保留，本地不确定结论不提醒，不崩。
        assertThat(groupBuys.listDeliveryEvents(activity.id)).hasSize(1)
        assertThat(reminder.notified).isEmpty()
    }

    @Test
    fun imageOnlyNotice_isProtectedAndNotSentToAssist() = runTest {
        setupJoinedSource()
        val assist = FakeAssist()
        val service = buildService(
            resolver = FakeResolver(DeliveryAiGateDecision(true, null)),
            assist = assist,
        )

        service.handleDeliveryNotice(
            "午餐群",
            notice("[图片]"),
            reminder,
        )

        assertThat(assist.calls).isEmpty()
        val events = groupBuys.listAllDeliveryEvents()
        assertThat(events).hasSize(1)
        assertThat(events.single().evidenceKind).isEqualTo(DeliveryEvidenceKind.IMAGE_ONLY)
        assertThat(reminder.notified).isEmpty()
    }
}
