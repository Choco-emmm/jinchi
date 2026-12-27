package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class DietJournalReportTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun at(isoDate: String, hour: Int = 12, minute: Int = 0): Long =
        Instant.parse(
            "${isoDate}T${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}:00+08:00",
        ).toEpochMilli()

    private fun meal(
        id: String,
        merchantId: String?,
        isoDate: String,
        priceCents: Long?,
        items: List<String> = listOf("双拼"),
        snapshot: String? = null,
        gifted: Boolean = false,
        mealItems: List<MealLine> = emptyList(),
    ): MealRecord {
        val time = at(isoDate)
        return MealRecord(
            id = id,
            merchantId = merchantId,
            merchantNameSnapshot = snapshot,
            channelEntryId = null,
            eatenAtEpochMillis = time,
            mealSlot = MealSlot.LUNCH,
            itemNames = items,
            paidPriceCents = priceCents,
            couponNote = null,
            sentiment = null,
            reviewNote = null,
            photoPaths = emptyList(),
            gifted = gifted,
            items = mealItems,
            createdAtEpochMillis = time,
            updatedAtEpochMillis = time,
        )
    }

    private fun pantryItem(
        id: String,
        name: String,
        createdDate: String,
        quantity: Int = 1,
        depletedDate: String? = null,
        updatedDate: String = depletedDate ?: createdDate,
        paidCents: Long? = null,
        sourceOrderId: String? = null,
    ) = PantryItem(
        id = id,
        merchantId = "m-pantry",
        itemName = name,
        quantity = quantity,
        purchasedQuantity = 4,
        allocatedPaidCents = paidCents,
        unit = "袋",
        storageType = PantryStorageType.FREEZER,
        producedOnEpochDay = null,
        expiresOnEpochDay = null,
        referencePriceCents = 1000L,
        sourceOrderId = sourceOrderId,
        note = null,
        depletedAtEpochMillis = depletedDate?.let { at(it, 18, 0) },
        createdAtEpochMillis = at(createdDate, 10, 0),
        updatedAtEpochMillis = at(updatedDate, 18, 0),
    )

    @Test
    fun periodLabelsAreExplicitAcrossCrossMonthWeekAndNaturalMonthAndYear() {
        val now = at("2026-12-03", 14, 0)
        val week = MealReviewAggregator.summarize(emptyList(), ReviewPeriod.WEEK, now, zone, emptyMap())
        val month = MealReviewAggregator.summarize(emptyList(), ReviewPeriod.MONTH, now, zone, emptyMap())
        val year = MealReviewAggregator.summarize(emptyList(), ReviewPeriod.YEAR, now, zone, emptyMap())

        assertThat(week.periodLabel).isEqualTo("本周 · 11月27日–12月3日")
        assertThat(month.periodLabel).isEqualTo("本月 · 2026年12月")
        assertThat(year.periodLabel).isEqualTo("今年 · 2026年")
    }

    @Test
    fun newMerchantsDetectsOnlyFirstTimeNonGiftedShopsInPeriod() {
        val now = at("2026-12-27", 20, 0) // 本周：12-21..12-27
        val names = mapOf(
            "m-old" to "老常客店",
            "m-new" to "新发现面包店",
            "m-gifted-before" to "曾被投喂的店",
            "m-gifted-now" to "仅赠送店",
        )
        val records = listOf(
            // 周期前吃过 -> 老店
            meal("r0", "m-old", "2026-12-10", 1500),
            // 周期前仅赠送，不算本人吃过 -> 本周本人吃过算新发现
            meal("r1", "m-gifted-before", "2026-12-12", 0, gifted = true),
            // 本周记录
            meal("r2", "m-old", "2026-12-22", 1800),
            meal("r3", "m-new", "2026-12-23", 2200),
            meal("r4", "m-new", "2026-12-25", 2400),
            meal("r5", "m-gifted-before", "2026-12-26", 1900),
            // 本周仅赠送 -> 不算新发现
            meal("r6", "m-gifted-now", "2026-12-26", 0, gifted = true),
            // 本周未绑定且无快照名 -> 不算新发现
            meal("r7", null, "2026-12-27", 1200, snapshot = null),
            // 本周未绑定但有商家快照名 -> 算新发现
            meal("r8", null, "2026-12-27", 1600, snapshot = "路边糖水铺"),
        )

        val week = MealReviewAggregator.summarize(records, ReviewPeriod.WEEK, now, zone, names)

        assertThat(week.newMerchants.map { it.name to it.count }).containsExactly(
            "新发现面包店" to 2,
            "曾被投喂的店" to 1,
            "路边糖水铺" to 1,
        ).inOrder()
    }

    @Test
    fun missingShopNameFallsBackToSnapshotAndUnidentifiedMealsStillCount() {
        val week = MealReviewAggregator.summarize(
            records = listOf(
                meal("a", "missing", "2026-12-27", null, snapshot = "旧店名"),
                meal("b", "unknown", "2026-12-27", null),
                meal("c", null, "2026-12-27", null),
            ),
            period = ReviewPeriod.WEEK,
            nowEpochMillis = at("2026-12-27", 20),
            zoneId = zone,
            merchantNames = emptyMap(),
        )
        assertThat(week.eatenCount).isEqualTo(3)
        assertThat(week.spentCents).isNull()
        assertThat(week.merchants.map { it.name }).containsExactly("旧店名")
        assertThat(week.newMerchants).isEqualTo(week.merchants)
    }

    @Test
    fun depletedPantryCountUsesDepletedOrUpdatedTimestampAndNeverDoubleCounts() {
        val now = at("2026-12-27", 20, 0) // 本周：12-21..12-27
        val items = listOf(
            // 本周用完（有 depletedAtEpochMillis）
            pantryItem("p1", "贝果", createdDate = "2026-11-20", quantity = 0, depletedDate = "2026-12-22"),
            // 重复 ID，不应重复计数
            pantryItem("p1", "贝果", createdDate = "2026-11-20", quantity = 0, depletedDate = "2026-12-22"),
            // quantity == 0 且 depletedAtEpochMillis == null，退回 updatedAtEpochMillis
            pantryItem("p2", "司康", createdDate = "2026-12-01", quantity = 0, depletedDate = null, updatedDate = "2026-12-24"),
            // 周期前用完，不计入本周，但计入本月
            pantryItem("p3", "吐司", createdDate = "2026-12-01", quantity = 0, depletedDate = "2026-12-10"),
            // 仍未用完，不计入
            pantryItem("p4", "碱水结", createdDate = "2026-12-21", quantity = 2, depletedDate = null, updatedDate = "2026-12-25"),
        )

        val week = MealReviewAggregator.summarize(emptyList(), ReviewPeriod.WEEK, now, zone, emptyMap(), pantry = items)
        val month = MealReviewAggregator.summarize(emptyList(), ReviewPeriod.MONTH, now, zone, emptyMap(), pantry = items)

        assertThat(week.depletedPantryCount).isEqualTo(2)
        assertThat(week.hasData).isTrue()
        assertThat(month.depletedPantryCount).isEqualTo(3)
    }

    @Test
    fun accountingInvariantsHoldAcrossCrossMonthBoundariesAndNeverAddConsumedValueToSpend() {
        val now = at("2026-12-03", 20, 0) // 本周：11-27..12-03；本月：12-01..12-03
        val names = mapOf("m1" to "一食堂烧腊", "m-pantry" to "线上烘焙")

        val records = listOf(
            // 11-29 属于本周，不属于 12 月
            meal(
                id = "r-nov",
                merchantId = "m1",
                isoDate = "2026-11-29",
                priceCents = 1500L,
                mealItems = listOf(MealLine(name = "自吃囤货贝果", consumeId = "c-1", consumeValueCents = 1200L)),
            ),
            // 12-02 属于本周且属于 12 月，价格未知（绝不作 0）
            meal(
                id = "r-dec-unknown",
                merchantId = "m1",
                isoDate = "2026-12-02",
                priceCents = null,
                mealItems = listOf(MealLine(name = "囤货司康", consumeId = "c-2", consumeValueCents = 800L)),
            ),
            // 12-03 实付 2000
            meal(id = "r-dec-paid", merchantId = "m1", isoDate = "2026-12-03", priceCents = 2000L),
        )
        val order = GroupBuyOrder(
            id = "o-1",
            activityId = "a-1",
            items = listOf(GroupBuyOrderItem(name = "全麦贝果", quantity = 4, unitPriceCents = 1250L)),
            totalPaidCents = 5000L,
            totalManuallyOverridden = true,
            shipDateEpochDay = null,
            courier = null,
            origin = null,
            createdAtEpochMillis = at("2026-12-01", 10, 0),
            updatedAtEpochMillis = at("2026-12-01", 10, 0),
        )
        val orderBackedPantry = pantryItem(
            id = "p-from-order",
            name = "全麦贝果",
            createdDate = "2026-12-01",
            paidCents = 5000L,
            sourceOrderId = "o-1",
        )
        val standalonePantry = pantryItem(
            id = "p-standalone",
            name = "冷冻吐司",
            createdDate = "2026-11-28",
            paidCents = 3000L,
            sourceOrderId = null,
        )

        val week = MealReviewAggregator.summarize(
            records = records,
            period = ReviewPeriod.WEEK,
            nowEpochMillis = now,
            zoneId = zone,
            merchantNames = names,
            orders = listOf(order),
            pantry = listOf(orderBackedPantry, standalonePantry),
        )
        val month = MealReviewAggregator.summarize(
            records = records,
            period = ReviewPeriod.MONTH,
            nowEpochMillis = now,
            zoneId = zone,
            merchantNames = names,
            orders = listOf(order),
            pantry = listOf(orderBackedPantry, standalonePantry),
        )

        // 本周：用餐 1500 + 2000 = 3500（未知价不作 0）；采购 5000 + 3000 = 8000（订单入库囤货不重复计）；
        // 库存消耗参考价值 1200 + 800 = 2000，绝不计入 spentCents。
        assertThat(week.mealSpentCents).isEqualTo(3500L)
        assertThat(week.purchaseSpentCents).isEqualTo(8000L)
        assertThat(week.spentCents).isEqualTo(11_500L)
        assertThat(week.consumedValueCents).isEqualTo(2000L)
        assertThat(week.averageCents).isEqualTo(1750L) // 3500 / 2，未知价不参与均价

        // 本月：用餐 2000（11-29 不在 12 月）；采购 5000（11-28 不在 12 月）；总支出 7000；库存消耗 800 不计入支出。
        assertThat(month.mealSpentCents).isEqualTo(2000L)
        assertThat(month.purchaseSpentCents).isEqualTo(5000L)
        assertThat(month.spentCents).isEqualTo(7000L)
        assertThat(month.consumedValueCents).isEqualTo(800L)
        assertThat(month.averageCents).isEqualTo(2000L)
    }

    @Test
    fun factCommentHidesWhenEmptyOrSparseAndStaysFactualWithoutCurrencyWhenPopulated() {
        val now = at("2026-12-27", 20, 0)
        val names = mapOf("m1" to "甜品商家A", "m2" to "新店B")

        val empty = MealReviewAggregator.summarize(emptyList(), ReviewPeriod.WEEK, now, zone, names)
        assertThat(empty.factComment).isNull()

        val sparse = MealReviewAggregator.summarize(
            listOf(meal("r1", "m1", "2026-12-27", 1500)),
            ReviewPeriod.WEEK,
            now,
            zone,
            names,
        )
        assertThat(sparse.factComment).isNull()

        val populated = MealReviewAggregator.summarize(
            records = listOf(
                meal("r1", "m1", "2026-12-22", 1500, items = listOf("双拼")),
                meal("r2", "m1", "2026-12-24", 1600, items = listOf("双拼")),
                meal("r3", "m2", "2026-12-26", 2000, items = listOf("司康")),
            ),
            period = ReviewPeriod.WEEK,
            nowEpochMillis = now,
            zoneId = zone,
            merchantNames = names,
            pantry = listOf(
                pantryItem("p1", "贝果", createdDate = "2026-12-01", quantity = 0, depletedDate = "2026-12-25"),
            ),
        )
        assertThat(populated.factComment).isNotNull()
        assertThat(populated.factComment).contains("甜品商家A")
        assertThat(populated.factComment).contains("2 次")
        assertThat(populated.factComment).contains("1 件囤货")
        assertThat(populated.factComment).doesNotContain("¥")
    }
}
