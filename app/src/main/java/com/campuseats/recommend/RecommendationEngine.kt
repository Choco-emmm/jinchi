package com.campuseats.recommend

import com.campuseats.core.Money
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MealSentiment
import com.campuseats.storage.RecommendationPoolPolicy
import com.campuseats.storage.orderedTimedThenUntimed
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryItem
import com.campuseats.storage.isEligibleForDailyPool

data class RecommendationFilters(
    val groupId: String? = null,
    val stance: MerchantStance? = null,
    /** 到店场所子类型过滤；null 表示不按子类型区分（含「只看食堂」）。 */
    val venueKind: OnSiteKind? = null,
    /** 本餐限定的食堂 ID 集合（场所 ID 或旧版食堂商家 ID）；空集合表示不限定食堂。 */
    val canteenPlaceIds: Set<String> = emptySet(),
)

sealed interface RecommendationReason {
    data class LastEaten(val daysAgo: Long) : RecommendationReason
    data class RecentGood(val count: Int) : RecommendationReason
    data class RecentBad(val count: Int) : RecommendationReason
    data class ReferencePrice(val cents: Long) : RecommendationReason
    data class GroupMealClosing(val minutesLeft: Long) : RecommendationReason
    data class SameMealSlotHistory(val slot: MealSlot, val count: Int) : RecommendationReason
    data object NeverEaten : RecommendationReason
    data object Favorite : RecommendationReason
    data object NewToExplore : RecommendationReason
    data class PantryStock(val quantity: Int, val unit: String) : RecommendationReason
    data class PantryStorage(val storageLabel: String) : RecommendationReason
    data class PantrySource(val sourceName: String) : RecommendationReason
    data class PantryExpiry(val freshness: PantryFreshness, val daysUntilExpiry: Int?) : RecommendationReason

    fun describe(): String = when (this) {
        is LastEaten -> if (daysAgo <= 0L) "今天已经吃过" else "上次吃过：$daysAgo 天前"
        is RecentGood -> "近 14 天收到 $count 次好评"
        is RecentBad -> "近 14 天有 $count 次踩雷"
        is ReferencePrice -> "上次参考价 ${Money.formatYuan(cents)}"
        is GroupMealClosing -> if (minutesLeft <= 0L) "校园团餐正在截单" else "校园团餐 ${minutesLeft} 分钟后截单"
        is SameMealSlotHistory -> "你记录过 ${count} 次${slot.displayName}用餐"
        NeverEaten -> "还没打过卡，正好试试"
        Favorite -> "你的收藏商家"
        NewToExplore -> "待探商家，换换口味"
        is PantryStock -> "家里现有 $quantity$unit 现货"
        is PantryStorage -> "存放：$storageLabel"
        is PantrySource -> "来源：$sourceName"
        is PantryExpiry -> when (freshness) {
            PantryFreshness.EXPIRED -> daysUntilExpiry?.let { "已过期 ${-it} 天，尽快处理" } ?: "已过期，尽快处理"
            PantryFreshness.EXPIRING -> when (daysUntilExpiry) {
                0 -> "今天到期，优先消耗"
                null -> "临期，优先消耗"
                else -> "临期，还有 $daysUntilExpiry 天到期"
            }
            PantryFreshness.FRESH -> daysUntilExpiry?.let { "$it 天后到期" } ?: "保质期内"
            PantryFreshness.NO_EXPIRY -> "无到期日，按需吃掉"
        }
    }
}

data class Recommendation(
    val profile: MerchantProfile,
    val score: Double,
    val reasons: List<RecommendationReason>,
    val lastEatenAtEpochMillis: Long?,
    val referencePriceCents: Long?,
    val recentGoodCount: Int,
    val urgentCutoffAtEpochMillis: Long?,
    /** 严格小于 72 小时内吃过：降权排序靠后但仍可翻到；≥72 小时不标记。 */
    val recentlyEatenWithinWindow: Boolean = false,
    val session: BookableMealActivity? = null,
    /** 非空表示这张牌是囤货现货候选；profile 仅为合成展示画像，不指向商家库。 */
    val pantryItem: PantryItem? = null,
    /** 归属食堂分层标识（食堂场所 ID 或旧版食堂商家 ID），用于翻牌分层均衡权重。 */
    val canteenGroupId: String? = null,
) {
    val activityId: String? get() = session?.activityId
    val merchantName: String get() = pantryItem?.itemName ?: profile.merchant.name
    val reasonTexts: List<String> get() = if (pantryItem != null) reasons.map { it.describe() } else reasons.map { it.describe() }
}

