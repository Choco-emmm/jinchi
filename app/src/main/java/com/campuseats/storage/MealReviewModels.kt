package com.campuseats.storage

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 个人复盘周期（B35 / 规格 131）。
 *
 * 周为最近 7 天（含今天），月 / 年为自然月 / 自然年。所有口径都以本机记录的有效时间为准。
 */
enum class ReviewPeriod(val label: String) {
    WEEK("本周"),
    MONTH("本月"),
    YEAR("今年"),
}

/**
 * 一条用餐记录在复盘里的费用归类。
 *
 * - [PAID]：记录了真实实付金额（含明确的零元），计入支出与均价。
 * - [UNKNOWN]：价格缺失，属于本人吃过但不计入支出、也不作零元参与均价。
 * - [GIFTED]：明确标记送给他人的记录，不算本人吃过，也不计入支出与均价。
 */
enum class MealRecordCost { PAID, UNKNOWN, GIFTED }

data class ReviewMerchantStat(
    val merchantId: String?,
    val name: String,
    val count: Int,
)

data class ReviewDishStat(
    val name: String,
    val count: Int,
)

data class ReviewSlotStat(
    val slot: MealSlot?,
    val label: String,
    val count: Int,
)

/**
 * 一个周期内的复盘汇总。
 *
 * 金额类字段在没有对应记录时为 `null`，界面按「— / 暂无」展示，绝不把未知价格记成 0 元。
 * [records] 保留周期内原始记录，方便界面追溯到原记录并进入编辑。
 */
data class ReviewSummary(
    val period: ReviewPeriod,
    val records: List<MealRecord>,
    val eatenCount: Int,
    val spentCents: Long?,
    val pricedCount: Int,
    val unknownCount: Int,
    val giftedCount: Int,
    val averageCents: Long?,
    val merchants: List<ReviewMerchantStat>,
    val dishes: List<ReviewDishStat>,
    val slots: List<ReviewSlotStat>,
    val consumedValueCents: Long? = null,
) {
    val hasData: Boolean get() = records.isNotEmpty() || spentCents != null || consumedValueCents != null
}

/** 纯函数复盘聚合器：不触碰 Room / DataStore，便于 JVM 单测覆盖口径。 */
object MealReviewAggregator {

    fun costKind(record: MealRecord): MealRecordCost = when {
        record.gifted -> MealRecordCost.GIFTED
        record.paidPriceCents == null -> MealRecordCost.UNKNOWN
        else -> MealRecordCost.PAID
    }

