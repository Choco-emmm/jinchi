package com.campuseats.capture

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MissingMealSlotInferenceTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private lateinit var db: CampusEatsDatabase
    private lateinit var merchants: MerchantRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var watchSources: WatchSourceRepository
    private lateinit var merchantId: String

    private val dock45Rules = listOf(
        BookingWindowRule(
            id = "r-lunch",
            slot = CampusMealSlot.LUNCH,
            openMinuteOfDay = 22 * 60,
            cutoffMinuteOfDay = 10 * 60 + 30,
            openDayOffset = 1,
        ),
        BookingWindowRule(
            id = "r-dinner",
            slot = CampusMealSlot.DINNER,
            openMinuteOfDay = 13 * 60 + 55,
            cutoffMinuteOfDay = 16 * 60 + 10,
            openDayOffset = 0,
        ),
    )

    @Before
    fun setUp(): Unit = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = TestFixtures.newInMemoryDb(ctx)
        val clock = FakeClock(LocalDateTime.of(2026, 12, 28, 12, 0).atZone(zone).toInstant().toEpochMilli(), zone)
        merchants = MerchantRepository(db, clock)
        groupBuys = GroupBuyRepository(db, clock)
        watchSources = WatchSourceRepository(db, clock)
        val saved = merchants.createMerchant(
            MerchantDraft(
                name = "45号码头",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                bookingWindowRules = dock45Rules,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "广工群",
                        rawTarget = "45号码头广工群",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        merchantId = saved.merchant.id
        watchSources.save(
            merchantId = merchantId,
            sourceName = "45号码头广工群",
            sourceType = WatchSourceType.GROUP_CHAT,
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            parseMode = ParseMode.LOCAL_ONLY,
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun serviceAt(dt: LocalDateTime): GroupBuyCaptureService {
        val clock = FakeClock(dt.atZone(zone).toInstant().toEpochMilli(), zone)
        val leads = CaptureLeadRepository(db, clock, groupBuys)
        return GroupBuyCaptureService(
            merchants = merchants,
            leadRepository = leads,
            groupBuyRepository = groupBuys,
            clock = clock,
            watchSources = watchSources,
        )
    }

    @Test
    fun missingMealSlotForNextDayCollectionInfersLunchAndCutoff() = runBlocking {
        val dt = LocalDateTime.of(2026, 12, 28, 21, 22)
        val outcome = serviceAt(dt).ingestNotification(
            groupKey = "45号码头广工群",
            messageId = "m-1",
            text = "45号码头小助手: [小程序] 12.29餐合集，下单时记得选好自提点",
            epochMillis = dt.atZone(zone).toInstant().toEpochMilli(),
            channelTarget = null,
            isOwnMessage = false,
        )
        assertThat(outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val act = groupBuys.observeActivities().first().single()
        assertThat(act.mealDateEpochDay).isEqualTo(LocalDate.of(2026, 12, 29).toEpochDay())
        assertThat(act.mealSlot).isEqualTo(CampusMealSlot.LUNCH)
        assertThat(act.cutoffAtEpochMillis).isEqualTo(
            LocalDateTime.of(2026, 12, 29, 10, 30).atZone(zone).toInstant().toEpochMilli(),
        )
    }

    @Test
    fun missingMealSlotForSameDayCollectionInfersDinner() = runBlocking {
        val dt = LocalDateTime.of(2026, 12, 28, 13, 50)
        val outcome = serviceAt(dt).ingestNotification(
            groupKey = "45号码头广工群",
            messageId = "m-2",
            text = "45号码头小助手: [小程序] 12.28餐合集，下单时记得选好自提点",
            epochMillis = dt.atZone(zone).toInstant().toEpochMilli(),
            channelTarget = null,
            isOwnMessage = false,
        )
        assertThat(outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val act = groupBuys.observeActivities().first().single()
        assertThat(act.mealDateEpochDay).isEqualTo(LocalDate.of(2026, 12, 28).toEpochDay())
        assertThat(act.mealSlot).isEqualTo(CampusMealSlot.DINNER)
    }

    @Test
    fun explicitDinnerAlwaysWinsOverWindowInference() = runBlocking {
        val dt = LocalDateTime.of(2026, 12, 28, 21, 22)
        val outcome = serviceAt(dt).ingestNotification(
            groupKey = "45号码头广工群",
            messageId = "m-3",
            text = "45号码头小助手: [小程序] 12.29晚餐合集，下单时记得选好自提点",
            epochMillis = dt.atZone(zone).toInstant().toEpochMilli(),
            channelTarget = null,
            isOwnMessage = false,
        )
        assertThat(outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val act = groupBuys.observeActivities().first().single()
        assertThat(act.mealSlot).isEqualTo(CampusMealSlot.DINNER)
    }
}
