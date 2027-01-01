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
    val knownLineTotalCents: Long? = null,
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

/** 计入已记支出的非用餐采购来源类型，供复盘页透明拆分对账。 */
enum class ReviewPurchaseKind(val label: String) {
    GROUP_BUY_ORDER("跟团订单"),
    PANTRY_IMPORT("囤货入库"),
    DIRECT_PURCHASE("自主采购"),
}

/** 单笔计入周期支出的采购明细（跟团订单 / 直接入库囤货 / 自主采购）。 */
data class ReviewPurchaseEntry(
    val id: String,
    val kind: ReviewPurchaseKind,
    val title: String,
    val detail: String? = null,
    val timeEpochMillis: Long,
    val amountCents: Long,
    val activityId: String? = null,
    val pantryItemId: String? = null,
)

/**
 * 一个周期内的复盘汇总。
 *
 * 金额类字段在没有对应记录时为 `null`，界面按「— / 暂无」展示，绝不把未知价格记成 0 元。
 * [records] 保留周期内原始用餐记录，[purchaseEntries] 保留同期计入总支出的跟团/囤货/采购明细，
 * 避免总额与下方原始记录列表对不上账。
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
    val mealSpentCents: Long? = null,
    val purchaseSpentCents: Long? = null,
    val purchaseEntries: List<ReviewPurchaseEntry> = emptyList(),
    val periodLabel: String = "",
    val newMerchants: List<ReviewMerchantStat> = emptyList(),
    val depletedPantryCount: Int = 0,
    val factComment: String? = null,
) {
    val hasData: Boolean
        get() = records.isNotEmpty() || spentCents != null || consumedValueCents != null || depletedPantryCount > 0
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
        val orderEntries = orders.distinctBy { it.id }
            .filter { includes(it.createdAtEpochMillis) }
            .mapNotNull { order ->
                val amount = order.totalPaidCents ?: order.autoTotalCents.takeIf {
                    order.items.isNotEmpty() && order.items.all { line -> line.unitPriceCents > 0 }
                } ?: return@mapNotNull null
                val title = order.items.map { it.name.trim() }.filter { it.isNotEmpty() }
                    .joinToString("、")
                    .ifBlank { "跟团订单" }
                ReviewPurchaseEntry(
                    id = "order:${order.id}",
                    kind = ReviewPurchaseKind.GROUP_BUY_ORDER,
                    title = title,
                    detail = "${order.itemCount} 件",
                    timeEpochMillis = order.createdAtEpochMillis,
                    amountCents = amount,
                    activityId = order.activityId,
                )
            }
        val pantryEntries = pantry.distinctBy { it.id }
            .filter { it.sourceOrderId == null && includes(it.createdAtEpochMillis) }
            .mapNotNull { item ->
                val paid = item.allocatedPaidCents ?: return@mapNotNull null
                val count = (item.purchasedQuantity ?: item.initialStockQuantity ?: item.quantity).coerceAtLeast(1)
                val source = item.merchantId?.let { merchantNames[it] }
                    ?: item.sourceLabel?.takeIf(String::isNotBlank)
                val detail = buildString {
                    append("$count ${item.unit}")
                    source?.let { append(" · $it") }
                    if (item.isDepleted) append(" · 已用完")
                }
                ReviewPurchaseEntry(
                    id = "pantry:${item.id}",
                    kind = ReviewPurchaseKind.PANTRY_IMPORT,
                    title = item.itemName,
                    detail = detail,
                    timeEpochMillis = item.createdAtEpochMillis,
                    amountCents = paid,
                    pantryItemId = item.id,
                )
            }
        val directEntries = direct.distinctBy { it.id }
            .filter { includes(it.boughtAt) }
            .mapNotNull { order ->
                val paid = order.paid ?: return@mapNotNull null
                val title = order.lines.map { it.name.trim() }.filter { it.isNotEmpty() }
                    .joinToString("、")
                    .ifBlank { order.source.ifBlank { "自主采购" } }
                ReviewPurchaseEntry(
                    id = "direct:${order.id}",
                    kind = ReviewPurchaseKind.DIRECT_PURCHASE,
                    title = title,
                    detail = order.source.takeIf(String::isNotBlank),
                    timeEpochMillis = order.boughtAt,
                    amountCents = paid,
                )
            }
        val purchaseEntries = (orderEntries + pantryEntries + directEntries)
            .sortedByDescending { it.timeEpochMillis }
        val purchaseSpentCents = if (purchaseEntries.isEmpty()) null else purchaseEntries.sumOf { it.amountCents }
        val inventory = inPeriod.flatMap { it.items }.filter { it.consumeId != null }
            .distinctBy { it.consumeId }.mapNotNull { it.consumeValueCents }

        val eaten = inPeriod.filter { costKind(it) != MealRecordCost.GIFTED }
        val priced = eaten.filter { costKind(it) == MealRecordCost.PAID }
        val unknown = eaten.filter { costKind(it) == MealRecordCost.UNKNOWN }
        val gifted = inPeriod.filter { costKind(it) == MealRecordCost.GIFTED }

        val mealSpentCents = if (priced.isEmpty()) null else priced.sumOf { it.paidPriceCents ?: 0L }
        val averageCents = if (priced.isEmpty()) null else (mealSpentCents ?: 0L) / priced.size

        val merchants = eaten.flatMap { it.merchantVisits() }
            .groupBy(::merchantIdentityKey)
            .mapNotNull { (_, list) ->
                val id = list.first().merchantId
                val name = id?.let { merchantNames[it] }?.takeIf { it.isNotBlank() }
                    ?: list.firstNotNullOfOrNull { it.merchantNameSnapshot?.trim()?.takeIf(String::isNotEmpty) }
                    ?: return@mapNotNull null
                ReviewMerchantStat(merchantId = id, name = name, count = list.size,
                    knownLineTotalCents = list.flatMap { it.items }.mapNotNull { it.paidPriceCents }
                        .takeIf { it.isNotEmpty() }?.sum())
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

        val totalSpentCents = if (mealSpentCents == null && purchaseSpentCents == null) {
            null
        } else {
            (mealSpentCents ?: 0L) + (purchaseSpentCents ?: 0L)
        }

        val priorMerchantKeys = records
            .asSequence()
            .filter { costKind(it) != MealRecordCost.GIFTED }
            .filter { Instant.ofEpochMilli(effectiveTime(it)).atZone(zoneId).toLocalDate() < periodStart }
            .flatMap { it.merchantVisits().asSequence() }
            .mapNotNull(::merchantIdentityKey)
            .toSet()

        val newMerchants = merchants.filter { merchant ->
            val key = merchant.merchantId?.let { "id:$it" } ?: "snapshot:${merchant.name}"
            key !in priorMerchantKeys
        }

        val depletedPantryCount = pantry
            .distinctBy { it.id }
            .count { item ->
                item.isDepleted && includes(item.depletedAtEpochMillis ?: item.updatedAtEpochMillis)
            }

        val periodLabel = formatPeriodLabel(period, periodStart, today)
        val factComment = buildFactComment(
            period = period,
            eatenCount = eaten.size,
            merchants = merchants,
            dishes = dishes,
            newMerchants = newMerchants,
            depletedPantryCount = depletedPantryCount,
        )

        return ReviewSummary(
            period = period,
            records = inPeriod,
            eatenCount = eaten.size,
            spentCents = totalSpentCents,
            consumedValueCents = inventory.takeIf { it.isNotEmpty() }?.sum(),
            pricedCount = priced.size,
            unknownCount = unknown.size,
            giftedCount = gifted.size,
            averageCents = averageCents,
            merchants = merchants,
            dishes = dishes,
            slots = slots,
            mealSpentCents = mealSpentCents,
            purchaseSpentCents = purchaseSpentCents,
            purchaseEntries = purchaseEntries,
            periodLabel = periodLabel,
            newMerchants = newMerchants,
            depletedPantryCount = depletedPantryCount,
            factComment = factComment,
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

    private fun merchantIdentityKey(record: MealRecord): String? = when {
        record.merchantId != null -> "id:${record.merchantId}"
        !record.merchantNameSnapshot.isNullOrBlank() -> "snapshot:${record.merchantNameSnapshot.trim()}"
        else -> null
    }

    private fun formatPeriodLabel(period: ReviewPeriod, periodStart: LocalDate, today: LocalDate): String =
        when (period) {
            ReviewPeriod.WEEK ->
                "本周 · ${periodStart.monthValue}月${periodStart.dayOfMonth}日–${today.monthValue}月${today.dayOfMonth}日"
            ReviewPeriod.MONTH ->
                "本月 · ${today.year}年${today.monthValue}月"
            ReviewPeriod.YEAR ->
                "今年 · ${today.year}年"
        }

    private fun buildFactComment(
        period: ReviewPeriod,
        eatenCount: Int,
        merchants: List<ReviewMerchantStat>,
        dishes: List<ReviewDishStat>,
        newMerchants: List<ReviewMerchantStat>,
        depletedPantryCount: Int,
    ): String? {
        if (eatenCount < 2 && depletedPantryCount < 2) return null
        val facts = buildList {
            val topMerchant = merchants.firstOrNull { it.count >= 2 }
            val topDish = dishes.firstOrNull { it.count >= 2 }
            when {
                topMerchant != null -> add("最常吃「${topMerchant.name}」（${topMerchant.count} 次）")
                topDish != null -> add("「${topDish.name}」吃了 ${topDish.count} 次")
                eatenCount > 0 -> add("已记 $eatenCount 餐")
            }
            if (newMerchants.isNotEmpty()) add("新尝了 ${newMerchants.size} 家店")
            if (depletedPantryCount > 0) add("清空了 $depletedPantryCount 件囤货")
        }
        return period.label + facts.joinToString("，") + "。"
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