    fun summarize(
        records: List<MealRecord>,
        period: ReviewPeriod,
        nowEpochMillis: Long,
        zoneId: ZoneId,
        merchantNames: Map<String, String>,
        orders: List<GroupBuyOrder> = emptyList(),
        pantry: List<PantryItem> = emptyList(),
        direct: List<Purchase> = emptyList(),
    ): ReviewSummary {
        val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
        val periodStart = periodStart(period, today)

        fun includes(time: Long): Boolean =
            Instant.ofEpochMilli(time).atZone(zoneId).toLocalDate() in periodStart..today
        val inPeriod = records.filter { includes(effectiveTime(it)) }
        val purchases = orders.distinctBy { it.id }.filter { includes(it.createdAtEpochMillis) }
            .mapNotNull { order ->
                order.totalPaidCents ?: order.autoTotalCents.takeIf {
                    order.items.isNotEmpty() && order.items.all { line -> line.unitPriceCents > 0 }
                }
            } + pantry.distinctBy { it.id }.filter {
                it.sourceOrderId == null && includes(it.createdAtEpochMillis)
            }.mapNotNull { it.allocatedPaidCents } +
            direct.distinctBy { it.id }.filter { includes(it.boughtAt) }.mapNotNull { it.paid }
        val inventory = inPeriod.flatMap { it.items }.filter { it.consumeId != null }
            .distinctBy { it.consumeId }.mapNotNull { it.consumeValueCents }

        val eaten = inPeriod.filter { costKind(it) != MealRecordCost.GIFTED }
        val priced = eaten.filter { costKind(it) == MealRecordCost.PAID }
        val unknown = eaten.filter { costKind(it) == MealRecordCost.UNKNOWN }
        val gifted = inPeriod.filter { costKind(it) == MealRecordCost.GIFTED }

        val spentCents = priced.sumOf { it.paidPriceCents ?: 0L }
        val averageCents = if (priced.isEmpty()) null else spentCents / priced.size

        val merchants = eaten
            .groupBy { record -> record.merchantId ?: "snapshot:" + record.merchantNameSnapshot.orEmpty() }
            .map { (_, list) ->
                val first = list.first()
                val name = when {
                    first.merchantId != null -> merchantNames[first.merchantId] ?: "未绑定商家"
                    !first.merchantNameSnapshot.isNullOrBlank() -> first.merchantNameSnapshot
                    else -> "未绑定商家"
                }
                ReviewMerchantStat(merchantId = first.merchantId, name = name, count = list.size)
            }
            .sortedWith(compareByDescending<ReviewMerchantStat> { it.count }.thenBy { it.name })

        val dishes = eaten
            .flatMap { it.itemNames }
            .filter { it.isNotBlank() }
            .groupingBy { it.trim() }
            .eachCount()
            .map { (name, count) -> ReviewDishStat(name = name, count = count) }
            .sortedWith(compareByDescending<ReviewDishStat> { it.count }.thenBy { it.name })

        val slots = eaten
            .groupBy { it.mealSlot }
            .map { (slot, list) ->
                ReviewSlotStat(
                    slot = slot,
                    label = slot?.displayName ?: "未记餐段",
                    count = list.size,
                )
            }
            .sortedWith(compareByDescending<ReviewSlotStat> { it.count }.thenBy { it.label })

        return ReviewSummary(
            period = period,
            records = inPeriod,
            eatenCount = eaten.size,
            spentCents = if (priced.isEmpty() && purchases.isEmpty()) null else spentCents + purchases.sum(),
            consumedValueCents = inventory.takeIf { it.isNotEmpty() }?.sum(),
            pricedCount = priced.size,
            unknownCount = unknown.size,
            giftedCount = gifted.size,
            averageCents = averageCents,
            merchants = merchants,
            dishes = dishes,
            slots = slots,
        )
    }

    /** 记录有效时间：优先用餐时间，缺记时退回创建时间（与账本归组口径一致）。 */
    fun effectiveTime(record: MealRecord): Long =
        record.eatenAtEpochMillis ?: record.createdAtEpochMillis

    private fun periodStart(period: ReviewPeriod, today: LocalDate): LocalDate = when (period) {
        ReviewPeriod.WEEK -> today.minusDays(6)
        ReviewPeriod.MONTH -> today.withDayOfMonth(1)
        ReviewPeriod.YEAR -> today.withDayOfYear(1)
    }
}

/**
 * 饮食日历一天的数据：把当天记录按本地日期归集。与群团日历各自独立，互不回写。
 */
data class MealCalendarDay(
    val date: LocalDate,
    val records: List<MealRecord>,
)

/** 把记录按本地日期归集为日历日；无记录的日期不在此列表内，界面自行补齐月历空格。 */
fun List<MealRecord>.groupByMealDay(zoneId: ZoneId, nowEpochMillis: Long): Map<LocalDate, MealCalendarDay> =
    this.groupBy { record ->
        Instant.ofEpochMilli(MealReviewAggregator.effectiveTime(record))
            .atZone(zoneId).toLocalDate()
    }.mapValues { (date, records) ->
        MealCalendarDay(
            date = date,
            records = records.sortedWith(
                compareBy({ it.eatenAtEpochMillis ?: it.createdAtEpochMillis }, { it.id }),
            ),
        )
    }

/** 两个日期是否处在同一自然月，供日历翻页使用。 */
fun LocalDate.isSameMonth(other: LocalDate): Boolean =
    year == other.year && monthValue == other.monthValue
