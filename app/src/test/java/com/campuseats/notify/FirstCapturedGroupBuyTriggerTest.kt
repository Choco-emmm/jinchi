package com.campuseats.notify

import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.DurableInboxConsumerService
import com.campuseats.capture.FakeInboxScheduler
import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.CaptureLead
import com.campuseats.storage.CaptureLeadSource
import com.campuseats.storage.CaptureLeadStatus
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.DurableInboxRepository
import com.campuseats.storage.FirstCapturedGroupBuyState
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.InboxEnqueueRequest
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FirstCapturedGroupBuyTriggerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: CampusEatsDatabase
    private lateinit var preferences: UserPreferencesRepository
    private lateinit var auditRepository: CaptureAuditLogRepository
    private lateinit var inboxRepository: DurableInboxRepository
    private val clock = FakeClock(1_766_000_000_000L)

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CampusEatsDatabase::class.java,
        ).allowMainThreadQueries().build()

        val prefsDir = tempFolder.newFolder("prefs")
        val dataStoreScope = TestScope(UnconfinedTestDispatcher())
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "campus_eats.preferences_pb").toOkioPath() },
            ),
            scope = dataStoreScope,
        )
        preferences = UserPreferencesRepository(dataStore, clock)
        auditRepository = CaptureAuditLogRepository(database, clock)
        inboxRepository = DurableInboxRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun fakeActivity(id: String): GroupBuyActivity = GroupBuyActivity(
        id = id,
        merchantId = "merchant-1",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = null,
        openAtEpochMillis = null,
        cutoffAtEpochMillis = null,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = "午餐拼团 11:30 截单",
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = false,
        createdAtEpochMillis = clock.nowEpochMillis(),
        updatedAtEpochMillis = clock.nowEpochMillis(),
    )

    private fun fakeLead(id: String): CaptureLead = CaptureLead(
        id = id,
        source = CaptureLeadSource.NOTIFICATION,
        rawText = "疑似开团",
        imageUri = null,
        merchantId = null,
        candidateMerchantName = null,
        status = CaptureLeadStatus.PENDING,
        slots = emptyList(),
        createdAtEpochMillis = clock.nowEpochMillis(),
        updatedAtEpochMillis = clock.nowEpochMillis(),
    )

    private fun snapshot(key: String, text: String = "群消息"): NotificationSnapshot =
        NotificationSnapshot(
            packageName = "com.tencent.mm",
            channelId = "message_channel_new_id",
            category = "msg",
            title = "三饭拼团群",
            text = text,
            key = key,
            tag = null,
            id = key.hashCode(),
            postTimeMillis = clock.nowEpochMillis(),
        )

    @Test
    fun directOrchestratorRecordsOnlyFirstNewlyCreatedActivity() = runTest {
        var nextAction: () -> GroupBuyCaptureOutcome = { GroupBuyCaptureOutcome.Ignored }
        val sink = object : NotificationCaptureSink {
            override suspend fun ingestNotification(
                groupKey: String,
                messageId: String,
                text: String,
                epochMillis: Long,
                channelTarget: String?,
                isOwnMessage: Boolean,
            ): GroupBuyCaptureOutcome = nextAction()
        }
        val orchestrator = NotificationCaptureOrchestrator(
            sink = sink,
            auditRepository = auditRepository,
            preferences = preferences,
        )

        // 普通通知 / 纯履约 / 线索 / 重复消息 / 异常均不触发
        orchestrator.handle(snapshot("k1", "你好"))
        assertThat(preferences.observeFirstCapturedGroupBuy().first().activityId).isNull()

        nextAction = { GroupBuyCaptureOutcome.FulfillmentIgnored }
        orchestrator.handle(snapshot("k2", "已送到三饭"))
        assertThat(preferences.observeFirstCapturedGroupBuy().first().activityId).isNull()

        nextAction = { GroupBuyCaptureOutcome.LeadCreated(fakeLead("lead-1")) }
        orchestrator.handle(snapshot("k3", "好像有团"))
        assertThat(preferences.observeFirstCapturedGroupBuy().first().activityId).isNull()

        nextAction = {
            GroupBuyCaptureOutcome.AutoPromoted(
                activities = listOf(fakeActivity("dup-1")),
                createdCount = 0,
            )
        }
        orchestrator.handle(snapshot("k4", "重复转发"))
        assertThat(preferences.observeFirstCapturedGroupBuy().first().activityId).isNull()

        nextAction = { throw IllegalStateException("parse failed") }
        orchestrator.handle(snapshot("k5", "异常消息"))
        assertThat(preferences.observeFirstCapturedGroupBuy().first().activityId).isNull()

        // 首次真实新增开团触发一次
        nextAction = {
            GroupBuyCaptureOutcome.AutoPromoted(
                activities = listOf(fakeActivity("act-1")),
                createdCount = 1,
            )
        }
        orchestrator.handle(snapshot("k6", "老王黄焖鸡开团啦"))
        assertThat(preferences.observeFirstCapturedGroupBuy().first())
            .isEqualTo(FirstCapturedGroupBuyState(activityId = "act-1", feedbackShown = false))

        // 后续新增开团不覆盖首次记录
        nextAction = {
            GroupBuyCaptureOutcome.AutoPromoted(
                activities = listOf(fakeActivity("act-2")),
                createdCount = 1,
            )
        }
        orchestrator.handle(snapshot("k7", "青禾轻食开团啦"))
        assertThat(preferences.observeFirstCapturedGroupBuy().first())
            .isEqualTo(FirstCapturedGroupBuyState(activityId = "act-1", feedbackShown = false))
    }

    @Test
    fun durableInboxConsumerRecordsOnlyFirstNewlyCreatedActivity() = runTest {
        var nextAction: (DurableInboxEntry) -> GroupBuyCaptureOutcome = { GroupBuyCaptureOutcome.Ignored }
        val sink = object : NotificationCaptureSink {
            override suspend fun ingestNotification(
                groupKey: String,
                messageId: String,
                text: String,
                epochMillis: Long,
                channelTarget: String?,
                isOwnMessage: Boolean,
            ): GroupBuyCaptureOutcome = error("unused")

            override suspend fun ingestQueuedNotification(
                entry: DurableInboxEntry,
                expectedWatchSourceId: String?,
            ): GroupBuyCaptureOutcome = nextAction(entry)
        }
        val consumer = DurableInboxConsumerService(
            inbox = inboxRepository,
            sink = sink,
            scheduler = FakeInboxScheduler(),
            clock = clock,
            auditRepository = auditRepository,
            preferences = preferences,
        )

        // 普通通知 / 重复消息不触发
        consumer.enqueue(
            InboxEnqueueRequest(
                sourceKey = "group-a",
                messageId = "m1",
                text = "闲聊",
                epochMillis = clock.nowEpochMillis(),
            ),
        )
        consumer.processDue()
        assertThat(preferences.observeFirstCapturedGroupBuy().first().activityId).isNull()

        nextAction = {
            GroupBuyCaptureOutcome.AutoPromoted(
                activities = listOf(fakeActivity("dup-2")),
                createdCount = 0,
            )
        }
        consumer.enqueue(
            InboxEnqueueRequest(
                sourceKey = "group-a",
                messageId = "m2",
                text = "重复开团通知",
                epochMillis = clock.nowEpochMillis() + 1,
            ),
        )
        consumer.processDue()
        assertThat(preferences.observeFirstCapturedGroupBuy().first().activityId).isNull()

        // 首次真实新增开团触发一次
        nextAction = {
            GroupBuyCaptureOutcome.AutoPromoted(
                activities = listOf(fakeActivity("inbox-act-1")),
                createdCount = 1,
            )
        }
        consumer.enqueue(
            InboxEnqueueRequest(
                sourceKey = "group-a",
                messageId = "m3",
                text = "今日午餐开团",
                epochMillis = clock.nowEpochMillis() + 2,
            ),
        )
        consumer.processDue()
        assertThat(preferences.observeFirstCapturedGroupBuy().first())
            .isEqualTo(FirstCapturedGroupBuyState(activityId = "inbox-act-1", feedbackShown = false))

        // 后续新增不覆盖
        nextAction = {
            GroupBuyCaptureOutcome.AutoPromoted(
                activities = listOf(fakeActivity("inbox-act-2")),
                createdCount = 1,
            )
        }
        consumer.enqueue(
            InboxEnqueueRequest(
                sourceKey = "group-a",
                messageId = "m4",
                text = "明日午餐开团",
                epochMillis = clock.nowEpochMillis() + 3,
            ),
        )
        consumer.processDue()
        assertThat(preferences.observeFirstCapturedGroupBuy().first())
            .isEqualTo(FirstCapturedGroupBuyState(activityId = "inbox-act-1", feedbackShown = false))
    }
}
