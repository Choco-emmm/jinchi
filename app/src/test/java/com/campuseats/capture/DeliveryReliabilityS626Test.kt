package com.campuseats.capture

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.delivery.DeliveryAiAssistPort
import com.campuseats.delivery.DeliveryAiGateDecision
import com.campuseats.delivery.DeliveryAiPermissionResolver
import com.campuseats.delivery.DeliveryAssistContext
import com.campuseats.delivery.DeliveryAssistResult
import com.campuseats.delivery.DeliveryAlertPreferences
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.DeliveryReminderKind
import com.campuseats.storage.DeliveryReminderOverride
import com.campuseats.testutil.TestFixtures
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryMessageMode
import com.campuseats.delivery.DeliveryNotice
import com.campuseats.delivery.DeliveryStage
import com.campuseats.delivery.DeliveryTrackingService
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BoundSourceMatch
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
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
import java.time.LocalDate
import java.time.ZoneId

/**
 * #626 配送进展可靠性：Q9 多餐次防串场、Q10 未选点记录 / 补选提醒、Q12 配送跟踪旁路、
 * Q5 默认仅送达提醒与两段提醒开关、Q14 延迟重算 + 取消退款一次高优提醒、
 * Q15 纯图片线索保护、Q16 超时 / 餐段结束自动停止跟踪且保留时间线。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeliveryReliabilityS626Test {

    @get:Rule val tempFolder = TemporaryFolder()

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var watchSources: WatchSourceRepository
    private lateinit var pickupPoints: PickupPointRepository
    private lateinit var leadRepository: CaptureLeadRepository
    private lateinit var reminder: FakeGroupBuyReminderPort

    private val day: LocalDate = LocalDate.of(2025, 10, 9)

    private fun at(hour: Int, minute: Int = 0): Long =
        day.atTime(hour, minute).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(at(17, 55))
        merchants = MerchantRepository(database, clock)
        groupBuys = GroupBuyRepository(database, clock)
        watchSources = WatchSourceRepository(database, clock)
        pickupPoints = PickupPointRepository(database, clock)
        leadRepository = CaptureLeadRepository(database, clock, groupBuys)
        reminder = FakeGroupBuyReminderPort()
        runTest {
            pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
            pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun createSource(
        sourceName: String = "午餐群",
        parseMode: ParseMode = ParseMode.AI_ENHANCED,
        mode: DeliveryMessageMode = DeliveryMessageMode.TEXT,
        courier: String? = null,
    ): Pair<String, WatchSource> {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "配送馆-$sourceName",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "campus-eats://group/$sourceName",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        val saved = watchSources.save(merchant.merchant.id, sourceName, WatchSourceType.GROUP_CHAT)
        watchSources.setParseMode(saved.id, parseMode)
        watchSources.setDeliveryConvention(saved.id, mode, courier)
        val bound = (watchSources.resolveBound(sourceName) as BoundSourceMatch.Bound).source
        return merchant.merchant.id to bound
    }

    private suspend fun createActivity(
        merchantId: String,
        slot: CampusMealSlot = CampusMealSlot.DINNER,
        pickupAt: Long? = at(18, 0),
        openAt: Long = at(8, 0),
        cutoffAt: Long = at(17, 0),
        pointIds: List<String> = listOf("pp-1", "pp-2"),
    ): GroupBuyActivity = groupBuys.upsert(
        GroupBuyActivityDraft(
            merchantId = merchantId,
            mealDateEpochDay = day.toEpochDay(),
            mealSlot = slot,
            openAtEpochMillis = openAt,
            cutoffAtEpochMillis = cutoffAt,
            pickupAtEpochMillis = pickupAt,
            providedPickupPointIds = pointIds,
        ),
    )

    private fun trackingService(
        preferences: suspend () -> UserPreferences = { UserPreferences() },
        claim: suspend (String) -> Boolean = { true },
        assist: DeliveryAiAssistPort = object : DeliveryAiAssistPort {
            override suspend fun assist(
                notice: DeliveryNotice,
                context: DeliveryAssistContext,
            ): DeliveryAssistResult? = null
        },
    ) = DeliveryTrackingService(
        activities = groupBuys,
        watchSources = watchSources,
        pickupPoints = pickupPoints,
        aiAssist = assist,
        permissionResolver = object : DeliveryAiPermissionResolver {
            override suspend fun evaluate(source: WatchSource): DeliveryAiGateDecision =
                DeliveryAiGateDecision(false, "测试关闭")
        },
        deliveryPreferences = preferences,
        claimReminder = claim,
    )

    private fun captureService() = GroupBuyCaptureService(
        merchants = merchants,
        leadRepository = leadRepository,
        groupBuyRepository = groupBuys,
        clock = clock,
        watchSources = watchSources,
        pickupPoints = pickupPoints,
    )

    private fun notice(
        body: String,
        sender: String? = null,
        epoch: Long = clock.nowEpochMillis(),
        attachments: Set<TriggerAttachmentKind> = emptySet(),
    ) = DeliveryNotice(
        body = body,
        senderName = sender,
        attachments = attachments,
        epochMillis = epoch,
    )

    @Test
    fun q5_defaultAlertsOnlyOnceOnArrival_andOptionalTwoStageTogglesBoth() = runTest {
        val (merchantId, _) = createSource()
        val activity = createActivity(merchantId, pickupAt = at(18, 0))
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)

        val store = TestFixtures.newTestDataStore(tempFolder.newFolder(), backgroundScope)
        val repository = UserPreferencesRepository(store, clock)
        fun newService() = trackingService(
            preferences = { repository.observePreferences().first() },
            claim = repository::claimDeliveryReminder,
        )
        val service = newService()
        service.handleDeliveryNotice("午餐群", notice("三饭快到了"), reminder)
        assertThat(reminder.notified).isEmpty()

        service.handleDeliveryNotice("午餐群", notice("三饭已到"), reminder)
        assertThat(reminder.notified).hasSize(1)

        newService().handleDeliveryNotice("午餐群", notice("三饭已送达"), reminder)
        assertThat(reminder.notified).hasSize(1)

        // 打开两段提醒开关：到附近与送达各自只提醒一次。
        repository.setDeliveryReminderEnabled(DeliveryReminderKind.APPROACHING, true)
        val (merchantId2, _) = createSource(sourceName = "晚餐群")
        val activity2 = createActivity(
            merchantId = merchantId2,
            pickupAt = at(18, 0),
        )
        groupBuys.joinCampusActivity(activity2.id, "pp-1", null)

        service.handleDeliveryNotice("晚餐群", notice("三饭快到了"), reminder)
        service.handleDeliveryNotice("晚餐群", notice("三饭快到了"), reminder)
        service.handleDeliveryNotice("晚餐群", notice("三饭已到"), reminder)
        service.handleDeliveryNotice("午餐群", notice("三饭已到"), reminder)
        assertThat(reminder.notified).hasSize(3)

        val kind = DeliveryReminderKind.ARRIVED
        repository.setDeliveryOverride(merchantId, kind, DeliveryReminderOverride.OFF)
        val prefs = repository.observePreferences().first()
        assertThat(prefs.deliveryEnabled(kind, merchantId)).isFalse()
        assertThat(prefs.deliveryEnabled(kind, merchantId2)).isTrue()
        repository.setDeliveryOverride(merchantId, kind, DeliveryReminderOverride.FOLLOW_DEFAULT)
        assertThat(repository.observePreferences().first().deliveryEnabled(kind, merchantId)).isTrue()
    }

    @Test
    fun legacyTwoStage_migratesWithoutOverwritingLaterChoice() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DeliveryAlertPreferences(context).twoStage = true
        val store = TestFixtures.newTestDataStore(tempFolder.newFolder(), backgroundScope)
        val migration = com.campuseats.storage.deliveryAlertMigration(context)
        store.updateData { migration.migrate(it) }
        val repository = UserPreferencesRepository(store, clock)
        assertThat(repository.observePreferences().first().deliveryApproachingReminderEnabled).isTrue()
        repository.setDeliveryReminderEnabled(DeliveryReminderKind.APPROACHING, false)
        store.updateData { migration.migrate(it) }
        assertThat(repository.observePreferences().first().deliveryApproachingReminderEnabled).isFalse()
        migration.cleanUp()
    }

    @Test
    fun q9_multiMealAmbiguousMarksPendingForAllCandidates_thenUniqueWindowMatches() = runTest {
        val (merchantId, _) = createSource()
        val lunch = createActivity(
            merchantId = merchantId,
            slot = CampusMealSlot.LUNCH,
            pickupAt = at(12, 30),
            openAt = at(8, 0),
            cutoffAt = at(11, 30),
        )
        val dinner = createActivity(
            merchantId = merchantId,
            slot = CampusMealSlot.DINNER,
            pickupAt = at(12, 30),
            openAt = at(7, 0),
            cutoffAt = at(11, 0),
        )
        groupBuys.joinCampusActivity(lunch.id, "pp-1", null)
        groupBuys.joinCampusActivity(dinner.id, "pp-1", null)

        // 12:30 同时落在午餐（～13:00）与晚餐（10:30～14:30）窗口内，标为待确认归属。
        clock.setMillis(at(12, 30))
        val service = trackingService()
        val ambiguous = service.evaluate("午餐群", notice("三饭已到"))
        assertThat(ambiguous).isNull()
        val lunchPending = groupBuys.listDeliveryEvents(lunch.id)
        val dinnerPending = groupBuys.listDeliveryEvents(dinner.id)
        assertThat(lunchPending).hasSize(1)
        assertThat(dinnerPending).hasSize(1)
        assertThat(lunchPending.single().stage).isEqualTo(DeliveryStage.PENDING)
        assertThat(dinnerPending.single().stage).isEqualTo(DeliveryStage.PENDING)

        // 13:30 午餐窗口已结束，只唯一匹配晚餐。
        clock.setMillis(at(13, 30))
        val unique = service.evaluate("午餐群", notice("三饭已到", epoch = at(13, 30)))
        assertThat(unique).isNotNull()
        assertThat(unique!!.activityId).isEqualTo(dinner.id)
    }

    @Test
    fun q10_unselectedPointRecordsProgressSilently_thenSelectionRestoresReminder() = runTest {
        val (merchantId, _) = createSource()
        val activity = createActivity(merchantId, pickupAt = at(18, 0))
        groupBuys.joinCampusActivity(activity.id, null, null)

        val service = trackingService()
        service.handleDeliveryNotice("午餐群", notice("三饭已到"), reminder)
        assertThat(reminder.notified).isEmpty()
        val before = groupBuys.listDeliveryEvents(activity.id)
        assertThat(before).hasSize(1)
        assertThat(before.single().stage).isEqualTo(DeliveryStage.ARRIVED)

        clock.advanceByMillis(60_000L)
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)
        service.handleDeliveryNotice("午餐群", notice("三饭已到"), reminder)
        assertThat(reminder.notified).hasSize(1)
    }

    @Test
    fun q12_boundSourceWithJoinedActivity_routesCourierPointAndImageCluesToDelivery() = runTest {
        val (merchantId, source) = createSource(
            parseMode = ParseMode.LOCAL_ONLY,
            courier = "阿强",
        )
        val activity = createActivity(merchantId, pickupAt = at(18, 0))
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)
        val service = captureService()

        // 送餐员昵称命中（无到餐关键词也放行）。
        val courier = service.ingestNotification("午餐群", "m-courier", "阿强：餐在保安亭", clock.nowEpochMillis())
        assertThat(courier).isEqualTo(GroupBuyCaptureOutcome.FulfillmentIgnored)

        // 明确点位词命中。
        val point = service.ingestNotification("午餐群", "m-point", "三饭 放门口", clock.nowEpochMillis())
        assertThat(point).isEqualTo(GroupBuyCaptureOutcome.FulfillmentIgnored)

        // 纯图片线索也进入配送分类器，不落建团链路。
        val image = service.ingestNotification("午餐群", "m-image", "[图片]", clock.nowEpochMillis())
        assertThat(image).isEqualTo(GroupBuyCaptureOutcome.FulfillmentIgnored)

        // 普通闲聊不旁路。
        val chatter = service.ingestNotification("午餐群", "m-chatter", "今天天气不错", clock.nowEpochMillis())
        assertThat(chatter).isEqualTo(GroupBuyCaptureOutcome.Ignored)

        // 带开团 / 价格信号的正文绝不旁路，仍走原建团门槛。
        val opening = service.ingestNotification(
            "午餐群",
            "m-open",
            "配送馆：明天 12:00 开团 18:00 取餐",
            clock.nowEpochMillis(),
        )
        assertThat(opening).isNotEqualTo(GroupBuyCaptureOutcome.FulfillmentIgnored)
        assertThat(opening).isNotEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(groupBuys.listDeliveryEvents(activity.id)).isEmpty()
    }

    @Test
    fun q14_delayRecomputesWindow_fromOriginalEtaAndKeepsOriginalPickupTime() = runTest {
        val (merchantId, _) = createSource()
        val activity = createActivity(merchantId, pickupAt = at(18, 0))
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)
        val service = trackingService()

        service.handleDeliveryNotice("午餐群", notice("配送延迟到19:00"), reminder)
        assertThat(reminder.notified).hasSize(1)
        val events = groupBuys.listDeliveryEvents(activity.id)
        assertThat(events).hasSize(1)
        assertThat(events.single().stage).isEqualTo(DeliveryStage.DELAYED)

        // 原始预计 18:00 的 2 小时窗口 20:00 已过，但延迟后 19:00 可跟踪到 21:00（不超过餐段结束）。
        val delayedWindow = GroupBuyRepository(database, clock)
        assertThat(delayedWindow.deliveryCandidates(merchantId, at(20, 30)).map { it.id })
            .contains(activity.id)
        assertThat(groupBuys.getActivity(activity.id)!!.pickupAtEpochMillis).isEqualTo(at(18, 0))
        assertThat(groupBuys.getActivity(activity.id)!!.isClosed).isFalse()
    }

    @Test
    fun q14_cancelOrRefundNotifiesOnceHighPriority_withoutDeletingOrCompleting() = runTest {
        val (merchantId, _) = createSource()
        val activity = createActivity(merchantId, pickupAt = at(18, 0))
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)
        val service = trackingService()

        service.handleDeliveryNotice("午餐群", notice("取消配送，稍后退款"), reminder)
        assertThat(reminder.notified).hasSize(1)
        val message = reminder.notified.single()
        assertThat(message.title).contains("今吃")
        assertThat(message.title).doesNotContain("「")
        assertThat(message.body).contains("取消")

        clock.advanceByMillis(60_000L)
        service.handleDeliveryNotice("午餐群", notice("已经退款，取消本场"), reminder)
        assertThat(reminder.notified).hasSize(1)

        val stored = groupBuys.getActivity(activity.id)!!
        assertThat(stored.isClosed).isFalse()
        assertThat(stored.actualPickupPointId).isEqualTo("pp-1")
        assertThat(stored.disposition.name).isEqualTo("JOINED")
    }

    @Test
    fun q15_imageOnlyClue_neverGuessesLocationNorPretendsArrived() = runTest {
        val (merchantId, _) = createSource()
        val activity = createActivity(merchantId, pickupAt = at(18, 0))
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)
        var assistCalls = 0
        val service = trackingService(
            assist = object : DeliveryAiAssistPort {
                override suspend fun assist(
                    notice: DeliveryNotice,
                    context: DeliveryAssistContext,
                ): DeliveryAssistResult? {
                    assistCalls += 1
                    return DeliveryAssistResult(normalizedText = "三饭已到")
                }
            },
        )

        service.handleDeliveryNotice(
            "午餐群",
            notice("[图片]", attachments = setOf(TriggerAttachmentKind.IMAGE)),
            reminder,
        )

        assertThat(assistCalls).isEqualTo(0)
        assertThat(reminder.notified).isEmpty()
        val event = groupBuys.listDeliveryEvents(activity.id).single()
        assertThat(event.evidenceKind).isEqualTo(DeliveryEvidenceKind.IMAGE_ONLY)
        assertThat(event.stage).isEqualTo(DeliveryStage.UNKNOWN)
        assertThat(event.pointId).isNull()
    }

    @Test
    fun q16_stopsTrackingAfterTwoHoursOrSlotEnd_whileKeepingTimeline() = runTest {
        val (merchantId, _) = createSource()
        val activity = createActivity(merchantId, pickupAt = at(18, 0))
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)
        val service = trackingService()

        clock.setMillis(at(17, 55))
        service.handleDeliveryNotice("午餐群", notice("三饭已到", epoch = at(17, 55)), reminder)
        assertThat(groupBuys.listDeliveryEvents(activity.id)).hasSize(1)

        // 18:00 + 2h = 20:00 之后不再跟踪。
        val afterTwoHours = service.evaluate(
            "午餐群",
            notice("三饭放门口了", epoch = at(20, 1)),
        )
        assertThat(afterTwoHours).isNull()
        assertThat(groupBuys.listDeliveryEvents(activity.id)).hasSize(1)

        // 另起一场：预计 20:30，2 小时阈值晚于晚餐餐段 21:00，餐段结束后即停止。
        val (merchantId2, _) = createSource(sourceName = "晚餐群")
        val late = createActivity(
            merchantId = merchantId2,
            pickupAt = at(20, 30),
            openAt = at(8, 0),
            cutoffAt = at(19, 0),
        )
        groupBuys.joinCampusActivity(late.id, "pp-1", null)
        val slotEnd = service.evaluate("晚餐群", notice("三饭已到", epoch = at(21, 5)))
        assertThat(slotEnd).isNull()
        assertThat(groupBuys.deliveryCandidates(merchantId2, at(21, 5))).isEmpty()
    }
}