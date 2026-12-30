package com.campuseats.capture

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.PlatformPackages
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionSupport
import com.campuseats.notify.HostedBatchRequest
import com.campuseats.notify.HostedBatchResult
import com.campuseats.notify.NotificationCaptureSink
import com.campuseats.parser.ParseMode
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.testutil.TestFixtures
import com.campuseats.notify.DismissOutcome
import com.campuseats.notify.NotificationCaptureOrchestrator
import com.campuseats.notify.NotificationDismissPort
import com.campuseats.notify.NotificationDismissRequest
import com.campuseats.notify.NotificationGroupMode
import com.campuseats.notify.NotificationSnapshot
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DurableInboxAutoCollapseTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var preferences: UserPreferencesRepository
    private lateinit var watchSources: WatchSourceRepository
    private lateinit var auditRepo: CaptureAuditLogRepository
    private lateinit var inboxRepo: DurableInboxRepository
    private lateinit var sink: ScriptableCaptureSink
    private lateinit var dismissPort: RecordingDismissPort
    private lateinit var consumer: DurableInboxConsumerService
    private lateinit var orchestrator: NotificationCaptureOrchestrator

    private class RecordingDismissPort : NotificationDismissPort {
        var fail = false
        val dismissed = mutableListOf<NotificationDismissRequest>()
        override fun dismiss(request: NotificationDismissRequest): DismissOutcome {
            dismissed += request
            check(!fail)
            return DismissOutcome.DISMISSED
        }
    }

    private object NoOpScheduler : DurableInboxScheduler {
        override fun scheduleScan(delayMillis: Long) = Unit
        override fun recoverAndSchedule() = Unit
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)

        val prefsDir = tempFolder.newFolder("prefs")
        val scope = TestScope(UnconfinedTestDispatcher())
        val dataStore = TestFixtures.newTestDataStore(prefsDir, scope)
        preferences = UserPreferencesRepository(dataStore)
        watchSources = WatchSourceRepository(database, clock)
        auditRepo = CaptureAuditLogRepository(database, clock)
        inboxRepo = DurableInboxRepository(database, clock)
        sink = ScriptableCaptureSink().apply {
            outcome = GroupBuyCaptureOutcome.AutoPromoted(emptyList())
        }
        dismissPort = RecordingDismissPort()
        consumer = DurableInboxConsumerService(
            inbox = inboxRepo,
            sink = sink,
            scheduler = NoOpScheduler,
            clock = clock,
            auditRepository = auditRepo,
            watchSources = watchSources,
            preferences = preferences,
            dismissPort = dismissPort,
        )
        orchestrator = NotificationCaptureOrchestrator(
            sink = sink,
            auditRepository = auditRepo,
            preferences = preferences,
            inboxEnqueuer = consumer,
            watchSources = watchSources,
            dismissPort = dismissPort,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seedBoundGroup(groupName: String): String {
        val merchant = MerchantRepository(database, clock).createMerchant(
            MerchantDraft(
                name = "阿梅煲仔饭$groupName",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        )
        return watchSources.save(
            merchantId = merchant.merchant.id,
            sourceName = groupName,
            sourceType = WatchSourceType.GROUP_CHAT,
        ).id
    }

    private fun wechatSnapshot(
        groupName: String,
        text: String,
        key: String = "wx-key-1",
        id: Int = 42,
    ) = NotificationSnapshot(
        packageName = PlatformPackages.WECHAT,
        channelId = "message_channel_1",
        category = "msg",
        title = groupName,
        text = text,
        key = key,
        tag = "wx-tag",
        id = id,
        postTimeMillis = clock.nowEpochMillis(),
    )

    @Test
    fun immediateMutePrecedesRecognitionAndSurvivesIgnoredMessagesAndFailures() = runTest {
        val immediate = NotificationCaptureOrchestrator(
            sink = sink, auditRepository = auditRepo, preferences = preferences,
            watchSources = watchSources, dismissPort = dismissPort,
        )
        val name = "午饭群"
        val id = seedBoundGroup(name)
        preferences.setGroupMuteOverride(id, GroupNotificationMuteOverride.MUTE)
        for (mode in ParseMode.entries) {
            watchSources.setParseMode(id, mode)
            sink.outcome = GroupBuyCaptureOutcome.Ignored
            val bodies = listOf("哈哈", "小王：[图片]", "广告", "群公告", "[有人@我]", "@所有人", "???")
            for ((index, body) in bodies.withIndex()) {
                val snapshot = wechatSnapshot(name, body, "$mode-$index")
                val before = sink.calls.size
                immediate.handle(snapshot)
                immediate.handle(snapshot)
                assertThat(sink.calls).hasSize(before + 1)
                assertThat(sink.calls.last().text).isEqualTo(body)
                assertThat(dismissPort.dismissed.count { it.key == snapshot.key }).isEqualTo(1)
            }
            immediate.handle(wechatSnapshot(name, "外卖已送达，请取餐", "$mode-delivery"))
            assertThat(dismissPort.dismissed.last().key).isEqualTo("$mode-delivery")
            sink.throwable = java.net.SocketTimeoutException()
            immediate.handle(wechatSnapshot(name, "今日开团", "$mode-timeout"))
            assertThat(dismissPort.dismissed.last().key).isEqualTo("$mode-timeout")
            sink.throwable = null
        }
    }

    @Test
    fun mutedInboxDismissesOnceBeforeConsumptionWithoutAuthorizingHostedBatches() = runTest {
        var batches = 0
        val guardedSink = object : NotificationCaptureSink by sink {
            override suspend fun ingestHostedBatchWithResults(request: HostedBatchRequest): HostedBatchResult {
                batches++
                error("未授权")
            }
        }
        val guarded = DurableInboxConsumerService(
            inbox = inboxRepo, sink = guardedSink, scheduler = NoOpScheduler, clock = clock,
            auditRepository = auditRepo, watchSources = watchSources, preferences = preferences,
            dismissPort = dismissPort,
            resolveVision = {
                VisionEnvironment(
                    visionEnabled = false, configured = true, support = VisionSupport.NOT_SUPPORTED,
                    isOnline = true, groupMessageEnabled = false,
                )
            },
        )
        val queued = NotificationCaptureOrchestrator(
            sink = guardedSink, auditRepository = auditRepo, preferences = preferences,
            inboxEnqueuer = guarded, watchSources = watchSources, dismissPort = dismissPort,
        )
        sink.outcome = GroupBuyCaptureOutcome.Ignored
        val name = "午餐快报"
        val id = seedBoundGroup(name)
        preferences.setGroupMuteOverride(id, GroupNotificationMuteOverride.MUTE)
        for ((index, mode) in ParseMode.entries.withIndex()) {
            watchSources.setParseMode(id, mode)
            val snapshot = wechatSnapshot(name, "老板：[图片]", mode.name)
            repeat(2) { queued.handle(snapshot) }
            assertThat(dismissPort.dismissed).hasSize(index + 1)
            assertThat(sink.calls).hasSize(index)
            val logs = auditRepo.observeLogs().first()
            assertThat(logs).hasSize(index + 1)
            assertThat(logs.all { it.cleaned && it.title == name && it.bodyPreview == "老板：[图片]" }).isTrue()
            repeat(2) { guarded.processDue() }
            assertThat(sink.calls).hasSize(index + 1)
            assertThat(sink.calls.last().text).isEqualTo(snapshot.text)
            assertThat(dismissPort.dismissed).hasSize(index + 1)
            assertThat(batches).isEqualTo(0)
            assertThat(auditRepo.observeLogs().first().map { it.outcome })
                .containsExactlyElementsIn(List(index + 1) { "Ignored" })
        }
    }

    @Test
    fun clearingMutedImageBeforeConsumptionDoesNotRestoreCollapsedRow() = runTest {
        val name = "午饭群"
        preferences.setGroupMuteOverride(seedBoundGroup(name), GroupNotificationMuteOverride.MUTE)
        sink.outcome = GroupBuyCaptureOutcome.Ignored
        orchestrator.handle(wechatSnapshot(name, "小王：[图片]"))
        assertThat(auditRepo.observeLogs().first().single().cleaned).isTrue()
        auditRepo.clearAll()
        consumer.processDue()
        assertThat(auditRepo.observeLogs().first()).isEmpty()
    }

    @Test
    fun hostedTimeoutAndFallbackDoNotDismissTwice() = runTest {
        val name = "团餐群"
        val id = seedBoundGroup(name)
        watchSources.setParseMode(id, ParseMode.AI_HOSTED)
        preferences.setGroupMuteOverride(id, GroupNotificationMuteOverride.MUTE)
        var calls = 0
        val failing = object : NotificationCaptureSink by sink {
            override suspend fun ingestHostedBatchWithResults(request: HostedBatchRequest): HostedBatchResult {
                calls++
                assertThat(dismissPort.dismissed).hasSize(1)
                assertThat(request.current.single().text).isEqualTo("今日午餐开团")
                throw java.net.SocketTimeoutException()
            }
        }
        val queue = DurableInboxConsumerService(
            inbox = inboxRepo, sink = failing, scheduler = NoOpScheduler, clock = clock,
            auditRepository = auditRepo, watchSources = watchSources, preferences = preferences,
            dismissPort = dismissPort, maxRetries = 0,
        )
        val request = com.campuseats.storage.InboxEnqueueRequest(
            sourceKey = name, messageId = "timeout", text = "今日午餐开团", epochMillis = clock.nowEpochMillis(),
            notificationPackage = PlatformPackages.WECHAT, notificationKey = "timeout",
            notificationId = 1, postTimeMillis = clock.nowEpochMillis(),
        )
        queue.enqueue(request)
        assertThat(dismissPort.dismissed).hasSize(1)
        repeat(2) { queue.processDue() }
        assertThat(calls).isEqualTo(1)
        assertThat(sink.calls).hasSize(1)
        assertThat(dismissPort.dismissed).hasSize(1)
        assertThat(auditRepo.observeLogs().first().single().cleaned).isTrue()
    }

    @Test
    fun keepOverridesHostingAndMuteNeverTransfersToReboundGroup() = runTest {
        val name = "便当群"
        val id = seedBoundGroup(name)
        preferences.setGroupMuteOverride(id, GroupNotificationMuteOverride.MUTE)
        orchestrator.handle(wechatSnapshot(name, "[3条]老板：开团", "folded"))
        orchestrator.handle(wechatSnapshot(name, "开团", "summary").copy(isGroupSummary = true))
        consumer.processDue()
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode(NotificationGroupMode.AUTO_COLLAPSE.name)
        preferences.setGroupMuteOverride(id, GroupNotificationMuteOverride.KEEP)
        orchestrator.handle(wechatSnapshot(name, "今日开团", "keep"))
        consumer.processDue()
        assertThat(sink.calls.last().text).isEqualTo("今日开团")
        preferences.setNotifyHostingEnabled(false)
        preferences.setGroupMuteOverride(id, GroupNotificationMuteOverride.MUTE)
        val merchantId = database.watchSourceDao().getAll().single().merchantId
        watchSources.delete(id)
        val rebound = watchSources.save(
            merchantId = merchantId,
            sourceName = name, sourceType = WatchSourceType.GROUP_CHAT,
        )
        assertThat(preferences.observePreferences().first().groupMuteOverrideFor(rebound.id))
            .isEqualTo(GroupNotificationMuteOverride.FOLLOW_DEFAULT)
        orchestrator.handle(wechatSnapshot(name, "新群消息", "rebound"))
        consumer.processDue()
        assertThat(dismissPort.dismissed.map { it.key }).containsExactly("folded")
    }

    @Test
    fun boundGroupWithAutoCollapseDismissesNotificationAfterInboxConsumption() = runTest {
        seedBoundGroup("广工煲仔饭群")
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode(NotificationGroupMode.AUTO_COLLAPSE.name)

        orchestrator.handle(
            wechatSnapshot("广工煲仔饭群", "今日午餐开团，腊味煲仔饭 18 元，11:00 截单，三饭自提"),
        )
        assertThat(dismissPort.dismissed).isEmpty()

        consumer.processDue()

        assertThat(dismissPort.dismissed).hasSize(1)
        val req = dismissPort.dismissed.single()
        assertThat(req.packageName).isEqualTo(PlatformPackages.WECHAT)
        assertThat(req.key).isEqualTo("wx-key-1")
        assertThat(req.tag).isEqualTo("wx-tag")
        assertThat(req.postTimeMillis).isEqualTo(clock.nowEpochMillis())
        assertThat(req.id).isEqualTo(42)

        val logs = auditRepo.observeLogs().first()
        assertThat(logs.first().cleaned).isTrue()
    }

    @Test
    fun foldedEvidenceSurvivesQueueAndMixedConversationsStayVisible() = runTest {
        val name = "午饭群"
        val id = seedBoundGroup(name)
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode(NotificationGroupMode.AUTO_COLLAPSE.name)
        val single = wechatSnapshot(name, "[20条]老板：今日午餐开团", "single")
            .copy(isGroupConversation = true, conversationTitle = name)
        orchestrator.handle(single)
        assertThat(dismissPort.dismissed).isEmpty()
        consumer.processDue()
        assertThat(sink.calls.single().text).isEqualTo("老板：今日午餐开团")
        assertThat(dismissPort.dismissed.single().key).isEqualTo("single")

        preferences.setGroupMuteOverride(id, GroupNotificationMuteOverride.MUTE)
        preferences.setGroupMuteOverride(seedBoundGroup("晚饭群"), GroupNotificationMuteOverride.MUTE)
        orchestrator.handle(single.copy(key = "mixed", messagingConversationTitles = listOf("小王", name)))
        orchestrator.handle(single.copy(key = "groups", messagingConversationTitles = listOf("晚饭群", name)))
        orchestrator.handle(single.copy(key = "summary", isGroupSummary = true))
        orchestrator.handle(single.copy(key = "muted", text = "[20条]老板：明日开团"))
        assertThat(dismissPort.dismissed.map { it.key }).containsExactly("single", "muted")
        consumer.processDue()
        assertThat(dismissPort.dismissed).hasSize(2)
        assertThat(auditRepo.observeLogs().first().filter { it.cleaned }.map { it.bodyPreview })
            .containsExactly("老板：今日午餐开团", "老板：明日开团")
    }

    @Test
    fun foldedWithoutConversationEvidenceIsPreserved() = runTest {
        seedBoundGroup("广工煲仔饭群")
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode(NotificationGroupMode.AUTO_COLLAPSE.name)

        orchestrator.handle(
            wechatSnapshot("广工煲仔饭群", "[3条]老板: 今日午餐开团，腊味煲仔饭 18 元，11:00 截单", "mixed")
                .copy(expandedText = "小王：你好\n广工煲仔饭群：开团"),
        )
        consumer.processDue()

        assertThat(dismissPort.dismissed).isEmpty()
        val logs = auditRepo.observeLogs().first()
        assertThat(logs.first().cleaned).isFalse()

        orchestrator.handle(
            wechatSnapshot("广工煲仔饭群", "[3条]老板: 今日午餐开团，腊味煲仔饭 18 元，11:00 截单", "single-plain"),
        )
        consumer.processDue()
        assertThat(dismissPort.dismissed.map { it.key }).containsExactly("single-plain")
    }

    @Test
    fun delayedConsumptionRejectsUnsafeTargetsAndRevokedBindings() = runTest {
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode(NotificationGroupMode.AUTO_COLLAPSE.name)
        val dao = database.watchSourceDao()
        for (case in listOf("summary", "dm", "disabled", "renamed", "ambiguous", "unbind", "revoke")) {
            val name = "午餐群$case"
            seedBoundGroup(name)
            val row = dao.getAll().single { it.sourceName == name }
            val snapshot = wechatSnapshot(name, "今日午餐开团，煲仔饭 18 元，11:00 截单", key = case)
            orchestrator.handle(snapshot.copy(isGroupSummary = case == "summary"))
            when (case) {
                "dm" -> dao.upsert(row.copy(sourceType = WatchSourceType.MERCHANT_DM))
                "disabled" -> watchSources.setEnabled(row.id, false)
                "renamed" -> dao.upsert(row.copy(sourceName = "改名群"))
                "ambiguous" -> dao.upsert(row.copy(id = "duplicate"))
                "unbind" -> watchSources.delete(row.id)
                "revoke" -> preferences.setNotifyHostingEnabled(false)
            }
            consumer.processDue()
            if (case in listOf("summary", "dm", "revoke")) {
                assertThat(auditRepo.observeLogs().first().any { it.title == name }).isTrue()
            }
            assertThat(dismissPort.dismissed).isEmpty()
        }
    }

    @Test
    fun throwingPortDoesNotRetryOrLoseSuccessfulCapture() = runTest {
        seedBoundGroup("午餐群")
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode(NotificationGroupMode.AUTO_COLLAPSE.name)
        dismissPort.fail = true
        orchestrator.handle(wechatSnapshot("午餐群", "今日午餐开团，煲仔饭 18 元，11:00 截单"))
        consumer.processDue()
        consumer.recover()
        consumer.processDue()
        assertThat(dismissPort.dismissed).hasSize(1)
        val log = auditRepo.observeLogs().first().single()
        assertThat(log.cleaned).isFalse()
        assertThat(log.rejectReason).contains("收起端口不可用")
    }

    @Test
    fun ignoredChatWithoutSuccessfulDismissalLeavesNoAudit() = runTest {
        val name = "闲聊群"
        val id = seedBoundGroup(name)
        sink.outcome = GroupBuyCaptureOutcome.Ignored
        orchestrator.handle(wechatSnapshot(name, "小明：哈哈", "keep"))
        consumer.processDue()
        preferences.setGroupMuteOverride(id, GroupNotificationMuteOverride.MUTE)
        dismissPort.fail = true
        orchestrator.handle(wechatSnapshot(name, "小明：明天见", "failed"))
        consumer.processDue()
        assertThat(dismissPort.dismissed).hasSize(1)
        assertThat(auditRepo.observeLogs().first()).isEmpty()
    }

    @Test
    fun keepModeRetainsOriginalNotification() = runTest {
        seedBoundGroup("广工煲仔饭群")
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode(NotificationGroupMode.KEEP.name)

        orchestrator.handle(
            wechatSnapshot("广工煲仔饭群", "今日午餐开团，腊味煲仔饭 18 元，11:00 截单"),
        )
        consumer.processDue()

        assertThat(dismissPort.dismissed).isEmpty()
    }
}
