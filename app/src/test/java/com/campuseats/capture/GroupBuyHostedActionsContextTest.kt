package com.campuseats.capture

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.groupbuy.GroupBuyBookableActivityProvider
import com.campuseats.notify.HostedBatchMessage
import com.campuseats.notify.HostedBatchRequest
import com.campuseats.parser.AiModule
import com.campuseats.parser.AuditedL2Transport
import com.campuseats.parser.ByokConfig
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.OpenAiCompatibleL2Client
import com.campuseats.parser.ParseMode
import com.campuseats.parser.ParseInput
import com.campuseats.parser.TokenUsage
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.recommend.MealAiDeck
import com.campuseats.recommend.MealAiOption
import com.campuseats.recommend.MealAiTarget
import com.campuseats.reminder.GroupBuyReminderPlanner
import com.campuseats.storage.ActivityListAssembler
import com.campuseats.storage.ActivityStage
import com.campuseats.storage.ActivityStageRules
import com.campuseats.storage.AiEgressAuditRepository
import com.campuseats.storage.AiTokenUsageRepository
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.InboxEnqueueRequest
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.MerchantReminderScope
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.FakeGroupBuyReminderPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.FakeClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeL2Transport
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException
import java.time.LocalDate

/**
 * ADR-0017 spec #242 / issue #244：来源级滑动上下文窗口 + `actions[]` 多动作原子执行 +
 * 幂等防重 + 低置信度直落待核实活动（不写捕获线索）。
 *
 * 消费段经持久化收件箱落库：测试注入假 L2 与假排程器，不做真实等待。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyHostedActionsContextTest {

    @get:Rule val folder = TemporaryFolder()
    private val storeJob = SupervisorJob()
    private val reminders = FakeGroupBuyReminderPort()
    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var leads: CaptureLeadRepository
    private lateinit var watchSources: WatchSourceRepository
    private lateinit var inbox: DurableInboxRepository
    private lateinit var audit: CaptureAuditLogRepository
    private lateinit var aiAudit: AiEgressAuditRepository
    private lateinit var usageRepo: AiTokenUsageRepository

    private val now: Long get() = clock.nowEpochMillis()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L) // 2025-10-09 周四 14:13 CST
        merchants = MerchantRepository(database, clock)
        groupBuys = GroupBuyRepository(database, clock)
        leads = CaptureLeadRepository(database, clock, groupBuys)
        watchSources = WatchSourceRepository(database, clock)
        inbox = DurableInboxRepository(database, clock)
        audit = CaptureAuditLogRepository(database, clock)
        aiAudit = AiEgressAuditRepository(database, clock)
        usageRepo = AiTokenUsageRepository(database, clock)
    }

    @After
    fun tearDown() {
        runBlocking { storeJob.cancelAndJoin() }
        database.close()
    }

    private suspend fun seedMerchantAndHostedSource(
        name: String = "甜品商家A",
        sourceName: String = "甜品福利群",
        note: String? = null,
        supplyMode: SupplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
    ) = merchants.createMerchant(
        MerchantDraft(
            name = name,
            supplyMode = supplyMode,
            stance = MerchantStance.TO_EXPLORE,
            notes = note,
            channels = listOf(
                ChannelEntryDraft(
                    platform = com.campuseats.storage.ChannelPlatform.WECHAT_GROUP,
                    label = "群接龙",
                    rawTarget = "campus-eats://group/$sourceName",
                    isPreferred = true,
                ),
            ),
        ),
    ).also { merchant ->
        watchSources.save(
            merchantId = merchant.merchant.id,
            sourceName = sourceName,
            sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            parseMode = ParseMode.AI_HOSTED,
        )
    }

    private suspend fun consumerWithOpenReminders(l2: L2ParserClient): DurableInboxConsumerService {
        val preferences = UserPreferencesRepository(
            TestFixtures.newTestDataStore(folder.newFolder(), CoroutineScope(storeJob + Dispatchers.IO)), clock,
        )
        preferences.setGroupBuyRemindersMasterEnabled(true)
        preferences.setNewGroupBuyReminderScope(MerchantReminderScope.ALL_MERCHANTS, emptySet())
        return buildConsumer(l2, preferences)
    }

    private fun buildConsumer(l2: L2ParserClient, preferences: UserPreferencesRepository? = null) = DurableInboxConsumerService(
        preferences = preferences,
        groupBuyReminderPort = reminders,
        inbox = inbox,
        sink = captureService(l2),
        scheduler = FakeInboxScheduler(),
        clock = clock,
        auditRepository = audit,
        watchSources = watchSources,
    )

    private val alerts = FakeCaptureAlertPort()

    private fun captureService(
        l2: L2ParserClient,
        saved: GroupBuyActivitySavePort = NoOpGroupBuyActivitySavePort,
    ) = GroupBuyCaptureService(
        merchants = merchants,
        leadRepository = leads,
        groupBuyRepository = groupBuys,
        clock = clock,
        watchSources = watchSources,
        l2Client = l2,
        activitySavedPort = saved,
        captureAudit = audit,
        alerts = alerts,
    )

    /** 真实审计出口链：AuditedL2Transport 装饰 FakeL2Transport，写外发审计与 Token 统计。 */
    private fun auditedClient(delegate: FakeL2Transport) = OpenAiCompatibleL2Client(
        configProvider = { ByokConfig("https://api.example.com", "demo-model", "sk-test-key") },
        transport = AuditedL2Transport(delegate, aiAudit, usageRepo, clock, redactBeforeSend = { true }),
    )

    private suspend fun enqueue(sourceKey: String, id: String, text: String, at: Long) = inbox.enqueue(
        InboxEnqueueRequest(
            sourceKey = sourceKey,
            messageId = id,
            text = text,
            epochMillis = at,
        ),
    )

    //region AC1：跨分钟接力消息拼接滑动上下文，拼出完整活动

    private fun tonightAtEight() = clock.today().atTime(20, 0).atZone(clock.zoneId()).toInstant().toEpochMilli()

    private suspend fun postHosted(
        text: String,
        json: String,
        group: String = "甜品福利群",
    ): GroupBuyCaptureOutcome {
        val service = captureService(FakeL2ParserClient(Result.success(json)))
        return service.ingestHostedBatch(
            HostedBatchRequest(group, listOf(HostedBatchMessage(text, text, now, null, false)), emptyList()),
        )
    }

    @Test
    fun waitingLunchBecomesBookableOnSameIdUntilTonightEvenWithoutPickup() = runTest {
        seedMerchantAndHostedSource()
        val cutoff = tonightAtEight()
        // 标题本身不确认已开；模拟模型照抄收到时刻和历史截单。
        val model = FakeL2ParserClient(Result.success(
            """{"action":"CREATE","summary":"明天午餐接龙","openAt":"2025-10-09 16:53","cutoffAt":"2025-10-10 11:30"}""",
        ))
        val consumer = buildConsumer(model)
        val candidates = GroupBuyBookableActivityProvider(groupBuys).observeBookableMeals()
        val target = MealAiTarget(clock.today().plusDays(1).toEpochDay(), MealSlot.LUNCH)
        val deck = MealAiDeck { now }
        suspend fun options() = candidates.first().map { MealAiOption(it.merchantId, it.activityId, it.cutoff) }
        suspend fun buckets() = ActivityListAssembler.partition(
            groupBuys.getAllActivities(), emptyMap(), emptySet(), now, clock.zoneId(),
        )
        enqueue("甜品福利群", "first", "明天午餐接龙", now)
        consumer.processDue()
        val waiting = groupBuys.getAllActivities().single()
        assertThat(waiting.mealDateEpochDay).isEqualTo(clock.today().plusDays(1).toEpochDay())
        assertThat(waiting.mealSlot).isEqualTo(CampusMealSlot.LUNCH)
        assertThat(ActivityStageRules.waitingForSupplement(waiting)).isTrue()
        assertThat(buckets().pending).containsExactly(waiting)
        assertThat(buckets().bookable).isEmpty()
        assertThat(HomeGroupSummary.isHomePendingVerification(waiting, now, clock.zoneId())).isFalse()
        assertThat(candidates.first()).isEmpty()
        assertThat(GroupBuyReminderPlanner.triggers(waiting, 5, now)).isEmpty()
        val initial = options()
        assertThat(deck.request(target, "", true, { initial }) { error("待核实不应请求推荐") }).isFalse()

        clock.advanceByMillis(120_000)
        model.response = Result.success(
            """{"action":"MERGE_UPDATE","targetActivityId":"${waiting.id}","cutoffAt":"2025-10-09 20:00"}""",
        )
        enqueue("甜品福利群", "second", "已开，今晚八点截止", now)
        consumer.processDue()
        val saved = requireNotNull(groupBuys.observeActivity(waiting.id).first())
        assertThat(groupBuys.getAllActivities()).containsExactly(saved)
        assertThat(saved.mealDateEpochDay).isEqualTo(waiting.mealDateEpochDay)
        assertThat(saved.mealSlot).isEqualTo(waiting.mealSlot)
        assertThat(saved.pickupAtEpochMillis).isNull()
        assertThat(saved.offeredPickupPointIds).isEmpty()
        assertThat(saved.cutoffAtEpochMillis).isEqualTo(cutoff)
        assertThat(saved.bookingState).isEqualTo(BookingState.ACCEPTING)
        assertThat(GroupBuyReminderPlanner.triggers(saved, 5, now)).hasSize(1)
        val available = options()
        assertThat(deck.request(target, "", true, { available }) { it }).isTrue()
        clock.setMillis(cutoff - 1)
        assertThat(deck.current(target, available).single().activityId).isEqualTo(waiting.id)
        assertThat(buckets().bookable).containsExactly(saved)
        assertThat(buckets().pending).isEmpty()
        assertThat(HomeGroupSummary.isHomeBookable(saved, now, clock.zoneId())).isTrue()
        assertThat(candidates.first().map { it.activityId }).containsExactly(waiting.id)
        clock.advanceByMillis(1)
        assertThat(buckets().history).containsExactly(saved)
        assertThat(deck.current(target, available)).isEmpty()
        assertThat(ActivityStageRules.derive(saved, now, clock.zoneId())).isEqualTo(ActivityStage.CUTOFF)
        assertThat(HomeGroupSummary.isHomeBookable(saved, now, clock.zoneId())).isFalse()
        assertThat(candidates.first()).isEmpty()
        assertThat(GroupBuyReminderPlanner.triggers(saved, 5, now)).isEmpty()
    }

    @Test
    fun lateSupplementLandsInHistoryAndReplayCannotReopenIt() = runTest {
        seedMerchantAndHostedSource()
        postHosted("明天午餐接龙", """{"action":"CREATE"}""")
        val waiting = groupBuys.getAllActivities().single()
        clock.setMillis(tonightAtEight() + 1)
        val update = postHosted("已开，今晚八点截止",
            """{"action":"MERGE_UPDATE","targetActivityId":"${waiting.id}","cutoffAt":"2025-10-09 20:00"}""",
        ) as GroupBuyCaptureOutcome.AutoPromoted
        assertThat(update.createdCount).isEqualTo(0)
        postHosted("已开，今晚九点截止",
            """{"action":"MERGE_UPDATE","targetActivityId":"${waiting.id}","cutoffAt":"2025-10-09 21:00"}""",
        )
        val saved = groupBuys.getAllActivities().single()
        assertThat(saved.id).isEqualTo(waiting.id)
        assertThat(saved.cutoffAtEpochMillis).isEqualTo(tonightAtEight())
        val sections = ActivityListAssembler.partition(listOf(saved), emptyMap(), emptySet(), now, clock.zoneId())
        assertThat(sections.history).containsExactly(saved)
        assertThat(sections.bookable).isEmpty()
        assertThat(GroupBuyReminderPlanner.triggers(saved, 5, now)).isEmpty()
        assertThat(alerts.shown).hasSize(1)
    }

    @Test
    fun guessedTargetCannotChooseBetweenTwoGroupsButExplicitMealCanResolveUncertainIntent() = runTest {
        val merchant = seedMerchantAndHostedSource()
        watchSources.save(
            merchantId = merchant.merchant.id, sourceName = "甜品二群", sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION, parseMode = ParseMode.AI_HOSTED,
        )
        postHosted("明天午餐接龙", """{"action":"CREATE","openingIntentUncertain":true}""")
        val lunch = groupBuys.getAllActivities().single()
        postHosted("明天晚餐接龙", """{"action":"CREATE"}""", "甜品二群")
        val before = groupBuys.getAllActivities()
        assertThat(before).hasSize(2)
        assertThat(before.filter { HomeGroupSummary.isHomePendingVerification(it, now, clock.zoneId()) })
            .containsExactly(lunch)
        val guessed = """{"action":"MERGE_UPDATE","targetActivityId":"${lunch.id}","cutoffAt":"2025-10-09 20:00"}"""
        postHosted("已开，今晚八点截止", guessed, "甜品二群")
        postHosted("已开，今晚八点截止", """{"action":"CREATE","cutoffAt":"2025-10-09 20:00"}""")
        assertThat(groupBuys.getAllActivities()).containsExactlyElementsIn(before)
        postHosted("明天午餐已开，今晚八点截止", guessed)
        val after = groupBuys.getAllActivities()
        assertThat(after.single { it.id != lunch.id }).isEqualTo(before.single { it.id != lunch.id })
        val verified = after.single { it.id == lunch.id }
        assertThat(HomeGroupSummary.isHomeBookable(verified, now, clock.zoneId())).isTrue()
        assertThat(after.none { HomeGroupSummary.isHomePendingVerification(it, now, clock.zoneId()) }).isTrue()
    }

    @Test
    fun timeOnlyNoticeFromAnotherGroupCannotClaimEvenASinglePendingLunch() = runTest {
        val merchant = seedMerchantAndHostedSource()
        watchSources.save(
            merchantId = merchant.merchant.id, sourceName = "甜品二群", sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION, parseMode = ParseMode.AI_HOSTED,
        )
        val model = FakeL2ParserClient(Result.success("""{"action":"CREATE"}"""))
        val consumer = buildConsumer(model)
        enqueue("甜品福利群", "lunch", "明天午餐接龙", now)
        consumer.processDue()
        val waiting = groupBuys.getAllActivities().single()
        clock.advanceByMillis(120_000)
        model.response = Result.success("""{"action":"MERGE_UPDATE","targetActivityId":"${waiting.id}","cutoffAt":"2025-10-09 20:00"}""")
        enqueue("甜品二群", "wrong-group", "已开，今晚八点截止", now)
        consumer.processDue()
        assertThat(groupBuys.getAllActivities()).containsExactly(waiting)
        clock.advanceByMillis(120_000)
        model.response = Result.success("""{"action":"CREATE","cutoffAt":"2025-10-10 20:00"}""")
        enqueue("甜品福利群", "correct-group", "已开，今晚八点截止", now)
        consumer.processDue()
        val updated = groupBuys.getAllActivities().single()
        assertThat(updated.id).isEqualTo(waiting.id)
        assertThat(updated.cutoffAtEpochMillis).isEqualTo(tonightAtEight())
    }

    @Test
    fun manualCorrectionBetweenMessagesIsNotOverwritten() = runTest {
        seedMerchantAndHostedSource()
        postHosted("明天午餐接龙", """{"action":"CREATE"}""")
        val waiting = groupBuys.getAllActivities().single()
        val corrected = groupBuys.upsert(GroupBuyActivityDraft(
            id = waiting.id, merchantId = waiting.merchantId, summary = "手改午餐", pickupPointRaw = "东门",
            mealDateEpochDay = waiting.mealDateEpochDay, mealSlot = waiting.mealSlot,
            cutoffAtEpochMillis = tonightAtEight() - 60_000, bookingState = BookingState.ACCEPTING,
        ))
        postHosted("已开，今晚八点截止",
            """{"action":"MERGE_UPDATE","targetActivityId":"${waiting.id}","cutoffAt":"2025-10-09 20:00"}""",
        )
        assertThat(groupBuys.getAllActivities()).containsExactly(corrected)
    }

    @Test
    fun onlineWeekendRelaysSurviveSeparateNotificationsAndForwarding() = runTest {
        seedMerchantAndHostedSource(supplyMode = SupplyMode.ONLINE_BAKERY)
        val model = FakeL2ParserClient()
        val service = captureService(model)
        val weekend = listOf("星期天接龙自提", "星期六接龙")
        val counts = (weekend + "周日接龙自提").mapIndexed { index, text ->
            clock.advanceByMillis(31_000) // 超过提醒冷却期，仍在本地聚合窗口内。
            model.response = Result.success("""{"action":"CREATE","summary":"$text"}""")
            val result = service.ingestHostedBatch(
                HostedBatchRequest("甜品福利群", listOf(HostedBatchMessage("m$index", text, now, null, false)), emptyList()),
            )
            (result as GroupBuyCaptureOutcome.AutoPromoted).createdCount
        }
        assertThat(counts).containsExactly(1, 1, 0).inOrder()
        val listed = groupBuys.observeActivities().first()
        assertThat(listed.map { it.summary }).containsExactlyElementsIn(weekend)
        val buckets = ActivityListAssembler.partition(listed, emptyMap(), emptySet(), now, clock.zoneId())
        assertThat(buckets.pending).containsExactlyElementsIn(listed)
        assertThat(listed.all { it.mealSlot == null && it.mealDateEpochDay == null }).isTrue()
        assertThat(alerts.shown).hasSize(2)
    }

    @Test
    fun onlineExplicitDateRelayWithMultipleOpenActivitiesCreatesDatedSession() = runTest {
        val merchant = seedMerchantAndHostedSource(supplyMode = SupplyMode.ONLINE_BAKERY)
        listOf(LocalDate.of(2025, 12, 20), LocalDate.of(2025, 12, 21)).forEachIndexed { index, day ->
            groupBuys.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchant.merchant.id,
                    activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                    openAtEpochMillis = now - 3_600_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    summary = "既有线上场$index",
                    bookingKey = BookingIdentityKey.forRelayDate(day),
                    bookingState = BookingState.ACCEPTING,
                ),
            )
        }
        val model = FakeL2ParserClient(Result.success("""{"action":"CREATE","summary":"12月24日午餐接龙"}"""))
        val text = "12月24日午餐接龙，11:55自提"
        val result = captureService(model).ingestHostedBatch(
            HostedBatchRequest("甜品福利群", listOf(HostedBatchMessage("m1", text, now, null, false)), emptyList()),
        )

        assertThat(result).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val expectedKey = BookingIdentityKey.forRelayDate(LocalDate.of(2025, 12, 24))
        val created = groupBuys.observeActivities().first().single { it.bookingKey == expectedKey }
        assertThat(created.activityMode).isEqualTo(GroupBuyActivityMode.ONLINE_GROUP_BUY)
        assertThat(created.mealDateEpochDay).isNull()
        assertThat(created.mealSlot).isNull()
        assertThat(created.summary).contains("12月24日")
    }

    @Test
    fun onlineHostedActionFollowsMerchantSupplyModeInsteadOfModelOverride() = runTest {
        seedMerchantAndHostedSource(supplyMode = SupplyMode.ONLINE_BAKERY)
        val model = FakeL2ParserClient(
            Result.success(
                """{"action":"CREATE","supplyMode":"CAMPUS_GROUP_MEAL","openAt":"2025-10-10 10:00",
                  "cutoffAt":"2025-10-10 11:00","summary":"星期四接龙"}""",
            ),
        )
        val result = captureService(model).ingestHostedBatch(
            HostedBatchRequest(
                "甜品福利群",
                listOf(HostedBatchMessage("m1", "星期四接龙，11:55自提", now, null, false)),
                emptyList(),
            ),
        )

        val created = (result as GroupBuyCaptureOutcome.AutoPromoted).activities.single()
        assertThat(created.activityMode).isEqualTo(GroupBuyActivityMode.ONLINE_GROUP_BUY)
        assertThat(created.mealDateEpochDay).isNull()
        assertThat(created.mealSlot).isNull()
        assertThat(model.calls.single().systemPrompt).doesNotContain("\"supplyMode\":")
        assertThat(model.calls.single().systemPrompt).contains("固定跟随")
    }

    @Test
    fun onlineRelayKeyUsesDateDirectlyModifyingRelayOnly() {
        val receivedDay = LocalDate.of(2025, 10, 9)
        assertThat(BookingIdentityKey.onlineRelay("12月24日午餐接龙，11:55自提", receivedDay))
            .isEqualTo("接龙日期:2025-12-24")
        assertThat(BookingIdentityKey.onlineRelay("12月21日午餐开团，25元一份", receivedDay))
            .isEqualTo("接龙日期:2025-12-21")
        assertThat(BookingIdentityKey.onlineRelay("明天午餐接龙", receivedDay))
            .isEqualTo("接龙日期:2025-10-10")
        assertThat(BookingIdentityKey.onlineRelay("12月24日20:00截单", receivedDay)).isNull()
        assertThat(BookingIdentityKey.onlineRelay("12月21日午餐已经停止接龙", receivedDay)).isNull()
    }

    @Test
    fun onlineWeekendSupplementFollowsExplicitRelayNotAnotherGroupsGuessedTarget() = runTest {
        val merchant = seedMerchantAndHostedSource(supplyMode = SupplyMode.ONLINE_BAKERY)
        watchSources.save(
            merchantId = merchant.merchant.id, sourceName = "甜品二群", sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION, parseMode = ParseMode.AI_HOSTED,
        )
        val model = FakeL2ParserClient()
        val service = captureService(model)
        suspend fun send(group: String, text: String, json: String): GroupBuyCaptureOutcome {
            model.response = Result.success(json)
            return service.ingestHostedBatch(
                HostedBatchRequest(group, listOf(HostedBatchMessage(text, text, now, null, false)), emptyList()),
            )
        }
        send("甜品福利群", "星期天接龙自提", """{"action":"CREATE","summary":"星期天接龙自提"}""")
        send("甜品二群", "星期六接龙", """{"action":"CREATE","summary":"星期六接龙"}""")
        val before = groupBuys.observeActivities().first()
        val saturday = before.single { it.summary == "星期六接龙" }
        val sunday = before.single { it.summary == "星期天接龙自提" }
        val update = send(
            "甜品福利群", "周六接龙补菜单：贝果",
            """{"action":"MERGE_UPDATE","targetActivityId":"${sunday.id}","summary":"周六接龙：贝果"}""",
        ) as GroupBuyCaptureOutcome.AutoPromoted
        assertThat(update.createdCount).isEqualTo(0)
        assertThat(update.activities.single().id).isEqualTo(saturday.id)
        send("甜品二群", "再加吐司", """{"action":"MERGE_UPDATE","targetActivityId":"${saturday.id}","summary":"吐司"}""")
        send("甜品二群", "补充：今晚八点截单", """{"action":"CREATE","cutoffAt":"2025-10-09 20:00"}""")
        assertThat(groupBuys.observeActivities().first()).containsExactly(sunday, update.activities.single())
        assertThat(groupBuys.getActivity(saturday.id)?.summary).isEqualTo("周六接龙：贝果")
    }

    @Test
    fun onlineWeekendBatchReportsOneInsertAndRetriesOnlyTheFailedMessage() = runTest {
        seedMerchantAndHostedSource(supplyMode = SupplyMode.ONLINE_BAKERY)
        val sunday = enqueue("甜品福利群", "sun", "星期天接龙自提", now)
        clock.advanceByMillis(1_000)
        val saturday = enqueue("甜品福利群", "sat", "星期六接龙", now)
        val both = Result.success(
            """{"actions":[{"action":"CREATE","summary":"星期六接龙"},{"action":"CREATE","summary":"星期天接龙自提"}]}""",
        )
        val model = FakeL2ParserClient(both)
        val consumer = consumerWithOpenReminders(model)
        // 只让周六的真实 Room 写入失败，模型仍一次返回两条动作，顺序与通知相反。
        val db = database.openHelper.writableDatabase
        db.execSQL(
            """CREATE TRIGGER reject_saturday BEFORE INSERT ON group_buy_activities
                WHEN NEW.summary = '星期六接龙' BEGIN SELECT RAISE(ABORT, 'synthetic failure'); END""",
        )
        try {
            consumer.processDue()
        } finally {
            db.execSQL("DROP TRIGGER reject_saturday")
        }
        assertThat(model.callCount).isEqualTo(1)
        assertThat(inbox.findById(sunday.id)?.status).isEqualTo(InboxStatus.DONE)
        assertThat(inbox.findById(saturday.id)?.status).isEqualTo(InboxStatus.FAILED)
        val saved = groupBuys.observeActivities().first().single()
        assertThat(saved.summary).isEqualTo("星期天接龙自提")
        val logs = audit.observeLogs().first()
        assertThat(logs.single { it.outcome == "AutoPromoted" }.activityId).isEqualTo(saved.id)
        val failure = logs.single { it.outcome == "Failed" }
        assertThat(failure.bodyPreview).isEqualTo("星期六接龙")
        assertThat(failure.rejectReason).contains("新增 1 场")
        assertThat(failure.rejectReason).contains("重新解析")

        model.response = Result.success("""{"action":"CREATE","summary":"星期六接龙"}""")
        clock.advanceByMillis(60_000)
        consumer.resubmit(saturday.id)
        consumer.processDue()
        assertThat(model.calls.last().text.substringAfter("本次待处理新消息：").trim()).isEqualTo("星期六接龙")
        assertThat(inbox.findById(saturday.id)?.status).isEqualTo(InboxStatus.DONE)
        assertThat(groupBuys.observeActivities().first().map { it.summary }).containsExactly("星期天接龙自提", "星期六接龙")
        // #627 重提与重放不补发旧提醒，首次成功入库的周日场只提醒一次。
        assertThat(reminders.notified.flatMap { it.activityIds }).containsExactly(saved.id)
        assertThat(alerts.shown).isEmpty()

        clock.advanceByMillis(60_000)
        model.response = both
        enqueue("甜品福利群", "again1", "星期天接龙自提", now)
        enqueue("甜品福利群", "again2", "星期六接龙", now)
        consumer.processDue()
        assertThat(groupBuys.observeActivities().first()).hasSize(2)
        assertThat(audit.observeLogs().first().count { it.outcome == "AutoPromoted" }).isEqualTo(2)
        // #627 重提与重放不补发旧提醒，首次成功入库的周日场只提醒一次。
        assertThat(reminders.notified.flatMap { it.activityIds }).containsExactly(saved.id)
        assertThat(alerts.shown).isEmpty()
    }

    @Test
    fun cutoffExtensionReschedulesOnceAndKeepsExistingSessionWhenReplayed() = runTest {
        seedMerchantAndHostedSource()
        val saves = mutableListOf<String>()
        val model = FakeL2ParserClient(Result.success(
            """{"action":"CREATE","cutoffAt":"2025-10-10 11:00","pickupAt":"2025-10-10 12:00","summary":"午餐鸡排饭"}""",
        ))
        val service = captureService(model, object : GroupBuyActivitySavePort {
            override suspend fun onActivitySaved(activityId: String) {
                saves += activityId
            }
        })
        suspend fun send(id: String, body: String) = service.ingestHostedBatch(
            HostedBatchRequest("甜品福利群", listOf(HostedBatchMessage(id, body, now, null, false)), emptyList()),
        )
        send("start", "明天午餐鸡排饭开团，11:00截单，12:00取餐")
        val first = groupBuys.observeActivities().first().single()
        model.response = Result.success(
            """{"action":"MERGE_UPDATE","targetActivityId":"${first.id}","cutoffAt":"2025-10-10 11:30"}""",
        )
        repeat(2) {
            clock.advanceByMillis(60_000)
            send("later", "明天午餐延长到11:30截单")
        }
        val saved = groupBuys.observeActivity(first.id).first()!!
        assertThat(saved.cutoffAtEpochMillis).isEqualTo(first.cutoffAtEpochMillis!! + 30 * 60_000L)
        assertThat(saved.summary).isEqualTo(first.summary)
        assertThat(saved.pickupAtEpochMillis).isEqualTo(first.pickupAtEpochMillis)
        assertThat(groupBuys.observeActivities().first()).containsExactly(saved)
        assertThat(saves).containsExactly(first.id, first.id)
        assertThat(alerts.shown.map { it.title }).containsExactly("开团捕获 · 甜品商家A", "截单更新 · 甜品商家A")
    }

    @Test
    fun targetedMenuAndDeliveryChangesKeepTheSameWatchedLunchAndItsTimes() = runTest {
        seedMerchantAndHostedSource()
        val model = FakeL2ParserClient()
        val consumer = consumerWithOpenReminders(model)
        suspend fun send(id: String, text: String, json: String) {
            model.response = Result.success(json)
            enqueue("甜品福利群", id, text, now)
            consumer.processDue()
            clock.advanceByMillis(60_000)
        }
        send("open", "明天午餐开团，11点截，11:30开始配送，12点取餐",
            """{"action":"CREATE","summary":"午餐","cutoffAt":"2025-10-10 11:00",
              "deliveryStart":"2025-10-10 11:30","pickupAt":"2025-10-10 12:00"}""")
        val lunch = groupBuys.observeActivities().first().single()
        groupBuys.setFollowed(lunch.id, true)
        send("menu", "补菜单，鸡排饭和蛋炒饭",
            """{"action":"MERGE_UPDATE","targetActivityId":"${lunch.id}","summary":"鸡排饭和蛋炒饭"}""")
        send("delivery", "午餐配送延后至11:40至11:55",
            """{"action":"MERGE_UPDATE","targetActivityId":"${lunch.id}",
              "deliveryStart":"2025-10-10 11:40","deliveryEnd":"2025-10-10 11:55"}""")

        val saved = groupBuys.observeActivity(lunch.id).first()!!
        assertThat(saved.summary).isEqualTo("鸡排饭和蛋炒饭")
        assertThat(saved.deliveryStartEpochMillis).isEqualTo(lunch.deliveryStartEpochMillis!! + 10 * 60_000L)
        assertThat(saved.deliveryEndEpochMillis).isEqualTo(lunch.pickupAtEpochMillis!! - 5 * 60_000L)
        assertThat(saved.pickupAtEpochMillis).isEqualTo(lunch.pickupAtEpochMillis)
        assertThat(saved.cutoffAtEpochMillis).isEqualTo(lunch.cutoffAtEpochMillis)
        assertThat(saved.disposition).isEqualTo(GroupBuyDisposition.WATCHING)
        assertThat(groupBuys.observeActivities().first()).containsExactly(saved)
        assertThat(reminders.notified.flatMap { it.activityIds }).containsExactly(lunch.id)
        assertThat(alerts.shown).isEmpty()
    }

    @Test
    fun hostedSeparatesLockerNoticeAndPrefersDeclaredMealToCutoff() = runTest {
        seedMerchantAndHostedSource()
        val l2 = FakeL2ParserClient(Result.success(
            """{"actions":[{"action":"CREATE","supplyMode":"CAMPUS_GROUP_MEAL",
              "cutoffAt":"2025-10-10 12:00","summary":"下午团","confidence":"HIGH"}]}""",
        ))
        val consumer = buildConsumer(l2)
        enqueue("甜品福利群", "locker", "三饭已存黄色美团外卖柜，下单手机尾号取餐", now)
        consumer.processDue()
        assertThat(l2.callCount).isEqualTo(0)
        enqueue("甜品福利群", "dinner", "明天下午团开团，12:00截单", now)
        consumer.processDue()
        assertThat(l2.callCount).isEqualTo(1)
        assertThat(groupBuys.observeActivities().first().single().mealSlot)
            .isEqualTo(com.campuseats.storage.CampusMealSlot.DINNER)
    }

    @Test
    fun relay_messages_acrossMinutes_historyAndCurrentSections_assembleCompleteActivity() = runTest {
        val merchant = seedMerchantAndHostedSource()

        // 第一轮：菜单消息先到，模型判 SKIP，条目落库后进入滑动历史窗口。
        val skipL2 = FakeL2ParserClient(Result.success("""{"action":"SKIP"}"""))
        val firstConsumer = buildConsumer(skipL2)
        enqueue("甜品福利群", "m1", "今日菜单：栗子泥奶酪球 13.8 元，芋泥小贝 12.8 元", now)
        firstConsumer.processDue()

        // 第二轮：无正文小程序卡片 + 补取餐点；历史菜单随窗口一并注入上下文。
        val hostedL2 = FakeL2ParserClient(
            Result.success(
                """
                {"actions":[{"action":"CREATE","supplyMode":"CAMPUS_GROUP_MEAL",
                  "cutoffAt":"2025-10-10 11:30","pickupAt":"2025-10-10 11:40",
                  "pickupPointRaw":"三饭","summary":"栗子泥奶酪球合集","confidence":"HIGH"}]}
                """.trimIndent(),
            ),
        )
        val secondConsumer = buildConsumer(hostedL2)
        clock.advanceByMillis(2 * 60_000L)
        enqueue("甜品福利群", "m2", "[小程序卡片]", now)
        clock.advanceByMillis(2 * 60_000L)
        enqueue("甜品福利群", "m3", "取餐点三饭，明天 11:40 自取", now)
        secondConsumer.processDue()

        val activities = groupBuys.observeActivities().first()
        assertThat(activities).hasSize(1)
        val activity = activities.single()
        assertThat(activity.merchantId).isEqualTo(merchant.merchant.id)
        assertThat(activity.summary).contains("栗子泥奶酪球合集")
        assertThat(activity.pickupPointRaw).isEqualTo("三饭")
        assertThat(activity.pickupAtEpochMillis).isNotNull()
        assertThat(activity.cutoffAtEpochMillis).isNotNull()

        // 第二轮外发载荷：历史上下文与本次新消息分段标注，历史菜单在上下文段内。
        val outbound: ParseInput = hostedL2.calls.single()
        assertThat(outbound.text).contains("历史上下文")
        assertThat(outbound.text).contains("本次待处理新消息")
        assertThat(outbound.text).contains("栗子泥奶酪球 13.8 元")
        assertThat(outbound.text).contains("[小程序卡片]")
        assertThat(outbound.text).contains("取餐点三饭")
    }

    @Test
    fun hostedAction_skip_persistsNothing() = runTest {
        seedMerchantAndHostedSource()
        val l2 = FakeL2ParserClient(Result.success("""{"action":"SKIP"}"""))
        val consumer = buildConsumer(l2)
        enqueue("甜品福利群", "m1", "甜品商家A：闲聊一句", now)
        consumer.processDue()

        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    @Test
    fun twoBoundSources_eachOwnSnapshot_noCrossSourceContext() = runTest {
        seedMerchantAndHostedSource(name = "甜品商家A", sourceName = "群A")
        seedMerchantAndHostedSource(name = "烘焙商家B", sourceName = "群B")
        val l2 = FakeL2ParserClient(Result.success("""{"action":"SKIP"}"""))
        val consumer = buildConsumer(l2)
        enqueue("群A", "m1", "甜品商家A 明天 11:40 开团", now)
        enqueue("群B", "m1", "烘焙商家B 明天 17:00 自取", now)
        consumer.processDue()

        assertThat(l2.callCount).isEqualTo(2)
        val callA = l2.calls.single { it.sourceLabel == "群A" }
        assertThat(callA.text).contains("甜品商家A")
        assertThat(callA.text).doesNotContain("烘焙商家B")
        val callB = l2.calls.single { it.sourceLabel == "群B" }
        assertThat(callB.text).contains("烘焙商家B")
        assertThat(callB.text).doesNotContain("甜品商家A")
    }

    //endregion

    //region AC2：单条公告「截旧开新 + 午晚连开」，actions[] 顺序原子落地

    @Test
    fun single_announcement_stopOld_openLunchAndDinner_actionsAtomic() = runTest {
        val merchant = seedMerchantAndHostedSource()
        val existing = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                pickupAtEpochMillis = now + 90 * 60_000L,
                summary = "昨日午场",
                autoCaptured = true,
            ),
        )

        val l2 = FakeL2ParserClient(
            Result.success(
                """
                {"actions":[
                  {"action":"STOP_CLOSE","targetActivityId":"${existing.id}"},
                  {"action":"CREATE","supplyMode":"CAMPUS_GROUP_MEAL",
                    "openAt":"2025-10-10 11:40","cutoffAt":"2025-10-10 11:30","pickupAt":"2025-10-10 11:40",
                    "summary":"午场 栗子泥奶酪球","confidence":"HIGH"},
                  {"action":"CREATE","supplyMode":"CAMPUS_GROUP_MEAL",
                    "openAt":"2025-10-10 17:00","cutoffAt":"2025-10-10 16:30","pickupAt":"2025-10-10 17:00",
                    "summary":"晚场 甜品合集","confidence":"HIGH"}
                ]}
                """.trimIndent(),
            ),
        )
        val consumer = buildConsumer(l2)
        enqueue("甜品福利群", "m1", "明天午晚两场开团，旧场截止", now)
        consumer.processDue()

        val activities = groupBuys.observeActivities().first()
        val closed = activities.filter { it.isClosed }
        assertThat(closed.map { it.id }).contains(existing.id)

        val opened = activities.filter { !it.isClosed }
        assertThat(opened).hasSize(2)
        assertThat(opened.map { it.mealSlot.toString() })
            .containsExactly("LUNCH", "DINNER")
        assertThat(opened.any { it.summary == "午场 栗子泥奶酪球" }).isTrue()
        assertThat(opened.any { it.summary == "晚场 甜品合集" }).isTrue()

        // 多动作落地不产生捕获线索。
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    //endregion

    //region AC3：幂等防重 —— 重复消费 / 重试只落一次开团活动

    @Test
    fun repeated_consumption_sameScope_doesNotDuplicateActivity() = runTest {
        seedMerchantAndHostedSource()
        val l2 = FakeL2ParserClient(
            Result.success(
                """
                {"actions":[{"action":"CREATE","supplyMode":"CAMPUS_GROUP_MEAL",
                  "cutoffAt":"2025-10-10 11:30","pickupAt":"2025-10-10 11:40",
                  "summary":"栗子泥奶酪球合集","confidence":"HIGH"}]}
                """.trimIndent(),
            ),
        )
        val consumer = buildConsumer(l2)

        enqueue("甜品福利群", "m1", "栗子泥奶酪球合集，明天 11:40 自取", now)
        consumer.processDue()

        // 模拟重试：同归场键消息再次入队并消费一次。
        enqueue("甜品福利群", "m1-retry", "栗子泥奶酪球合集，明天 11:40 自取", now)
        consumer.processDue()

        val activities = groupBuys.observeActivities().first()
        assertThat(activities).hasSize(1)
        assertThat(activities.first().summary).contains("栗子泥奶酪球合集")
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    //endregion

    //region AC4：低置信度 / 缺关键时间直落待核实活动，线索表无新增

    @Test
    fun low_confidence_create_landsVerificationActivity_withoutLead() = runTest {
        seedMerchantAndHostedSource()
        val l2 = FakeL2ParserClient(
            Result.success(
                """
                {"actions":[{"action":"CREATE","supplyMode":"CAMPUS_GROUP_MEAL",
                  "summary":"好像有甜品团","confidence":"LOW"}]}
                """.trimIndent(),
            ),
        )
        val consumer = buildConsumer(l2)
        enqueue("甜品福利群", "m1", "群里说好像有个甜品团，时间待定", now)
        consumer.processDue()

        val activities = groupBuys.observeActivities().first()
        assertThat(activities).hasSize(1)
        val activity = activities.single()
        assertThat(activity.bookingState).isEqualTo(BookingState.UNKNOWN)
        assertThat(activity.mealDateEpochDay).isNull()
        assertThat(activity.mealSlot).isNull()
        assertThat(activity.summary).isEqualTo("好像有甜品团")
        assertThat(activity.summary).doesNotContain("AI 推测·待核实")
        assertThat(ActivityStageRules.derive(activity, now).toString()).isEqualTo("PENDING_VERIFICATION")

        // 直落待核实活动，不写捕获线索。
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    @Test
    fun create_missingKeyTime_landsVerificationActivity_withoutLead() = runTest {
        seedMerchantAndHostedSource()
        val l2 = FakeL2ParserClient(
            Result.success(
                """
                {"actions":[{"action":"CREATE","summary":"栗子泥奶酪球合集","confidence":"HIGH"}]}
                """.trimIndent(),
            ),
        )
        val consumer = buildConsumer(l2)
        enqueue("甜品福利群", "m1", "栗子泥奶酪球合集开团", now)
        consumer.processDue()

        val activities = groupBuys.observeActivities().first()
        assertThat(activities).hasSize(1)
        val activity = activities.single()
        assertThat(ActivityStageRules.derive(activity, now).toString()).isEqualTo("PENDING_VERIFICATION")
        assertThat(activity.summary).isEqualTo("栗子泥奶酪球合集")
        assertThat(activity.summary).doesNotContain("AI 推测·待核实")
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    //endregion

    //region AC5：失败 / 未配齐降级本地规则；本地规则与未绑定来源零外发

    @Test
    fun hostedCallFailure_fallsBackToLocalRuleAndPersistsNotification() = runTest {
        seedMerchantAndHostedSource()
        val l2 = FakeL2ParserClient(Result.failure(SocketTimeoutException("read timed out")))
        val consumer = buildConsumer(l2)
        enqueue("甜品福利群", "m1", "甜品商家A：明天 11:40 开团下单", now)
        consumer.processDue()

        // 瞬断瞬时异常按退避重试三轮，全部失败后才走加固本地规则兜底。
        assertThat(l2.callCount).isEqualTo(3)
        val persisted = groupBuys.observeActivities().first() + leads.observePendingLeads().first()
        assertThat(persisted).isNotEmpty()
    }

    @Test
    fun hostedMessageViaDirectNotification_doesNotEnterLegacyDebounceBatch() = runTest {
        seedMerchantAndHostedSource()
        val l2 = FakeL2ParserClient(Result.success("""{"action":"SKIP"}"""))
        val svc = captureService(l2)

        // 直接走通知兜底入口（持久化收件箱失败兜底路径）：旧内存防抖合批路径已不可达，
        // 托管消息不会再进入旧合批排程；本地规则兜底不触发托管 L2 调用，无双消费。
        svc.ingestNotification("甜品福利群", "m1", "甜品商家A：明天 11:40 开团下单", now, null, false)

        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun localOnlySourceAndUnboundLink_makeZeroEgressCalls() = runTest {
        val merchant = seedMerchantAndHostedSource()
        watchSources.save(
            merchantId = merchant.merchant.id,
            sourceName = "本地规则群",
            sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            parseMode = ParseMode.LOCAL_ONLY,
        )
        val l2 = FakeL2ParserClient(Result.success("""{"action":"SKIP"}"""))
        val consumer = buildConsumer(l2)
        enqueue("本地规则群", "m1", "甜品商家A：明天 11:40 开团下单", now)
        enqueue("陌生群", "m2", "甜品商家A：明天 12:00 自取", now)
        consumer.processDue()

        assertThat(l2.callCount).isEqualTo(0)
    }

    //endregion

    //region AC6：外发载荷剔除私人备注；每次托管调用写外发审计与 Token 统计

    @Test
    fun hostedPayload_omitsPrivateMerchantNotes() = runTest {
        val secret = "老板留的暗号m9x2"
        seedMerchantAndHostedSource(note = secret)
        val delegate = FakeL2Transport(
            Result.success(
                """{"choices":[{"message":{"content":"{}"}}],"usage":{"prompt_tokens":6,"completion_tokens":3,"total_tokens":9}}""",
            ),
        )
        val consumer = buildConsumer(auditedClient(delegate))
        enqueue("甜品福利群", "m1", "甜品商家A：明天团开啦", now)
        consumer.processDue()

        val outbound = delegate.requests.single()
        assertThat(outbound.userText).doesNotContain(secret)
        val auditLogs = aiAudit.observeLogs().first()
        assertThat(auditLogs.single().summary).doesNotContain(secret)
    }

    @Test
    fun hostedCall_writesEgressAuditAndTokenUsage() = runTest {
        seedMerchantAndHostedSource()
        val delegate = FakeL2Transport(
            Result.success(
                """{"choices":[{"message":{"content":"{}"}}],"usage":{"prompt_tokens":14,"completion_tokens":9,"total_tokens":23}}""",
            ),
        )
        val consumer = buildConsumer(auditedClient(delegate))
        enqueue("甜品福利群", "m1", "甜品商家A：明天团开啦", now)
        consumer.processDue()

        val logs = aiAudit.observeLogs().first()
        assertThat(logs).hasSize(1)
        with(logs.single()) {
            assertThat(module).isEqualTo(AiModule.NOTIFY_HOSTED)
            assertThat(sourceLabel).isEqualTo("甜品福利群")
            assertThat(usage).isEqualTo(TokenUsage(14, 9, 23))
        }
        val today = usageRepo.observeTodayByModule().first()
        assertThat(today[AiModule.NOTIFY_HOSTED]).isEqualTo(TokenUsage(14, 9, 23))
    }

    //endregion

    //region AC7：受保护（手动编辑）活动不被模型覆写；未知目标 id 回退本地兜底

    @Test
    fun mergeUpdate_keepsProtectedActivityUntouched() = runTest {
        val merchant = seedMerchantAndHostedSource()
        val existing = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                pickupAtEpochMillis = now + 90 * 60_000L,
                summary = "手工旧摘要",
                pickupPointRaw = "三饭",
                autoCaptured = false,
            ),
        )
        val l2 = FakeL2ParserClient(
            Result.success(
                """
                {"actions":[{"action":"MERGE_UPDATE","targetActivityId":"${existing.id}",
                  "openAt":"2025-10-09 13:00","cutoffAt":"2025-10-09 14:00",
                  "summary":"AI 新摘要","pickupPointRaw":"二饭"}]}
                """.trimIndent(),
            ),
        )
        val consumer = buildConsumer(l2)
        enqueue("甜品福利群", "m1", "甜品商家A：改一下菜单", now)
        consumer.processDue()

        val saved = groupBuys.observeActivities().first().single()
        assertThat(saved.id).isEqualTo(existing.id)
        assertThat(saved.summary).isEqualTo("手工旧摘要")
        assertThat(saved.openAtEpochMillis).isEqualTo(existing.openAtEpochMillis)
        assertThat(saved.cutoffAtEpochMillis).isEqualTo(existing.cutoffAtEpochMillis)
        assertThat(saved.pickupAtEpochMillis).isEqualTo(existing.pickupAtEpochMillis)
        assertThat(saved.pickupPointRaw).isEqualTo("三饭")
        assertThat(saved.disposition).isEqualTo(GroupBuyDisposition.PENDING)
        assertThat(saved.manuallyEdited).isTrue()
    }

    @Test
    fun mergeUpdate_crossMealScope_isNotMergedIntoWrongSession() = runTest {
        val merchant = seedMerchantAndHostedSource()
        val zone = clock.zoneId()
        fun at(hour: Int, minute: Int): Long = java.time.LocalDate.of(2025, 10, 10)
            .atTime(hour, minute)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        val lunchOpen = at(12, 0)
        val lunchCutoff = at(12, 30)
        val lunchPickup = at(12, 45)
        val dinnerOpen = at(18, 0)
        val dinnerCutoff = at(18, 30)
        val dinnerPickup = at(18, 45)
        val lunch = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = lunchOpen,
                cutoffAtEpochMillis = lunchCutoff,
                pickupAtEpochMillis = lunchPickup,
                summary = "午餐双拼 13.8 元",
                autoCaptured = true,
            ),
        )
        val l2 = FakeL2ParserClient(
            Result.success(
                """
                {"actions":[{"action":"MERGE_UPDATE","targetActivityId":"${lunch.id}",
                  "openAt":"2025-10-10 18:00","cutoffAt":"2025-10-10 18:30",
                  "pickupAt":"2025-10-10 18:45","summary":"晚餐双拼 15 元"}]}
                """.trimIndent(),
            ),
        )
        val consumer = buildConsumer(l2)
        enqueue("甜品福利群", "m1", "甜品商家A：明晚六点开团，双拼 15 元", now)
        consumer.processDue()

        val activities = groupBuys.observeActivities().first()
        // 明晚的新团没有被并进明午：一场未多、一场未少。
        assertThat(activities).hasSize(2)
        val untouchedLunch = activities.single { it.id == lunch.id }
        assertThat(untouchedLunch.summary).isEqualTo("午餐双拼 13.8 元")
        assertThat(untouchedLunch.openAtEpochMillis).isEqualTo(lunchOpen)
        assertThat(untouchedLunch.cutoffAtEpochMillis).isEqualTo(lunchCutoff)
        assertThat(untouchedLunch.pickupAtEpochMillis).isEqualTo(lunchPickup)
        // AI 解析结果不丢，按晚餐场次落到新活动。
        val dinner = activities.single { it.id != lunch.id }
        assertThat(dinner.summary).isEqualTo("晚餐双拼 15 元")
        assertThat(dinner.openAtEpochMillis).isEqualTo(dinnerOpen)
        assertThat(dinner.cutoffAtEpochMillis).isEqualTo(dinnerCutoff)
        assertThat(dinner.pickupAtEpochMillis).isEqualTo(dinnerPickup)
    }

    @Test
    fun unknownTargetActivityId_fallsBackToLocal() = runTest {
        val merchant = seedMerchantAndHostedSource()
        groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                summary = "既有摘要",
                autoCaptured = true,
            ),
        )
        val l2 = FakeL2ParserClient(
            Result.success(
                """{"actions":[{"action":"MERGE_UPDATE","targetActivityId":"unknown-id","summary":"瞎编目标"}]}""",
            ),
        )
        val consumer = buildConsumer(l2)
        enqueue("甜品福利群", "m1", "甜品商家A：明天 11:40 开团下单", now)
        consumer.processDue()

        val savedList = groupBuys.observeActivities().first()
        assertThat(savedList.all { !it.summary.contains("瞎编目标") }).isTrue()
        val persisted = savedList + leads.observePendingLeads().first()
        assertThat(persisted).isNotEmpty()
    }

    //endregion
}
