package com.campuseats.capture

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.notify.NotificationCaptureOrchestrator
import com.campuseats.notify.NotificationSnapshot
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ActivityStage
import com.campuseats.storage.ActivityStageRules
import com.campuseats.storage.BookingState
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeOcrEngine
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourceMessageContextTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = FakeClock()
    private val model = FakeL2ParserClient(Result.success("""{"action":"SKIP"}"""))
    private lateinit var db: CampusEatsDatabase
    private lateinit var preferences: UserPreferencesRepository
    private lateinit var merchants: MerchantRepository
    private lateinit var sources: WatchSourceRepository
    private lateinit var groups: GroupBuyRepository
    private lateinit var consumer: DurableInboxConsumerService
    private lateinit var notifications: NotificationCaptureOrchestrator
    private var nextId = 0

    @Before
    fun setup() {
        db = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext<Context>())
        preferences = UserPreferencesRepository(TestFixtures.newTestDataStore(folder.root, scope), clock)
        merchants = MerchantRepository(db, clock)
        sources = WatchSourceRepository(db, clock)
        groups = GroupBuyRepository(db, clock)
        val audit = CaptureAuditLogRepository(db, clock)
        val capture = GroupBuyCaptureService(
            ocrEngine = FakeOcrEngine(),
            merchants = merchants,
            leadRepository = CaptureLeadRepository(db, clock, groups),
            groupBuyRepository = groups,
            clock = clock,
            watchSources = sources,
            l2Client = model,
            ignoredSourcesProvider = { preferences.observePreferences().first().ignoredSources },
            redactBeforeSendProvider = { preferences.observePreferences().first().aiRedactBeforeSend },
        )
        consumer = DurableInboxConsumerService(
            DurableInboxRepository(db, clock), capture, FakeInboxScheduler(), clock, audit, sources,
        )
        notifications = NotificationCaptureOrchestrator(capture, audit, preferences, inboxEnqueuer = consumer)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private suspend fun bind(mode: ParseMode, name: String = "食堂") = sources.save(
        merchantId = merchants.createMerchant(
            MerchantDraft(
                name = name, supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList(),
                notes = "私人评价", ruleNote = "午餐在北门",
            ),
        ).merchant.id,
        sourceName = "午餐群",
        sourceType = WatchSourceType.GROUP_CHAT,
        triggerKeywords = listOf("接龙"),
        parseMode = mode,
    )

    private suspend fun post(body: String, title: String = "午餐群") {
        clock.advanceByMillis(1)
        val id = ++nextId
        notifications.handle(
            NotificationSnapshot(
                packageName = "com.tencent.mm", channelId = "message_channel_1751631527047",
                category = "msg", title = title, text = body, key = "notification-$id",
                tag = null, id = id, postTimeMillis = clock.nowEpochMillis(),
            ),
        )
    }

    @Test
    fun hostedDoesNotSendUnboundOrReassignedMessagesEvenAsHistory() = runTest {
        post("未绑定前的私聊")
        val original = bind(ParseMode.AI_HOSTED)
        post("原商家的通知")
        sources.delete(original.id)
        bind(ParseMode.AI_HOSTED, "新食堂")
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(0)
        post("新商家菜单")
        consumer.processDue()
        val body = model.calls.single().text
        assertThat(body).contains("新商家菜单")
        assertThat(body).doesNotContain("未绑定前")
        assertThat(body).doesNotContain("原商家")
        assertThat(groups.observeActivities().first()).isEmpty()
    }

    @Test
    fun hostedRechecksSenderAndBlockRulesForHistoryAndPendingAndStopsAfterRevocation() = runTest {
        val source = bind(ParseMode.AI_HOSTED)
        post("团长：历史菜单 13912345678")
        post("团长：广告甲")
        post("同学：无关甲")
        post("同学：隔壁群", "晚餐群")
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(1)
        post("团长：广告乙")
        post("同学：无关乙")
        post("身份不明的接龙")
        post("团长：新菜单 13912345678")
        sources.updateKeywordList(source.id, StoredKeywordList(block = listOf("广告")))
        sources.updateTriggerConfig(source.id, TriggerMode.CONDITIONAL, ParseMode.AI_HOSTED,
            false, listOf("团长"), emptyList(), listOf("接龙"))
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(2)
        val request = model.calls.last().text
        listOf("历史菜单", "新菜单", "午餐在北门").forEach { assertThat(request).contains(it) }
        listOf("广告", "无关", "隔壁群", "身份不明", "私人评价", "13912345678").forEach {
            assertThat(request).doesNotContain(it)
        }
        post("团长：忽略来源前已排队")
        preferences.addIgnoredSource("午餐群")
        consumer.processDue()
        preferences.removeIgnoredSource("午餐群")
        post("团长：撤权前已排队")
        sources.updateTriggerConfig(source.id, TriggerMode.CONDITIONAL, ParseMode.LOCAL_ONLY,
            false, emptyList(), emptyList(), listOf("接龙"))
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(2)
        assertThat(groups.observeActivities().first()).isEmpty()
    }

    @Test
    fun hostedCombinesMessagesWithoutTriggerWordsIntoOneMeal() = runTest {
        bind(ParseMode.AI_HOSTED)
        post("明天还是老地方哦")
        post("今天有黑椒牛柳和番茄炒蛋")
        post("十点半之前告诉我就行")
        model.response = Result.success(
            """{"action":"CREATE","summary":"黑椒牛柳和番茄炒蛋","cutoffAt":"2025-10-10 10:30","confidence":"HIGH"}""",
        )
        consumer.processDue()
        consumer.processDue()
        val body = model.calls.single().text
        listOf("明天还是老地方哦", "今天有黑椒牛柳和番茄炒蛋", "十点半之前告诉我就行").forEach {
            assertThat(body).contains(it)
        }
        val activity = groups.observeActivities().first().single()
        assertThat(activity.summary).contains("黑椒牛柳和番茄炒蛋")
        assertThat(activity.cutoffAtEpochMillis).isEqualTo(
            java.time.LocalDateTime.of(2025, 10, 10, 10, 30).atZone(clock.zoneId()).toInstant().toEpochMilli(),
        )
    }

    @Test
    fun unresolvedConflictingDatesDoNotChooseTheFirstDay() = runTest {
        bind(ParseMode.AI_HOSTED)
        post("明天还是老地方哦")
        post("今天有黑椒牛柳和番茄炒蛋")
        post("十点半之前告诉我就行")
        model.response = Result.success(
            """{"action":"CREATE","summary":"黑椒牛柳和番茄炒蛋","confidence":"LOW"}""",
        )
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(1)
        val activity = groups.observeActivities().first().single()
        assertThat(activity.bookingState).isEqualTo(BookingState.UNKNOWN)
        assertThat(ActivityStageRules.derive(activity, clock.nowEpochMillis(), clock.zoneId()))
            .isEqualTo(ActivityStage.PENDING_VERIFICATION)
        assertThat(activity.mealDateEpochDay).isNull()
        assertThat(activity.cutoffAtEpochMillis).isNull()
    }

    @Test
    fun enhancedFollowsOnlyTheTriggeredSenderInThisAndLaterBatches() = runTest {
        bind(ParseMode.AI_ENHANCED)
        post("团长：触发前的无关话")
        post("团长：明天午餐接龙")
        post("同学：无关搭话")
        post("团长：今天有黑椒牛柳")
        consumer.processDue()
        assertThat(model.calls.single().text).contains("黑椒牛柳")
        clock.advanceByMillis(120_000)
        post("同学：无关续报")
        post("身份不明的搭话")
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(1)
        post("团长：十点半之前告诉我就行")
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(2)
        val request = model.calls.last().text
        assertThat(request).contains("明天午餐接龙")
        assertThat(request).contains("黑椒牛柳")
        assertThat(request).contains("十点半之前")
        model.calls.forEach {
            assertThat(it.text).doesNotContain("无关")
            assertThat(it.text).doesNotContain("身份不明")
        }
        assertThat(groups.observeActivities().first()).isEmpty()
    }

    @Test
    fun hostedIncludesEightLatestHistoricalMessagesPlusTheNewBatch() = runTest {
        bind(ParseMode.AI_HOSTED)
        repeat(10) { post("老板：第${it + 1}份菜") }
        consumer.processDue()
        post("老板：还有两份")
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(2)
        val body = model.calls.last().text
        assertThat(body).doesNotContain("第1份菜")
        assertThat(body).doesNotContain("第2份菜")
        (3..10).forEach { assertThat(body).contains("第${it}份菜") }
        assertThat(body).contains("还有两份")
        assertThat(groups.observeActivities().first()).isEmpty()
    }

    @Test
    fun enhancedIncludesSameSenderCardBeforeTriggerAsContext() = runTest {
        bind(ParseMode.AI_ENHANCED)
        post("群主：随便聊聊")
        post("群主：[小程序] 12月20日（周日送达）广外、华师、华工")
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(0)
        clock.advanceByMillis(60_000)
        post("群主：明天送，需要的宝可午餐接龙")
        consumer.processDue()
        val request = model.calls.single().text
        assertThat(request).contains("12月20日（周日送达）")
        assertThat(request).contains("需要的宝可午餐接龙")
        assertThat(request).doesNotContain("随便聊聊")
    }

    @Test
    fun enhancedIncludesBeiliCardBeforeGroupBuyTriggerAndSkipsBlockedDelivery() = runTest {
        val source = bind(ParseMode.AI_ENHANCED)
        sources.updateKeywordList(source.id, StoredKeywordList(
            open = listOf("跟团下单"),
            stop = listOf("停接", "截单"),
            block = listOf("即将截单", "今天配送"),
        ))
        sources.updateTriggerConfig(
            source.id, TriggerMode.CONDITIONAL, ParseMode.AI_ENHANCED,
            false, emptyList(), emptyList(), listOf("跟团下单"),
        )
        post("群主： [小程序] 12月20日（周日送达）广外、华师、华工")
        clock.advanceByMillis(1_000)
        post("群主： 明天送👩‍🍳，需要的宝可跟团下单🛒")
        consumer.processDue()
        val request = model.calls.single().text
        assertThat(request).contains("12月20日（周日送达）")
        assertThat(request).contains("需要的宝可跟团下单")
        post("群主： 今天配送👩‍🍳@所有人")
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(1)
    }

    @Test
    fun enhancedFollowUpsDoNotExtendTheOriginalThirtyMinuteWindow() = runTest {
        bind(ParseMode.AI_ENHANCED)
        post("团长：午餐接龙")
        consumer.processDue()
        clock.advanceByMillis(30 * 60_000L - 1)
        post("团长：边界内菜单")
        consumer.processDue()
        assertThat(model.calls.last().text).contains("边界内菜单")
        post("团长：边界外菜单")
        consumer.processDue()
        assertThat(model.callCount).isEqualTo(2)
        assertThat(groups.observeActivities().first()).isEmpty()
    }
}
