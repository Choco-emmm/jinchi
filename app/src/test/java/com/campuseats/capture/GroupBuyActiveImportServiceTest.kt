package com.campuseats.capture

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionMode
import com.campuseats.core.VisionSupport
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TimeSource
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeOcrEngine
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyActiveImportServiceTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var leadRepository: CaptureLeadRepository
    private lateinit var ocrEngine: FakeOcrEngine
    private val reminders = mutableListOf<String>()
    private val recordedActiveImports = mutableListOf<String>()

    @Test
    fun mergeReview_preservesManualValuesAndJoinedPickupAcrossReimport() = runTest {
        val shop = seedMerchant("校餐", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL)
        val points = com.campuseats.storage.PickupPointRepository(database, clock)
        val a = points.addFavoritePoint("东门").id
        val b = points.addFavoritePoint("西门").id
        val base = GroupBuyActivityDraft(
            merchantId = shop.merchant.id, mealDateEpochDay = 20500,
            mealSlot = com.campuseats.storage.CampusMealSlot.LUNCH, bookingKey = "A",
            cutoffAtEpochMillis = 1000L, summary = "手改", pickupPointId = a,
            providedPickupPointIds = listOf(a), actualPickupPointId = a,
            disposition = com.campuseats.storage.GroupBuyDisposition.JOINED,
        )
        val old = groupBuys.upsert(base)
        val subject = service(visionEnv(VisionMode.OFFLINE_ONLY), FakeL2ParserClient())
        val orders = com.campuseats.storage.GroupBuyOrderRepository(database, clock)
        val order = orders.upsert(com.campuseats.storage.GroupBuyOrderDraft(
            activityId = old.id, pickupPointId = a,
            items = listOf(com.campuseats.storage.GroupBuyOrderItem("饭团", 1, 1000L)),
        ))
        val patch = base.copy(cutoffAtEpochMillis = 2000L, summary = "新菜单",
            pickupPointId = b, providedPickupPointIds = listOf(b), actualPickupPointId = null,
            disposition = com.campuseats.storage.GroupBuyDisposition.PENDING)
        assertThat(subject.matchesFor(patch.copy(bookingKey = "B"))).isEmpty()
        assertThat(subject.matchesFor(patch.copy(mealDateEpochDay = 20501))).isEmpty()
        assertThat(subject.matchesFor(patch.copy(mealSlot = com.campuseats.storage.CampusMealSlot.DINNER))).isEmpty()
        val withRange = subject.matchesFor(patch.copy(
            deliveryStartEpochMillis = 3000L, deliveryEndEpochMillis = 4000L, pickupAtEpochMillis = 5000L,
        )).single()
        assertThat(runCatching { withRange.merged(setOf(MergeField.DELIVERY_END)) }.isFailure).isTrue()
        assertThat(withRange.merged(withRange.defaults).deliveryEndEpochMillis).isEqualTo(4000L)
        val match = subject.matchesFor(patch).single()
        assertThat(match.defaults).doesNotContain(MergeField.CUTOFF)
        assertThat(groupBuys.getActivity(old.id)).isEqualTo(old)
        assertThat(reminders).isEmpty()
        val chosen = setOf(MergeField.SUMMARY, MergeField.POINTS)
        subject.mergeReviewed(match, chosen)
        val saved = groupBuys.getAllActivities().single()
        assertThat(saved.id).isEqualTo(old.id)
        assertThat(saved.cutoffAtEpochMillis).isEqualTo(1000L)
        assertThat(saved.summary).isEqualTo("新菜单")
        assertThat(saved.disposition).isEqualTo(old.disposition)
        assertThat(saved.actualPickupPointId).isEqualTo(a)
        assertThat(orders.getOrder(order.id)).isEqualTo(order)
        assertThat(runCatching { subject.mergeReviewed(match, chosen) }.isFailure).isTrue()
        assertThat(saved.offeredPickupPointIds).containsExactly(a,b)
        subject.mergeReviewed(subject.matchesFor(patch).single(), emptySet())
        assertThat(reminders).containsExactly(old.id)
        subject.saveReviewed(patch)
        assertThat(groupBuys.getAllActivities()).hasSize(2)
        assertThat(subject.matchesFor(patch)).hasSize(2)
        assertThat(groupBuys.getActivity(old.id)).isEqualTo(saved)
    }

    @Test
    fun deliveryRangeCannotSetAnOpeningOrCutoff() = runTest {
        val result = service(visionEnv(VisionMode.OFFLINE_ONLY), FakeL2ParserClient())
            .analyzeText("12.16 午餐接龙开始啦，配送时间 11:10–11:50").getOrThrow() as GroupBuyActiveOutcome.LocalRule
        val draft = result.draft
        assertThat(draft.deliveryStartEpochMillis).isEqualTo(requireNotNull(draft.pickupAtEpochMillis) - 40 * 60_000L)
        assertThat(draft.openAtEpochMillis).isNull()
        assertThat(draft.cutoffAtEpochMillis).isNull()
        assertThat(java.time.Instant.ofEpochMilli(requireNotNull(draft.pickupAtEpochMillis))
            .atZone(clock.zoneId()).toLocalTime()).isEqualTo(java.time.LocalTime.of(11, 50))
    }

    @Test fun aiRangeRetainsExplicitCutoff() {
        val draft = requireNotNull(com.campuseats.parser.GroupBuyActiveAiParser.parse(
            """{"deliveryStart":"2026-12-16 11:10","pickupAt":"2026-12-16 11:50","cutoffAt":"2026-12-16 10:45"}""", clock,
        ))
        assertThat(draft.deliveryStartEpochMillis).isEqualTo(requireNotNull(draft.pickupAtEpochMillis) - 40 * 60_000L)
        assertThat(draft.cutoffAtEpochMillis).isEqualTo(requireNotNull(draft.deliveryStartEpochMillis) - 25 * 60_000L)
        assertThat(draft.openAtEpochMillis).isNull()
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        groupBuys = GroupBuyRepository(database, clock)
        leadRepository = CaptureLeadRepository(database, clock, groupBuys)
        ocrEngine = FakeOcrEngine()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun visionEnv(
        mode: VisionMode,
        configured: Boolean = true,
        support: VisionSupport = VisionSupport.SUPPORTED,
        online: Boolean = true,
    ) = VisionEnvironment(mode, configured, support, online, visionPrivacyAcknowledged = true)

    private fun service(
        env: VisionEnvironment,
        l2: FakeL2ParserClient,
        ocr: FakeOcrEngine = ocrEngine,
        failReminder: Boolean = false,
    ) = GroupBuyActiveImportService(
        ocrEngine = ocr,
        merchants = merchants,
        groupBuys = groupBuys,
        clock = clock,
        resolveVision = { env },
        l2Client = l2,
        imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
        activitySavedPort = object : GroupBuyActivitySavePort {
            override suspend fun onActivitySaved(activityId: String) {
                reminders += activityId
                check(!failReminder)
            }
        },
        activeImportRecorder = { recordedActiveImports += it },
    )

    private suspend fun seedMerchant(
        name: String,
        aliases: List<String> = emptyList(),
        supplyMode: SupplyMode = SupplyMode.ONLINE_BAKERY,
    ) = merchants.createMerchant(
        MerchantDraft(
            name = name,
            aliases = aliases,
            supplyMode = supplyMode,
            stance = MerchantStance.TO_EXPLORE,
            channels = listOf(
                ChannelEntryDraft(
                    platform = com.campuseats.storage.ChannelPlatform.WECHAT_GROUP,
                    label = "群接龙",
                    rawTarget = "campus-eats://group/$name",
                    isPreferred = true,
                ),
            ),
        ),
    )

    @Test
    fun overnightWindowUsesNextBreakfastDate() = runTest {
        val shop = seedMerchant("校餐", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL)
        val rule = com.campuseats.storage.BookingWindowRule(
            id = "breakfast", slot = com.campuseats.storage.CampusMealSlot.BREAKFAST,
            openMinuteOfDay = 1200, openDayOffset = 1, cutoffMinuteOfDay = 420, pickupMinuteOfDay = 450,
        )
        val profile = shop.copy(merchant = shop.merchant.copy(bookingWindowRules = listOf(rule)))
        val response = """{"merchantName":"校餐","openAt":"2026-12-17 20:00","summary":"早餐"}"""
        val subject = service(visionEnv(VisionMode.AUTO), FakeL2ParserClient(Result.success(response)))
        val pending = subject.analyzeImage("/images/group.jpg").getOrThrow() as GroupBuyActiveOutcome.NewMerchantPending
        val draft = subject.reviewDraft(pending.copy(candidates = listOf(profile), matchedMerchantId = profile.merchant.id))
        val day = java.time.LocalDate.of(2026, 12, 18)
        assertThat(draft.mealDateEpochDay).isEqualTo(day.toEpochDay())
        assertThat(draft.pickupAtEpochMillis).isEqualTo(day.atTime(7, 30).atZone(clock.zoneId()).toInstant().toEpochMilli())
    }

    @Test
    fun manualReviewKeepsConflictingTime() = runTest {
        seedMerchant("校餐", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL)
        val subject = service(visionEnv(VisionMode.OFFLINE_ONLY), FakeL2ParserClient())
        val review = subject.reviewDraft(subject.analyzeText("校餐 午餐 18:00取餐").getOrThrow())
        assertThat(review.pickupAtEpochMillis).isNotNull()
    }

    @Test
    fun reviewKeepsSeparateDeliveryAndPickup() = runTest {
        val json = """{"merchantName":"校餐","deliveryStart":"2026-12-18 11:10","deliveryEnd":"2026-12-18 11:50","pickupAt":"2026-12-18 12:00"}"""
        val remote = service(visionEnv(VisionMode.AUTO), FakeL2ParserClient(Result.success(json)))
        val local = service(visionEnv(VisionMode.OFFLINE_ONLY), FakeL2ParserClient())
        val text = "校餐 明天午餐 配送11:10–11:50，12:00取餐"
        for (subject in listOf(remote, local)) {
            val review = subject.reviewDraft(subject.analyzeText(text).getOrThrow())
            val end = requireNotNull(review.deliveryEndEpochMillis)
            assertThat(end - requireNotNull(review.deliveryStartEpochMillis)).isEqualTo(40 * 60000L)
            assertThat(requireNotNull(review.pickupAtEpochMillis) - end).isEqualTo(10 * 60000L)
            assertThat(review.cutoffAtEpochMillis).isNull()
        }
    }

    @Test
    fun separateDatesKeepPreviousEveningOpening() = runTest {
        val subject = service(visionEnv(VisionMode.OFFLINE_ONLY), FakeL2ParserClient())
        val text = "今天20:00开团，明天早餐7:30取餐"
        val review = subject.reviewDraft(subject.analyzeText(text).getOrThrow())
        val duration = requireNotNull(review.pickupAtEpochMillis) - requireNotNull(review.openAtEpochMillis)
        assertThat(duration).isEqualTo(690 * 60_000L)
    }

    private val aiJson = """
        {
          "merchantName": "酷奇KUQI",
          "supplyMode": "ONLINE_BAKERY",
          "cutoffAt": "2025-12-14 20:00",
          "items": ["栗子泥奶酪球"],
          "summary": "栗子泥奶酪球 特价 9.9",
          "priceYuan": "9.9"
        }
    """.trimIndent()

    // 验收 3：仅 AI 档视觉能力未知时仍直传图片，不静默回退本地规则。
    @Test
    fun aiOnlyUnknown_analyzeImageAndTextBothDirectUploadWithoutOcr() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(visionEnv(VisionMode.AI_ONLY, support = VisionSupport.UNKNOWN), l2)

        val imageOutcome = subject.analyzeImage("/images/group.jpg").getOrThrow()
        val textOutcome = subject.analyzeText("老板发的团购文案").getOrThrow()

        assertThat(l2.callCount).isEqualTo(2)
        assertThat(ocrEngine.requestedUris).isEmpty()
        assertThat(imageOutcome.origin.label).isEqualTo("AI 解析")
        assertThat(textOutcome.origin.label).isEqualTo("AI 解析")
    }

    @Test
    fun reminderFailureAfterCommitStillReturnsSavedActivity() = runTest {
        seedMerchant("酷奇KUQI")
        val subject = service(visionEnv(VisionMode.AUTO), FakeL2ParserClient(Result.success(aiJson)), failReminder = true)
        val review = subject.reviewDraft(subject.analyzeImage("/images/group.jpg").getOrThrow())
        val warnings = mutableListOf<String>()
        val saved = subject.saveReviewed(review) { warnings += it }
        assertThat(warnings.single()).contains("提醒")
        assertThat(groupBuys.getAllActivities().single().id).isEqualTo(saved.id)
    }

    @Test
    fun familiarMerchant_requiresReviewBeforeAnyWriteOrReminder() = runTest {
        val seeded = seedMerchant("酷奇KUQI")
        val subject = service(visionEnv(VisionMode.AUTO), FakeL2ParserClient(Result.success(aiJson)))
        val outcome = subject.analyzeImage("/images/group.jpg").getOrThrow()
        assertThat(groupBuys.observeActivities().first()).isEmpty()
        assertThat(recordedActiveImports).isEmpty()
        val pending = outcome as GroupBuyActiveOutcome.NewMerchantPending
        assertThat(pending.candidates.first().merchant.id).isEqualTo(seeded.merchant.id)
        assertThat(pending.origin.label).isEqualTo("AI 解析")
        val review = subject.reviewDraft(pending)
        assertThat(reminders).isEmpty()
        assertThat(review.merchantId).isEqualTo(seeded.merchant.id)
        val saved = subject.saveReviewed(review.copy(summary = "已校对", cutoffAtEpochMillis = null))
        assertThat(reminders).containsExactly(saved.id)
        assertThat(saved.summary).isEqualTo("已校对")
        assertThat(saved.cutoffAtEpochMillis).isNull()
        assertThat(saved.merchantId).isEqualTo(seeded.merchant.id)
        assertThat(saved.timeSource).isEqualTo(TimeSource.AI)
        assertThat(recordedActiveImports).containsExactly(saved.id)
        assertThat(groupBuys.observeActivities().first()).hasSize(1)
        assertThat(leadRepository.observePendingLeads().first()).isEmpty()
    }

    // 验收 5：未收录商家 → 预填确认卡；一键建店并落活动，捕获线索不新增。
    @Test
    fun unmatchedMerchant_pendingConfirmCreatesMerchantAndActivityWithoutLead() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(visionEnv(VisionMode.AUTO), l2)

        val outcome = subject.analyzeText("老板发的团购文案").getOrThrow()

        assertThat(outcome).isInstanceOf(GroupBuyActiveOutcome.NewMerchantPending::class.java)
        val pending = outcome as GroupBuyActiveOutcome.NewMerchantPending
        assertThat(pending.draft.merchantName).isEqualTo("酷奇KUQI")
        assertThat(pending.draft.supplyMode).isEqualTo(SupplyMode.ONLINE_BAKERY)
        assertThat(pending.draft.cutoffAtEpochMillis).isNotNull()

        val review = subject.reviewDraft(pending)
        assertThat(review.merchantId).isEmpty()
        assertThat(merchants.observeMerchants().first()).isEmpty()
        assertThat(reminders).isEmpty()
        val created = merchants.createQuickMerchant("酷奇KUQI", SupplyMode.ONLINE_BAKERY)
        val activity = subject.saveReviewed(review.copy(merchantId = created.merchant.id))
        assertThat(reminders).containsExactly(activity.id)

        val allMerchants = merchants.observeMerchants().first()
        assertThat(allMerchants).hasSize(1)
        assertThat(allMerchants.single().merchant.name).isEqualTo("酷奇KUQI")
        assertThat(activity.merchantId).isEqualTo(allMerchants.single().merchant.id)
        assertThat(activity.timeSource).isEqualTo(TimeSource.AI)
        assertThat(leadRepository.observeAllLeads().first()).isEmpty()
    }

    // 验收 6：三档设置在识图与文本导入两条入口行为一致。
    @Test
    fun threeTier_behavesIdenticallyAcrossImageAndTextEntries() = runTest {
        // 仅本地：两条入口都不发起 AI 请求，只走本地规则。
        val offlineL2 = FakeL2ParserClient(Result.success(aiJson))
        val offlineSubject = service(visionEnv(VisionMode.OFFLINE_ONLY), offlineL2)
        val offlineImage = offlineSubject.analyzeImage("/images/group.jpg").getOrThrow()
        val offlineText = offlineSubject.analyzeText("团购文案").getOrThrow()
        assertThat(offlineL2.callCount).isEqualTo(0)
        assertThat(offlineImage.origin.label).isEqualTo("本地规则")
        assertThat(offlineText.origin.label).isEqualTo("本地规则")

        // 自动 + 联网 + 支持：两条入口都直传 AI。
        val autoL2 = FakeL2ParserClient(Result.success(aiJson))
        val autoSubject = service(visionEnv(VisionMode.AUTO), autoL2)
        val autoImage = autoSubject.analyzeImage("/images/group.jpg").getOrThrow()
        val autoText = autoSubject.analyzeText("团购文案").getOrThrow()
        assertThat(autoL2.callCount).isEqualTo(2)
        assertThat(autoImage.origin.label).isEqualTo("AI 解析")
        assertThat(autoText.origin.label).isEqualTo("AI 解析")

        // 仅 AI：两条入口都直传 AI。
        val aiL2 = FakeL2ParserClient(Result.success(aiJson))
        val aiSubject = service(visionEnv(VisionMode.AI_ONLY), aiL2)
        val aiImage = aiSubject.analyzeImage("/images/group.jpg").getOrThrow()
        val aiText = aiSubject.analyzeText("团购文案").getOrThrow()
        assertThat(aiL2.callCount).isEqualTo(2)
        assertThat(aiImage.origin.label).isEqualTo("AI 解析")
        assertThat(aiText.origin.label).isEqualTo("AI 解析")
    }

    // 验收 2：自动档 AI 失败回退本地规则，结果卡片标注降级原因，不允许静默降级。
    @Test
    fun rateLimitedImageRunsOcrInsteadOfReturningEmptyDraft() = runTest {
        val l2 = FakeL2ParserClient(Result.failure(com.campuseats.parser.L2HttpException(429, "HTTP 429")))
        val ocr = FakeOcrEngine("测试餐厅 明天午餐 配送时间11:10–11:50")
        val subject = service(visionEnv(VisionMode.AUTO), l2, ocr)
        val result = subject.analyzeImage("content://local/1").getOrThrow() as GroupBuyActiveOutcome.LocalRule
        assertThat(ocr.requestedUris).containsExactly("content://local/1")
        assertThat(result.draft.pickupAtEpochMillis).isNotNull()
        assertThat(result.origin.label).contains("限流")
        assertThat(groupBuys.getAllActivities()).isEmpty()
    }

    @Test
    fun autoAiFailure_fallsBackToLocalRuleWithDegradationReason() = runTest {
        val l2 = FakeL2ParserClient(Result.failure(IllegalStateException("read timed out")))
        val subject = service(visionEnv(VisionMode.AUTO), l2)

        val outcome = subject.analyzeText("甜品商家A：明天 12:00 开团下单").getOrThrow()

        assertThat(outcome).isInstanceOf(GroupBuyActiveOutcome.LocalRule::class.java)
        val local = outcome as GroupBuyActiveOutcome.LocalRule
        assertThat(local.origin.kind).isEqualTo(ParseOriginKind.LOCAL_RULE)
        assertThat(local.origin.label).isEqualTo(
            "本地规则（降级原因：AI 不可用，已回退本地规则识别）",
        )
        assertThat(local.origin.degradedReason).isEqualTo(GroupBuyActiveImportService.AI_FALLBACK_REASON)
    }

    @Test
    fun aiOnlyNotConfigured_disablesEntryWithoutOcrOrAi() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiJson))
        val subject = service(visionEnv(VisionMode.AI_ONLY, configured = false), l2)

        val image = subject.analyzeImage("/images/group.jpg")
        val text = subject.analyzeText("团购文案")

        assertThat(image.isFailure).isTrue()
        assertThat(text.isFailure).isTrue()
        assertThat(image.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(ocrEngine.requestedUris).isEmpty()
        assertThat(l2.callCount).isEqualTo(0)
    }
}
