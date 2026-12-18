package com.campuseats.capture

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.notify.HostedBatchMessage
import com.campuseats.notify.HostedBatchRequest
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseMode
import com.campuseats.parser.ParseInput
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.CaptureAuditLogRepository
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.HostedRerunMarker
import com.campuseats.storage.HostedRerunMessage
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
import java.net.SocketTimeoutException
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HostedRetryFallbackTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val dec14 = LocalDate.of(2026, 12, 14)
    private lateinit var db: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var leads: CaptureLeadRepository
    private lateinit var watchSources: WatchSourceRepository
    private lateinit var auditRepository: CaptureAuditLogRepository
    private lateinit var preferences: UserPreferencesRepository
    private val alerts = FakeCaptureAlertPort()
    private val prefsScope = TestScope(UnconfinedTestDispatcher())

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun epochMillis(date: LocalDate, hour: Int, minute: Int): Long =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(epochMillis(dec14, 12, 0), zone)
        merchants = MerchantRepository(db, clock)
        groupBuys = GroupBuyRepository(db, clock)
        leads = CaptureLeadRepository(db, clock, groupBuys)
        watchSources = WatchSourceRepository(db, clock)
        auditRepository = CaptureAuditLogRepository(db, clock)
        val dataStore = TestFixtures.newTestDataStore(
            directory = tempFolder.newFolder("prefs"),
            scope = prefsScope,
        )
        preferences = UserPreferencesRepository(dataStore, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun seedHostedMerchant(
        name: String,
        supplyMode: SupplyMode = SupplyMode.DELIVERY,
    ): String {
        val profile = merchants.createMerchant(
            MerchantDraft(name = name, supplyMode = supplyMode, channels = emptyList()),
        )
        watchSources.save(
            merchantId = profile.merchant.id,
            sourceName = "${name}群",
            sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            parseMode = ParseMode.AI_HOSTED,
        )
        return profile.merchant.id
    }

    private fun newService(l2: L2ParserClient, onRetry: suspend (Int) -> Unit = {}) = GroupBuyCaptureService(
        hostedRetryDelay = onRetry,
        ocrEngine = FakeOcrEngine(),
        merchants = merchants,
        leadRepository = leads,
        groupBuyRepository = groupBuys,
        clock = clock,
        watchSources = watchSources,
        l2Client = l2,
        hostedRerunStore = preferences,
        alerts = alerts,
    )

    private fun hostedRequest(sourceKey: String, text: String) = HostedBatchRequest(
        sourceKey = sourceKey,
        current = listOf(
            HostedBatchMessage("m1", text, clock.nowEpochMillis(), null, false),
        ),
        history = emptyList(),
    )

    @Test
    fun switchingToLocalDuringBackoffCancelsFurtherRequests() = runTest {
        val merchantId = seedHostedMerchant("午餐")
        val source = watchSources.listForMerchant(merchantId).single()
        val l2 = FakeL2ParserClient(script = List(3) { Result.failure(SocketTimeoutException()) })
        val service = newService(l2) { watchSources.setParseMode(source.id, ParseMode.LOCAL_ONLY) }
        service.ingestHostedBatch(hostedRequest(source.sourceName, "午餐：明天 11:30 开团"))
        assertThat(l2.callCount).isEqualTo(1)
    }

    @Test
    fun switchingToLocalDuringRequestDiscardsLateModelActions() = runTest {
        val merchantId = seedHostedMerchant("午餐")
        val source = watchSources.listForMerchant(merchantId).single()
        val service = newService(object : L2ParserClient {
            override suspend fun parse(input: ParseInput): Result<String> {
                watchSources.setParseMode(source.id, ParseMode.LOCAL_ONLY)
                return Result.success(
                    """{"actions":[{"action":"CREATE","supplyMode":"DELIVERY",
                      "cutoffAt":"2026-12-15 20:30","summary":"线上团","confidence":"HIGH"}]}""",
                )
            }
        })

        val outcome = service.ingestHostedBatch(hostedRequest(source.sourceName, "明天开团"))

        assertThat(outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(leads.observePendingLeads().first()).isEmpty()
        assertThat(preferences.observeHostedReruns().first()).isEmpty()
        assertThat(alerts.shown).isEmpty()
    }

    @Test
    fun secondAttempt_success_landsNormallyWithoutRerunMarker() = runTest {
        val merchantId = seedHostedMerchant("雪媚娘小铺")
        val successJson = """
            {"actions":[{"action":"CREATE","supplyMode":"DELIVERY",
              "cutoffAt":"2026-12-15 20:30","summary":"线上团","confidence":"HIGH"}]}
        """.trimIndent()
        val l2 = FakeL2ParserClient(
            response = Result.success(successJson),
            script = listOf(
                Result.failure(SocketTimeoutException("read timed out")),
                Result.success(successJson),
            ),
        )
        val service = newService(l2)

        val outcome = service.ingestHostedBatch(
            hostedRequest("雪媚娘小铺群", "雪媚娘小铺：明天 20:30 截单"),
        )

        assertThat(l2.callCount).isEqualTo(2)
        assertThat(outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val activities = groupBuys.observeActivities().first()
        assertThat(activities.map { it.merchantId }).contains(merchantId)
        assertThat(preferences.getHostedRerun(activities.first().id)).isNull()
        assertThat(preferences.observeHostedReruns().first()).isEmpty()

        clock.advanceByMillis(60_000L)
        service.ingestHostedBatch(hostedRequest("雪媚娘小铺群", "雪媚娘小铺：明天 20:30 截单"))
        assertThat(groupBuys.observeActivities().first().map { it.id }).containsExactly(activities.single().id)
        assertThat(alerts.shown).hasSize(1)
    }

    @Test
    fun allAttemptsFail_fallsBackToHardenedLocalRuleAndPersistsMarker() = runTest {
        val merchantId = seedHostedMerchant("雪媚娘小铺")
        groupBuys.upsertAutoCaptured(
            GroupBuyActivityDraft(
                merchantId = merchantId,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                openAtEpochMillis = epochMillis(dec14, 10, 0),
                cutoffAtEpochMillis = epochMillis(dec14, 23, 0),
                summary = "线上团",
            ),
        )
        val l2 = FakeL2ParserClient(
            script = listOf(
                Result.failure(SocketTimeoutException("read timed out")),
                Result.failure(SocketTimeoutException("connection closed")),
                Result.failure(SocketTimeoutException("timeout")),
            ),
        )
        val service = newService(l2)

        val outcome = service.ingestHostedBatch(
            hostedRequest("雪媚娘小铺群", "雪媚娘小铺：今晚 20:30 截单啦"),
        )

        assertThat(l2.callCount).isEqualTo(3)
        // 加固后的本地规则把未来截单预告更新到进行中线上活动，绝不产生停接线索。
        assertThat(outcome).isInstanceOf(GroupBuyCaptureOutcome.CutoffUpdated::class.java)
        val updated = (outcome as GroupBuyCaptureOutcome.CutoffUpdated).activity
        assertThat(updated.cutoffAtEpochMillis).isEqualTo(epochMillis(dec14, 20, 30))
        assertThat(updated.isClosed).isFalse()
        assertThat(leads.observePendingLeads().first()).isEmpty()

        val marker = preferences.getHostedRerun(updated.id)
        assertThat(marker).isNotNull()
        assertThat(marker!!.sourceKey).isEqualTo("雪媚娘小铺群")
        assertThat(marker.sourceName).isEqualTo("雪媚娘小铺群")
        assertThat(marker.current.single().text).contains("今晚 20:30 截单啦")
        assertThat(marker.capturedAtEpochMillis).isEqualTo(clock.nowEpochMillis())
    }

    @Test
    fun retryRun_success_appliesHostedResultAndClearsMarker() = runTest {
        val merchantId = seedHostedMerchant("雪媚娘小铺")
        requireNotNull(
            groupBuys.upsertAutoCaptured(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                    openAtEpochMillis = epochMillis(dec14, 10, 0),
                    cutoffAtEpochMillis = epochMillis(dec14, 23, 0),
                    summary = "线上团",
                ),
            ),
        )
        val hostedJson = """
            {"actions":[{"action":"CREATE","supplyMode":"DELIVERY",
              "cutoffAt":"2026-12-15 12:00","summary":"AI 重跑新团","confidence":"HIGH"}]}
        """.trimIndent()
        val l2 = FakeL2ParserClient(
            response = Result.success(hostedJson),
            script = listOf(
                Result.failure(SocketTimeoutException("read timed out")),
                Result.failure(SocketTimeoutException("connection closed")),
                Result.failure(SocketTimeoutException("timeout")),
            ),
        )
        val service = newService(l2)

        val fallbackOutcome = service.ingestHostedBatch(
            hostedRequest("雪媚娘小铺群", "雪媚娘小铺：今晚 20:30 截单啦"),
        )
        assertThat(fallbackOutcome).isInstanceOf(GroupBuyCaptureOutcome.CutoffUpdated::class.java)
        val fallbackActivity = (fallbackOutcome as GroupBuyCaptureOutcome.CutoffUpdated).activity
        val originalMarker = checkNotNull(preferences.getHostedRerun(fallbackActivity.id))

        l2.script = l2.script + Result.failure(IllegalStateException("401 unauthorized"))
        clock.advanceByMillis(60_000L)
        assertThat(service.retryHostedActivity(fallbackActivity.id)).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(preferences.getHostedRerun(fallbackActivity.id)).isEqualTo(originalMarker)

        val rerunOutcome = service.retryHostedActivity(fallbackActivity.id)

        assertThat(rerunOutcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        assertThat(l2.callCount).isEqualTo(5)
        val landed = (rerunOutcome as GroupBuyCaptureOutcome.AutoPromoted).activities
        assertThat(landed.map { it.id }).contains(fallbackActivity.id)
        assertThat(preferences.getHostedRerun(fallbackActivity.id)).isNull()
        assertThat(alerts.shown).hasSize(1)
    }

    @Test
    fun uncertainOpeningStaysPendingThroughOpeningTimeAndLocalCutoffCorrection() = runTest {
        seedHostedMerchant("面包店")
        val service = newService(FakeL2ParserClient(
            response = Result.success(
                """{"action":"CREATE","openingIntentUncertain":true,"openAt":"2026-12-14 13:00",
                    "cutoffAt":"2026-12-14 21:00","summary":"面包预告"}""",
            ),
        ))
        service.ingestHostedBatch(hostedRequest("面包店群", "面包店今天 13:00 好像会开团"))
        val preview = groupBuys.getAllActivities().single()
        assertThat(HomeGroupSummary.isHomePendingVerification(preview, clock.nowEpochMillis())).isTrue()

        clock.advanceByMillis(60 * 60_000L)
        assertThat(groupBuys.promoteDuePreviews(clock.nowEpochMillis())).isEmpty()
        val offline = newService(FakeL2ParserClient(Result.failure(IllegalStateException("offline"))))
        offline.ingestHostedBatch(hostedRequest("面包店群", "面包店：今晚 20:30 截单啦"))
        val pending = groupBuys.getAllActivities().single()
        assertThat(pending.id).isEqualTo(preview.id)
        assertThat(pending.cutoffAtEpochMillis).isEqualTo(epochMillis(dec14, 20, 30))
        assertThat(HomeGroupSummary.isHomePendingVerification(pending, clock.nowEpochMillis())).isTrue()
        clock.advanceByMillis(8 * 60 * 60_000L)
        val expired = groupBuys.confirmWithoutEditing(pending.id)
        assertThat(HomeGroupSummary.isHomeOnlineOverview(expired, clock.nowEpochMillis(), zone)).isFalse()
    }

    @Test
    fun retryWithoutModelTargetAppliesIntentCorrectionToTheOriginalSessionOnly() = runTest {
        val merchantId = seedHostedMerchant("面包店")
        val original = requireNotNull(groupBuys.upsertAutoCaptured(
            GroupBuyActivityDraft(
                merchantId = merchantId, activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                openAtEpochMillis = epochMillis(dec14, 10, 0), cutoffAtEpochMillis = epochMillis(dec14, 23, 0),
            ),
        ))
        val service = newService(FakeL2ParserClient(
            script = List(3) { Result.failure(SocketTimeoutException()) },
            response = Result.success(
                """{"action":"CREATE","openingIntentUncertain":true,"cutoffAt":"2026-12-14 20:30"}""",
            ),
        ))
        service.ingestHostedBatch(hostedRequest("面包店群", "面包店：今晚 20:30 截单啦"))
        val fallback = groupBuys.getAllActivities().single()
        assertThat(HomeGroupSummary.isHomeOnlineOverview(fallback, clock.nowEpochMillis(), zone)).isTrue()

        service.retryHostedActivity(original.id)

        val pending = groupBuys.getAllActivities().single()
        assertThat(pending.id).isEqualTo(original.id)
        assertThat(HomeGroupSummary.isHomePendingVerification(pending, clock.nowEpochMillis())).isTrue()
        assertThat(HomeGroupSummary.isHomeOnlineOverview(pending, clock.nowEpochMillis(), zone)).isFalse()
        assertThat(preferences.getHostedRerun(original.id)).isNull()
    }

    @Test
    fun expiredHostedRerunMarker_isHiddenOnRead() = runTest {
        val merchantId = seedHostedMerchant("雪媚娘小铺")
        val activity = requireNotNull(groupBuys.upsertAutoCaptured(
            GroupBuyActivityDraft(
                merchantId = merchantId,
                activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                openAtEpochMillis = epochMillis(dec14, 10, 0),
                cutoffAtEpochMillis = epochMillis(dec14, 23, 0),
                summary = "线上团",
            ),
        ))
        preferences.saveHostedRerun(
            HostedRerunMarker(
                activityId = activity.id,
                sourceKey = "雪媚娘小铺群",
                sourceName = "雪媚娘小铺群",
                rawBatchText = "今晚 20:30 截单啦",
                capturedAtEpochMillis = clock.nowEpochMillis(),
            ),
        )
        assertThat(preferences.getHostedRerun(activity.id)).isNotNull()

        clock.advanceByMillis(UserPreferencesRepository.HOSTED_RERUN_TTL_MILLIS + 1)

        assertThat(preferences.getHostedRerun(activity.id)).isNull()
        assertThat(preferences.observeHostedReruns().first()).isEmpty()
    }

    @Test
    fun retryRun_checksCurrentBlocklistBeforeSendingSavedText() = runTest {
        val merchantId = seedHostedMerchant("雪媚娘小铺")
        val watch = watchSources.listForMerchant(merchantId).single()
        val activity = groupBuys.upsert(
            GroupBuyActivityDraft(merchantId = merchantId, summary = "人工保留内容"),
        )
        preferences.saveHostedRerun(
            HostedRerunMarker(
                activityId = activity.id,
                sourceKey = watch.sourceName,
                sourceName = watch.sourceName,
                capturedAtEpochMillis = clock.nowEpochMillis(),
                sourceId = watch.id,
                current = listOf(HostedRerunMessage("m1", "重要原文", clock.nowEpochMillis())),
            ),
        )
        watchSources.updateKeywordList(watch.id, StoredKeywordList(block = listOf("重要原文")))
        val l2 = FakeL2ParserClient()

        val outcome = newService(l2).retryHostedActivity(activity.id)

        assertThat(outcome).isEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(l2.calls).isEmpty()
        assertThat(groupBuys.getActivity(activity.id)).isEqualTo(activity)
        assertThat(alerts.shown).isEmpty()
    }

    @Test
    fun nonRetryableError_isNotRetriedAndFallsBackToLocalRule() = runTest {
        seedHostedMerchant("雪媚娘小铺")
        val l2 = FakeL2ParserClient(
            script = listOf(Result.failure(IllegalStateException("401 unauthorized: invalid key"))),
        )
        val service = newService(l2)

        val outcome = service.ingestHostedBatch(
            hostedRequest("雪媚娘小铺群", "雪媚娘小铺：明天 11:30 截单"),
        )

        // 认证 / 配额类错误不白白重试，仅一次真实请求；本地规则兜底仍落地。
        assertThat(l2.callCount).isEqualTo(1)
        assertThat(outcome).isNotEqualTo(GroupBuyCaptureOutcome.Ignored)
        assertThat(groupBuys.observeActivities().first() + leads.observePendingLeads().first())
            .isNotEmpty()
    }
}
