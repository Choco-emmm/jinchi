package com.campuseats.notify

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.DurableInboxConsumerService
import com.campuseats.capture.FakeInboxScheduler
import com.campuseats.capture.GroupBuyCaptureService
import com.campuseats.core.DAY_MILLIS
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionSupport
import com.campuseats.delivery.DeliveryMessageMode
import com.campuseats.delivery.DeliveryTrackingService
import com.campuseats.parser.ParseMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.reminder.GroupBuyReminderGate
import com.campuseats.reminder.GroupBuyReminderPlanner
import com.campuseats.reminder.GroupBuyReminderSlot
import com.campuseats.reminder.GroupBuyReminderTrigger
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.DeliveryReminderKind
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantReminderScope.ALL_MERCHANTS
import com.campuseats.storage.MerchantReminderScope.OFF
import com.campuseats.storage.MerchantReminderScope.SELECTED_MERCHANTS
import com.campuseats.storage.PickupPointDraft
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSource
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeGroupBuyReminderPort
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
class Spec627EndToEndNotificationRegressionTest {
    @get:Rule val folder = TemporaryFolder()

    private val clock = FakeClock(1_797_651_000_000L) // 上海时间 2026-12-19 11:30，位于午餐配送窗口内。
    private val start = clock.nowEpochMillis()
    private val storeJob = SupervisorJob()
    private val reminders = FakeGroupBuyReminderPort()
    private val dismissals = ControlledDismissals(clock)
    private val model = FakeL2ParserClient()
    private var environment = VisionEnvironment(
        visionEnabled = false, configured = true, support = VisionSupport.UNKNOWN,
        isOnline = true, groupMessageEnabled = false, hostingEnabled = false,
    )
    private lateinit var db: CampusEatsDatabase
    private lateinit var prefs: UserPreferencesRepository
    private lateinit var sources: WatchSourceRepository
    private lateinit var merchants: MerchantRepository
    private lateinit var activities: GroupBuyRepository
    private lateinit var points: PickupPointRepository
    private lateinit var audit: CaptureAuditLogRepository
    private lateinit var consumer: DurableInboxConsumerService
    private lateinit var entry: NotificationCaptureOrchestrator

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = TestFixtures.newInMemoryDb(context)
        prefs = UserPreferencesRepository(
            TestFixtures.newTestDataStore(folder.newFolder(), CoroutineScope(storeJob + Dispatchers.IO)), clock,
        )
        sources = WatchSourceRepository(db, clock, preferences = prefs)
        merchants = MerchantRepository(db, clock)
        activities = GroupBuyRepository(db, clock)
        points = PickupPointRepository(db, clock)
        audit = CaptureAuditLogRepository(db, clock)
        val capture = GroupBuyCaptureService(
            merchants, CaptureLeadRepository(db, clock, activities), activities, clock,
            watchSources = sources, pickupPoints = points, resolveVision = { environment },
            l2Client = model, captureAudit = audit,
        )
        val delivery = DeliveryTrackingService(
            activities, sources, points,
            deliveryPreferences = { settings() },
            claimReminder = prefs::claimDeliveryReminder,
            remindersEnabled = { GroupBuyReminderGate.canNotify(settings()) },
        )
        consumer = DurableInboxConsumerService(
            DurableInboxRepository(db, clock), capture, FakeInboxScheduler(), clock, audit,
            watchSources = sources, resolveVision = { environment }, deliveryTrackingService = delivery,
            groupBuyReminderPort = reminders, preferences = prefs, dismissPort = dismissals,
        )
        entry = NotificationCaptureOrchestrator(
            capture, audit, prefs, inboxEnqueuer = consumer, watchSources = sources,
            dismissPort = dismissals, deliveryTrackingService = delivery, groupBuyReminderPort = reminders,
        )
    }

    @After
    fun tearDown() {
        runBlocking { storeJob.cancelAndJoin() }
        db.close()
    }

    private suspend fun settings() = prefs.observePreferences().first()
    private suspend fun logs() = audit.observeLogs().first()
    private suspend fun confirmed() = logs().filter { it.cleaned }

    private suspend fun bind(
        name: String,
        mute: GroupNotificationMuteOverride = GroupNotificationMuteOverride.MUTE,
        supply: SupplyMode = SupplyMode.ONLINE_BAKERY,
        type: WatchSourceType = WatchSourceType.GROUP_CHAT,
    ): WatchSource {
        val profile = merchants.createMerchant(
            MerchantDraft(
                name = name, supplyMode = supply,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP, label = "群接龙",
                        rawTarget = "campus-eats://group/$name", isPreferred = true,
                    ),
                ),
            ),
        )
        val source = sources.save(
            profile.merchant.id, name, type, triggerKeywords = listOf("开团", "接龙"),
        )
        if (mute != GroupNotificationMuteOverride.FOLLOW_DEFAULT) prefs.setGroupMuteOverride(source.id, mute)
        return source
    }

    private suspend fun joinLunch(): GroupBuyActivity {
        val lunch = bind("午餐群", supply = SupplyMode.CAMPUS_GROUP_MEAL)
        sources.setDeliveryConvention(lunch.id, DeliveryMessageMode.TEXT, null)
        points.upsert(PickupPointDraft(id = "own", name = "三饭"))
        points.upsert(PickupPointDraft(id = "other", name = "南门"))
        val activity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = lunch.merchantId, mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.LUNCH, openAtEpochMillis = start - 60_000L,
                cutoffAtEpochMillis = start + 600_000L, providedPickupPointIds = listOf("own", "other"),
            ),
        )
        activities.joinCampusActivity(activity.id, "own", null)
        return requireNotNull(activities.getActivity(activity.id))
    }

    private fun message(name: String, body: String): NotificationSnapshot {
        clock.advanceByMillis(1_000)
        val time = clock.nowEpochMillis()
        return NotificationSnapshot(
            NotificationChannelPolicy.WECHAT_PACKAGE, "message_channel_test", "msg", name, body,
            "key-$time", null, 7, time, listenerSession = 1L,
        )
    }

    private suspend fun send(name: String, body: String) = send(message(name, body))

    private suspend fun send(snapshot: NotificationSnapshot): NotificationHandleResult {
        val result = entry.handle(snapshot)
        dismissals.flush(audit)
        consumer.processDue()
        dismissals.flush(audit)
        return result
    }

    // 回调在审计插入后才落库。允许测试在请求和回调之间模拟替换、手动划走和断连。
    private class ControlledDismissals(clock: FakeClock) : NotificationDismissPort {
        val tracker = NotificationDismissTracker(clock)
        val requests = mutableListOf<NotificationDismissRequest>()
        val cancelled = mutableListOf<String>()
        var callback: (NotificationDismissRequest) -> Unit = { tracker.removed(it, true) }
        private val pending = mutableListOf<NotificationDismissTracker.Pending>()

        override fun dismiss(request: NotificationDismissRequest): DismissOutcome =
            error("Expected tracked dismissal")

        override fun dismissTracked(request: NotificationDismissRequest): DismissAttempt {
            requests += request
            val ticket = tracker.request(request) { cancelled += it }
                ?: return DismissAttempt(DismissOutcome.NOT_PRESENT)
            return DismissAttempt(DismissOutcome.REQUESTED, ticket.instanceId) {
                pending += ticket
                callback(request)
            }
        }

        suspend fun flush(audit: CaptureAuditLogRepository) {
            for (ticket in pending) {
                check(ticket.completion.isCompleted)
                audit.updateDismissStatusByInstance(ticket.instanceId, ticket.completion.await())
            }
            pending.clear()
        }
    }

    @Test
    fun dailyFeedOnlySelectedBakeryAndOwnLunchArrivalNotify() = runTest {
        val bakery = bind("面包群")
        val other = bind("甜品群")
        val lunch = joinLunch()
        bind("闲聊群", GroupNotificationMuteOverride.KEEP)
        bind("小林", GroupNotificationMuteOverride.FOLLOW_DEFAULT, type = WatchSourceType.MERCHANT_DM)
        prefs.setNewGroupBuyReminderScope(SELECTED_MERCHANTS, setOf(bakery.merchantId))

        send("甜品群", "今日领券满减")
        send("面包群", "店主: [图片]")
        send("甜品群", "店主: 明天午餐开团，明天10:30截单")
        send("午餐群", "东校区三饭已到")
        assertThat(activities.listActivitiesForMerchant(other.merchantId)).hasSize(1)
        assertThat(activities.listDeliveryEvents(lunch.id).single().pointId).isNull()
        assertThat(confirmed()).hasSize(4)
        assertThat(reminders.notified).isEmpty()

        send("面包群", "店主: 明天午餐开团，明天10:30截单")
        val bread = activities.listActivitiesForMerchant(bakery.merchantId).single()
        assertThat(reminders.notified.single().activityIds).containsExactly(bread.id)
        send("午餐群", "三饭已到")
        assertThat(reminders.notified.last().payload["stage"]).isEqualTo("ARRIVED")
        assertThat(reminders.notified.last().activityIds).containsExactly(lunch.id)
        send("闲聊群", "周末见")
        send(message("小林", "晚上见").copy(isGroupConversation = false))
        assertThat(reminders.notified).hasSize(2)
        assertThat(dismissals.requests.map { it.conversationEvidence?.title })
            .containsExactly("甜品群", "面包群", "甜品群", "午餐群", "面包群", "午餐群").inOrder()
        assertThat(confirmed()).hasSize(6)
    }

    @Test
    fun persistedOpenAndCutoffScopesAreIndependentIncludingEmptySelections() = runTest {
        val a = bind("甲群").merchantId
        val b = bind("乙群").merchantId
        val trigger = GroupBuyReminderTrigger(activities, reminders, prefs, clock)
        val cases = listOf(
            OFF to false, ALL_MERCHANTS to false,
            SELECTED_MERCHANTS to true, SELECTED_MERCHANTS to false,
        )
        var day = 0L
        for ((open, selectA) in cases) {
            prefs.setNewGroupBuyReminderScope(open, if (selectA) setOf(a) else emptySet())
            for ((cutoff, selectB) in cases) {
                prefs.setCutoffSoonReminderScope(cutoff, if (selectB) setOf(b) else emptySet())
                // 每个组合使用新场次。两家同窗触发，检查实际汇总通知中的活动集合。
                val openAt = start + day++ * DAY_MILLIS
                clock.setMillis(openAt)
                val sessions = listOf(a, b).map { merchant ->
                    activities.upsert(
                        GroupBuyActivityDraft(
                            merchantId = merchant, openAtEpochMillis = openAt,
                            cutoffAtEpochMillis = openAt + 3_600_000L,
                            openLeadMinutesOverride = 0, cutoffLeadMinutesOverride = 10,
                            summary = "今日吐司",
                        ),
                    )
                }
                suspend fun verify(slot: GroupBuyReminderSlot, expected: List<GroupBuyActivity>) {
                    val before = reminders.notified.size
                    sessions.forEach { trigger.onAlarm(GroupBuyReminderPlanner.alarmId(it.id, slot)) }
                    val sent = reminders.notified.drop(before)
                    assertThat(sent).hasSize(if (expected.isEmpty()) 0 else 1)
                    assertThat(sent.flatMap { it.activityIds }).containsExactlyElementsIn(expected.map { it.id })
                }
                verify(GroupBuyReminderSlot.OPEN, when {
                    open == ALL_MERCHANTS -> sessions
                    selectA -> sessions.take(1)
                    else -> emptyList()
                })
                clock.advanceByMillis(50 * 60_000L)
                verify(GroupBuyReminderSlot.CUTOFF, when {
                    cutoff == ALL_MERCHANTS -> sessions
                    selectB -> sessions.takeLast(1)
                    else -> emptyList()
                })
            }
        }
    }

    @Test
    fun fiveUpdatesNotifyOnceAndNextSessionAtSameMerchantNotifiesAgain() = runTest {
        val source = bind("吐司群")
        prefs.setNewGroupBuyReminderScope(ALL_MERCHANTS, emptySet())
        repeat(5) {
            send("吐司群", "店主: 第${it + 1}批 明天午餐开团，明天10:30截单")
        }
        val first = activities.listActivitiesForMerchant(source.merchantId).single()
        assertThat(reminders.notified.single().activityIds).containsExactly(first.id)
        clock.advanceByMillis(DAY_MILLIS)
        send("吐司群", "店主: 明天午餐开团，明天10:30截单")
        val sessions = activities.listActivitiesForMerchant(source.merchantId)
        assertThat(sessions).hasSize(2)
        assertThat(reminders.notified.map { it.activityIds.single() }).containsExactlyElementsIn(sessions.map { it.id })
        assertThat(confirmed()).hasSize(6)
    }

    @Test
    fun queuedCutoffRechecksSelectionAtSendTime() = runTest {
        val source = bind("晚餐群", supply = SupplyMode.CAMPUS_GROUP_MEAL)
        val activity = activities.upsert(
            GroupBuyActivityDraft(
                merchantId = source.merchantId, mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER, openAtEpochMillis = start - 60_000,
                cutoffAtEpochMillis = start + 3_600_000,
            ),
        )
        prefs.updateDefaultReminderLeadMinutes(10)
        prefs.setCutoffSoonReminderScope(ALL_MERCHANTS, emptySet())
        val alarm = GroupBuyReminderPlanner.triggers(activity, settings().defaultReminderLeadMinutes, start)
            .single { it.slot == GroupBuyReminderSlot.CUTOFF }
        val key = GroupBuyReminderPlanner.alarmId(activity.id, alarm.slot)
        val trigger = GroupBuyReminderTrigger(activities, reminders, prefs, clock)
        prefs.setCutoffSoonReminderScope(SELECTED_MERCHANTS, emptySet())
        clock.setMillis(alarm.triggerAtEpochMillis)
        assertThat(trigger.onAlarm(key)).isEqualTo(GroupBuyReminderTrigger.Result.Dismissed)
        assertThat(reminders.notified).isEmpty()
        prefs.setCutoffSoonReminderScope(SELECTED_MERCHANTS, setOf(source.merchantId))
        prefs.setGroupBuyRemindersMasterEnabled(false)
        assertThat(trigger.onAlarm(key)).isEqualTo(GroupBuyReminderTrigger.Result.Dismissed)
        assertThat(reminders.notified).isEmpty()
        prefs.setGroupBuyRemindersMasterEnabled(true)
        trigger.onAlarm(key)
        assertThat(reminders.notified.single().activityIds).containsExactly(activity.id)
    }

    @Test
    fun masterOffKeepsMuteActivitiesAndDeliveryHistoryWithoutAnyReminder() = runTest {
        val bakery = bind("吐司群")
        val lunch = joinLunch()
        prefs.setNewGroupBuyReminderScope(ALL_MERCHANTS, emptySet())
        prefs.setCutoffSoonReminderScope(ALL_MERCHANTS, emptySet())
        prefs.setGroupBuyRemindersMasterEnabled(false)
        send("吐司群", "店主: 明天午餐开团，明天10:30截单")
        send("吐司群", "[有人@我] 店主: 请查收")
        send("午餐群", "三饭已到")
        assertThat(activities.listActivitiesForMerchant(bakery.merchantId)).hasSize(1)
        assertThat(activities.listDeliveryEvents(lunch.id).single().pointId).isEqualTo("own")
        assertThat(confirmed()).hasSize(3)
        assertThat(reminders.notified).isEmpty()
    }

    @Test
    fun onlyDirectMentionNotifiesOnceAcrossEnqueueAndConsumption() = runTest {
        bind("面包群")
        assertThat(settings().personalMentionReminderEnabled).isTrue()
        for (text in listOf("@所有人 请查收", "@小李 请查收", "引用「@我 请查收」", "[20条]店主: @我 请查收")) {
            send("面包群", text)
        }
        assertThat(reminders.notified).isEmpty()
        val direct = message("面包群", "店主: @我 请查收")
        send(direct)
        assertThat(reminders.notified.single().id).startsWith("mention-")
        assertThat(dismissals.cancelled.last()).isEqualTo(direct.key)
        assertThat(confirmed()).hasSize(5)
    }

    @Test
    fun defaultArrivalSurvivesNearAndOtherPointProgress() = runTest {
        val lunch = joinLunch()
        assertThat(settings().deliveryApproachingReminderEnabled).isFalse()
        assertThat(settings().deliveryArrivedReminderEnabled).isTrue()
        send("午餐群", "南门已到")
        send("午餐群", "三饭马上到")
        val events = activities.listDeliveryEvents(lunch.id)
        assertThat(events.map { it.pointId to it.stage.name }).containsExactly("other" to "ARRIVED", "own" to "NEAR")
        assertThat(reminders.notified).isEmpty()
        send("午餐群", "三饭已到")
        assertThat(reminders.notified.single().payload["stage"]).isEqualTo("ARRIVED")
    }

    @Test
    fun joinedLunchNearArrivalDelayAndCancellationHaveSeparateReminders() = runTest {
        val lunch = joinLunch()
        prefs.setDeliveryReminderEnabled(DeliveryReminderKind.APPROACHING, true)
        for (body in listOf("三饭马上到", "三饭已到", "配送延迟", "取消配送")) send("午餐群", body)
        assertThat(reminders.notified.map { it.payload["stage"] })
            .containsExactly("NEAR", "ARRIVED", "DELAYED", "CANCELLED").inOrder()
        reminders.notified.forEach { assertThat(it.activityIds).containsExactly(lunch.id) }
    }

    @Test
    fun allParseModesCollapseWithoutUnauthorizedCallsAndSurviveModelFailures() = runTest {
        val disabled = environment
        val enabled = disabled.copy(groupMessageEnabled = true, hostingEnabled = true, textParseEnabled = true)
        for (mode in ParseMode.entries) {
            val name = "面包群${mode.ordinal}"
            val source = bind(name)
            sources.setParseMode(source.id, mode)
            for ((index, env) in listOf(disabled, enabled.copy(isOnline = false), enabled).withIndex()) {
                environment = env
                model.response = Result.failure(
                    if (!env.isOnline) IOException("offline") else IllegalStateException("model failure"),
                )
                val before = model.callCount
                val snapshot = message(name, "店主: 明天午餐开团，明天10:30截单，第${index + 1}批")
                val count = confirmed().size
                send(snapshot)
                assertThat(dismissals.cancelled.last()).isEqualTo(snapshot.key)
                assertThat(confirmed()).hasSize(count + 1)
                // 授权后离线由假客户端返回连接失败，所有请求都止于内存。
                if (mode == ParseMode.LOCAL_ONLY || !env.groupMessageEnabled) {
                    assertThat(model.callCount).isEqualTo(before)
                } else if (env.isOnline) {
                    assertThat(model.callCount).isGreaterThan(before)
                }
            }
        }
    }

    @Test
    fun foldedNeedsSingleGroupEvidenceAndAmbiguousBindingsArePreserved() = runTest {
        val source = bind("面包群")
        val other = bind("甜品群")
        val single = message("面包群", "[20条]店主: 今天休息")
            .copy(isGroupConversation = true, conversationTitle = "面包群")
        val realWechat = message("面包群", "[18条]店主: 今天休息")
        send(single)
        send(realWechat)
        send(message("面包群", "[20条]"))
        send(message("面包群", "[19条]甲: 你好\n甜品群: 其他消息"))
        send(message("面包群", "[20条]店主: 今天休息").copy(expandedText = "小王：你好\n面包群：今天休息"))
        send(message("面包群", "[20条]消息").copy(messagingConversationTitles = listOf("面包群", "甜品群")))
        send(message("面包群", "[20条]两个会话").copy(isGroupSummary = true))
        // 正常绑定入口拒绝同名群，通过旧库行重现历史歧义。
        val dao = db.watchSourceDao()
        dao.upsert(requireNotNull(dao.get(other.id)).copy(sourceName = source.sourceName))
        send("面包群", "店主: 群公告")
        assertThat(dismissals.cancelled).containsExactly(single.key, realWechat.key)
        assertThat(confirmed()).hasSize(2)
    }

    @Test
    fun replacementSwipeRevokeAndReconnectCannotConfirmStaleInstances() = runTest {
        bind("面包群")
        val tracker = dismissals.tracker
        val old = message("面包群", "旧消息")
        val replacement = message("小林", "私聊").copy(key = old.key, isGroupConversation = false)
        dismissals.callback = { request ->
            tracker.posted(request.copy(
                postTimeMillis = replacement.postTimeMillis,
                conversationEvidence = WechatFoldedEvidenceEvaluator.capture(replacement),
            ))
            tracker.removed(request, true)
        }
        send(old)
        send(replacement)
        assertThat(dismissals.cancelled).containsExactly(old.key)
        dismissals.callback = { tracker.removed(it, false) }
        send("面包群", "手动划走")
        dismissals.callback = {
            tracker.disconnect()
            tracker.removed(it, true)
        }
        send("面包群", "权限撤销")
        assertThat(confirmed()).isEmpty()
        assertThat(logs().mapNotNull { it.dismissStatus }).containsExactly("SKIPPED", "SKIPPED", "FAILED")
        consumer.recover()
        dismissals.callback = { tracker.removed(it, true) }
        val reconnected = message("面包群", "重新连接后的消息").copy(key = old.key, listenerSession = 2L)
        send(reconnected)
        send(reconnected)
        assertThat(dismissals.requests.filter { it.key == old.key }.map { it.postTimeMillis })
            .containsExactly(old.postTimeMillis, reconnected.postTimeMillis).inOrder()
        assertThat(confirmed()).hasSize(1)
        assertThat(computeWeeklyNotificationStats(logs(), emptyList(), start, start + DAY_MILLIS * 7)
            .confirmedCollapsedCount).isEqualTo(1)
    }

    @Test
    fun legacyHostingModesNeverGrantWholeGroupMute() = runTest {
        val source = bind("面包群", GroupNotificationMuteOverride.FOLLOW_DEFAULT)
        prefs.setNotifyHostingEnabled(true)
        for (mode in NotificationGroupMode.entries) {
            prefs.setNotifyGlobalGroupMode(mode.name)
            prefs.setNotifyPerGroupModes(mapOf(source.sourceName to mode.name))
            val saved = settings()
            assertThat(LegacyMuteMigrationPolicy.shouldPrompt(saved)).isTrue()
            assertThat(saved.effectiveGroupMute(source.id)).isFalse()
            send("面包群", "日常闲聊 ${mode.name}")
        }
        prefs.keepLegacyMuteScope()
        assertThat(LegacyMuteMigrationPolicy.shouldPrompt(settings())).isFalse()
        assertThat(settings().effectiveGroupMute(source.id)).isFalse()
        assertThat(dismissals.requests).isEmpty()
    }

    @Test
    fun confirmedPreviewsAreRedactedBoundedAndExpireOnRollingSevenDayWindow() = runTest {
        bind("面包群")
        val sensitive = "联系 13800138000 订单号 1234567890123 " + "日常公告".repeat(50)
        send("面包群", sensitive)
        send("面包群", "[图片] $sensitive")
        send(message("面包群", "[20条]通知 $sensitive").copy(messagingConversationTitles = listOf("面包群")))
        val rows = confirmed()
        assertThat(rows).hasSize(3)
        for (row in rows) {
            assertThat(row.dismissStatus).isEqualTo("CONFIRMED")
            val preview = requireNotNull(row.bodyPreview)
            assertThat(preview).isNotEmpty()
            assertThat(preview.length).isAtMost(120)
            assertThat(preview).doesNotContain("13800138000")
            assertThat(preview).doesNotContain("1234567890123")
        }
        clock.advanceByMillis(6 * DAY_MILLIS)
        send("面包群", "最近的公告")
        assertThat(confirmed()).hasSize(4)
        clock.advanceByMillis(DAY_MILLIS + 1L)
        audit.pruneExpired()
        assertThat(logs().single().bodyPreview).contains("最近的公告")
        audit.clearAll()
        assertThat(logs()).isEmpty()
    }

    @Test
    fun weeklyStatsCountFoldedInstanceOnceAndDistinctActivitiesIndependently() = runTest {
        bind("面包群")
        send(message("面包群", "[20条]群公告").copy(isGroupConversation = true, conversationTitle = "面包群"))
        send("面包群", "店主: 明天午餐开团，明天10:30截单")
        send("面包群", "店主: 明天午餐开团，明天10:30截单，追加十份")
        val rows = confirmed()
        assertThat(rows.mapNotNull { it.notificationInstanceId }.distinct()).hasSize(3)
        val activity = activities.getAllActivities().single()
        val duplicate = rows.first().copy(id = "second-audit-row")
        val stats = computeWeeklyNotificationStats(
            logs() + duplicate, listOf(activity, activity), start, start + 7 * DAY_MILLIS,
        )
        assertThat(stats.confirmedCollapsedCount).isEqualTo(3)
        assertThat(stats.organizedGroupBuyCount).isEqualTo(1)
    }

    @Test
    fun takeoutPackagesBypassMutedGroupEvenWithIdenticalTitleAndOpenKeywords() = runTest {
        bind("面包群")
        for (pkg in listOf(NotificationChannelPolicy.MEITUAN_PACKAGE, NotificationChannelPolicy.TAOBAO_PACKAGE)) {
            val result = send(message("面包群", "骑手已送达，明天午餐开团").copy(packageName = pkg))
            assertThat((result.decision as ChannelDecision.Accepted).source).isEqualTo(NotifySource.TAKEOUT_PLATFORM)
        }
        assertThat(consumer.observeInbox().first()).isEmpty()
        assertThat(dismissals.requests).isEmpty()
        assertThat(activities.getAllActivities()).isEmpty()
        assertThat(logs()).isEmpty()
        assertThat(reminders.notified).isEmpty()
    }
}