/** 72 小时避腻策略：每日推荐流硬排除跨渠道刚吃过的商家；首页翻牌 / 手动 AI 降权保留。 */
enum class AntiRepeatMode {
    /** 72h 内吃过（非今日开团校园团餐）直接排除，跨渠道避腻。 */
    HARD_EXCLUDE,

    /** 72h 内吃过降权排后，候选稀疏时仍有机会翻到；≥72h 不降权。 */
    DOWNGRAGE,
}

class RecommendationEngine(
    private val recentWindowDays: Long = 14,
    private val antiRepeatHours: Long = 72,
    private val urgentBoost: Double = 50.0,
) {
    companion object {
        const val MILLIS_PER_HOUR = 3_600_000L
        const val MILLIS_PER_DAY = 24 * MILLIS_PER_HOUR
        private const val RECENT_EATEN_PENALTY = 30.0
    }

    fun rank(
        candidates: List<MerchantProfile>,
        recordsByMerchant: Map<String, List<MealRecord>>,
        urgentCutoffs: Map<String, Long>,
        filters: RecommendationFilters,
        nowEpochMillis: Long,
        todayEpochDay: Int,
        antiRepeatMode: AntiRepeatMode = AntiRepeatMode.HARD_EXCLUDE,
        policy: RecommendationPoolPolicy = RecommendationPoolPolicy.DEFAULT,
        bookableMeals: List<BookableMealActivity> = emptyList(),
        targetSlot: MealSlot? = null,
        canteenGroupByMerchant: Map<String, String> = emptyMap(),
    ): List<Recommendation> {
        val recentFrom = nowEpochMillis - recentWindowDays * MILLIS_PER_DAY
        val bookableByMerchant = bookableMeals.groupBy { it.merchantId }

        return candidates.asSequence()
            .filter { it.merchant.deletedAtEpochMillis == null && !it.merchant.isArchived }
            .filter { it.merchant.isEligibleForDailyPool(todayEpochDay) }
            .filter {
                RecommendationPoolAdmission.admits(
                    merchant = it.merchant,
                    activities = bookableByMerchant[it.merchant.id].orEmpty(),
                    todayEpochDay = todayEpochDay,
                    policy = policy,
                )
            }
            .filter { filters.stance == null || it.merchant.stance == filters.stance }
            .filter { filters.stance != null || it.merchant.stance != MerchantStance.AVOID }
            .filter { filters.venueKind == null || it.merchant.venueKind == filters.venueKind }
            .filter {
                filters.canteenPlaceIds.isEmpty() ||
                    canteenGroupByMerchant[it.merchant.id] in filters.canteenPlaceIds
            }
            .filter { filters.groupId == null || it.groups.any { group -> group.id == filters.groupId } }
            .mapNotNull { profile ->
                val records = recordsByMerchant[profile.merchant.id].orEmpty()
                val lastEatenAt = timedRecords(records).mapNotNull { it.eatenAtEpochMillis }.maxOrNull()
                val cutOff = urgentCutoffs[profile.merchant.id]
                // 不记时间的补录记录不触发避腻；严格小于 72 小时才算近期吃过。
                val ageMillis = lastEatenAt?.let { nowEpochMillis - it }
                val recentlyEaten = ageMillis != null && ageMillis < antiRepeatHours * MILLIS_PER_HOUR
                val downgraded = recentlyEaten && cutOff == null
                when (antiRepeatMode) {
                    AntiRepeatMode.HARD_EXCLUDE -> if (downgraded) return@mapNotNull null
                    AntiRepeatMode.DOWNGRAGE -> Unit
                }
                build(
                    profile = profile,
                    records = records,
                    recentFrom = recentFrom,
                    urgentCutoff = cutOff,
                    lastEatenAt = lastEatenAt,
                    now = nowEpochMillis,
                    recentlyEatenWithinWindow = downgraded,
                    targetSlot = targetSlot,
                    canteenGroupId = canteenGroupByMerchant[profile.merchant.id],
                )
            }
            .sortedWith(
                compareByDescending<Recommendation> { it.score }
                    .thenBy { it.profile.merchant.name }
            )
            .toList()
    }

    private fun timedRecords(records: List<MealRecord>): List<MealRecord> =
        records.filter { it.eatenAtEpochMillis != null }

    /** 带时间的按用餐时间倒序在前；不记时间的按录入时间倒序补在后。 */
    private fun orderedRecords(records: List<MealRecord>): List<MealRecord> =
        records.orderedTimedThenUntimed()

    private fun build(
        profile: MerchantProfile,
        records: List<MealRecord>,
        recentFrom: Long,
        urgentCutoff: Long?,
        lastEatenAt: Long?,
        now: Long,
        recentlyEatenWithinWindow: Boolean,
        targetSlot: MealSlot?,
        canteenGroupId: String? = null,
    ): Recommendation {
        // 14 天近期权重只统计带时间的记录；不记时间的补录记录跳过时间窗口计算。
        val recentGood = records.count {
            it.sentiment == MealSentiment.GOOD && it.eatenAtEpochMillis != null && it.eatenAtEpochMillis!! >= recentFrom
        }
        val recentBad = records.count {
            it.sentiment == MealSentiment.BAD && it.eatenAtEpochMillis != null && it.eatenAtEpochMillis!! >= recentFrom
        }
        // 参考价优先取带时间的最新记录；没有带时间记录时，取最近录入的补录记录。
        val referencePrice = orderedRecords(records)
            .firstOrNull { it.paidPriceCents != null }
            ?.paidPriceCents

        var score = 0.0
        val reasons = mutableListOf<RecommendationReason>()

        when (profile.merchant.stance) {
            MerchantStance.FAVORITE -> {
                score += 30.0
                reasons += RecommendationReason.Favorite
            }
            MerchantStance.TO_EXPLORE -> {
                score += 12.0
                reasons += RecommendationReason.NewToExplore
            }
            // 「一般」与「待探」正常参与推荐，不额外加权或扣分。
            MerchantStance.NEUTRAL -> Unit
            MerchantStance.AVOID -> Unit
        }

        score += minOf(recentGood * 10.0, 25.0)
        score -= minOf(recentBad * 12.0, 25.0)
        if (recentGood > 0) reasons += RecommendationReason.RecentGood(recentGood)
        if (recentBad > 0) reasons += RecommendationReason.RecentBad(recentBad)

        if (lastEatenAt == null) {
            if (records.isEmpty()) {
                score += 8.0
                reasons += RecommendationReason.NeverEaten
            }
        } else {
            val daysAgo = ((now - lastEatenAt).coerceAtLeast(0L)) / MILLIS_PER_DAY
            score += minOf(daysAgo * 2.0, 10.0)
            reasons += RecommendationReason.LastEaten(daysAgo)
        }

        referencePrice?.let { reasons += RecommendationReason.ReferencePrice(it) }

        val slotHistoryCount = targetSlot?.let { slot ->
            records.count { it.mealSlot == slot && !it.excludeFromTasteProfile }
        } ?: 0
        if (slotHistoryCount > 0) {
            score += slotHistoryCount * 3.0
            reasons += RecommendationReason.SameMealSlotHistory(targetSlot!!, slotHistoryCount)
        }

        if (urgentCutoff != null) {
            score += urgentBoost
            val minutesLeft = ((urgentCutoff - now) / 60_000L).coerceAtLeast(0L)
            reasons += RecommendationReason.GroupMealClosing(minutesLeft)
        }

        // 72 小时内吃过：降权排后，但候选过少时仍保留可翻。
        if (recentlyEatenWithinWindow) score -= RECENT_EATEN_PENALTY

        // 同日翻牌顺序的确定性抖动：同一商家在同一天内排序稳定，跨天轮换。
        score += deterministicJitter(profile.merchant.id, now)

        return Recommendation(
            profile = profile,
            score = score,
            reasons = reasons,
            lastEatenAtEpochMillis = lastEatenAt,
            referencePriceCents = referencePrice,
            recentGoodCount = recentGood,
            urgentCutoffAtEpochMillis = urgentCutoff,
            recentlyEatenWithinWindow = recentlyEatenWithinWindow,
            canteenGroupId = canteenGroupId,
        )
    }

    private fun deterministicJitter(merchantId: String, now: Long): Double {
        val day = now / MILLIS_PER_DAY
        val hash = (merchantId.hashCode().toLong() * 31 + day)
        val bucket = Math.floorMod(hash, 5L)
        return bucket * 0.4
    }
}
