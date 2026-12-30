package com.campuseats.capture

import android.content.Context
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.TestFixtures
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.delivery.DeliveryMessageMode
import com.campuseats.delivery.DeliveryStage
import com.campuseats.delivery.DeliveryTrackingService
import com.campuseats.notify.NotificationCaptureSink
import com.campuseats.parser.WatchSourceType
import com.campuseats.reminder.GroupBuyReminderMessage
import com.campuseats.reminder.GroupBuyReminderPort
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.InboxEnqueueRequest
import com.campuseats.storage.InboxStatus
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPointDraft
import com.campuseats.storage.PickupPointRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException

/** 测试用假调度器：记录扫描延迟与恢复次数，不做真实协程等待。 */
class FakeInboxScheduler : DurableInboxScheduler {
    val scanDelays = mutableListOf<Long>()
    var recoverCalls = 0

    override fun scheduleScan(delayMillis: Long) {
        scanDelays += delayMillis
    }

    override fun recoverAndSchedule() {
        recoverCalls++
    }
}

/** 脚本化捕获链路 Fake：可设定返回结果或抛出异常，记录每次调用入参。 */
class ScriptableCaptureSink : NotificationCaptureSink {
    var outcome: GroupBuyCaptureOutcome = GroupBuyCaptureOutcome.Ignored
    var throwable: Throwable? = null
    val calls = mutableListOf<Call>()

    data class Call(
        val groupKey: String,
        val messageId: String,
        val text: String,
        val epochMillis: Long,
        val channelTarget: String?,
    )

    override suspend fun ingestNotification(
        groupKey: String,
        messageId: String,
        text: String,
        epochMillis: Long,
        channelTarget: String?,
        isOwnMessage: Boolean,
    ): GroupBuyCaptureOutcome {
        calls += Call(groupKey, messageId, text, epochMillis, channelTarget)
        throwable?.let { throw it }
        return outcome
    }
}

/** 记录到餐即时提醒；断言 B30 配送跟踪是否触达本人。 */
private class FakeGroupBuyReminderPort : GroupBuyReminderPort {
    val messages = mutableListOf<GroupBuyReminderMessage>()
    override fun schedule(triggerAtEpochMillis: Long, message: GroupBuyReminderMessage) = Unit
    override fun cancel(reminderId: String) = Unit
    override fun cancelAll() = Unit
    override fun notifyNow(message: GroupBuyReminderMessage) {
        messages += message
    }
}

