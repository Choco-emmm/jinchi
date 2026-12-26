package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class MealReviewModelsTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2025-10-10T12:00:00+08:00").toEpochMilli()

    private fun at(day: Int, hour: Int, minute: Int): Long =
        Instant.parse("2025-10-${day.toString().padStart(2, '0')}T${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}:00+08:00")
            .toEpochMilli()

    private fun record(
        id: String,
        merchantId: String?,
        eatenAt: Long?,
        priceCents: Long?,
        slot: MealSlot? = null,
        items: List<String> = listOf("双拼"),
        createdAt: Long? = eatenAt,
    ) = MealRecord(
        id = id,
        merchantId = merchantId,
        channelEntryId = null,
        eatenAtEpochMillis = eatenAt,
        mealSlot = slot,
        itemNames = items,
        paidPriceCents = priceCents,
        couponNote = null,
        sentiment = null,
        reviewNote = null,
        photoPaths = emptyList(),
        createdAtEpochMillis = createdAt ?: 1L,
        updatedAtEpochMillis = createdAt ?: 1L,
    )

    private val records = listOf(
        record("r1", "m-a", at(9, 12, 0), 1380, MealSlot.LUNCH, listOf("双拼")),
        record("r2", "m-b", at(9, 19, 30), 2000, MealSlot.DINNER, listOf("粥")),
        record("r3", "m-a", at(8, 12, 20), null, MealSlot.LUNCH, listOf("面")),
        record("r4", "m-a", at(9, 13, 0), 0, MealSlot.SNACK, listOf("甜品")).copy(gifted = true),
        record("r5", "m-a", at(2, 12, 0), 1000, MealSlot.LUNCH, listOf("旧餐")),
    )

    private val names = mapOf("m-a" to "甜品商家A", "m-b" to "面包商家B")

    @Test
    fun freeMealIsNotAGiftAndFutureRecordsStayOut() {
        val zero = records.first().copy(paidPriceCents = 0L)
        assertThat(MealReviewAggregator.costKind(zero)).isEqualTo(MealRecordCost.PAID)
        val summary = MealReviewAggregator.summarize(
            listOf(zero, zero.copy(eatenAtEpochMillis = at(10, 12, 0))),
            ReviewPeriod.MONTH, at(9, 15, 0), java.time.ZoneId.of("Asia/Shanghai"), names,
        )
        assertThat(summary.eatenCount).isEqualTo(1)
        assertThat(summary.spentCents).isEqualTo(0L)
    }

    @Test
    fun weeklySummaryIgnoresUnknownPriceAsZeroAndExcludesGifted() {
        val summary = MealReviewAggregator.summarize(
            records = records,
            period = ReviewPeriod.WEEK,
            nowEpochMillis = now,
            zoneId = zone,
            merchantNames = names,
        )

        assertThat(summary.hasData).isTrue()
        // r1 + r2 实付；r3 价格未知不计支出；r4 赠送不计入；r5 超出本周。
        assertThat(summary.pricedCount).isEqualTo(2)
        assertThat(summary.unknownCount).isEqualTo(1)
        assertThat(summary.giftedCount).isEqualTo(1)
        assertThat(summary.eatenCount).isEqualTo(3)
        assertThat(summary.spentCents).isEqualTo(3380L)
        // 均价只按有价记录：3380 / 2 = 1690，未知价格不作零元参与。
        assertThat(summary.averageCents).isEqualTo(1690L)
    }

    @Test
    fun frequentMerchantsAndDishesCountOnlyEatenRecords() {
        val summary = MealReviewAggregator.summarize(
            records = records,
            period = ReviewPeriod.WEEK,
            nowEpochMillis = now,
            zoneId = zone,
            merchantNames = names,
        )

        val merchantA = summary.merchants.first { it.merchantId == "m-a" }
        assertThat(merchantA.count).isEqualTo(2) // r1 + r3；赠送 r4 不计入
        assertThat(summary.merchants.first().name).isEqualTo("甜品商家A")

        val dishCounts = summary.dishes.associate { it.name to it.count }
        assertThat(dishCounts["双拼"]).isEqualTo(1)
        assertThat(dishCounts["面"]).isEqualTo(1)
        assertThat(dishCounts["甜品"]).isNull() // 赠送单品不计入
    }

    @Test
    fun monthSummaryIncludesRecordsOutsideWeekButWithinCalendarMonth() {
        val month = MealReviewAggregator.summarize(
            records = records,
            period = ReviewPeriod.MONTH,
            nowEpochMillis = now,
            zoneId = zone,
            merchantNames = names,
        )

        // r5（10-02）在本月内。
        assertThat(month.eatenCount).isEqualTo(4)
        assertThat(month.spentCents).isEqualTo(4380L)
        assertThat(month.mealSpentCents).isEqualTo(4380L)
        assertThat(month.purchaseSpentCents).isNull()
        assertThat(month.purchaseEntries).isEmpty()
    }

    @Test
    fun summaryBreaksDownMealAndPurchaseSpendWithTraceableEntries() {
        val standalonePantry = PantryItem(
            id = "p-1",
            merchantId = "m-b",
            itemName = "贝果整箱",
            quantity = 6,
            purchasedQuantity = 6,
            allocatedPaidCents = 6000L,
            unit = "袋",
            storageType = PantryStorageType.FREEZER,
            producedOnEpochDay = null,
            expiresOnEpochDay = null,
            referencePriceCents = 1000L,
            sourceOrderId = null,
            note = null,
            depletedAtEpochMillis = null,
            createdAtEpochMillis = at(3, 14, 0),
            updatedAtEpochMillis = at(3, 14, 0),
        )
        val orderBackedPantry = standalonePantry.copy(
            id = "p-2",
            sourceOrderId = "o-1",
            allocatedPaidCents = 4500L,
        )
        val order = GroupBuyOrder(
            id = "o-1",
            activityId = "act-1",
            items = listOf(GroupBuyOrderItem(name = "海盐卷", quantity = 3, unitPriceCents = 1500L)),
            totalPaidCents = 4500L,
            totalManuallyOverridden = true,
            shipDateEpochDay = null,
            courier = null,
            origin = null,
            createdAtEpochMillis = at(5, 10, 0),
            updatedAtEpochMillis = at(5, 10, 0),
        )

        val month = MealReviewAggregator.summarize(
            records = records,
            period = ReviewPeriod.MONTH,
            nowEpochMillis = now,
            zoneId = zone,
            merchantNames = names,
            orders = listOf(order),
            pantry = listOf(standalonePantry, orderBackedPantry),
        )

        assertThat(month.mealSpentCents).isEqualTo(4380L)
        // 仅计跟团订单 4500 + 独立囤货 6000，不重复计订单入库的 orderBackedPantry。
        assertThat(month.purchaseSpentCents).isEqualTo(10_500L)
        assertThat(month.spentCents).isEqualTo(14_880L)
        assertThat(month.purchaseEntries.map { it.kind }).containsExactly(
            ReviewPurchaseKind.GROUP_BUY_ORDER,
            ReviewPurchaseKind.PANTRY_IMPORT,
        ).inOrder()
        assertThat(month.purchaseEntries[0].activityId).isEqualTo("act-1")
        assertThat(month.purchaseEntries[1].pantryItemId).isEqualTo("p-1")
    }

    @Test
    fun emptySummaryReportsHonestNullAmountsWithoutFabrication() {
        val summary = MealReviewAggregator.summarize(
            records = emptyList(),
            period = ReviewPeriod.WEEK,
            nowEpochMillis = now,
            zoneId = zone,
            merchantNames = emptyMap(),
        )

        assertThat(summary.hasData).isFalse()
        assertThat(summary.eatenCount).isEqualTo(0)
        assertThat(summary.spentCents).isNull()
        assertThat(summary.averageCents).isNull()
        assertThat(summary.merchants).isEmpty()
        assertThat(summary.dishes).isEmpty()
        assertThat(summary.slots).isEmpty()
    }

    @Test
    fun calendarGroupsRecordsByLocalDayAndKeepsUntimedByCreatedAt() {
        val dayMap = records.groupByMealDay(zoneId = zone, nowEpochMillis = now)

        assertThat(dayMap[java.time.LocalDate.of(2025, 10, 9)]!!.records.map { it.id })
            .containsExactly("r1", "r2", "r4")
        assertThat(dayMap[java.time.LocalDate.of(2025, 10, 8)]!!.records.map { it.id })
            .containsExactly("r3")
    }

    @Test
    fun greetingUsesNicknameAndRealRecordHintWithFallback() {
        val withProfile = ProfileGreetingGenerator.generate(
            records = records,
            profile = LocalProfile(nickname = "小饱"),
            nowEpochMillis = now,
            zoneId = zone,
        )
        assertThat(withProfile.title).isEqualTo("中午好，小饱")
        assertThat(withProfile.subtitle).isEqualTo("本周已记 4 餐")

        val noProfile = ProfileGreetingGenerator.generate(
            records = emptyList(),
            profile = null,
            nowEpochMillis = now,
            zoneId = zone,
        )
        assertThat(noProfile.title).isEqualTo("中午好")
        assertThat(noProfile.subtitle).isEqualTo("还没有用餐记录，记一餐开始吧")
    }
}
