package com.campuseats.ui.groupbuy

import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.parser.GroupBuyTimeParser
import com.campuseats.storage.toLeadSlot
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureLead
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.CaptureLeadSource
import com.campuseats.storage.CaptureLeadStatus
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.LeadSlot
import com.campuseats.storage.LeadSlotSelection
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.TimeSource
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/**
 * 线索转活动的端到端契约：弹窗预填开团 / 截单 / 取餐三个独立字段；人工改写后记人工来源，
 * 后续规则更新与重新捕获不覆盖；场次不唯一时保留线索与候选供确认，不静默选择。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LeadConvertPrefillIntegrationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L // 2025-10-09 14:13 CST

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var activities: GroupBuyRepository
    private lateinit var leads: CaptureLeadRepository

    private lateinit var merchant: MerchantProfile

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(now)
        merchants = MerchantRepository(database, clock)
        activities = GroupBuyRepository(database, clock)
        leads = CaptureLeadRepository(database, clock, activities)
        runBlocking {
            merchant = merchants.createMerchant(
                MerchantDraft(
                    name = "校园小馆",
                    supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    stance = MerchantStance.TO_EXPLORE,
                    channels = listOf(
                        ChannelEntryDraft(
                            platform = ChannelPlatform.WECHAT_GROUP,
                            label = "群接龙",
                            rawTarget = "campus-eats://group/校园小馆",
                            isPreferred = true,
                        )
                    ),
                )
            )
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun mount(
        lead: CaptureLead,
        merchantList: List<MerchantProfile> = listOf(merchant),
        onConvert: ((CaptureLead, String?, List<LeadSlotSelection>, String?, Boolean, Boolean) -> Unit)? = null,
        onRebind: (CaptureLead, String) -> Unit = { _, _ -> },
    ) {
        val initialActivities = runBlocking { activities.observeActivities().first() }
        composeRule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = initialActivities,
                leads = listOf(lead),
                merchants = merchantList,
                zoneId = zone,
                nowEpochMillis = clock.nowEpochMillis(),
                onConvertLead = onConvert ?: { targetLead, merchantIdOverride, selections, summary, _, _ ->
                    runBlocking {
                        leads.convert(
                            targetLead.id,
                            merchantIdOverride ?: targetLead.merchantId!!,
                            selections,
                            summary,
                        )
                    }
                    Unit
                },
                onRebindLead = { targetLead, merchantId, _, _ -> onRebind(targetLead, merchantId) },
                onDiscardLead = {},
                onOpenActivity = {},
                onCreateActivity = {},
                onSetDisposition = { _, _ -> },
                onDeleteActivity = { _ -> },
            )
        }
        composeRule.onNodeWithTag("segment_PENDING_VERIFICATION").performClick()
        composeRule.onNodeWithTag("lead_card_0").performScrollTo().assertIsDisplayed()
    }

    private fun openSingleSlotTimes() {
        composeRule.onNodeWithTag("lead_convert_0").performScrollTo().performClick()
        composeRule.waitForText("修改日期与时间").performClick()
    }

    @Test
    fun miniProgramDinner_keepsRecognizedMealAndDay() = runBlocking {
        val text = "助手：[小程序] 晚餐团[表情][表情]12月31日（周四）~"
        val lead = leads.createLead(
            source = CaptureLeadSource.NOTIFICATION,
            rawText = text,
            merchantId = merchant.merchant.id,
            slots = GroupBuyTimeParser.parse(text, clock).map { it.toLeadSlot() },
        )
        mount(lead)
        composeRule.onNodeWithTag("lead_convert_0").assert(hasText("确认晚餐 ›")).performScrollTo().performClick()
        composeRule.waitForText("加入开团列表").performClick()
        val activity = activities.observeActivities().first().single()
        assertThat(activity.mealSlot).isEqualTo(CampusMealSlot.DINNER)
        assertThat(activity.mealDateEpochDay).isEqualTo(java.time.LocalDate.of(2025, 12, 31).toEpochDay())
    }

    @Test
    fun onlineOpening_keepsOpeningTimeWithoutMealOrExistingActivity() = runBlocking {
        val bakery = merchants.createMerchant(
            MerchantDraft(name = "测试烘焙", supplyMode = SupplyMode.ONLINE_BAKERY,
                stance = MerchantStance.TO_EXPLORE, channels = emptyList())
        )
        val text = "今晚8点开团[闪烁]，新品团子，千层8.8折，3天左右发货，支持指定日期发货"
        val lead = leads.createLead(
            source = CaptureLeadSource.NOTIFICATION,
            rawText = text,
            merchantId = bakery.merchant.id,
            slots = GroupBuyTimeParser.parse(text, clock).map { it.toLeadSlot() },
        )
        mount(lead, listOf(bakery))
        composeRule.onNodeWithTag("lead_convert_0").assert(hasText("确认开团 ›")).performScrollTo().performClick()
        composeRule.waitForTag("lead_slot_open_0").assert(hasText("20:00"))
        composeRule.onNodeWithTag("lead_slot_meal_0_LUNCH").assertDoesNotExist()
        composeRule.onNodeWithTag("lead_slot_pickup_0").assertDoesNotExist()
        composeRule.onNodeWithTag("lead_batch_confirm").performClick()
        val activity = activities.observeActivities().first().single()
        assertThat(activity.activityMode).isEqualTo(GroupBuyActivityMode.ONLINE_GROUP_BUY)
        assertThat(activity.mealSlot).isNull()
        assertThat(activity.mealDateEpochDay).isNull()
        assertThat(activity.openAtEpochMillis).isEqualTo(clock.today().atTime(20, 0).atZone(zone).toInstant().toEpochMilli())
    }

    @Test
    fun ambiguousBakeryOffer_canConfirmOnlineWithoutChangingMerchant() = runBlocking {
        val text = "面包11点开团，实付79送新品面包一个，吐司限时特惠9.9不限量，团里开了链接"
        val lead = leads.createLead(
            source = CaptureLeadSource.NOTIFICATION,
            rawText = text,
            merchantId = merchant.merchant.id,
            slots = GroupBuyTimeParser.parse(text, clock).map { it.toLeadSlot() },
        )
        mount(lead)
        composeRule.onNodeWithTag("lead_convert_0").assert(hasText("确认开团 ›")).performScrollTo().performClick()
        composeRule.waitForText("按线上团购加入").performClick()
        composeRule.waitForTag("lead_batch_confirm").performClick()
        val activity = activities.observeActivities().first().single()
        assertThat(activity.activityMode).isEqualTo(GroupBuyActivityMode.ONLINE_GROUP_BUY)
        assertThat(activity.mealSlot).isNull()
        assertThat(activity.mealDateEpochDay).isNull()
        assertThat(activity.openAtEpochMillis).isEqualTo(clock.today().atTime(11, 0).atZone(zone).toInstant().toEpochMilli())
        assertThat(activity.pickupAtEpochMillis).isNull()
        assertThat(merchants.getMerchant(merchant.merchant.id)?.merchant?.supplyMode).isEqualTo(SupplyMode.CAMPUS_GROUP_MEAL)
    }

    @Test
    fun convertDialog_prefillsThreeParsedTimesAndPersistsParsedSource() = runBlocking {
        val slot = LeadSlot(
            dateEpochDay = clock.today().toEpochDay(),
            openMinuteOfDay = 11 * 60,
            cutoffMinuteOfDay = 11 * 60 + 40,
            pickupMinuteOfDay = 12 * 60 + 10,
            mealSlot = CampusMealSlot.LUNCH,
            rawText = "11:00 开团，11:40 截单，12:10 取餐",
        )
        val lead = leads.createLead(
            source = CaptureLeadSource.NOTIFICATION,
            rawText = "11:00 开团，11:40 截单，12:10 取餐",
            merchantId = merchant.merchant.id,
            slots = listOf(slot),
        )
        mount(lead)

        openSingleSlotTimes()
        // 三个独立字段预填，值与候选 Chip 归一化结果一致。
        composeRule.waitForTag("lead_slot_open_0").assert(hasText("11:00"))
        composeRule.onNodeWithTag("lead_slot_cutoff_0").assert(hasText("11:40"))
        composeRule.onNodeWithTag("lead_slot_pickup_0").assert(hasText("12:10"))

        composeRule.onNodeWithTag("lead_batch_confirm").performClick()

        val persisted = activities.observeActivities().first().single()
        assertThat(persisted.openAtEpochMillis).isEqualTo(slot.openMillis(zone))
        assertThat(persisted.cutoffAtEpochMillis).isEqualTo(slot.cutoffMillis(zone))
        assertThat(persisted.pickupAtEpochMillis).isEqualTo(slot.pickupMillis(zone))
        assertThat(persisted.mealSlot).isEqualTo(CampusMealSlot.LUNCH)
        assertThat(persisted.mealDateEpochDay).isEqualTo(slot.dateEpochDay)
        assertThat(persisted.cutoffIsEstimated).isFalse()
        assertThat(persisted.timeSource).isEqualTo(TimeSource.LOCAL_RULE)
        assertThat(persisted.manuallyEdited).isFalse()
    }

    @Test
    fun manualTimeEdit_locksSourceToManualAndRecaptureDoesNotOverwrite() = runBlocking {
        val slot = LeadSlot(
            dateEpochDay = clock.today().toEpochDay(),
            pickupMinuteOfDay = 18 * 60,
            rawText = "18:00 取餐",
        )
        val lead = leads.createLead(
            source = CaptureLeadSource.NOTIFICATION,
            rawText = "18:00 取餐",
            merchantId = merchant.merchant.id,
            slots = listOf(slot),
        )
        mount(lead)

        openSingleSlotTimes()
        // 人工改写取餐时刻 → 整场记人工来源。
        composeRule.onNodeWithTag("lead_slot_pickup_0").performTextReplacement("18:30")
        composeRule.onNodeWithTag("lead_batch_confirm").performClick()

        val manual = activities.observeActivities().first().single()
        val editedPickup = slot.date(zone).atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
        assertThat(manual.pickupAtEpochMillis).isEqualTo(editedPickup)
        assertThat(manual.timeSource).isEqualTo(TimeSource.MANUAL)
        assertThat(manual.manuallyEdited).isTrue()
        assertThat(manual.cutoffIsEstimated).isTrue()

        // 后续重新捕获带来不同时刻：人工锁定的场次不被覆盖。
        activities.upsertAutoCaptured(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                openAtEpochMillis = now + 30 * 60_000L,
                cutoffAtEpochMillis = now + 90 * 60_000L,
                pickupAtEpochMillis = now + 120 * 60_000L,
                summary = "后续重新捕获",
                autoCaptured = true,
                timeSource = TimeSource.AI,
            )
        )

        val kept = activities.getActivity(manual.id)!!
        assertThat(kept.pickupAtEpochMillis).isEqualTo(editedPickup)
        assertThat(kept.timeSource).isEqualTo(TimeSource.MANUAL)
        assertThat(kept.manuallyEdited).isTrue()
    }

    @Test
    fun singleSlotLead_convertDialogShowsRecognizedSlotSummary() {
        val slot = LeadSlot(
            dateEpochDay = clock.today().toEpochDay() + 1,
            pickupMinuteOfDay = 11 * 60 + 50,
            mealSlot = CampusMealSlot.LUNCH,
            rawText = "12/20 午餐 取餐 11:50",
        )
        val lead = runBlocking {
            leads.createLead(
                source = CaptureLeadSource.NOTIFICATION,
                rawText = "12/20 午餐 取餐 11:50",
                merchantId = merchant.merchant.id,
                slots = listOf(slot),
            )
        }
        mount(lead)

        openSingleSlotTimes()

        composeRule.waitForTag("lead_convert_recognized_slots")
            .assert(hasText("10/10 午餐 取餐 11:50", substring = true))
        composeRule.onNodeWithTag("lead_slot_summary_0")
            .assert(hasText("10/10 午餐 取餐 11:50"))
        composeRule.onNodeWithTag("lead_slot_pickup_0").assert(hasText("11:50"))
    }

    @Test
    fun rebindMerchant_onBoundLeadKeepsPendingWithoutCreatingActivity() = runBlocking {
        val other = merchants.createMerchant(
            MerchantDraft(
                name = "第二食堂",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "campus-eats://group/第二食堂",
                        isPreferred = true,
                    )
                ),
            )
        )
        val lead = leads.createLead(
            source = CaptureLeadSource.NOTIFICATION,
            rawText = "12/20 午餐 取餐 11:50",
            merchantId = merchant.merchant.id,
            slots = listOf(
                LeadSlot(
                    dateEpochDay = clock.today().toEpochDay() + 1,
                    pickupMinuteOfDay = 11 * 60 + 50,
                    mealSlot = CampusMealSlot.LUNCH,
                )
            ),
        )
        var convertCalls = 0
        var reboundMerchantId: String? = null
        mount(
            lead = lead,
            merchantList = listOf(merchant, other),
            onConvert = { _, _, _, _, _, _ -> convertCalls++ },
            onRebind = { targetLead, merchantId ->
                reboundMerchantId = merchantId
                runBlocking { leads.rebindMerchant(targetLead.id, merchantId) }
            },
        )

        composeRule.onNodeWithTag("lead_rebind_0").performScrollTo().performClick()
        composeRule.waitForTag("lead_merchant_picker_row_${other.merchant.id}").performClick()
        composeRule.waitForIdle()

        assertThat(convertCalls).isEqualTo(0)
        assertThat(reboundMerchantId).isEqualTo(other.merchant.id)
        val persisted = leads.getLead(lead.id)!!
        assertThat(persisted.merchantId).isEqualTo(other.merchant.id)
        assertThat(persisted.status).isEqualTo(CaptureLeadStatus.PENDING)
        assertThat(persisted.slots.single().pickupMinuteOfDay).isEqualTo(11 * 60 + 50)
        assertThat(activities.observeActivities().first()).isEmpty()
    }

    @Test
    fun multiSlotLead_keptInInboxUntilUserConfirmsCandidate() = runBlocking {
        val firstSlot = LeadSlot(
            dateEpochDay = clock.today().toEpochDay(),
            pickupMinuteOfDay = 12 * 60 + 10,
            mealSlot = CampusMealSlot.LUNCH,
            rawText = "12:10 午餐取餐",
        )
        val secondSlot = LeadSlot(
            dateEpochDay = clock.today().toEpochDay() + 1,
            pickupMinuteOfDay = 18 * 60,
            mealSlot = CampusMealSlot.DINNER,
            rawText = "18:00 晚餐取餐",
        )
        val lead = leads.createLead(
            source = CaptureLeadSource.NOTIFICATION,
            rawText = "12:10 午餐取餐；18:00 晚餐取餐",
            merchantId = merchant.merchant.id,
            slots = listOf(firstSlot, secondSlot),
        )

        // 未确认前不静默落活动。
        assertThat(activities.observeActivities().first()).isEmpty()

        mount(lead)
        composeRule.onNodeWithTag("lead_convert_0").assert(hasText("核对场次 ›")).performScrollTo().performClick()
        // 两个候选场次都保留在弹窗里供确认，默认只勾第一场。
        composeRule.waitForTag("lead_slot_checkbox_0").assertIsOn()
        composeRule.onNodeWithTag("lead_slot_checkbox_1").assertIsOff()

        composeRule.onNodeWithTag("lead_batch_confirm").performClick()

        val persisted = activities.observeActivities().first()
        assertThat(persisted).hasSize(1)
        assertThat(persisted.single().pickupAtEpochMillis).isEqualTo(firstSlot.pickupMillis(zone))
        assertThat(leads.getLead(lead.id)?.status).isEqualTo(CaptureLeadStatus.CONVERTED)
    }
}