/**
 * 持久化收件箱消费段：入队 / 重启续跑 / 退避重试 / 超限降级 / 48h TTL 清理 / 单条重跑。
 * 真实 Room 内存库 + FakeClock；捕获链路与调度均注入 Fake，不触达网络与系统服务。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DurableInboxConsumerServiceTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var inbox: DurableInboxRepository
    private lateinit var auditRepository: CaptureAuditLogRepository
    private lateinit var sink: ScriptableCaptureSink
    private lateinit var scheduler: FakeInboxScheduler

    private fun newService(
        maxRetries: Int = DurableInboxConsumerService.DEFAULT_MAX_RETRIES,
        watchSources: WatchSourceRepository? = null,
    ) = DurableInboxConsumerService(
        inbox = inbox,
        sink = sink,
        scheduler = scheduler,
        clock = clock,
        auditRepository = auditRepository,
        watchSources = watchSources,
        maxRetries = maxRetries,
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        inbox = DurableInboxRepository(database, clock)
        auditRepository = CaptureAuditLogRepository(database, clock)
        sink = ScriptableCaptureSink()
        scheduler = FakeInboxScheduler()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun mentions_areLocalAndDeduplicatedAcrossServiceRecreation() = runTest {
        val merchants = MerchantRepository(database, clock)
        val watchSources = WatchSourceRepository(database, clock)
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "二饭烤肉",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "campus-eats://group/二饭烤肉",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        val source = watchSources.save(merchant.merchant.id, "二饭烤肉群", WatchSourceType.GROUP_CHAT)
        val preferences = UserPreferencesRepository(
            TestFixtures.newTestDataStore(tempFolder.newFolder(), backgroundScope), clock,
        )
        val reminder = FakeGroupBuyReminderPort()
        fun service() = DurableInboxConsumerService(
            inbox, sink, scheduler, clock, auditRepository, watchSources,
            preferences = preferences, groupBuyReminderPort = reminder,
            resolveVision = { error("入队提醒不应请求 AI 能力") },
        )
        val event = InboxEnqueueRequest("二饭烤肉群", "one", "@我 私密内容", clock.nowEpochMillis())
        val consumer = service()
        consumer.enqueue(event.copy(isFolded = true, messageId = "folded"))
        consumer.enqueue(event.copy(isOwnMessage = true, messageId = "own"))
        assertThat(reminder.messages).isEmpty()
        consumer.enqueue(event)
        service().enqueue(event)
        assertThat(reminder.messages.single().body).isEqualTo("请打开微信查看消息")
        preferences.setPersonalMentionMerchantOverrides(mapOf(source.merchantId to "OFF"))
        consumer.enqueue(event.copy(messageId = "two"))
        preferences.setPersonalMentionMerchantOverrides(emptyMap())
        preferences.setGroupBuyRemindersMasterEnabled(false)
        consumer.enqueue(event.copy(messageId = "three"))
        assertThat(reminder.messages).hasSize(1)
        assertThat(sink.calls).isEmpty()
    }

    @Test
    fun enqueue_persistsPendingEntry_andRequestsScan() = runTest {
        val service = newService()

        service.enqueue(
            InboxEnqueueRequest(
                sourceKey = "甜品团",
                messageId = "msg-1",
                text = "甜品商家A：明天 11:40 开团下单",
                epochMillis = clock.nowEpochMillis(),
                channelTarget = "campus-eats://group/甜品团",
            ),
        )

        val entries = inbox.observeAll().first()
        assertThat(entries).hasSize(1)
        val entry = entries.single()
        assertThat(entry.status).isEqualTo(InboxStatus.PENDING)
        assertThat(entry.sourceKey).isEqualTo("甜品团")
        assertThat(entry.retryCount).isEqualTo(0)
        assertThat(entry.nextRetryAt).isNull()
        // 48h TTL：过期时刻 = 入队时刻 + 48h。
        assertThat(entry.expiresAt - entry.receivedAt).isEqualTo(DurableInboxRepository.INBOX_TTL_MILLIS)
        assertThat(scheduler.scanDelays).isNotEmpty()
    }

    @Test
    fun fulfillmentIgnored_recordsIgnoredAuditWithoutActivity() = runTest {
        val service = newService()
        sink.outcome = GroupBuyCaptureOutcome.FulfillmentIgnored
        service.enqueue(
            InboxEnqueueRequest(
                sourceKey = "二饭烤肉群",
                messageId = "msg-f1",
                text = "已存黄色美团外卖柜，尾号取餐",
                epochMillis = clock.nowEpochMillis(),
            ),
        )

        service.processDue()

        val logs = auditRepository.observeLogs().first()
        assertThat(logs).hasSize(1)
        assertThat(logs.single().outcome).isEqualTo("Ignored")
        assertThat(logs.single().rejectReason).contains("履约")
        val done = inbox.observeAll().first().single()
        assertThat(done.status).isEqualTo(InboxStatus.DONE)
    }

    @Test
    fun fulfillmentDeliveryNotice_recordsOwnPointEventNotifiesAndKeepsOriginal() = runTest {
        val merchants = MerchantRepository(database, clock)
        val groupBuys = GroupBuyRepository(database, clock)
        val watchSources = WatchSourceRepository(database, clock)
        val pickupPoints = PickupPointRepository(database, clock)
        val reminder = FakeGroupBuyReminderPort()
        val tracking = DeliveryTrackingService(groupBuys, watchSources, pickupPoints)

        pickupPoints.upsert(PickupPointDraft(id = "pp-1", name = "三饭"))
        pickupPoints.upsert(PickupPointDraft(id = "pp-2", name = "南门"))
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "二饭烤肉",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "campus-eats://group/二饭烤肉",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        val source = watchSources.save(merchant.merchant.id, "二饭烤肉群", WatchSourceType.GROUP_CHAT)
        watchSources.setDeliveryConvention(source.id, DeliveryMessageMode.TEXT, "阿强")
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                mealDateEpochDay = clock.today().toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
                openAtEpochMillis = clock.nowEpochMillis() - 60_000L,
                cutoffAtEpochMillis = clock.nowEpochMillis() + 10 * 60_000L,
                providedPickupPointIds = listOf("pp-1", "pp-2"),
            ),
        )
        groupBuys.joinCampusActivity(activity.id, "pp-1", null)

        val service = DurableInboxConsumerService(
            inbox = inbox,
            sink = sink,
            scheduler = scheduler,
            clock = clock,
            auditRepository = auditRepository,
            watchSources = watchSources,
            deliveryTrackingService = tracking,
            groupBuyReminderPort = reminder,
        )
        sink.outcome = GroupBuyCaptureOutcome.FulfillmentIgnored

        // 指定送餐员本人点位已到：正文前缀解析出「阿强」，与约定匹配，提醒本人。
        service.enqueue(
            InboxEnqueueRequest(
                sourceKey = "二饭烤肉群",
                messageId = "msg-d1",
                text = "阿强:三饭已到",
                epochMillis = clock.nowEpochMillis(),
            ),
        )
        service.processDue()

        assertThat(reminder.messages).hasSize(1)
        assertThat(reminder.messages.single().activityIds).containsExactly(activity.id)
        val events = groupBuys.listDeliveryEvents(activity.id)
        assertThat(events).hasSize(1)
        assertThat(events.single().stage).isEqualTo(DeliveryStage.ARRIVED)
        assertThat(events.single().pointId).isEqualTo("pp-1")
        assertThat(events.single().senderName).isEqualTo("阿强")

        // 非指定送餐员：不提醒，仅保留原通知，落一条未命中的进展记录。
        service.enqueue(
            InboxEnqueueRequest(
                sourceKey = "二饭烤肉群",
                messageId = "msg-d2",
                text = "隔壁:三饭已到",
                epochMillis = clock.nowEpochMillis(),
            ),
        )
        service.processDue()

        assertThat(reminder.messages).hasSize(1)
        assertThat(groupBuys.listDeliveryEvents(activity.id)).hasSize(2)
        // 原通知保留：条目正常完成、不收起，也不改动实选点与取餐完成状态。
        val entries = inbox.observeAll().first()
        assertThat(entries.map { it.status }).containsExactly(InboxStatus.DONE, InboxStatus.DONE)
        val after = groupBuys.getActivity(activity.id)
        assertThat(after?.actualPickupPointId).isEqualTo("pp-1")
    }

    @Test
    fun recover_afterRestart_resumesInterruptedProcessing_andConsumesPending() = runTest {
        val service = newService()
        service.enqueue(InboxEnqueueRequest("团A", "m-1", "开团消息一", clock.nowEpochMillis()))
        service.enqueue(InboxEnqueueRequest("团B", "m-2", "开团消息二", clock.nowEpochMillis()))
        // 模拟上次进程被杀：第二条悬挂在 PROCESSING。
        val second = inbox.observeAll().first().first { it.sourceKey == "团B" }
        database.durableInboxDao().updateStatus(second.id, InboxStatus.PROCESSING.name, 2, null)

        // 重启恢复：悬挂 PROCESSING 回 PENDING，触发首轮扫描。
        service.recover()
        assertThat(scheduler.recoverCalls).isEqualTo(1)
        assertThat(inbox.findById(second.id)?.retryCount).isEqualTo(2)

        service.processDue()

        assertThat(sink.calls).hasSize(2)
        val done = inbox.observeAll().first().all { it.status == InboxStatus.DONE }
        assertThat(done).isTrue()
    }

    @Test
    fun retryableFailure_backsOff_exhaustsThenFallsBackToLocalRule() = runTest {
        val service = newService(maxRetries = 2)
        service.enqueue(InboxEnqueueRequest("团A", "m-1", "断网时的开团消息", clock.nowEpochMillis()))
        sink.throwable = SocketTimeoutException("read timed out")

        // 第一次失败：退避重试，retryCount=1，下次重试时刻在未来。
        service.processDue()
        var entry = inbox.observeAll().first().single()
        assertThat(entry.status).isEqualTo(InboxStatus.PENDING)
        assertThat(entry.retryCount).isEqualTo(1)
        assertThat(entry.nextRetryAt).isNotNull()
        assertThat(sink.calls).hasSize(1)
        assertThat(scheduler.scanDelays.last()).isEqualTo(5_000L)

        // 退避未到：不到期，不重复重试。
        service.processDue()
        assertThat(sink.calls).hasSize(1)

        // 推进越过退避时刻：第二次失败，retryCount=2（达到上限）。
        clock.advanceByMillis(30_000L)
        service.processDue()
        entry = inbox.observeAll().first().single()
        assertThat(entry.retryCount).isEqualTo(2)

        // 再次失败：超过上限 → FAILED，降级本地规则兜底再跑一次，不丢消息、不崩。
        clock.advanceByMillis(30_000L)
        service.processDue()
        entry = inbox.observeAll().first().single()
        assertThat(entry.status).isEqualTo(InboxStatus.FAILED)
        // 前两次重试失败 + 超限后兜底本地链路一次。
        assertThat(sink.calls.size).isAtLeast(3)
    }

    @Test
    fun nonRetryableFailure_markedFailedWithoutBackoffRetry() = runTest {
        val service = newService()
        service.enqueue(InboxEnqueueRequest("团A", "m-1", "参数错误消息", clock.nowEpochMillis()))
        sink.throwable = IllegalStateException("未知的本地状态")

        service.processDue()

        val entry = inbox.observeAll().first().single()
        assertThat(entry.status).isEqualTo(InboxStatus.FAILED)
        // 不可重试：只失败一次，兜底链路再跑一次。
        assertThat(sink.calls.size).isAtLeast(2)
    }

    @Test
    fun expiredEntries_purgeRawBody_after48hTtl_keepsFreshEntries() = runTest {
        val service = newService()
        service.enqueue(InboxEnqueueRequest("旧团", "old-1", "两天前的开团消息", clock.nowEpochMillis()))
        clock.advanceByMillis(49 * 60 * 60_000L)
        inbox.purgeExpired(clock.nowEpochMillis())

        val expired = inbox.observeAll().first().firstOrNull { it.sourceKey == "旧团" }
        assertThat(expired).isNull()

        // 新入队条目未过期，保留。
        service.enqueue(InboxEnqueueRequest("新团", "new-1", "刚收到的开团消息", clock.nowEpochMillis()))
        inbox.purgeExpired(clock.nowEpochMillis())
        val fresh = inbox.observeAll().first()
        assertThat(fresh).hasSize(1)
        assertThat(fresh.single().sourceKey).isEqualTo("新团")
    }

    @Test
    fun fullBatch_schedulesRemainingDueEntries() = runTest {
        val service = newService()
        repeat(DurableInboxRepository.BATCH_LIMIT + 1) {
            service.enqueue(InboxEnqueueRequest("团A", "m-$it", "开团消息 $it", clock.nowEpochMillis()))
        }

        service.processDue()
        assertThat(sink.calls).hasSize(DurableInboxRepository.BATCH_LIMIT)
        assertThat(scheduler.scanDelays.last()).isEqualTo(0L)
        service.processDue()
        assertThat(sink.calls).hasSize(DurableInboxRepository.BATCH_LIMIT + 1)
    }

    @Test
    fun localConsumptionDropsMessagesFromPreviousBinding() = runTest {
        val sources = WatchSourceRepository(database, clock)
        val merchants = MerchantRepository(database, clock)
        val old = merchants.createMerchant(MerchantDraft(name = "旧商家", supplyMode = SupplyMode.DELIVERY, channels = emptyList()))
        val new = merchants.createMerchant(MerchantDraft(name = "新商家", supplyMode = SupplyMode.DELIVERY, channels = emptyList()))
        val oldSource = sources.save(old.merchant.id, "团A", WatchSourceType.GROUP_CHAT)
        val service = newService(watchSources = sources)
        service.enqueue(InboxEnqueueRequest("团A", "m-1", "旧商家的开团消息", clock.nowEpochMillis()))
        clock.advanceByMillis(1)
        sources.delete(oldSource.id)
        sources.save(new.merchant.id, "团A", WatchSourceType.GROUP_CHAT)
        service.enqueue(InboxEnqueueRequest("团A", "m-2", "新商家的开团消息", clock.nowEpochMillis()))

        service.processDue()

        assertThat(sink.calls.map { it.text }).containsExactly("新商家的开团消息")
        assertThat(inbox.observeAll().first().map { it.status }).containsExactly(InboxStatus.DONE, InboxStatus.DONE)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun schedulingDuringScanDoesNotCancelTheRunningScan() = runTest {
        val finishFirst = CompletableDeferred<Unit>()
        val scans = mutableListOf<Int>()
        val scheduler = CoroutineDurableInboxScheduler(
            scanAction = {
                val index = scans.size
                scans += index
                if (index == 0) finishFirst.await()
                scans += index + 10
            },
            scope = this,
        )
        scheduler.scheduleScan(0)
        runCurrent()
        scheduler.scheduleScan(20)
        advanceTimeBy(21)
        finishFirst.complete(Unit)
        runCurrent()
        assertThat(scans).containsExactly(0, 1, 11, 10).inOrder()
    }

    @Test
    fun resubmit_resetFailedEntryToPending_triggersImmediateConsume() = runTest {
        val service = newService()
        service.enqueue(InboxEnqueueRequest("团A", "m-1", "待重跑消息", clock.nowEpochMillis()))
        // 先制造一条 FAILED 条目。
        sink.throwable = IllegalStateException("本地状态异常")
        service.processDue()
        var entry = inbox.observeAll().first().single()
        assertThat(entry.status).isEqualTo(InboxStatus.FAILED)

        // 单条重新解析：回 PENDING、清重试计数，并立即触发扫描。
        sink.throwable = null
        service.resubmit(entry.id)
        entry = inbox.findById(entry.id)!!
        assertThat(entry.status).isEqualTo(InboxStatus.PENDING)
        assertThat(entry.retryCount).isEqualTo(0)
        assertThat(entry.nextRetryAt).isNull()
        assertThat(scheduler.scanDelays.last()).isEqualTo(0L)

        service.processDue()
        val done = inbox.findById(entry.id)!!
        assertThat(done.status).isEqualTo(InboxStatus.DONE)
        assertThat(sink.calls.last().text).isEqualTo("待重跑消息")
    }

    @Test
    fun auditSummary_isNotTouchedByInboxTtlPurge() = runTest {
        val service = newService()
        // 原始正文含敏感信息；审计在写入时即脱敏。收件箱 TTL 清理只删收件箱整行，
        // 不触碰审计表，48h 后库里只剩不可还原的脱敏摘要。
        val sensitiveBody = "联系人 13800138000，订单号 1234567890123，收货地址 广州市天河区内环东路1号"
        auditRepository.record(
            sourceName = "甜品团",
            channelId = null,
            title = "甜品团",
            bodyPreview = sensitiveBody,
            outcome = "LeadCreated",
            cleaned = false,
        )
        service.enqueue(InboxEnqueueRequest("旧团", "old-1", "过期原文 13800138000", clock.nowEpochMillis()))
        clock.advanceByMillis(49 * 60 * 60_000L)
        inbox.purgeExpired(clock.nowEpochMillis())

        val logs = auditRepository.observeLogs().first()
        assertThat(logs).hasSize(1)
        val preview = logs.single().bodyPreview.orEmpty()
        assertThat(preview).doesNotContain("13800138000")
        assertThat(preview).doesNotContain("1234567890123")
        assertThat(preview).doesNotContain("内环东路1号")
    }

    @Test
    fun auditOutcomeLabels_areExplicitStableConstantsNotClassNames() {
        assertThat(GroupBuyCaptureOutcome.Ignored.auditOutcome).isEqualTo("Ignored")
        assertThat(GroupBuyCaptureOutcome.FulfillmentIgnored.auditOutcome).isEqualTo("Ignored")
        assertThat(GroupBuyCaptureOutcome.AutoPromoted(emptyList(), createdCount = 1).auditOutcome)
            .isEqualTo("AutoPromoted")
        assertThat(GroupBuyCaptureOutcome.AutoPromoted(emptyList(), createdCount = 0).auditOutcome)
            .isEqualTo("ExistingActivity")
        assertThat(GroupBuyCaptureOutcome.ClosedExisting(emptyList()).auditOutcome).isEqualTo("ClosedExisting")
    }
}
