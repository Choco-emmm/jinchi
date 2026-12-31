package com.campuseats.notify

import android.content.Context
import com.campuseats.testutil.TestFixtures
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.CaptureAlert
import com.campuseats.capture.CaptureAlertPort
import com.campuseats.capture.DurableInboxConsumerService
import com.campuseats.capture.FakeInboxScheduler
import com.campuseats.capture.GroupBuyActivitySavePort
import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.notify.DismissOutcome
import com.campuseats.notify.NotificationCaptureSink
import com.campuseats.notify.NotificationDismissPort
import com.campuseats.notify.NotificationDismissRequest
import com.campuseats.capture.GroupBuyCaptureService
import com.campuseats.capture.GroupBuyDismissalPort
import com.campuseats.capture.NoOpCaptureAlertPort
import com.campuseats.capture.NoOpGroupBuyActivitySavePort
import com.campuseats.capture.StopClosureLocatability
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.MealBookingWindow
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TimeSource
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.storage.PickupPointDraft
import com.campuseats.storage.PickupPointRepository
import com.campuseats.delivery.DeliveryMessageMode
import com.campuseats.delivery.DeliveryStage
import com.campuseats.delivery.DeliveryTrackingService
import com.campuseats.reminder.GroupBuyReminderMessage
import com.campuseats.reminder.GroupBuyReminderPort
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeL2ParserClient
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * 端到端捕获闭环：薄通知端口 Fake + 真实 Room 内存库 + FakeClock。
 * 覆盖免白名单默认捕获、私聊静默丢弃、屏蔽来源、捕获日志边界与「绝不清通知」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationOrchestratorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var leads: CaptureLeadRepository
    private lateinit var watchSources: WatchSourceRepository
    private lateinit var pickupPoints: PickupPointRepository
    private lateinit var auditRepository: CaptureAuditLogRepository
    private lateinit var reminderPort: FakeGroupBuyReminderPort
    private lateinit var deliveryTrackingService: DeliveryTrackingService
    private lateinit var prefsScope: CoroutineScope
    private lateinit var preferences: UserPreferencesRepository
    private lateinit var sink: GroupBuyCaptureService
    private lateinit var orchestrator: NotificationCaptureOrchestrator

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
        leads = CaptureLeadRepository(database, clock, groupBuys)
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = tempFolder.newFolder("notify_prefs")
        val dataStore = TestFixtures.newTestDataStore(prefsDir, prefsScope)
        preferences = UserPreferencesRepository(dataStore, clock)
        watchSources = WatchSourceRepository(database, clock, preferences = preferences)
        pickupPoints = PickupPointRepository(database, clock)
        auditRepository = CaptureAuditLogRepository(database, clock)
        reminderPort = FakeGroupBuyReminderPort()
        deliveryTrackingService = DeliveryTrackingService(
            deliveryPreferences = { preferences.observePreferences().first() },
            activities = groupBuys,
            watchSources = watchSources,
            pickupPoints = pickupPoints,
        )

        sink = GroupBuyCaptureService(
            merchants = merchants,
            leadRepository = leads,
            groupBuyRepository = groupBuys,
            clock = clock,
            globalKeywordsProvider = { preferences.observePreferences().first().globalKeywords },
            watchSources = watchSources,
        )
        orchestrator = NotificationCaptureOrchestrator(
            sink = sink,
            auditRepository = auditRepository,
            preferences = preferences,
        )
    }

    @After
    fun tearDown() {
        prefsScope.cancel()
        database.close()
    }

    private suspend fun createMerchant(name: String = "甜品商家A") = merchants.createMerchant(
        MerchantDraft(
            name = name,
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.TO_EXPLORE,
            channels = listOf(
                ChannelEntryDraft(
                    platform = com.campuseats.storage.ChannelPlatform.WECHAT_GROUP,
                    label = "群接龙",
                    rawTarget = "campus-eats://group/$name",
                    isPreferred = true,
                )
            ),
        )
    )

    /** 绑一个已跟团本场活动：本人点位 pp-1（三饭），另一可选点 pp-2（南门），约定为纯文字。 */
    private suspend fun setupJoinedSource(
        sourceName: String = "午餐群",
        courier: String? = null,
    ): GroupBuyActivity {
        val merchant = createMerchant("校园馆")
        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        val source = watchSources.save(
            merchant.merchant.id,
            sourceName,
            WatchSourceType.GROUP_CHAT,
        )
        watchSources.setDeliveryConvention(source.id, DeliveryMessageMode.TEXT, courier)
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
        return groupBuys.getActivity(activity.id) ?: activity
    }

    private fun snap(
        packageName: String = "com.tencent.mm",
        channelId: String? = "message_channel_1751631527047",
        category: String? = "msg",
        title: String? = "甜品团",
        text: String,
        expandedText: String? = null,
        id: Int = 1,
        tag: String? = null,
    ) = NotificationSnapshot(
        packageName = packageName,
        channelId = channelId,
        category = category,
        title = title,
        text = text,
        expandedText = expandedText,
        key = "0|$packageName|$id|null|10001",
        tag = tag,
        id = id,
        postTimeMillis = now,
    )

    @Test
    fun defaultCapture_withoutWhitelist_leavesSilentLeadAndLogsLeadSource() = runTest {
        createMerchant()

        val result = orchestrator.handle(snap(text = "甜品商家A：明天 11:40 开团下单", id = 7))

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
        val lead = result.outcome as GroupBuyCaptureOutcome.LeadCreated
        assertThat(lead.silent).isTrue()
        val logs = auditRepository.observeLogs().first()
        assertThat(logs).hasSize(1)
        val log = logs.first()
        assertThat(log.sourceName).isEqualTo(NotifySource.WECHAT_GROUP.name)
        assertThat(log.title).isEqualTo("甜品团")
        assertThat(log.activityId).isNull()
        assertThat(log.leadId).isNotNull()
    }

    @Test
    fun shellTemplateNotification_isDroppedWithoutLeadOrAuditLog() = runTest {
        createMerchant()

        val result = orchestrator.handle(snap(text = "商品上新通知", id = 11))

        assertThat(result.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun expandedTextCarryingRealGroupBuy_isParsedFromLongerExpandedBody() = runTest {
        createMerchant()

        val result = orchestrator.handle(
            snap(
                text = "商品上新通知",
                expandedText = "甜品商家A：明天 11:40 开团下单",
                id = 12,
            )
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
        val lead = (result.outcome as GroupBuyCaptureOutcome.LeadCreated).lead
        assertThat(lead.slots).isNotEmpty()
    }

    @Test
    fun shorterExpandedText_fallsBackToBasicSummary() = runTest {
        createMerchant()

        val result = orchestrator.handle(
            snap(
                text = "甜品商家A：明天 11:40 开团下单",
                expandedText = "上新通知",
                id = 13,
            )
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
    }

    @Test
    fun privateChatWithoutGroupBuySignal_isDroppedWithoutLeadOrAuditLog() = runTest {
        createMerchant()

        val result = orchestrator.handle(snap(text = "妈：明天 11:40 回家吃饭"))

        assertThat(result.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun nonTargetPackage_isDroppedWithoutAuditLog() = runTest {
        val result = orchestrator.handle(
            snap(packageName = "com.some.chat.app", title = "闲聊", text = "明天 11:40 开团")
        )

        assertThat((result.decision as ChannelDecision.Rejected).reason).isEqualTo(RejectReason.UNKNOWN_PACKAGE)
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun ignoredSource_isDropped_untilRestored() = runTest {
        createMerchant()
        preferences.addIgnoredSource("甜品团")

        val blocked = orchestrator.handle(snap(text = "甜品商家A：明天 11:40 开团下单"))

        assertThat((blocked.decision as ChannelDecision.Rejected).reason).isEqualTo(RejectReason.IGNORED_SOURCE)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()

        preferences.removeIgnoredSource("甜品团")
        val restored = orchestrator.handle(snap(text = "甜品商家A：明天 11:40 开团下单", id = 2))

        assertThat(restored.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
    }

    @Test
    fun voipChannel_isDroppedWithoutAuditLog() = runTest {
        val result = orchestrator.handle(
            snap(
                channelId = "voip_norify_channel_silent1751631527047",
                category = "call",
                title = "通话邀请",
                text = "语音通话",
            )
        )

        assertThat((result.decision as ChannelDecision.Rejected).reason).isEqualTo(RejectReason.VOIP_CALL_CHANNEL)
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun fulfillmentNotice_isDroppedWithoutAuditLog() = runTest {
        val result = orchestrator.handle(snap(text = "商家X: @所有人 到了"))

        assertThat((result.decision as ChannelDecision.Rejected).reason).isEqualTo(RejectReason.FULFILLMENT_NOTICE)
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun weidianOpsAndLogistics_areDroppedWithoutAuditLog() = runTest {
        val ops = orchestrator.handle(
            snap(
                packageName = "com.koudai.weidian.buyer",
                channelId = "mipush|com.koudai.weidian.buyer|default",
                title = "微店小游戏",
                text = "大包菜驾到！",
            )
        )
        assertThat((ops.decision as ChannelDecision.Rejected).reason).isEqualTo(RejectReason.WEIDIAN_OPS_MESSAGE)

        val logistics = orchestrator.handle(
            snap(
                packageName = "com.koudai.weidian.buyer",
                channelId = "mipush|com.koudai.weidian.buyer|101688",
                title = "面包商家B",
                text = "面包商家B: 付款成功！你购买的面包",
            )
        )
        assertThat((logistics.decision as ChannelDecision.Rejected).reason).isEqualTo(RejectReason.WEIDIAN_LOGISTICS)

        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun weidianMerchant_isCapturedByDefault() = runTest {
        createMerchant("面包商家B")

        val result = orchestrator.handle(
            snap(
                packageName = "com.koudai.weidian.buyer",
                channelId = "mipush|com.koudai.weidian.buyer|101688",
                category = null,
                title = "面包商家B",
                text = "面包商家B: 明天 12:00 开团",
            )
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
        val log = auditRepository.observeLogs().first().first()
        assertThat(log.sourceName).isEqualTo(NotifySource.WEIDIAN.name)
        assertThat(log.title).isEqualTo("面包商家B")
    }

    @Test
    fun sinkThrows_recordsFailureWithoutBodyPreview() = runTest {
        val failingSink = object : NotificationCaptureSink {
            override suspend fun ingestNotification(
                groupKey: String,
                messageId: String,
                text: String,
                epochMillis: Long,
                channelTarget: String?,
                isOwnMessage: Boolean,
            ): GroupBuyCaptureOutcome = throw RuntimeException("db down")
        }
        val failingOrchestrator = NotificationCaptureOrchestrator(
            sink = failingSink,
            auditRepository = auditRepository,
            preferences = preferences,
        )

        val result = failingOrchestrator.handle(snap(text = "甜品商家A：明天 11:40 开团下单"))

        assertThat(result.outcome).isNull()
        val log = auditRepository.observeLogs().first().first()
        assertThat(log.outcome).isEqualTo("Failed")
        assertThat(log.bodyPreview).isNull()
    }

    @Test
    fun leadCreated_auditLinksLeadId() = runTest {
        createMerchant()

        val result = orchestrator.handle(snap(text = "甜品商家A：明天中午菜单 开团"))

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
        val log = auditRepository.observeLogs().first().first()
        assertThat(log.leadId).isNotNull()
        assertThat(log.activityId).isNull()
    }

    @Test
    fun closedExisting_linksActivityId() = runTest {
        val merchant = createMerchant()
        groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                summary = "双拼 13.8 元",
            )
        )

        val result = orchestrator.handle(snap(text = "甜品商家A：以上都有，现在停接"))

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.ClosedExisting::class.java)
        val log = auditRepository.observeLogs().first().first()
        assertThat(log.activityId).isNotNull()
    }

    @Test
    fun notification_openWordWithStopWord_doesNotCloseActivity() = runTest {
        val merchant = createMerchant()
        groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                summary = "双拼 13.8 元",
            )
        )

        val result = orchestrator.handle(snap(text = "甜品商家A：今天开团，现在停接"))

        assertThat(result.outcome).isNotInstanceOf(GroupBuyCaptureOutcome.ClosedExisting::class.java)
        val reloaded = groupBuys.observeActivities().first().single()
        assertThat(reloaded.isClosed).isFalse()
    }

    @Test
    fun notification_priceWithStopWord_doesNotCloseActivity() = runTest {
        val merchant = createMerchant()
        groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                summary = "双拼 13.8 元",
            )
        )

        val result = orchestrator.handle(snap(text = "甜品商家A：双拼 13.8 元，现在停接"))

        assertThat(result.outcome).isNotInstanceOf(GroupBuyCaptureOutcome.ClosedExisting::class.java)
        val reloaded = groupBuys.observeActivities().first().single()
        assertThat(reloaded.isClosed).isFalse()
    }

    @Test
    fun notification_cutoffLabelWithStopWord_doesNotCloseActivity() = runTest {
        val merchant = createMerchant()
        groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                summary = "双拼 13.8 元",
            )
        )

        val result = orchestrator.handle(snap(text = "甜品商家A：截单时间：明天 18:00，现在停接"))

        assertThat(result.outcome).isNotInstanceOf(GroupBuyCaptureOutcome.ClosedExisting::class.java)
        val reloaded = groupBuys.observeActivities().first().single()
        assertThat(reloaded.isClosed).isFalse()
    }

    @Test
    fun pureStatusPhrase_uniqueMatch_closesActivityAndDismissesReminder() = runTest {
        val dismissal = RecordingDismissalPort()
        val stopService = GroupBuyCaptureService(
            merchants = merchants,
            leadRepository = leads,
            groupBuyRepository = groupBuys,
            clock = clock,
            globalKeywordsProvider = { preferences.observePreferences().first().globalKeywords },
            watchSources = watchSources,
            dismissalPort = dismissal,
        )
        val stopOrchestrator = NotificationCaptureOrchestrator(
            sink = stopService,
            auditRepository = auditRepository,
            preferences = preferences,
        )
        val merchant = createMerchant()
        groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                summary = "午餐单",
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.LUNCH,
            )
        )

        val result = stopOrchestrator.handle(snap(text = "甜品商家A：今天午餐已停接"))

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.ClosedExisting::class.java)
        assertThat(dismissal.dismissed).hasSize(1)
        val closed = groupBuys.observeActivities().first().single()
        assertThat(closed.isClosed).isTrue()
    }

    @Test
    fun pureStatusPhrase_noUniqueMatch_leavesActivitiesOpen() = runTest {
        val merchant = createMerchant()
        groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                summary = "午餐单",
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.LUNCH,
            )
        )
        groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now - 60 * 60_000L,
                cutoffAtEpochMillis = now + 60 * 60_000L,
                summary = "晚餐单",
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
            )
        )

        val result = orchestrator.handle(snap(text = "甜品商家A：现在停接"))

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
        groupBuys.observeActivities().first().forEach { assertThat(it.isClosed).isFalse() }
    }

    @Test
    fun customOpenKeyword_capturesMessageThatDefaultsDrop() = runTest {
        createMerchant("面包商家B")
        val text = "面包商家B：明天 11:40 出炉"

        val dropped = orchestrator.handle(snap(text = text, id = 1))
        assertThat(dropped.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(auditRepository.observeLogs().first()).isEmpty()

        preferences.addGlobalKeyword(LocalKeywordCategory.OPEN, "出炉")
        val captured = orchestrator.handle(snap(text = text, id = 2))

        assertThat(captured.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
        assertThat(auditRepository.observeLogs().first()).hasSize(1)
    }

    @Test
    fun customIgnoreKeyword_blocksCaptureWithoutLeadOrAuditLog() = runTest {
        createMerchant()
        preferences.addGlobalKeyword(LocalKeywordCategory.BLOCK, "广告")

        val result = orchestrator.handle(snap(text = "甜品商家A：明天 11:40 开团 广告位招租"))

        assertThat(result.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun groupBuyPlatformOrderStatusNotice_isDroppedWithoutLeadOrAuditLog() = runTest {
        val cases = listOf(
            "群接龙: 下单成功",
            "快团团: 订单已提交",
            "群接龙: 接龙成功",
            "快团团: 支付成功",
            "群接龙: 已付款",
            "快团团: 发货",
        )
        cases.forEachIndexed { index, body ->
            val result = orchestrator.handle(
                snap(title = "服务通知", text = body, id = 30 + index),
            )
            assertThat((result.decision as ChannelDecision.Rejected).reason)
                .isEqualTo(RejectReason.ORDER_STATUS_NOTICE)
            assertThat(result.outcome).isNull()
        }

        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun openGroupBuyCopy_fromGroupChat_isStillCaptured() = runTest {
        createMerchant()

        val result = orchestrator.handle(
            snap(text = "甜品商家A：明天 11:40 快来接龙", id = 41),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
    }

    @Test
    fun plainChatOrderPhrase_isNotBlockedByOrderStatusRule() = runTest {
        val result = orchestrator.handle(
            snap(title = "闲聊群", text = "我刚才下单成功了", id = 42),
        )

        assertThat(result.decision).isInstanceOf(ChannelDecision.Accepted::class.java)
    }

    @Test
    fun boundDmServiceHandleOnly_openOrder_promotesToBoundMerchant_noAlias() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "客服小王", WatchSourceType.MERCHANT_DM)

        // AC1：私聊只写客服名、不写店名；绑定会话后归属到已知商家，客服名不被自动写成别名。
        val result = orchestrator.handle(
            snap(title = "客服小王", text = "客服小王：明天 12:00 开团下单", id = 70),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        val activity = groupBuys.observeActivities().first().single()
        assertThat(activity.merchantId).isEqualTo(merchant.merchant.id)
        // AC3：没有明确截单时截单字段留空，由 UI 兜底，不反推时间。
        assertThat(activity.cutoffAtEpochMillis).isNull()
        assertThat(activity.pickupAtEpochMillis).isNull()
        val stored = merchants.observeMerchant(merchant.merchant.id).first()
        assertThat(stored?.merchant?.aliases).isEmpty()
    }

    @Test
    fun boundDmServiceHandleOnly_futureCutoffLandsPendingActivity_noAlias() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "客服小王", WatchSourceType.MERCHANT_DM)

        // 未来截单预告定位不到既有场次时，落待核实开团活动保留原文，不走停接关单、不落停接线索；
        // 客服名不作为候选店名，也不自动落别名。
        val result = orchestrator.handle(
            snap(title = "客服小王", text = "客服小王：明天 11:30 截单", id = 71),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val activity = groupBuys.observeActivities().first().single()
        assertThat(activity.merchantId).isEqualTo(merchant.merchant.id)
        assertThat(activity.bookingState).isEqualTo(BookingState.UNKNOWN)
        assertThat(activity.cutoffAtEpochMillis).isNotNull()
        assertThat(leads.observePendingLeads().first()).isEmpty()
        val stored = merchants.observeMerchant(merchant.merchant.id).first()
        assertThat(stored?.merchant?.aliases).isEmpty()
    }

    @Test
    fun boundGroupMissingSpeaker_viaOrchestrator_promotesWithEvidenceReason() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)

        val result = orchestrator.handle(
            snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val promoted = result.outcome as GroupBuyCaptureOutcome.AutoPromoted
        assertThat(promoted.reason).isNotNull()
        assertThat(promoted.reason).isNotEmpty()
        assertThat(groupBuys.observeActivities().first()).hasSize(1)
    }

    @Test
    fun conditionalBoundSource_dropsMessageWithoutAnyConfiguredCondition() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id,
            "甜品福利群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerAtAll = true,
            triggerSenders = listOf("客服小王"),
            triggerAttachments = listOf(TriggerAttachmentKind.MINI_PROGRAM),
            triggerKeywords = listOf("接龙"),
        )

        // 群友闲聊：无 @所有人、非指定发送人、无附件、无触发词，闸门静默丢弃。
        val result = orchestrator.handle(
            snap(title = "甜品福利群", text = "阿莉：这个多少钱一份", id = 80),
        )

        assertThat(result.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun emptyConditionBoundSource_notificationIsNotParsed() = runTest {
        val merchant = createMerchant()
        // 更新既有来源为零触发词；首次 save 的空词表代表跟随全局词表。
        val source = watchSources.save(
            merchant.merchant.id,
            "甜品福利群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL,
            parseMode = ParseMode.LOCAL_ONLY,
            triggerAtAll = false,
            triggerSenders = emptyList(),
            triggerAttachments = emptyList(),
            triggerKeywords = emptyList(),
        )
        watchSources.updateTriggerConfig(
            id = source.id,
            triggerMode = TriggerMode.CONDITIONAL,
            parseMode = ParseMode.LOCAL_ONLY,
            triggerAtAll = false,
            triggerSenders = emptyList(),
            triggerAttachments = emptyList(),
            triggerKeywords = emptyList(),
        )

        val result = orchestrator.handle(
            snap(title = "甜品福利群", text = "甜品商家A：明天 11:30 开团，栗子泥奶酪球", id = 85),
        )

        assertThat(result.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun emptyConditionEnhancedSource_doesNotCallAi() = runTest {
        val merchant = createMerchant()
        val source = watchSources.save(
            merchant.merchant.id,
            "甜品福利群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL,
            parseMode = ParseMode.AI_ENHANCED,
            triggerAtAll = false,
            triggerSenders = emptyList(),
            triggerAttachments = emptyList(),
            triggerKeywords = emptyList(),
        )
        watchSources.updateTriggerConfig(
            id = source.id,
            triggerMode = TriggerMode.CONDITIONAL,
            parseMode = ParseMode.AI_ENHANCED,
            triggerAtAll = false,
            triggerSenders = emptyList(),
            triggerAttachments = emptyList(),
            triggerKeywords = emptyList(),
        )

        val l2 = FakeL2ParserClient()
        val aiSink = GroupBuyCaptureService(
            merchants = merchants,
            leadRepository = leads,
            groupBuyRepository = groupBuys,
            clock = clock,
            globalKeywordsProvider = { preferences.observePreferences().first().globalKeywords },
            watchSources = watchSources,
            l2Client = l2,
        )
        val aiOrchestrator = NotificationCaptureOrchestrator(
            sink = aiSink,
            auditRepository = auditRepository,
            preferences = preferences,
        )

        val result = aiOrchestrator.handle(
            snap(title = "甜品福利群", text = "甜品商家A：明天 11:30 开团，栗子泥奶酪球", id = 86),
        )

        assertThat(result.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        // 智能增强未命中任何配置条件时静默跳过，L2 客户端零调用。
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun conditionalBoundSource_passesWhenAtAllConditionHit() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id,
            "甜品福利群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerAtAll = true,
        )

        val result = orchestrator.handle(
            snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 81),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        assertThat(auditRepository.observeLogs().first()).hasSize(1)
    }

    @Test
    fun conditionalBoundSource_passesWhenConfiguredKeywordHit() = runTest {
        val merchant = createMerchant("面包商家B")
        watchSources.save(
            merchant.merchant.id,
            "面包群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerKeywords = listOf("开团"),
        )

        val result = orchestrator.handle(
            snap(title = "面包群", text = "面包商家B：明天开团，火腿芝士", id = 82),
        )

        // 触发词命中且为已绑定来源：不再退回线索，直接落活动。
        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        assertThat(groupBuys.observeActivities().first()).hasSize(1)
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    @Test
    fun anyNotificationBoundSource_passesMessageIntoParseWithoutSignalDependency() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id,
            "客服小王",
            WatchSourceType.MERCHANT_DM,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            parseMode = ParseMode.LOCAL_ONLY,
        )

        // 收到即触发：不依赖 @所有人 / 卡片 / 链接 / 触发词，进入本地解析路径。
        val result = orchestrator.handle(
            snap(title = "客服小王", text = "客服小王：明天 12:00 开团下单", id = 83),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val activity = groupBuys.observeActivities().first().single()
        assertThat(activity.merchantId).isEqualTo(merchant.merchant.id)
    }

    @Test
    fun deliveredAnnouncementWithMealAndCutoff_createsOneActivityLocally() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id,
            "甜品福利群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
        )

        val result = orchestrator.handle(
            snap(
                title = "甜品福利群",
                text = "群公告：明天午餐接龙开始，黑椒牛柳套餐，10:30 截单",
                id = 87,
            ),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        assertThat(groupBuys.observeActivities().first()).hasSize(1)
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    @Test
    fun deliveryUpdateInOpenAnnouncement_doesNotSuppressNewOffer() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id,
            "甜品福利群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
        )

        val result = orchestrator.handle(
            snap(
                title = "甜品福利群",
                text = "群公告：明早开团，贝果12元，按接龙下单，配送改到11点",
                id = 94,
            ),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        assertThat(groupBuys.observeActivities().first()).hasSize(1)
    }

    @Test
    fun atAllDeliveryPickupAndPromotion_doNotCreateAdditionalActivityOrLead() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id,
            "甜品福利群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
        )

        val opened = orchestrator.handle(
            snap(
                title = "甜品福利群",
                text = "@所有人 明天午餐接龙开始，黑椒牛柳套餐，10:30 截单",
                id = 88,
            ),
        )
        assertThat(opened.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)

        val cases = listOf(
            "@所有人 明天午餐配送改到 11:50",
            "@所有人 已经到南门，请来取餐",
            "@所有人 周年抽奖，欢迎参与",
        )
        cases.forEachIndexed { index, text ->
            orchestrator.handle(snap(title = "甜品福利群", text = text, id = 89 + index))
        }

        assertThat(groupBuys.observeActivities().first()).hasSize(1)
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    @Test
    fun atAllSupplementAppendsIntelToJoinedActivityWithoutChangingSummaryOrDisposition() = runTest {
        val merchant = createMerchant("示例小厨")
        val source = watchSources.save(
            merchant.merchant.id,
            "示例小厨 测试群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerAtAll = true,
            parseMode = ParseMode.LOCAL_ONLY,
        )
        assertThat(source.triggerAtAll).isTrue()
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
                openAtEpochMillis = now - 3_600_000L,
                cutoffAtEpochMillis = now + 3_600_000L,
                summary = "示例小厨小助手: [小程序] 12.31",
            ),
        )
        val joined = groupBuys.joinCampusActivity(activity.id, null, null)
        assertThat(joined.disposition).isEqualTo(GroupBuyDisposition.JOINED)

        val result = orchestrator.handle(
            snap(
                title = "示例小厨 测试群",
                text = "示例小厨小助手：@所有人 今晚餐食配菜＋配菜换成：清炒菜心、番茄炒蛋；果汁断货，改用豆浆",
                id = 720,
            ),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val after = groupBuys.getActivity(activity.id)!!
        assertThat(after.summary).isEqualTo("示例小厨小助手: [小程序] 12.31")
        assertThat(after.disposition).isEqualTo(GroupBuyDisposition.JOINED)
        val supplements = groupBuys.listActivityChanges(activity.id)
            .filter { it.kind == com.campuseats.storage.ActivityChangeKind.SUPPLEMENT }
        assertThat(supplements).hasSize(1)
        assertThat(supplements.single().detail).contains("配菜换成")
        assertThat(supplements.single().detail).contains("豆浆")
        assertThat(groupBuys.listActivitiesForMerchant(merchant.merchant.id)).hasSize(1)
    }

    @Test
    fun supplementsUseOnlyCurrentPlainAnnouncementAndUnambiguousMealToday() = runTest {
        val merchantId = createMerchant("补充测试").merchant.id
        val title = "补充测试群"
        watchSources.save(
            merchantId, title, WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL, triggerAtAll = true, parseMode = ParseMode.LOCAL_ONLY,
        )
        suspend fun seed(slot: CampusMealSlot) = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchantId, mealDateEpochDay = clock.today().toEpochDay(), mealSlot = slot,
                openAtEpochMillis = now - 3_600_000L, cutoffAtEpochMillis = now + 3_600_000L, summary = "原始团餐",
            ),
        )
        val dinner = seed(CampusMealSlot.DINNER)
        var id = 730
        suspend fun send(body: String) { orchestrator.handle(snap(title = title, text = body, id = id++)) }
        suspend fun supplements(key: String) = groupBuys.listActivityChanges(key)
            .filter { it.kind == com.campuseats.storage.ActivityChangeKind.SUPPLEMENT }.map { it.detail }
        send("邻居：请帮我带个快递")
        val notice = "@所有人 今晚配菜换成酸辣土豆丝"
        send(notice)
        assertThat(supplements(dinner.id)).containsExactly(notice)
        send("今晚配菜换成黄瓜")
        send("@所有人 今晚配菜换成青菜吗？")
        send("@所有人 今天晚餐配菜换成西红柿 [图片]")
        send("@所有人 明天晚餐配菜换成土豆")
        send("@所有人 今天午餐和晚餐配菜换成豆角")
        send("@所有人 今晚取餐点改为南门")
        val lunch = seed(CampusMealSlot.LUNCH)
        send("@所有人 果汁断货改用纯奶")
        assertThat(supplements(dinner.id)).containsExactly(notice)
        assertThat(supplements(lunch.id)).isEmpty()
        assertThat(groupBuys.listActivitiesForMerchant(merchantId)).hasSize(2)
    }

    @Test
    fun supplementIsIgnoredWhenSourceDoesNotAcceptAtAllTrigger() = runTest {
        val merchant = createMerchant("示例小厨未开全员")
        watchSources.save(
            merchant.merchant.id,
            "示例小厨未开全员群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.CONDITIONAL,
            triggerAtAll = false,
            parseMode = ParseMode.LOCAL_ONLY,
        )
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
                openAtEpochMillis = now - 3_600_000L,
                cutoffAtEpochMillis = now + 3_600_000L,
                summary = "晚餐开团",
            ),
        )
        orchestrator.handle(
            snap(
                title = "示例小厨未开全员群",
                text = "@所有人 今晚餐食配菜换成清炒菜心，果汁改用豆浆",
                id = 721,
            ),
        )
        val supplements = groupBuys.listActivityChanges(activity.id)
            .filter { it.kind == com.campuseats.storage.ActivityChangeKind.SUPPLEMENT }
        assertThat(supplements).isEmpty()
    }

    @Test
    fun deliveryChangeUpdatesOnlyTheExistingLunchAcrossAllFourModes() = runTest {
        clock.setMillis(millis(2026, 12, 14, 18, 0))
        val modes = listOf(
            ParseMode.LOCAL_ONLY to TriggerMode.CONDITIONAL,
            ParseMode.LOCAL_ONLY to TriggerMode.ANY_NOTIFICATION,
            ParseMode.AI_ENHANCED to TriggerMode.CONDITIONAL,
            ParseMode.AI_HOSTED to TriggerMode.CONDITIONAL,
        )
        modes.forEachIndexed { index, (mode, trigger) ->
            val merchantId = createMerchant("午餐商家$index").merchant.id
            val group = "午餐群$index"
            watchSources.save(merchantId, group, WatchSourceType.GROUP_CHAT, triggerMode = trigger, parseMode = mode)
            val l2 = FakeL2ParserClient(Result.success(
                """{"actions":[{"action":"CREATE","openAt":"2026-12-14 18:00","cutoffAt":"2026-12-15 10:30","summary":"明天午饭开团"}]}""",
            ))
            val saves = RecordingSavePort()
            val capture = GroupBuyCaptureService(
                merchants, leads, groupBuys, clock,
                watchSources = watchSources, l2Client = l2, activitySavedPort = saves,
            )
            val messages = listOf(
                "@所有人 明天午饭开团，10:30 截单",
                "@所有人 明天午饭配送改到 11:50",
                "@所有人 已经到南门，请来取餐",
                "@所有人 周年抽奖，欢迎参与",
            )
            val consumer = DurableInboxConsumerService(
                DurableInboxRepository(database, clock), capture, FakeInboxScheduler(), clock, auditRepository, watchSources,
            )
            val listener = NotificationCaptureOrchestrator(capture, auditRepository, preferences, inboxEnqueuer = consumer)
            messages.forEachIndexed { id, body ->
                listener.handle(snap(title = group, text = body, id = id))
                clock.advanceByMillis(1)
            }
            consumer.processDue()
            if (mode.usesAi) {
                val text = l2.calls.single().text
                assertThat(text).contains("明天午饭开团")
                assertThat(text).doesNotContain("配送改到")
                assertThat(text).doesNotContain("来取餐")
                assertThat(text).doesNotContain("抽奖")
            } else assertThat(l2.calls).isEmpty()
            val lunch = groupBuys.listActivitiesForMerchant(merchantId).single()
            val audits = auditRepository.observeLogs().first().filter { it.title == group }
            assertThat(audits.single { it.outcome == "AutoPromoted" }.activityId).isEqualTo(lunch.id)
            assertThat(audits.single { it.outcome == "DeliveryUpdated" }.activityId).isEqualTo(lunch.id)
            assertWithMessage("$mode $trigger").that(lunch.deliveryStartEpochMillis).isEqualTo(millis(2026, 12, 15, 11, 50))
            assertThat(lunch.pickupAtEpochMillis).isNull()
            assertThat(lunch.cutoffAtEpochMillis).isEqualTo(millis(2026, 12, 15, 10, 30))
            assertThat(lunch.bookingState).isEqualTo(BookingState.ACCEPTING)
            assertThat(leads.observePendingLeads().first()).isEmpty()
            assertThat(saves.saved.size).isAtMost(1)
        }
    }

    @Test
    fun deliveryChangeKeepsSeparatePickupAndCutoffAndDoesNotTriggerAnotherReminder() = runTest {
        clock.setMillis(millis(2026, 12, 14, 18, 0))
        val merchant = createMerchant().merchant.id
        watchSources.save(merchant, "午餐群", WatchSourceType.GROUP_CHAT)
        val lunch = groupBuys.upsert(GroupBuyActivityDraft(
            merchantId = merchant, mealDateEpochDay = LocalDate.of(2026, 12, 15).toEpochDay(),
            mealSlot = CampusMealSlot.LUNCH, cutoffAtEpochMillis = millis(2026, 12, 15, 10, 30),
            deliveryStartEpochMillis = millis(2026, 12, 15, 11, 30),
            deliveryEndEpochMillis = millis(2026, 12, 15, 11, 55),
            pickupAtEpochMillis = millis(2026, 12, 15, 12, 10), summary = "午餐",
            autoCaptured = true, timeSource = TimeSource.LOCAL_RULE,
        ))
        val alerts = RecordingAlertPort()
        val saves = RecordingSavePort()
        val capture = GroupBuyCaptureService(
            merchants, leads, groupBuys, clock,
            watchSources = watchSources, alerts = alerts, activitySavedPort = saves,
        )
        val listener = NotificationCaptureOrchestrator(capture, auditRepository, preferences)
        val change = snap(title = "午餐群", text = "明天午餐配送改到11:50")
        listener.handle(change)
        val audit = auditRepository.observeLogs().first().single()
        assertThat(audit.outcome).isEqualTo("DeliveryUpdated")
        assertThat(audit.activityId).isEqualTo(lunch.id)
        assertThat(audit.rejectReason).isNull()
        assertThat(listener.handle(change).outcome).isEqualTo(GroupBuyCaptureOutcome.FulfillmentIgnored)
        assertThat(groupBuys.getAllActivities()).containsExactly(
            lunch.copy(deliveryStartEpochMillis = millis(2026, 12, 15, 11, 50)),
        )
        assertThat(saves.saved).isEmpty()
        assertThat(alerts.alerts).isEmpty()
    }

    @Test
    fun deliveryChangeSkipsAmbiguousOrManuallyEditedLunch() = runTest {
        clock.setMillis(millis(2026, 12, 14, 18, 0))
        val merchant = createMerchant().merchant.id
        watchSources.save(merchant, "午餐群", WatchSourceType.GROUP_CHAT)
        val lunch = GroupBuyActivityDraft(
            merchantId = merchant, mealDateEpochDay = LocalDate.of(2026, 12, 15).toEpochDay(),
            mealSlot = CampusMealSlot.LUNCH, cutoffAtEpochMillis = millis(2026, 12, 15, 10, 30),
            pickupAtEpochMillis = millis(2026, 12, 15, 12, 0), summary = "我的取餐时间",
        )
        val manual = groupBuys.upsert(lunch)
        val message = "明天午餐配送改到11:50"
        sink.ingestNotification("午餐群", "before", message, now)
        assertThat(groupBuys.getAllActivities()).containsExactly(manual)
        val second = groupBuys.upsert(lunch.copy(autoCaptured = true, timeSource = TimeSource.LOCAL_RULE))
        sink.ingestNotification("午餐群", "after", message, now)
        assertThat(groupBuys.getAllActivities()).containsExactly(manual, second)
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    @Test
    fun hostedDoesNotTurnBareMentionsRulesOrPickupIntoAnOffer() = runTest {
        val merchantId = createMerchant().merchant.id
        val source = watchSources.save(merchantId, "午餐群", WatchSourceType.GROUP_CHAT, parseMode = ParseMode.AI_HOSTED)
        val l2 = FakeL2ParserClient(Result.success("""{"actions":[{"action":"CREATE","summary":"午餐开团"}]}"""))
        val capture = GroupBuyCaptureService(
            merchants, leads, groupBuys, clock, watchSources = watchSources, l2Client = l2,
        )
        val bodies = listOf(
            "小王：@所有人", "[有人@我]", "阿莉：@我", "群公告", "群公告：禁止发广告",
            "小王：群公告：本群禁止广告", "@所有人 明天午餐配送改到11:50", "已经到南门，请来取餐",
            "小王：", "@全体成员 [群公告]", "群规：禁止私自开团", "小王：商品上新通知",
            "@所有人 周年抽奖，欢迎参与", "小王：@所有人 [图片]", "阿莉：[小程序]",
        )
        val batch = bodies.map { HostedBatchMessage(it, it, now, null, false) }
        capture.ingestHostedBatch(HostedBatchRequest(source.sourceName, batch, emptyList()))
        assertThat(groupBuys.getAllActivities()).isEmpty()
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(l2.calls).isEmpty()
    }

    @Test
    fun deliveryChangeWithoutMatchingActivity_doesNotCreateLeadOrActivity() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id,
            "甜品福利群",
            WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
        )

        orchestrator.handle(
            snap(title = "甜品福利群", text = "@所有人 明天午餐配送改到 11:50", id = 93),
        )

        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(leads.observePendingLeads().first()).isEmpty()
    }

    @Test
    fun groupMemberQuestion_viaOrchestrator_isDropped() = runTest {
        val result = orchestrator.handle(
            snap(title = "闲聊群", text = "请问明天还有团吗？", id = 51),
        )

        assertThat(result.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun genericCard_viaOrchestrator_isDropped() = runTest {
        val result = orchestrator.handle(
            snap(title = "某群", text = "[小程序] 本店精选55件口碑好物，快来进店选购吧！", id = 52),
        )

        assertThat(result.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
    }

    @Test
    fun crossDayNotice_leadSlotsAnchorMealDateAndKeepRawSourceText() = runTest {
        // AC2 + AC4：跨日通知经编排落线索后，截单候选落在正文明确用餐日，且每条候选保留原文片段。
        val result = orchestrator.handle(
            snap(
                title = "未收录群",
                text = "12.11 周五午餐接龙开始啦，11:10-11:50 取餐，10:30 截单",
                id = 61,
            ),
        )

        val lead = (result.outcome as GroupBuyCaptureOutcome.LeadCreated).lead
        val slots = lead.slots
        assertThat(slots).isNotEmpty()
        val cutoff = slots.first { it.cutoffMinuteOfDay == 10 * 60 + 30 }
        assertThat(cutoff.dateEpochDay).isEqualTo(LocalDate.of(2025, 12, 11).toEpochDay())
        assertThat(cutoff.dateEpochDay).isNotEqualTo(clock.today().toEpochDay())
        slots.forEach { slot ->
            assertWithMessage("线索候选必须能追溯到来源原文片段")
                .that(slot.rawText?.isNotBlank())
                .isTrue()
        }
    }

    @Test
    fun ambiguousSessions_viaOrchestrator_keepsLeadCandidatesWithoutAutoPromote() = runTest {
        // AC5：多场并存无法唯一定位时，保留全部候选线索，不静默选第一场，也不自动建活动。
        val result = orchestrator.handle(
            snap(
                title = "未收录群",
                text = "12.11 午餐接龙 11:10-11:50 取餐，10:30 截单；12.12 午餐接龙 11:10-11:50 取餐",
                id = 62,
            ),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
        val lead = (result.outcome as GroupBuyCaptureOutcome.LeadCreated).lead
        assertThat(lead.slots.size).isGreaterThan(1)
        // 两场分属不同用餐日，全部候选保留在线索上，不静默取第一场归场。
        assertThat(lead.slots.map { it.dateEpochDay }.distinct())
            .containsExactly(
                LocalDate.of(2025, 12, 11).toEpochDay(),
                LocalDate.of(2025, 12, 12).toEpochDay(),
            )
        assertThat(groupBuys.observeActivities().first()).isEmpty()
    }

    @Test
    fun unboundGroupClearOpen_viaOrchestrator_leavesSilentLeadWithReason() = runTest {
        val result = orchestrator.handle(
            snap(title = "未收录群", text = "栗子泥面包团：明天 12:00 开团", id = 53),
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)
        val lead = result.outcome as GroupBuyCaptureOutcome.LeadCreated
        assertThat(lead.silent).isTrue()
        assertThat(lead.reason).isNotNull()
        assertThat(lead.reason).isNotEmpty()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
    }

    @Test
    fun orderStatusNotice_countsBySource_withoutLeadActivityOrAuditLog() = runTest {
        val cases = listOf("群接龙: 下单成功", "快团团: 订单已提交")
        cases.forEachIndexed { index, body ->
            val result = orchestrator.handle(
                snap(title = "服务通知", text = body, id = 60 + index),
            )
            assertThat(result.outcome).isNull()
            assertThat((result.decision as ChannelDecision.Rejected).reason)
                .isEqualTo(RejectReason.ORDER_STATUS_NOTICE)
        }

        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
        // 来源级计数按来源 App 包名归集；健康卡只留元数据，不落标题 / 正文 / 群名。
        assertThat(orchestrator.filteredNoiseCounts()).containsEntry("com.tencent.mm", 2)
        val health = preferences.observeNotificationHealth().first()
        assertThat(health.latestOrNull?.sourceAppPackage).isEqualTo("com.tencent.mm")
        assertThat(health.latestOrNull?.bodyPresent).isTrue()
        assertThat(preferences.readNotificationHealthJson()).doesNotContain("下单成功")
    }

    @Test
    fun mixedBatch_onlyOrderStatusTemplateIsFiltered() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)

        val boundGroupOpen = orchestrator.handle(
            snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 70),
        )
        assertThat(boundGroupOpen.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)

        val plainOpen = orchestrator.handle(
            snap(title = "面包群", text = "面包商家B：明天 12:00 开团", id = 71),
        )
        assertThat(plainOpen.outcome).isNotEqualTo(GroupBuyCaptureOutcome.Ignored)

        val noise = orchestrator.handle(
            snap(title = "服务通知", text = "群接龙: 下单成功", id = 72),
        )
        assertThat((noise.decision as ChannelDecision.Rejected).reason)
            .isEqualTo(RejectReason.ORDER_STATUS_NOTICE)

        val leads = leads.observePendingLeads().first()
        val activities = groupBuys.observeActivities().first()
        assertThat(leads.all { it.rawText?.contains("下单成功") != true }).isTrue()
        assertThat(activities.all { it.summary?.contains("下单成功") != true }).isTrue()
        // 并列样本里只有订单状态模板被过滤；计数按来源 App 包名归集为 1。
        assertThat(orchestrator.filteredNoiseCounts()).containsEntry("com.tencent.mm", 1)
    }

    //region 明确停接：唯一场次关闭、不可唯一定位留线索、倒计时不停接

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun millis(y: Int, m: Int, d: Int, h: Int, minute: Int): Long =
        LocalDate.of(y, m, d).atTime(h, minute).atZone(zone).toInstant().toEpochMilli()

    /** 停接表驱动用例的独立内存仓库，避免用例间活动 / 线索互相污染定位。 */
    private class StopRepos(
        val merchants: MerchantRepository,
        val groupBuys: GroupBuyRepository,
        val leads: CaptureLeadRepository,
        val watchSources: WatchSourceRepository,
        val database: CampusEatsDatabase,
    )

    private fun newRepos(): StopRepos {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val merchants = MerchantRepository(db, clock)
        val groupBuys = GroupBuyRepository(db, clock)
        val leads = CaptureLeadRepository(db, clock, groupBuys)
        val watchSources = WatchSourceRepository(db, clock)
        return StopRepos(merchants, groupBuys, leads, watchSources, db)
    }

    private suspend fun StopRepos.createBoundMerchant(name: String): MerchantProfile = merchants.createMerchant(
        MerchantDraft(
            name = name,
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.TO_EXPLORE,
            channels = listOf(
                ChannelEntryDraft(
                    platform = com.campuseats.storage.ChannelPlatform.WECHAT_GROUP,
                    label = "群接龙",
                    rawTarget = "campus-eats://group/$name",
                    isPreferred = true,
                ),
            ),
        )
    )

    private suspend fun StopRepos.boboWindows(merchantId: String) {
        merchants.updateBookingWindow(
            merchantId, CampusMealSlot.LUNCH,
            MealBookingWindow(openMinuteOfDay = 19 * 60, cutoffMinuteOfDay = 10 * 60 + 30, openDayOffset = 1),
        )
        merchants.updateBookingWindow(
            merchantId, CampusMealSlot.DINNER,
            MealBookingWindow(openMinuteOfDay = 12 * 60 + 30, cutoffMinuteOfDay = 14 * 60 + 30),
        )
    }

    private suspend fun StopRepos.seedActivity(
        merchantId: String,
        date: LocalDate,
        slot: CampusMealSlot,
        openAt: Long?,
        cutoffAt: Long?,
        pickupAt: Long? = null,
        summary: String,
    ): GroupBuyActivity = groupBuys.upsertAutoCaptured(
        GroupBuyActivityDraft(
            merchantId = merchantId,
            openAtEpochMillis = openAt,
            cutoffAtEpochMillis = cutoffAt,
            pickupAtEpochMillis = pickupAt,
            summary = summary,
            mealDateEpochDay = date.toEpochDay(),
            mealSlot = slot,
        )
    )!!

    private fun StopRepos.buildService(
        dismissal: RecordingDismissalPort,
        savePort: GroupBuyActivitySavePort = NoOpGroupBuyActivitySavePort,
        alertPort: CaptureAlertPort = NoOpCaptureAlertPort,
    ): GroupBuyCaptureService = GroupBuyCaptureService(
        merchants = merchants,
        leadRepository = leads,
        groupBuyRepository = groupBuys,
        clock = clock,
        globalKeywordsProvider = { preferences.observePreferences().first().globalKeywords },
        watchSources = watchSources,
        dismissalPort = dismissal,
        activitySavedPort = savePort,
        alerts = alertPort,
    )

    private enum class ExpectedOutcome { CLOSED_EXISTING, LEAD_CREATED, CUTOFF_UPDATED }

    private class StopClosureCase(
        val name: String,
        val title: String,
        val body: String,
        val clockMillis: Long,
        val expectation: ExpectedOutcome,
        val expectedReason: StopClosureLocatability? = null,
        val seed: suspend StopRepos.() -> List<GroupBuyActivity>,
    )

    @Test
    fun stopClosure_tableDriven_assertsActivityLeadAndReminderSync() = runTest {
        val cases = listOf(
            StopClosureCase(
                name = "唯一午餐场次停接，同商家晚餐保持可订",
                title = "波波福利群",
                body = "波波团餐：10.10 午餐已截单，停止接单",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = ExpectedOutcome.CLOSED_EXISTING,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    val lunch = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                        openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                        summary = "10.10 午餐",
                    )
                    val dinner = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.DINNER,
                        openAt = millis(2025, 10, 10, 17, 30), cutoffAt = millis(2025, 10, 10, 19, 0),
                        summary = "10.10 晚餐",
                    )
                    listOf(lunch, dinner)
                },
            ),
            StopClosureCase(
                name = "多场并存只留线索，不静默选一场关闭",
                title = "波波福利群",
                body = "波波团餐：现在停接",
                clockMillis = millis(2025, 10, 10, 13, 0),
                expectation = ExpectedOutcome.LEAD_CREATED,
                expectedReason = StopClosureLocatability.MULTIPLE_MATCHING_ACTIVITIES,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    val lunch = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                        openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                        summary = "10.10 午餐",
                    )
                    val dinner = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.DINNER,
                        openAt = millis(2025, 10, 10, 17, 30), cutoffAt = millis(2025, 10, 10, 19, 0),
                        summary = "10.10 晚餐",
                    )
                    listOf(lunch, dinner)
                },
            ),
            StopClosureCase(
                name = "只有日期无午晚餐，落待确认线索",
                title = "波波福利群",
                body = "波波团餐：10.10 已截单，停止接单",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = ExpectedOutcome.LEAD_CREATED,
                expectedReason = StopClosureLocatability.DATE_ONLY_NO_MEAL_SLOT,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    listOf(
                        seedActivity(
                            merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                            openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                            summary = "10.10 午餐",
                        ),
                    )
                },
            ),
            StopClosureCase(
                name = "只有午晚餐无明确日期，落待确认线索",
                title = "波波福利群",
                body = "波波团餐：午餐已停接",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = ExpectedOutcome.LEAD_CREATED,
                expectedReason = StopClosureLocatability.MEAL_SLOT_ONLY_NO_DATE,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    listOf(
                        seedActivity(
                            merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                            openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                            summary = "10.10 午餐",
                        ),
                    )
                },
            ),
            StopClosureCase(
                name = "未绑定来源只落静默线索",
                title = "未收录群",
                body = "栗子泥面包团：现在停接",
                clockMillis = millis(2025, 10, 10, 13, 0),
                expectation = ExpectedOutcome.LEAD_CREATED,
                expectedReason = StopClosureLocatability.SOURCE_NOT_BOUND,
                seed = { emptyList() },
            ),
            StopClosureCase(
                name = "倒计时只更新截单时间，不触发停接",
                title = "波波福利群",
                body = "波波团餐：还有 10 分钟截单",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = ExpectedOutcome.CUTOFF_UPDATED,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    listOf(
                        seedActivity(
                            merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                            openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                            summary = "10.10 午餐",
                        ),
                    )
                },
            ),
            StopClosureCase(
                name = "跨午夜窗口内的明天午餐唯一定位停接",
                title = "波波福利群",
                body = "波波团餐：明天午餐已停接",
                clockMillis = millis(2025, 10, 9, 20, 0),
                expectation = ExpectedOutcome.CLOSED_EXISTING,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    boboWindows(merchant.merchant.id)
                    listOf(
                        seedActivity(
                            merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                            openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                            summary = "10.10 午餐",
                        ),
                    )
                },
            ),
            StopClosureCase(
                name = "跨日未来日期只关闭对应场次",
                title = "波波福利群",
                body = "波波团餐：12.11 午餐已截单，停止接单",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = ExpectedOutcome.CLOSED_EXISTING,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    val target = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 12, 11), CampusMealSlot.LUNCH,
                        openAt = millis(2025, 12, 11, 10, 0), cutoffAt = millis(2025, 12, 11, 10, 30),
                        summary = "12.11 午餐",
                    )
                    val other = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 12, 12), CampusMealSlot.LUNCH,
                        openAt = millis(2025, 12, 12, 10, 0), cutoffAt = millis(2025, 12, 12, 10, 30),
                        summary = "12.12 午餐",
                    )
                    listOf(target, other)
                },
            ),
            StopClosureCase(
                name = "预订窗口边界外无定位，落待确认线索",
                title = "波波福利群",
                body = "波波团餐：现在停接",
                clockMillis = millis(2025, 10, 10, 11, 0),
                expectation = ExpectedOutcome.LEAD_CREATED,
                expectedReason = StopClosureLocatability.NO_SLOT_IDENTITY,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    boboWindows(merchant.merchant.id)
                    emptyList()
                },
            ),
            StopClosureCase(
                name = "身份完整但作用域内无可关闭活动，落待确认线索",
                title = "波波福利群",
                body = "波波团餐：10.10 午餐已截单，停止接单",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = ExpectedOutcome.LEAD_CREATED,
                expectedReason = StopClosureLocatability.NO_MATCHING_ACTIVITY,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    listOf(
                        seedActivity(
                            merchant.merchant.id, LocalDate.of(2025, 10, 11), CampusMealSlot.LUNCH,
                            openAt = millis(2025, 10, 11, 10, 0), cutoffAt = millis(2025, 10, 11, 10, 30),
                            summary = "10.11 午餐",
                        ),
                    )
                },
            ),
        )

        cases.forEachIndexed { index, case ->
            clock.setMillis(case.clockMillis)
            val repos = newRepos()
            try {
                val seeded = case.seed(repos)
                val dismissal = RecordingDismissalPort()
                val service = repos.buildService(dismissal)
                val subject = NotificationCaptureOrchestrator(
                    sink = service,
                    auditRepository = auditRepository,
                    preferences = preferences,
                )

                val beforeTimes = seeded.associate {
                    it.id to Triple(it.openAtEpochMillis, it.cutoffAtEpochMillis, it.pickupAtEpochMillis)
                }

                val result = subject.handle(snap(title = case.title, text = case.body, id = 200 + index))

                when (case.expectation) {
                    ExpectedOutcome.CLOSED_EXISTING -> {
                        val closed = result.outcome as GroupBuyCaptureOutcome.ClosedExisting
                        assertThat(closed.activities).hasSize(1)
                        val target = repos.groupBuys.getActivity(closed.activities.first().id)!!
                        assertThat(target.isClosed).isTrue()
                        assertThat(target.bookingState).isEqualTo(BookingState.CLOSED)
                        // 人工开团 / 截单 / 取餐时间不被停接联动改写。
                        val before = beforeTimes[target.id]!!
                        assertThat(target.openAtEpochMillis).isEqualTo(before.first)
                        assertThat(target.cutoffAtEpochMillis).isEqualTo(before.second)
                        assertThat(target.pickupAtEpochMillis).isEqualTo(before.third)
                        assertThat(dismissal.dismissed).containsExactly(target.id)
                        assertThat(repos.leads.observePendingLeads().first()).isEmpty()
                        // 同商家其他场次状态与可订性不变。
                        seeded.filterNot { it.id == target.id }.forEach { other ->
                            val reloaded = repos.groupBuys.getActivity(other.id)!!
                            assertThat(reloaded.isClosed).isFalse()
                            assertThat(reloaded.bookingState).isEqualTo(other.bookingState)
                            val otherBefore = beforeTimes[other.id]!!
                            assertThat(reloaded.openAtEpochMillis).isEqualTo(otherBefore.first)
                            assertThat(reloaded.cutoffAtEpochMillis).isEqualTo(otherBefore.second)
                            assertThat(reloaded.pickupAtEpochMillis).isEqualTo(otherBefore.third)
                        }
                    }
                    ExpectedOutcome.LEAD_CREATED -> {
                        val lead = result.outcome as GroupBuyCaptureOutcome.LeadCreated
                        assertThat(lead.reasonCode).isEqualTo(case.expectedReason)
                        assertWithMessage("线索必须保留停接正文片段")
                            .that(lead.lead.rawText).isNotNull()
                        assertThat(lead.lead.rawText).contains(case.body.lineSequence().first())
                        assertThat(dismissal.dismissed).isEmpty()
                        seeded.forEach { activity ->
                            val reloaded = repos.groupBuys.getActivity(activity.id)!!
                            assertThat(reloaded.isClosed).isFalse()
                        }
                    }
                    ExpectedOutcome.CUTOFF_UPDATED -> {
                        val cutoff = result.outcome as GroupBuyCaptureOutcome.CutoffUpdated
                        val activity = repos.groupBuys.getActivity(cutoff.activity.id)!!
                        assertThat(activity.isClosed).isFalse()
                        assertThat(activity.isAccepting).isTrue()
                        assertThat(dismissal.dismissed).isEmpty()
                    }
                }
            } finally {
                repos.database.close()
            }
        }
    }

    private class RecordingDismissalPort : GroupBuyDismissalPort {
        val dismissed = mutableListOf<String>()
        override suspend fun dismissActivity(activityId: String) { dismissed += activityId }
    }

    //region 截单倒计时：唯一场次更新截单、多场只留线索、不误停接、提醒次数可观察

    private enum class CountdownExpectation { CUTOFF_UPDATED, LEAD_CREATED }

    private class CountdownCase(
        val name: String,
        val title: String,
        val body: String,
        val clockMillis: Long,
        val expectation: CountdownExpectation,
        val expectedCutoff: Long?,
        val expectedReschedules: Int,
        val expectedAlerts: Int,
        val seed: suspend StopRepos.() -> List<GroupBuyActivity>,
    )

    @Test
    fun countdownCutoff_tableDriven_assertsActivityCountStateCutoffAndReminders() = runTest {
        val cases = listOf(
            CountdownCase(
                name = "带配菜补充的倒计时仍更新截单",
                title = "波波福利群",
                body = "波波团餐：@所有人 今天午餐配菜换成青菜，还有 10 分钟截单",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = CountdownExpectation.CUTOFF_UPDATED,
                expectedCutoff = millis(2025, 10, 10, 10, 30),
                expectedReschedules = 1,
                expectedAlerts = 1,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    listOf(
                        seedActivity(
                            merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                            openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                            summary = "10.10 午餐",
                        ),
                    )
                },
            ),
            CountdownCase(
                name = "唯一场次只更新截单时间，保持接单并重排一次提醒",
                title = "波波福利群",
                body = "波波团餐：还有 10 分钟截单",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = CountdownExpectation.CUTOFF_UPDATED,
                expectedCutoff = millis(2025, 10, 10, 10, 30),
                expectedReschedules = 1,
                expectedAlerts = 1,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    listOf(
                        seedActivity(
                            merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                            openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                            summary = "10.10 午餐",
                        ),
                    )
                },
            ),
            CountdownCase(
                name = "晚餐倒计时只更新晚餐，午餐场次与截单时刻保持不变",
                title = "波波福利群",
                body = "波波团餐：晚餐还有 10 分钟截单",
                clockMillis = millis(2025, 10, 10, 18, 0),
                expectation = CountdownExpectation.CUTOFF_UPDATED,
                expectedCutoff = millis(2025, 10, 10, 18, 10),
                expectedReschedules = 1,
                expectedAlerts = 1,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    val lunch = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                        openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                        summary = "10.10 午餐",
                    )
                    val dinner = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.DINNER,
                        openAt = millis(2025, 10, 10, 17, 30), cutoffAt = millis(2025, 10, 10, 19, 0),
                        summary = "10.10 晚餐",
                    )
                    listOf(lunch, dinner)
                },
            ),
            CountdownCase(
                name = "午晚两场并存只落线索，不新建活动、不误停接、不重复提醒",
                title = "波波福利群",
                body = "波波团餐：还有 10 分钟截单",
                clockMillis = millis(2025, 10, 10, 13, 0),
                expectation = CountdownExpectation.LEAD_CREATED,
                expectedCutoff = null,
                expectedReschedules = 0,
                expectedAlerts = 0,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    val lunch = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.LUNCH,
                        openAt = millis(2025, 10, 10, 10, 0), cutoffAt = millis(2025, 10, 10, 10, 30),
                        summary = "10.10 午餐",
                    )
                    val dinner = seedActivity(
                        merchant.merchant.id, LocalDate.of(2025, 10, 10), CampusMealSlot.DINNER,
                        openAt = millis(2025, 10, 10, 17, 30), cutoffAt = millis(2025, 10, 10, 19, 0),
                        summary = "10.10 晚餐",
                    )
                    listOf(lunch, dinner)
                },
            ),
            CountdownCase(
                name = "人工锁定场次倒计时不覆盖，落静默线索",
                title = "波波福利群",
                body = "波波团餐：还有 10 分钟截单",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = CountdownExpectation.LEAD_CREATED,
                expectedCutoff = null,
                expectedReschedules = 0,
                expectedAlerts = 0,
                seed = {
                    val merchant = createBoundMerchant("波波团餐")
                    watchSources.save(merchant.merchant.id, "波波福利群", WatchSourceType.GROUP_CHAT)
                    val manual = groupBuys.upsert(
                        GroupBuyActivityDraft(
                            merchantId = merchant.merchant.id,
                            openAtEpochMillis = millis(2025, 10, 10, 10, 0),
                            cutoffAtEpochMillis = millis(2025, 10, 10, 10, 30),
                            summary = "人工确认场次",
                            mealDateEpochDay = LocalDate.of(2025, 10, 10).toEpochDay(),
                            mealSlot = CampusMealSlot.LUNCH,
                        ),
                    )
                    listOf(manual)
                },
            ),
            CountdownCase(
                name = "未绑定来源倒计时只落静默线索，不建活动也不提醒",
                title = "未收录群",
                body = "栗子泥面包团：还有 10 分钟截单",
                clockMillis = millis(2025, 10, 10, 10, 20),
                expectation = CountdownExpectation.LEAD_CREATED,
                expectedCutoff = null,
                expectedReschedules = 0,
                expectedAlerts = 0,
                seed = { emptyList() },
            ),
        )

        cases.forEachIndexed { index, case ->
            clock.setMillis(case.clockMillis)
            val repos = newRepos()
            try {
                val seeded = case.seed(repos)
                val dismissal = RecordingDismissalPort()
                val savePort = RecordingSavePort()
                val alertPort = RecordingAlertPort()
                val service = repos.buildService(dismissal, savePort, alertPort)
                val subject = NotificationCaptureOrchestrator(
                    sink = service,
                    auditRepository = auditRepository,
                    preferences = preferences,
                )

                val beforeCutoffs = seeded.associate { it.id to it.cutoffAtEpochMillis }
                val result = subject.handle(snap(title = case.title, text = case.body, id = 300 + index))
                val activities = repos.groupBuys.observeActivities().first()

                // 外部可观察行为：活动数量不因倒计时消息新增或复制出估算 / 已停接的重复活动。
                assertThat(activities).hasSize(seeded.size)

                when (case.expectation) {
                    CountdownExpectation.CUTOFF_UPDATED -> {
                        val cutoff = result.outcome as GroupBuyCaptureOutcome.CutoffUpdated
                        val target = repos.groupBuys.getActivity(cutoff.activity.id)!!
                        assertThat(target.isClosed).isFalse()
                        assertThat(target.isAccepting).isTrue()
                        assertThat(target.bookingState).isEqualTo(BookingState.ACCEPTING)
                        assertThat(target.cutoffAtEpochMillis).isEqualTo(case.expectedCutoff)
                        assertThat(target.cutoffIsEstimated).isFalse()
                        assertThat(target.timeSource).isEqualTo(TimeSource.LOCAL_RULE)
                        assertThat(savePort.saved).hasSize(case.expectedReschedules)
                        assertThat(savePort.saved).containsExactly(target.id)
                        assertThat(alertPort.alerts).hasSize(case.expectedAlerts)
                        assertThat(dismissal.dismissed).isEmpty()
                        // A new consumer cannot rely on the previous instance's banner cooldown.
                        val restarted = NotificationCaptureOrchestrator(
                            sink = repos.buildService(dismissal, savePort, alertPort),
                            auditRepository = auditRepository,
                            preferences = preferences,
                        )
                        restarted.handle(snap(title = case.title, text = case.body, id = 400 + index))
                        assertThat(savePort.saved).containsExactly(target.id)
                        assertThat(alertPort.alerts).hasSize(case.expectedAlerts)
                        // 未被定位的其他场次：停接状态与截单时刻原样保留。
                        seeded.filterNot { it.id == target.id }.forEach { other ->
                            val reloaded = repos.groupBuys.getActivity(other.id)!!
                            assertThat(reloaded.isClosed).isFalse()
                            assertThat(reloaded.cutoffAtEpochMillis).isEqualTo(beforeCutoffs[other.id])
                        }
                    }
                    CountdownExpectation.LEAD_CREATED -> {
                        val lead = result.outcome as GroupBuyCaptureOutcome.LeadCreated
                        assertThat(savePort.saved).isEmpty()
                        assertThat(alertPort.alerts).hasSize(case.expectedAlerts)
                        assertThat(dismissal.dismissed).isEmpty()
                        seeded.forEach { activity ->
                            val reloaded = repos.groupBuys.getActivity(activity.id)!!
                            assertThat(reloaded.isClosed).isFalse()
                            assertThat(reloaded.cutoffAtEpochMillis).isEqualTo(beforeCutoffs[activity.id])
                        }
                        assertThat(repos.leads.observePendingLeads().first()).isNotEmpty()
                        if (case.name.startsWith("人工锁定") || case.name.startsWith("未绑定来源")) {
                            assertThat(lead.silent).isTrue()
                        }
                    }
                }
            } finally {
                repos.database.close()
            }
        }
    }

    @Test
    fun boundGroupClearOpenThroughOrchestrator_promotesActivityWithoutPendingLead() = runTest {
        val target = createMerchant("甜品商家A")
        watchSources.save(target.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)

        val result = orchestrator.handle(
            snap(title = "甜品福利群", text = "甜品商家A：明天 11:30 开团，栗子泥奶酪球", id = 192)
        )

        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        assertThat(groupBuys.observeActivities().first()).hasSize(1)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        val logs = auditRepository.observeLogs().first()
        assertThat(logs).hasSize(1)
    }

    @Test
    fun unboundChatWithoutFeature_afterOpenLead_isIgnoredWithoutLeadTextOrAuditLog_zeroAi() = runTest {
        val l2 = FakeL2ParserClient()
        val aiSink = GroupBuyCaptureService(
            merchants = merchants,
            leadRepository = leads,
            groupBuyRepository = groupBuys,
            clock = clock,
            globalKeywordsProvider = { preferences.observePreferences().first().globalKeywords },
            watchSources = watchSources,
            l2Client = l2,
        )
        val aiOrchestrator = NotificationCaptureOrchestrator(
            sink = aiSink,
            auditRepository = auditRepository,
            preferences = preferences,
        )

        val open = aiOrchestrator.handle(
            snap(text = "甜品商家A：明天 11:40 开团下单", id = 1),
        )
        assertThat(open.outcome).isInstanceOf(GroupBuyCaptureOutcome.LeadCreated::class.java)

        clock.advanceByMillis(14_000L)
        val chat = aiOrchestrator.handle(
            snap(text = "[T3] 今天天气不错哈哈哈", id = 2),
        )

        // 未命中开团 / 接龙 / 截单特征的闲聊：不落第二条线索、不追加进既有线索正文、不写捕获日志。
        assertThat(chat.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        val pending = leads.observePendingLeads().first()
        assertThat(pending).hasSize(1)
        assertThat(pending.single().rawText).doesNotContain("天气")
        assertThat(pending.single().rawText).doesNotContain("哈哈")
        assertThat(auditRepository.observeLogs().first()).hasSize(1)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun plainChatAlone_isIgnoredWithoutLeadAuditLogOrAiCall() = runTest {
        val l2 = FakeL2ParserClient()
        val aiSink = GroupBuyCaptureService(
            merchants = merchants,
            leadRepository = leads,
            groupBuyRepository = groupBuys,
            clock = clock,
            globalKeywordsProvider = { preferences.observePreferences().first().globalKeywords },
            watchSources = watchSources,
            l2Client = l2,
        )
        val aiOrchestrator = NotificationCaptureOrchestrator(
            sink = aiSink,
            auditRepository = auditRepository,
            preferences = preferences,
        )

        val result = aiOrchestrator.handle(
            snap(text = "[T3] 今天天气不错哈哈哈", id = 1),
        )

        assertThat(result.outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun atAllWithoutFeatureKeywords_stillLandsLead_withoutAiCall() = runTest {
        val l2 = FakeL2ParserClient()
        val aiSink = GroupBuyCaptureService(
            merchants = merchants,
            leadRepository = leads,
            groupBuyRepository = groupBuys,
            clock = clock,
            globalKeywordsProvider = { preferences.observePreferences().first().globalKeywords },
            watchSources = watchSources,
            l2Client = l2,
        )
        val aiOrchestrator = NotificationCaptureOrchestrator(
            sink = aiSink,
            auditRepository = auditRepository,
            preferences = preferences,
        )

        // @所有人 是明确的召集信号：正文不含开团 / 接龙 / 截单词也应留线索，方便用户回看。
        val result = aiOrchestrator.handle(
            snap(text = "@所有人 下午的取餐点改到3栋楼下", id = 2),
        )

        assertThat(result.outcome).isNotEqualTo(GroupBuyCaptureOutcome.Ignored)
        val pending = leads.observePendingLeads().first()
        assertThat(pending).hasSize(1)
        assertThat(pending.single().rawText).contains("3栋楼下")
        assertThat(l2.callCount).isEqualTo(0)
    }

    private class FakeDismissPort(
        var outcome: DismissOutcome = DismissOutcome.DISMISSED,
    ) : NotificationDismissPort {
        val requests = mutableListOf<NotificationDismissRequest>()
        override fun dismiss(request: NotificationDismissRequest): DismissOutcome {
            requests += request
            return outcome
        }
    }

    private class FakeGroupBuyReminderPort : GroupBuyReminderPort {
        val messages = mutableListOf<GroupBuyReminderMessage>()
        override fun schedule(triggerAtEpochMillis: Long, message: GroupBuyReminderMessage) = Unit
        override fun cancel(reminderId: String) = Unit
        override fun cancelAll() = Unit
        override fun notifyNow(message: GroupBuyReminderMessage) {
            messages += message
        }
    }

    private fun buildOrchestrator(
        dismissPort: NotificationDismissPort,
        deliveryService: DeliveryTrackingService? = deliveryTrackingService,
        reminder: GroupBuyReminderPort = reminderPort,
    ) = NotificationCaptureOrchestrator(
        sink = sink,
        auditRepository = auditRepository,
        preferences = preferences,
        watchSources = watchSources,
        dismissPort = dismissPort,
        deliveryTrackingService = deliveryService,
        groupBuyReminderPort = reminder,
        clock = clock,
    )

    @Test
    fun ownPointArrival_notifiesAndKeepsOriginal() = runTest {
        val activity = setupJoinedSource()
        val dismiss = FakeDismissPort()
        val orch = buildOrchestrator(dismiss)

        orch.handle(snap(title = "午餐群", text = "三饭已到", id = 1))

        assertThat(reminderPort.messages).hasSize(1)
        val message = reminderPort.messages.single()
        assertThat(message.activityIds).containsExactly(activity.id)
        assertThat(message.body).contains("三饭")
        assertThat(message.body).contains("已到")
        val events = groupBuys.listDeliveryEvents(activity.id)
        assertThat(events).hasSize(1)
        assertThat(events.single().stage).isEqualTo(DeliveryStage.ARRIVED)
        assertThat(events.single().pointId).isEqualTo("pp-1")
        // 本人点位到餐也只保留原通知，不收起、不标记取餐完成。
        assertThat(dismiss.requests).isEmpty()
    }

    @Test
    fun otherPointArrival_recordsProgressWithoutReminder() = runTest {
        val activity = setupJoinedSource()
        val dismiss = FakeDismissPort()
        val orch = buildOrchestrator(dismiss)

        orch.handle(snap(title = "午餐群", text = "南门已到", id = 2))

        assertThat(reminderPort.messages).isEmpty()
        val events = groupBuys.listDeliveryEvents(activity.id)
        assertThat(events).hasSize(1)
        assertThat(events.single().pointId).isEqualTo("pp-2")
        assertThat(dismiss.requests).isEmpty()
    }

    @Test
    fun ownPointNear_notifies() = runTest {
        preferences.setDeliveryReminderEnabled(com.campuseats.storage.DeliveryReminderKind.APPROACHING, true)
        val activity = setupJoinedSource()
        val orch = buildOrchestrator(FakeDismissPort())

        orch.handle(snap(title = "午餐群", text = "三饭马上到", id = 3))

        assertThat(reminderPort.messages).hasSize(1)
        val events = groupBuys.listDeliveryEvents(activity.id)
        assertThat(events.single().stage).isEqualTo(DeliveryStage.NEAR)
        assertThat(events.single().pointId).isEqualTo("pp-1")
    }

    @Test
    fun courierMatchedSender_notifies_mismatchKeepsOriginal() = runTest {
        val activity = setupJoinedSource(courier = "阿强")
        val orch = buildOrchestrator(FakeDismissPort())

        // 正文前缀解析出「阿强」，与指定送餐员匹配，提醒本人。
        orch.handle(snap(title = "午餐群", text = "阿强:三饭已到", id = 7))
        assertThat(reminderPort.messages).hasSize(1)
        assertThat(groupBuys.listDeliveryEvents(activity.id).single().senderName).isEqualTo("阿强")

        // 非指定送餐员：不提醒，原通知保留，另落一条未命中进展记录。
        orch.handle(snap(title = "午餐群", text = "隔壁:三饭已到", id = 8))
        assertThat(reminderPort.messages).hasSize(1)
        val events = groupBuys.listDeliveryEvents(activity.id)
        assertThat(events).hasSize(2)
        assertThat(events.map { it.senderName }).containsExactly("阿强", "隔壁")
    }

    @Test
    fun repeatedOwnPointArrival_deduplicatesDeliveryEvents() = runTest {
        val activity = setupJoinedSource()
        val orch = buildOrchestrator(FakeDismissPort())

        orch.handle(snap(title = "午餐群", text = "三饭已到", id = 4))
        orch.handle(snap(title = "午餐群", text = "三饭已到", id = 5))

        // 同场同阶段同点位重复到达按指纹去重，只留一条进展记录。
        assertThat(groupBuys.listDeliveryEvents(activity.id)).hasSize(1)
    }

    @Test
    fun imageOnlyNoise_doesNotRemindAndKeepsOriginal() = runTest {
        setupJoinedSource()
        val dismiss = FakeDismissPort()
        val orch = buildOrchestrator(dismiss)

        orch.handle(snap(title = "午餐群", text = "[图片]", id = 6))

        assertThat(reminderPort.messages).isEmpty()
        assertThat(dismiss.requests).isEmpty()
    }

    @Test
    fun hostingDisabled_boundMessage_doesNotDismiss() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50))

        assertThat(port.requests).isEmpty()
        assertThat(auditRepository.observeLogs().first().first().cleaned).isFalse()
    }

    @Test
    fun personalMention_localOnly_neverCallsAiOrRemindsForPrivateAndDisabledSources() = runTest {
        val merchantId = createMerchant().merchant.id
        val group = watchSources.save(merchantId, "甜品团", WatchSourceType.GROUP_CHAT)
        val l2 = FakeL2ParserClient(Result.success("{}"))
        val orch = NotificationCaptureOrchestrator(
            sink = GroupBuyCaptureService(
                merchants, leads, groupBuys, clock, watchSources = watchSources, l2Client = l2,
            ),
            auditRepository = auditRepository,
            preferences = preferences,
            watchSources = watchSources,
            groupBuyReminderPort = reminderPort,
        )
        orch.handle(snap(text = "[有人@我]"))
        assertThat(reminderPort.messages).hasSize(1)
        watchSources.setEnabled(group.id, false)
        orch.handle(snap(text = "@我", id = 2))
        watchSources.save(createMerchant("客服").merchant.id, "客服", WatchSourceType.MERCHANT_DM)
        orch.handle(snap(title = "客服", text = "有人@我", id = 3))
        assertThat(reminderPort.messages).hasSize(1)
        assertThat(l2.calls).isEmpty()
    }

    @Test
    fun filteredGroupMentionRespectsIgnoredSourcesAndFoldedUpdatesDeduplicate() = runTest {
        watchSources.save(createMerchant().merchant.id, "甜品团", WatchSourceType.GROUP_CHAT)
        val orch = buildOrchestrator(FakeDismissPort())
        val delivery = snap(text = "商家X: [有人@我] 到了")
        val result = orch.handle(delivery)
        assertThat((result.decision as ChannelDecision.Rejected).reason).isEqualTo(RejectReason.FULFILLMENT_NOTICE)
        assertThat(reminderPort.messages).hasSize(1)

        preferences.addIgnoredSource("甜品团")
        orch.handle(snap(text = delivery.text.orEmpty(), id = 2))
        assertThat(reminderPort.messages).hasSize(1)
        preferences.removeIgnoredSource("甜品团")

        val order = orch.handle(snap(text = "[有人@我] 群接龙: 下单成功", id = 4))
        assertThat((order.decision as ChannelDecision.Rejected).reason).isEqualTo(RejectReason.ORDER_STATUS_NOTICE)
        assertThat(reminderPort.messages).hasSize(2)

        val folded = snap(text = "[2条] [有人@我] 小王：在吗", id = 3)
        orch.handle(folded)
        orch.handle(folded.copy(text = "[3条] [有人@我] 小王：在吗", systemPostTimeMillis = now + 1))
        assertThat(reminderPort.messages).hasSize(3)
    }

    @Test
    fun personalMention_respectsOverridesAndMaster_andKeepsAutoCollapseIndependent() = runTest {
        val merchantId = createMerchant().merchant.id
        watchSources.save(merchantId, "甜品团", WatchSourceType.GROUP_CHAT, triggerKeywords = listOf("开团"))
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val dismiss = FakeDismissPort()
        val orch = buildOrchestrator(dismiss)
        val event = snap(text = "[有人@我] 明天 11:30 开团，栗子泥奶酪球")
        orch.handle(event)
        assertThat(dismiss.requests).hasSize(1)
        orch.handle(event.copy(text = "@我 更新"))
        assertThat(reminderPort.messages.single().body).isEqualTo("请打开微信查看消息")

        preferences.setPersonalMentionMerchantOverrides(mapOf(merchantId to "OFF"))
        orch.handle(snap(text = "@我", id = 2))
        preferences.setPersonalMentionReminderEnabled(false)
        preferences.setPersonalMentionMerchantOverrides(emptyMap())
        orch.handle(snap(text = "@我", id = 3))
        assertThat(reminderPort.messages).hasSize(1)
        preferences.setPersonalMentionMerchantOverrides(mapOf(merchantId to "ON"))
        orch.handle(snap(text = "@我", id = 4))
        assertThat(reminderPort.messages).hasSize(2)
        preferences.setGroupBuyRemindersMasterEnabled(false)
        orch.handle(snap(text = "@我", id = 5))
        assertThat(reminderPort.messages).hasSize(2)
    }

    @Test
    fun legacyHosting_neverDismissesUnrecognizedGroupMessages() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)
        NotificationGroupMode.entries.forEachIndexed { index, mode ->
            preferences.setNotifyGlobalGroupMode(mode.name)
            preferences.setNotifyPerGroupModes(mapOf("甜品福利群" to mode.name))
            orch.handle(snap(title = "甜品福利群", text = "小明：今天的云很好看 $index", id = 501 + index))
            assertWithMessage(mode.name).that(port.requests).isEmpty()
        }
    }

    @Test
    fun enabledAutoCollapse_boundSaved_dismissesExactNotification() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        val snapshot = snap(
            title = "甜品福利群",
            text = "@所有人 明天 11:30 开团，栗子泥奶酪球",
            id = 50,
        )
        orch.handle(snapshot)

        assertThat(port.requests).hasSize(1)
        val request = port.requests.single()
        assertThat(request.key).isEqualTo(snapshot.key)
        assertThat(request.tag).isEqualTo(snapshot.tag)
        assertThat(request.postTimeMillis).isEqualTo(snapshot.postTimeMillis)
        assertThat(request.id).isEqualTo(snapshot.id)
        val log = auditRepository.observeLogs().first().first()
        assertThat(log.cleaned).isTrue()
        assertThat(log.rejectReason).isEqualTo("已收起同一条通知")
    }

    @Test
    fun unboundGroup_autoCollapse_keepsNotification() = runTest {
        createMerchant()
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "陌生群聊", text = "甜品商家A：明天 11:40 开团下单", id = 7))

        assertThat(port.requests).isEmpty()
    }

    @Test
    fun foldedSaved_requiresEvidenceForThisGroupEvenWithSharedMerchant() = runTest {
        val merchant = createMerchant()
        val name = "甜品福利群"
        watchSources.save(merchant.merchant.id, name, WatchSourceType.GROUP_CHAT)
        watchSources.save(merchant.merchant.id, "甜品福利群二", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)
        val folded = snap(title = name, text = "[20条]@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50)
            .copy(isGroupConversation = true, conversationTitle = name)

        orch.handle(folded.copy(conversationTitle = "甜品福利群二", id = 51, key = "other"))
        assertThat(port.requests).isEmpty()
        orch.handle(folded)
        assertThat(port.requests.single().key).isEqualTo(folded.key)
    }

    @Test
    fun foldedMergedNotification_keptEvenWhenBound() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "甜品福利群", text = "[3条]2个联系人发来3条消息", id = 50))

        assertThat(port.requests).isEmpty()
    }

    @Test
    fun ignoredMessage_boundGroup_keptAndNotAudited() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "甜品福利群", text = "阿莉：这个多少钱一份", id = 80))

        assertThat(port.requests).isEmpty()
        assertThat(auditRepository.observeLogs().first()).isEmpty()
    }

    @Test
    fun summaryTakeoutAndOtherAppsKeepOriginalEvenWithBoundTitle() = runTest {
        watchSources.save(createMerchant().merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)
        val message = snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球")
        orch.handle(message.copy(isGroupSummary = true))
        orch.handle(message.copy(packageName = com.campuseats.core.PlatformPackages.MEITUAN))
        orch.handle(message.copy(packageName = com.campuseats.core.PlatformPackages.WEIDIAN))
        assertThat(port.requests).isEmpty()
    }

    @Test
    fun pauseDuringCapturePreventsDismissal() = runTest {
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort()
        val pausingSink = object : NotificationCaptureSink {
            override suspend fun ingestNotification(
                groupKey: String,
                messageId: String,
                text: String,
                epochMillis: Long,
                channelTarget: String?,
                isOwnMessage: Boolean,
            ): GroupBuyCaptureOutcome {
                preferences.setNotifyHostingPaused(true)
                return GroupBuyCaptureOutcome.AutoPromoted(emptyList())
            }
        }
        watchSources.save(createMerchant().merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        val orch = NotificationCaptureOrchestrator(
            pausingSink, auditRepository, preferences, watchSources = watchSources, dismissPort = port,
        )
        val result = orch.handle(snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50))
        assertThat(result.outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        assertThat(port.requests).isEmpty()
    }

    @Test
    fun saveFailure_keepsNotificationAndRecordsFailed() = runTest {
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort()
        val failingSink = object : NotificationCaptureSink {
            override suspend fun ingestNotification(
                groupKey: String,
                messageId: String,
                text: String,
                epochMillis: Long,
                channelTarget: String?,
                isOwnMessage: Boolean,
            ): GroupBuyCaptureOutcome = throw IllegalStateException("save failed")
        }
        val orch = NotificationCaptureOrchestrator(
            sink = failingSink,
            auditRepository = auditRepository,
            preferences = preferences,
            watchSources = watchSources,
            dismissPort = port,
        )

        orch.handle(snap(title = "甜品福利群", text = "甜品商家A：明天 11:40 开团下单", id = 7))

        assertThat(port.requests).isEmpty()
        val log = auditRepository.observeLogs().first().first()
        assertThat(log.outcome).isEqualTo("Failed")
        assertThat(log.cleaned).isFalse()
    }

    @Test
    fun notificationReplaced_isNotCollapsedAndRecordsReason() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort(DismissOutcome.NOT_PRESENT)
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50))

        assertThat(port.requests).hasSize(1)
        val log = auditRepository.observeLogs().first().first()
        assertThat(log.cleaned).isFalse()
        assertThat(log.rejectReason).isEqualTo("通知已替换或不存在，保留原通知")
    }

    @Test
    fun pausedHosting_doesNotDismiss() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyHostingPaused(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50))

        assertThat(port.requests).isEmpty()
    }

    @Test
    fun globalMuteRespectsPerSourceExceptionsAndUnbinding() = runTest {
        val merchantId = createMerchant().merchant.id
        val a = watchSources.save(merchantId, "甜品一群", WatchSourceType.GROUP_CHAT)
        val b = watchSources.save(merchantId, "甜品二群", WatchSourceType.GROUP_CHAT)
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)
        suspend fun send(name: String, id: Int) {
            orch.handle(snap(title = name, text = "小明: 谢谢大家", id = id))
        }
        preferences.setGlobalGroupNotificationMuteDefault(true)
        send(a.sourceName, 81)
        val muted = auditRepository.observeLogs().first().single()
        assertThat(muted.title).isEqualTo(a.sourceName)
        assertThat(muted.bodyPreview).isEqualTo("小明: 谢谢大家")
        assertThat(muted.dismissStatus).isEqualTo(DismissStatus.CONFIRMED.name)
        assertThat(muted.cleaned).isTrue()
        send("未绑定群", 82)
        watchSources.setGroupMuteOverrides(setOf(a.id), GroupNotificationMuteOverride.MUTE)
        watchSources.setGroupMuteOverrides(setOf(b.id), GroupNotificationMuteOverride.KEEP)
        send(b.sourceName, 83)
        preferences.setGlobalGroupNotificationMuteDefault(false)
        send(a.sourceName, 84)
        preferences.setGlobalGroupNotificationMuteDefault(true)
        send(b.sourceName, 85)
        watchSources.setGroupMuteOverrides(setOf(b.id), GroupNotificationMuteOverride.FOLLOW_DEFAULT)
        send(b.sourceName, 86)
        watchSources.setEnabled(b.id, false)
        send(b.sourceName, 87)
        watchSources.delete(a.id)
        watchSources.save(merchantId, a.sourceName, WatchSourceType.GROUP_CHAT)
        watchSources.setGroupMuteOverrides(setOf(a.id, "unknown"), GroupNotificationMuteOverride.MUTE)
        assertThat(preferences.observePreferences().first().groupMuteBySourceId).isEmpty()
        preferences.setGlobalGroupNotificationMuteDefault(false)
        send(a.sourceName, 88)
        assertThat(port.requests.map { it.id }).containsExactly(81, 84, 86).inOrder()
    }

    @Test
    fun perGroupKeepOverride_keepsWhileGlobalCollapses() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        preferences.setNotifyPerGroupModes(mapOf("甜品福利群" to "KEEP"))
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50))

        assertThat(port.requests).isEmpty()
    }

    @Test
    fun silentMode_doesNotDismiss() = runTest {
        val merchant = createMerchant()
        watchSources.save(merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("SILENT")
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50))

        assertThat(port.requests).isEmpty()
    }

    @Test
    fun localSource_collapsesEvenWhenAiSwitchesOff() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION, parseMode = ParseMode.LOCAL_ONLY,
        )
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        preferences.setAiGroupMessageEnabled(false)
        preferences.setAiHostingEnabled(false)
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50))

        assertThat(port.requests).hasSize(1)
    }

    @Test
    fun aiEnhancedSource_groupMessageOff_keepsNotification() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id, "甜品福利群", WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION, parseMode = ParseMode.AI_ENHANCED,
        )
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        preferences.setAiGroupMessageEnabled(false)
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "甜品福利群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50))

        assertThat(port.requests).isEmpty()
        val log = auditRepository.observeLogs().first().first()
        assertThat(log.cleaned).isFalse()
    }

    @Test
    fun aiHostedSource_hostingOff_keepsNotification() = runTest {
        val merchant = createMerchant()
        watchSources.save(
            merchant.merchant.id, "午餐群", WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION, parseMode = ParseMode.AI_HOSTED,
        )
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        preferences.setAiGroupMessageEnabled(true)
        preferences.setAiHostingEnabled(false)
        val port = FakeDismissPort()
        val orch = buildOrchestrator(port)

        orch.handle(snap(title = "午餐群", text = "@所有人 明天 11:30 开团，栗子泥奶酪球", id = 50))

        assertThat(port.requests).isEmpty()
        val log = auditRepository.observeLogs().first().first()
        assertThat(log.cleaned).isFalse()
    }

    private class RecordingSavePort : GroupBuyActivitySavePort {
        val saved = mutableListOf<String>()
        override suspend fun onActivitySaved(activityId: String) { saved += activityId }
    }

    private class RecordingAlertPort : CaptureAlertPort {
        val alerts = mutableListOf<CaptureAlert>()
        override fun show(alert: CaptureAlert) { alerts += alert }
    }

    //endregion
}

