package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyRecalculateCutoffsTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var repository: GroupBuyRepository

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 12, 29)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(at(today, 10, 20))
        merchants = MerchantRepository(database, clock)
        repository = GroupBuyRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun recalculateInferredCutoffs_updatesOnlyEstimatedOpenMatchingSlot_preservesExplicit() = runTest {
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "米里食堂",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "米里食堂群",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        val estimatedLunch = repository.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                cutoffAtEpochMillis = at(today, 10, 0),
                cutoffIsEstimated = true,
                pickupAtEpochMillis = at(today, 12, 0),
                mealDateEpochDay = today.toEpochDay(),
                mealSlot = CampusMealSlot.LUNCH,
                summary = "按规律推算午餐",
            ),
        )
        val explicitLunch = repository.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                cutoffAtEpochMillis = at(today, 9, 45),
                cutoffIsEstimated = false,
                pickupAtEpochMillis = at(today, 12, 0),
                mealDateEpochDay = today.toEpochDay(),
                mealSlot = CampusMealSlot.LUNCH,
                summary = "群消息明示午餐",
                bookingKey = "explicit-lunch",
            ),
        )
        val estimatedDinner = repository.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                cutoffAtEpochMillis = at(today, 17, 0),
                cutoffIsEstimated = true,
                pickupAtEpochMillis = at(today, 18, 0),
                mealDateEpochDay = today.toEpochDay(),
                mealSlot = CampusMealSlot.DINNER,
                summary = "晚餐场次",
            ),
        )

        val updatedRule = BookingWindowRule(
            id = "rule-lunch",
            slot = CampusMealSlot.LUNCH,
            openDayOffset = 0,
            openMinuteOfDay = 8 * 60,
            cutoffDayOffset = 0,
            cutoffMinuteOfDay = 10 * 60 + 40,
            pickupMinuteOfDay = 12 * 60,
        )
        repository.recalculateInferredCutoffs(merchant.merchant.id, updatedRule)

        val rows = database.groupBuyActivityDao().listByMerchant(merchant.merchant.id).associateBy { it.id }
        assertThat(rows.getValue(estimatedLunch.id).cutoffAtEpochMillis).isEqualTo(at(today, 10, 40))
        assertThat(rows.getValue(estimatedLunch.id).openAtEpochMillis).isEqualTo(at(today, 8, 0))
        assertThat(rows.getValue(explicitLunch.id).cutoffAtEpochMillis).isEqualTo(at(today, 9, 45))
        assertThat(rows.getValue(estimatedDinner.id).cutoffAtEpochMillis).isEqualTo(at(today, 17, 0))
    }

    private fun at(date: LocalDate, hour: Int, minute: Int): Long =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
}
