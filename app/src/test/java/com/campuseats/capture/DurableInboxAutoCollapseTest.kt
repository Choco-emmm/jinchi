package com.campuseats.capture

import android.content.Context
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.PlatformPackages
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
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
            scope = scope,
        )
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

    private suspend fun seedBoundGroup(groupName: String) {
        val merchant = MerchantRepository(database, clock).createMerchant(
            MerchantDraft(
                name = "阿梅煲仔饭$groupName",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        )
        watchSources.save(
            merchantId = merchant.merchant.id,
            sourceName = groupName,
            sourceType = WatchSourceType.GROUP_CHAT,
        )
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
    fun foldedMultiMessageNotificationIsNeverDismissed() = runTest {
        seedBoundGroup("广工煲仔饭群")
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode(NotificationGroupMode.AUTO_COLLAPSE.name)

        orchestrator.handle(
            wechatSnapshot("广工煲仔饭群", "[3条]老板: 今日午餐开团，腊味煲仔饭 18 元，11:00 截单"),
        )
        consumer.processDue()

        assertThat(dismissPort.dismissed).isEmpty()
        val logs = auditRepo.observeLogs().first()
        assertThat(logs.first().cleaned).isFalse()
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
