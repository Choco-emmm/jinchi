package com.campuseats.reminder

import android.content.Context
import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.storage.MerchantReminderScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.GroupBuyActivitySavePort
import com.campuseats.capture.GroupBuyCaptureService
import com.campuseats.groupbuy.GroupBuyBookableActivityProvider
import com.campuseats.notify.HostedBatchMessage
import com.campuseats.notify.HostedBatchRequest
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ActivityListAssembler
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealSlot
import com.campuseats.storage.TentativeMeal
import com.campuseats.storage.TimeSource
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeCalendarPort
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeGroupBuyReminderPort
import com.campuseats.testutil.FakeL2ParserClient
import com.google.common.truth.Truth.assertThat
import com.campuseats.testutil.TestFixtures
import kotlinx.coroutines.cancel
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
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyReminderSchedulerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val dataStoreScope = TestScope(UnconfinedTestDispatcher())

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var activities: GroupBuyRepository
    private lateinit var preferences: UserPreferencesRepository
    private lateinit var reminderPort: FakeGroupBuyReminderPort
    private lateinit var calendarPort: FakeCalendarPort
    private lateinit var scheduler: GroupBuyReminderScheduler
    private lateinit var trigger: GroupBuyReminderTrigger

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        // 2025-10-09 周四 10:00 CST
        clock = FakeClock(
            LocalDate.of(2025, 10, 9).atTime(10, 0).atZone(zone).toInstant().toEpochMilli(),
            zone,
        )
        merchants = MerchantRepository(database, clock)
        activities = GroupBuyRepository(database, clock)
        preferences = UserPreferencesRepository(
            TestFixtures.newTestDataStore(tempFolder.newFolder("prefs"), dataStoreScope),
        )
        reminderPort = FakeGroupBuyReminderPort()
        calendarPort = FakeCalendarPort()
        scheduler = GroupBuyReminderScheduler(activities, reminderPort, calendarPort, preferences, clock)
        trigger = GroupBuyReminderTrigger(activities, reminderPort, preferences, clock)
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
        database.close()
    }

    private fun at(hour: Int, minute: Int, dayOffset: Long = 0): Long =
        LocalDate.of(2025, 10, 9).plusDays(dayOffset).atTime(hour, minute)
            .atZone(zone).toInstant().toEpochMilli()

    private suspend fun merchant(name: String): MerchantProfile =
        merchants.createMerchant(
            MerchantDraft(
                name = name,
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "campus-eats://group/$name",
                        isPreferred = true,
                    )
                ),
            )
        )

    private suspend fun activity(
        merchantId: String,
        openAt: Long?,
        cutoffAt: Long? = null,
        cutoffIsEstimated: Boolean = false,
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
        isClosed: Boolean = false,
        openLeadOverride: Int? = null,
        cutoffLeadOverride: Int? = null,
        summary: String = "双拼 13.8 元",
    ): GroupBuyActivity = activities.upsert(
        GroupBuyActivityDraft(
            merchantId = merchantId,
            openAtEpochMillis = openAt,
            cutoffAtEpochMillis = cutoffAt,
            cutoffIsEstimated = cutoffIsEstimated,
            summary = summary,
            isClosed = isClosed,
            disposition = disposition,
            openLeadMinutesOverride = openLeadOverride,
            cutoffLeadMinutesOverride = cutoffLeadOverride,
        )
    )

    @Test
    fun uncertainCutoffPausesJustThisSessionUntilVerifiedAndNeverRevivesAfterCutoff() = runTest {
        preferences.setCutoffSoonReminderScope(MerchantReminderScope.ALL_MERCHANTS, emptySet())
        val shop = merchant("午晚餐").merchant.id
        val lunch = GroupBuyActivityDraft(
            merchantId = shop, openAtEpochMillis = at(9, 0), cutoffAtEpochMillis = at(11, 30),
            mealSlot = CampusMealSlot.LUNCH, timeSource = TimeSource.AI, summary = "午餐",
            disposition = GroupBuyDisposition.WATCHING, autoCaptured = true,
        )
        val id = activities.upsert(lunch).id
        val dinner = activity(shop, at(9, 0), at(17, 0))
        val plan = TentativeMeal(clock.today().toEpochDay(), MealSlot.LUNCH, shop, id)
        scheduler.rescheduleAll()
        val alarm = reminderPort.scheduledFor(id).single()
        assertThat(scheduler.planMeal(plan)).isTrue()
        reminderPort.scheduled.clear()

        val now = clock.nowEpochMillis()
        val sources = WatchSourceRepository(database, clock)
        sources.save(
            merchantId = shop, sourceName = "午晚餐群", sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION, parseMode = ParseMode.AI_HOSTED,
        )
        val parser = FakeL2ParserClient(script = listOf(
            Result.success(
                """{"action":"MERGE_UPDATE","targetActivityId":"$id","confidence":"LOW","summary":"午餐加菜"}""",
            ),
            Result.success(
                """{"action":"MERGE_UPDATE","targetActivityId":"$id","confidence":"LOW",
                    "openingIntentUncertain":true,"summary":"午餐","cutoffAt":"2025-10-09 11:30"}""",
            ),
        ))
        val service = GroupBuyCaptureService(
            merchants = merchants, clock = clock, watchSources = sources,
            leadRepository = CaptureLeadRepository(database, clock, activities), groupBuyRepository = activities,
            activitySavedPort = object : GroupBuyActivitySavePort {
                override suspend fun onActivitySaved(activityId: String) = scheduler.onActivitySaved(activityId)
            },
            l2Client = parser,
        )
        suspend fun ingest(messageId: String, text: String) = service.ingestHostedBatch(
            HostedBatchRequest(
                sourceKey = "午晚餐群", history = emptyList(),
                current = listOf(HostedBatchMessage(messageId, text, now, null, false)),
            ),
        )
        ingest("menu", "今天午餐加菜")
        assertThat(HomeGroupSummary.isHomeBookable(requireNotNull(activities.getActivity(id)), now, zone)).isTrue()
        assertThat(reminderPort.cancelled).doesNotContain(alarm.message.id)

        ingest("correction", "今天午餐 11:30 那场可能只是预告")
        val pending = requireNotNull(activities.getActivity(id))
        assertThat(pending.openAtEpochMillis).isEqualTo(at(9, 0))
        assertThat(HomeGroupSummary.isHomePendingVerification(pending, now)).isTrue()
        assertThat(HomeGroupSummary.isHomeBookable(pending, now, zone)).isFalse()
        val buckets = ActivityListAssembler.partition(activities.getAllActivities(), emptyMap(), emptySet(), now, zone)
        assertThat(buckets.pending).containsExactly(pending)
        assertThat(buckets.bookable).containsExactly(dinner)
        assertThat(reminderPort.cancelled).contains(alarm.message.id)
        assertThat(reminderPort.cancelled).doesNotContain("${dinner.id}:CUTOFF")
        assertThat(scheduler.planMeal(plan)).isFalse()
        assertThat(preferences.readTentativeMeals()).containsExactly(plan)
        val restored = GroupBuyRepository(database, clock)
        val restarted = GroupBuyReminderScheduler(restored, reminderPort, calendarPort, preferences, clock)
        restarted.rescheduleAll()
        assertThat(restored.getActivity(id)?.disposition).isEqualTo(GroupBuyDisposition.WATCHING)
        assertThat(reminderPort.scheduledFor(id)).isEmpty()
        assertThat(reminderPort.scheduledFor(dinner.id)).hasSize(1)
        val candidates = GroupBuyBookableActivityProvider(restored).observeBookableMeals()
        assertThat(candidates.first().map { it.activityId }).containsExactly(dinner.id)
        assertThat(trigger.onAlarm(alarm.message.id)).isEqualTo(GroupBuyReminderTrigger.Result.Dismissed)

        val verified = restored.confirmWithoutEditing(id)
        restarted.onActivitySaved(id)
        assertThat(HomeGroupSummary.isHomeBookable(verified, now, zone)).isTrue()
        assertThat(candidates.first().map { it.activityId }).containsExactly(id, dinner.id)
        assertThat(reminderPort.scheduledFor(id)).containsExactly(alarm)
        reminderPort.scheduled.clear()
        clock.advanceByMillis(90 * 60_000L)
        restarted.rescheduleAll()
        assertThat(candidates.first().map { it.activityId }).containsExactly(dinner.id)
        assertThat(reminderPort.scheduledFor(id)).isEmpty()
        assertThat(restarted.planMeal(plan)).isFalse()
        preferences.cancelMeal(plan)
    }

    @Test
    fun tentativeMealSharesWatchedCutoffAndCancellationDoesNotUnwatch() = runTest {
        val shop = merchant("食堂").merchant.id
        val watched = activity(shop, at(9, 0), at(11, 30), disposition = GroupBuyDisposition.WATCHING)
        val plan = com.campuseats.storage.TentativeMeal(
            clock.today().toEpochDay(), com.campuseats.storage.MealSlot.LUNCH, shop, watched.id,
        )
        scheduler.onActivitySaved(watched.id)
        val original = reminderPort.scheduledFor(watched.id).single()
        assertThat(scheduler.planMeal(plan)).isTrue()
        assertThat(reminderPort.scheduledFor(watched.id)).containsExactly(original)
        preferences.cancelMeal(plan)
        assertThat(activities.getActivity(watched.id)?.disposition).isEqualTo(GroupBuyDisposition.WATCHING)
        assertThat(reminderPort.scheduledFor(watched.id)).containsExactly(original)
        clock.advanceByMillis(90 * 60_000L)
        assertThat(scheduler.planMeal(plan)).isFalse()
        assertThat(preferences.readTentativeMeals()).isEmpty()
    }

    @Test
    fun calendarToggleReportsFailedWriteAndCanRetry() = runTest {
        val target = activity(merchant("团餐").merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.WATCHING)
        calendarPort.failWrites = true
        assertThat(scheduler.onCalendarSyncToggled(true)).isFalse()
        assertThat(activities.getActivity(target.id)!!.calendarEventId).isNull()
        calendarPort.failWrites = false
        assertThat(scheduler.onCalendarSyncToggled(true)).isTrue()
        assertThat(activities.getActivity(target.id)!!.calendarEventId).isNotNull()
    }

    @Test
    fun independentScopesDefaultOffAndNeverWidenEmptySelections() = runTest {
        val defaults = preferences.observePreferences().first()
        assertThat(defaults.newGroupBuyReminderScope).isEqualTo("OFF")
        assertThat(defaults.cutoffSoonReminderScope).isEqualTo("OFF")
        assertThat(defaults.newGroupBuyReminderMerchantIds).isEmpty()
        assertThat(defaults.cutoffSoonReminderMerchantIds).isEmpty()
        val all = MerchantReminderScope.ALL_MERCHANTS
        val selected = MerchantReminderScope.SELECTED_MERCHANTS
        for (openAll in listOf(true, false)) {
            preferences.setNewGroupBuyReminderScope(if (openAll) all else selected, setOf("a"))
            preferences.setCutoffSoonReminderScope(if (openAll) selected else all, setOf("b"))
            val prefs = preferences.observePreferences().first()
            assertThat(GroupBuyReminderGate.shouldNotifyOpen(prefs, "a")).isTrue()
            assertThat(GroupBuyReminderGate.shouldNotifyCutoff(prefs, "b")).isTrue()
            assertThat(GroupBuyReminderGate.shouldNotifyOpen(prefs, "b")).isEqualTo(openAll)
            assertThat(GroupBuyReminderGate.shouldNotifyCutoff(prefs, "a")).isEqualTo(!openAll)
            val disabled = prefs.copy(groupBuyRemindersMasterEnabled = false)
            assertThat(GroupBuyReminderGate.shouldNotifyOpen(disabled, "a")).isFalse()
            assertThat(GroupBuyReminderGate.shouldNotifyCutoff(disabled, "b")).isFalse()
        }
        preferences.setNewGroupBuyReminderScope(selected, emptySet())
        preferences.setCutoffSoonReminderScope(selected, emptySet())
        val empty = preferences.observePreferences().first()
        assertThat(GroupBuyReminderGate.shouldNotifyOpen(empty, "a")).isFalse()
        assertThat(GroupBuyReminderGate.shouldNotifyCutoff(empty, "b")).isFalse()
    }

    @Test
    fun previewDoesNotClaimOpenUntilDue() = runTest {
        val id = merchant("预告群").merchant.id
        val opens = at(11, 0)
        val outcome = GroupBuyCaptureOutcome.AutoPromoted(listOf(activity(id, opens, at(12, 0))))
        preferences.setNewGroupBuyReminderScope(MerchantReminderScope.ALL_MERCHANTS, emptySet())

        GroupBuyReminderGate.notifyCreated(outcome, preferences, reminderPort, nowMillis = opens - 1)
        assertThat(reminderPort.notified).isEmpty()
        GroupBuyReminderGate.notifyCreated(outcome, preferences, reminderPort, nowMillis = opens)
        assertThat(reminderPort.notified).hasSize(1)
    }

    @Test
    fun fiveMessagesForOneSessionNotifyOnceAndSecondSessionStillNotifies() = runTest {
        val id = merchant("午餐群").merchant.id
        val lunch = activity(id, null, at(12, 0))
        val dinner = activity(id, null, at(18, 0))
        preferences.setNewGroupBuyReminderScope(MerchantReminderScope.SELECTED_MERCHANTS, setOf(id))
        preferences.markReminderResubmission("retry", setOf("retry"))
        GroupBuyReminderGate.notifyCreated(
            GroupBuyCaptureOutcome.AutoPromoted(listOf(lunch)), preferences, reminderPort, "retry", clock.nowEpochMillis(),
        )
        assertThat(reminderPort.notified).isEmpty()
        repeat(5) { index ->
            GroupBuyReminderGate.notifyCreated(
                GroupBuyCaptureOutcome.AutoPromoted(listOf(lunch), createdCount = if (index == 0) 1 else 0),
                preferences, reminderPort, nowMillis = clock.nowEpochMillis(),
            )
        }
        assertThat(reminderPort.notified.single().activityIds).containsExactly(lunch.id)
        val batch = GroupBuyCaptureOutcome.AutoPromoted(
            listOf(lunch, dinner), createdCount = 1, createdActivityIds = setOf(dinner.id),
        )
        repeat(2) {
            GroupBuyReminderGate.notifyCreated(batch, preferences, reminderPort, nowMillis = clock.nowEpochMillis())
        }
        assertThat(reminderPort.notified.map { it.activityIds }).containsExactly(listOf(lunch.id), listOf(dinner.id))
    }

    @Test
    fun queuedBucketUsesCurrentSelectionAndDoesNotRepeatCutoff() = runTest {
        val first = activity(merchant("甲").merchant.id, null, at(12, 0))
        val second = activity(merchant("乙").merchant.id, null, at(12, 2))
        preferences.setCutoffSoonReminderScope(MerchantReminderScope.ALL_MERCHANTS, emptySet())
        scheduler.rescheduleAll()
        val queued = reminderPort.scheduledFor(first.id).single().message.id
        preferences.setCutoffSoonReminderScope(MerchantReminderScope.SELECTED_MERCHANTS, emptySet())
        assertThat(trigger.onAlarm(queued)).isEqualTo(GroupBuyReminderTrigger.Result.Dismissed)
        preferences.setCutoffSoonReminderScope(MerchantReminderScope.SELECTED_MERCHANTS, setOf(second.merchantId))
        trigger.onAlarm(queued)
        val other = reminderPort.scheduledFor(second.id).single().message.id
        assertThat(trigger.onAlarm(other)).isEqualTo(GroupBuyReminderTrigger.Result.Dismissed)
        assertThat(reminderPort.notified.single().activityIds).containsExactly(second.id)
    }

    @Test
    fun queuedAlarmReadsMasterAtSendTimeAndLaterAlarmsStillFire() = runTest {
        preferences.setCutoffSoonReminderScope(MerchantReminderScope.ALL_MERCHANTS, emptySet())
        val merchantId = merchant("午餐群").merchant.id
        val first = activity(merchantId, openAt = null, cutoffAt = at(12, 0))
        val later = activity(merchantId, openAt = null, cutoffAt = at(13, 0))
        scheduler.rescheduleAll()
        val queued = reminderPort.scheduledFor(first.id).single().message.id
        val future = reminderPort.scheduledFor(later.id).single().message.id

        preferences.setGroupBuyRemindersMasterEnabled(false)
        assertThat(trigger.onAlarm(queued)).isEqualTo(GroupBuyReminderTrigger.Result.Dismissed)
        assertThat(reminderPort.notified).isEmpty()

        preferences.setGroupBuyRemindersMasterEnabled(true)
        assertThat(trigger.onAlarm(future)).isInstanceOf(GroupBuyReminderTrigger.Result.Notified::class.java)
        assertThat(reminderPort.notified.single().activityIds).containsExactly(later.id)
    }

    @Test
    fun schedule_respectsActivityOverrideAndGlobalDefaultLeadMinutes() = runTest {
        val m = merchant("甜品商家A")
        // 单活动覆写：开团前 5 分钟；截单前跟随全局默认 10 分钟。
        val overridden = activity(
            merchantId = m.merchant.id,
            openAt = at(11, 0),
            cutoffAt = at(11, 30),
            openLeadOverride = 5,
        )
        val defaulted = activity(
            merchantId = m.merchant.id,
            openAt = at(12, 0),
            cutoffAt = at(12, 30),
        )

        scheduler.rescheduleAll()

        val openAlarm = reminderPort.scheduledFor(overridden.id).single {
            it.message.payload[GroupBuyReminderPlanner.PAYLOAD_SLOT] == GroupBuyReminderSlot.OPEN.name
        }
        assertThat(openAlarm.triggerAtEpochMillis).isEqualTo(at(10, 55))
        val cutoffAlarm = reminderPort.scheduledFor(overridden.id).single {
            it.message.payload[GroupBuyReminderPlanner.PAYLOAD_SLOT] == GroupBuyReminderSlot.CUTOFF.name
        }
        assertThat(cutoffAlarm.triggerAtEpochMillis).isEqualTo(at(11, 20))

        val defaultOpen = reminderPort.scheduledFor(defaulted.id).single {
            it.message.payload[GroupBuyReminderPlanner.PAYLOAD_SLOT] == GroupBuyReminderSlot.OPEN.name
        }
        assertThat(defaultOpen.triggerAtEpochMillis).isEqualTo(at(11, 50))
        val defaultCutoff = reminderPort.scheduledFor(defaulted.id).single {
            it.message.payload[GroupBuyReminderPlanner.PAYLOAD_SLOT] == GroupBuyReminderSlot.CUTOFF.name
        }
        assertThat(defaultCutoff.triggerAtEpochMillis).isEqualTo(at(12, 20))
    }

    @Test
    fun schedule_skipsPastOpenTriggerAndKeepsEstimatedCutoffAlarm() = runTest {
        val m = merchant("甜品商家A")
        // 开团时刻已过；推算截单时刻已落库，截单提醒照常排。
        val estimated = activity(
            merchantId = m.merchant.id,
            openAt = at(9, 0),
            cutoffAt = at(11, 0),
            cutoffIsEstimated = true,
        )
        val noCutoff = activity(merchantId = m.merchant.id, openAt = at(12, 0))

        scheduler.rescheduleAll()

        val estimatedAlarms = reminderPort.scheduledFor(estimated.id)
        assertThat(estimatedAlarms).hasSize(1)
        assertThat(estimatedAlarms.single().message.payload[GroupBuyReminderPlanner.PAYLOAD_SLOT])
            .isEqualTo(GroupBuyReminderSlot.CUTOFF.name)
        assertThat(estimatedAlarms.single().triggerAtEpochMillis).isEqualTo(at(10, 50))

        val noCutoffAlarms = reminderPort.scheduledFor(noCutoff.id)
        assertThat(noCutoffAlarms).hasSize(1)
        assertThat(noCutoffAlarms.single().message.payload[GroupBuyReminderPlanner.PAYLOAD_SLOT])
            .isEqualTo(GroupBuyReminderSlot.OPEN.name)
    }

    @Test
    fun rescheduleAll_skipsJoinedSkippedAndClosedActivities() = runTest {
        val m = merchant("甜品商家A")
        val joined = activity(m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.JOINED)
        val skipped = activity(m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.SKIPPED)
        val closed = activity(m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30), isClosed = true)
        val watching = activity(m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.WATCHING)

        scheduler.rescheduleAll()

        assertThat(reminderPort.cancelAllCount).isEqualTo(1)
        assertThat(reminderPort.scheduledFor(joined.id)).isEmpty()
        assertThat(reminderPort.scheduledFor(skipped.id)).isEmpty()
        assertThat(reminderPort.scheduledFor(closed.id)).isEmpty()
        assertThat(reminderPort.scheduledFor(watching.id)).hasSize(2)
    }

    @Test
    fun dismissedActivity_cancelsAlarmsAndDeletesCalendarEvent() = runTest {
        preferences.setCalendarSyncEnabled(true)
        val m = merchant("甜品商家A")
        val target = activity(
            m.merchant.id,
            openAt = at(12, 0),
            cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.WATCHING,
        )
        scheduler.rescheduleAll()
        val eventId = activities.getActivity(target.id)!!.calendarEventId
        assertThat(eventId).isNotNull()

        activities.setDisposition(target.id, GroupBuyDisposition.JOINED)
        scheduler.onActivityDismissed(target.id)

        assertThat(reminderPort.cancelled)
            .contains(GroupBuyReminderPlanner.alarmId(target.id, GroupBuyReminderSlot.OPEN))
        assertThat(reminderPort.cancelled)
            .contains(GroupBuyReminderPlanner.alarmId(target.id, GroupBuyReminderSlot.CUTOFF))
        assertThat(calendarPort.deleted).contains(eventId)
        assertThat(activities.getActivity(target.id)!!.calendarEventId).isNull()
    }

    @Test
    fun calendarSync_disabled_writesNoEvents() = runTest {
        val m = merchant("甜品商家A")
        activity(m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.WATCHING)

        scheduler.rescheduleAll()

        assertThat(calendarPort.written).isEmpty()
    }

    @Test
    fun calendarSync_enabled_writesOnlyWatchingWithExplicitTimeAndNoReminder() = runTest {
        preferences.setCalendarSyncEnabled(true)
        val m = merchant("甜品商家A")
        val watching = activity(
            m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.WATCHING,
        )
        val pending = activity(
            m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.PENDING,
        )
        val estimatedOnly = activity(
            m.merchant.id, openAt = null, cutoffAt = at(12, 30),
            cutoffIsEstimated = true, disposition = GroupBuyDisposition.WATCHING,
        )
        val joined = activity(
            m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.JOINED,
        )

        scheduler.rescheduleAll()

        assertThat(calendarPort.written).hasSize(1)
        val written = calendarPort.written.single()
        assertThat(written.activityId).isEqualTo(watching.id)
        assertThat(written.noReminder).isTrue()
        assertThat(activities.getActivity(watching.id)!!.calendarEventId).isNotNull()
        assertThat(activities.getActivity(pending.id)!!.calendarEventId).isNull()
        assertThat(activities.getActivity(estimatedOnly.id)!!.calendarEventId).isNull()
        assertThat(activities.getActivity(joined.id)!!.calendarEventId).isNull()
    }

    @Test
    fun calendarSync_toggleOff_deletesExistingEvents() = runTest {
        preferences.setCalendarSyncEnabled(true)
        val m = merchant("甜品商家A")
        val target = activity(
            m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.WATCHING,
        )
        scheduler.rescheduleAll()
        val eventId = activities.getActivity(target.id)!!.calendarEventId!!

        scheduler.onCalendarSyncToggled(false)

        assertThat(calendarPort.deleted).contains(eventId)
        assertThat(activities.getActivity(target.id)!!.calendarEventId).isNull()
        assertThat(calendarPort.written).hasSize(1) // 仅开启时写入过一次
    }

    @Test
    fun trigger_mergesSameFiveMinuteBucketIntoOneSummaryOrderedByUrgency() = runTest {
        preferences.setCutoffSoonReminderScope(MerchantReminderScope.ALL_MERCHANTS, emptySet())
        val m = merchant("甜品商家A")
        // 截单 12:00 与 12:03，提前 10 分钟 → 触发 11:50 / 11:53，落在同一 5 分钟桶（11:50 起）。
        val earlier = activity(m.merchant.id, openAt = null, cutoffAt = at(12, 0), summary = "A 套餐")
        val later = activity(m.merchant.id, openAt = null, cutoffAt = at(12, 3), summary = "B 套餐")
        val otherBucket = activity(m.merchant.id, openAt = null, cutoffAt = at(12, 20), summary = "C 套餐")
        scheduler.rescheduleAll()

        val result = trigger.onAlarm(
            GroupBuyReminderPlanner.alarmId(earlier.id, GroupBuyReminderSlot.CUTOFF)
        )

        assertThat(result).isInstanceOf(GroupBuyReminderTrigger.Result.Notified::class.java)
        val notified = result as GroupBuyReminderTrigger.Result.Notified
        assertThat(notified.activityIds).containsExactly(earlier.id, later.id).inOrder()
        assertThat(reminderPort.notified).hasSize(1)
        assertThat(reminderPort.notified.single().activityIds)
            .containsExactly(earlier.id, later.id).inOrder()
        assertThat(reminderPort.notified.single().body).contains("A 套餐")
        assertThat(reminderPort.notified.single().body).contains("B 套餐")
        assertThat(reminderPort.notified.single().activityIds).doesNotContain(otherBucket.id)
    }

    @Test
    fun trigger_firesEvenWhenAlarmArrivesJustAfterTriggerTime() = runTest {
        preferences.setCutoffSoonReminderScope(MerchantReminderScope.ALL_MERCHANTS, emptySet())
        val m = merchant("甜品商家A")
        // 12:00 截单、提前 10 分钟 → 11:50 触发；系统闹钟常在 11:50 之后几百毫秒才送达。
        val target = activity(m.merchant.id, openAt = null, cutoffAt = at(12, 0), summary = "A 套餐")
        scheduler.rescheduleAll()
        clock.setMillis(at(11, 50) + 5_000)

        val result = trigger.onAlarm(
            GroupBuyReminderPlanner.alarmId(target.id, GroupBuyReminderSlot.CUTOFF)
        )

        assertThat(result).isInstanceOf(GroupBuyReminderTrigger.Result.Notified::class.java)
        assertThat(reminderPort.notified).hasSize(1)
        assertThat(reminderPort.notified.single().activityIds).containsExactly(target.id)
    }

    @Test
    fun trigger_dismissedActivityPostsNoSummary() = runTest {
        preferences.setCutoffSoonReminderScope(MerchantReminderScope.ALL_MERCHANTS, emptySet())
        val m = merchant("甜品商家A")
        val target = activity(
            m.merchant.id, openAt = at(12, 0), cutoffAt = at(12, 30),
            disposition = GroupBuyDisposition.JOINED,
        )
        scheduler.rescheduleAll()

        val result = trigger.onAlarm(
            GroupBuyReminderPlanner.alarmId(target.id, GroupBuyReminderSlot.CUTOFF)
        )

        assertThat(result).isInstanceOf(GroupBuyReminderTrigger.Result.Dismissed::class.java)
        assertThat(reminderPort.notified).isEmpty()
    }
}
