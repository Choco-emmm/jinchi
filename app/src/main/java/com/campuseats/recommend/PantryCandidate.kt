package com.campuseats.recommend

import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PRIVATE_SOURCE_FALLBACK
import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryItem
import com.campuseats.storage.SupplyMode

/** 囤货现货候选使用的稳定合成 ID 前缀；条目 ID 本身不变，便于备选与回看识别。 */
const val PANTRY_MERCHANT_ID_PREFIX = "pantry:"

fun pantrySyntheticMerchantId(itemId: String): String = "$PANTRY_MERCHANT_ID_PREFIX$itemId"

fun isPantrySyntheticMerchantId(merchantId: String): Boolean =
    merchantId.startsWith(PANTRY_MERCHANT_ID_PREFIX)

fun pantryItemIdFromSynthetic(merchantId: String): String? =
    merchantId.takeIf(::isPantrySyntheticMerchantId)?.removePrefix(PANTRY_MERCHANT_ID_PREFIX)

fun pantrySourceName(item: PantryItem, merchantNames: Map<String, String>): String =
    item.merchantId?.let(merchantNames::get)?.takeIf { it.isNotBlank() }
        ?: item.sourceLabel?.takeIf { it.isNotBlank() }
        ?: PRIVATE_SOURCE_FALLBACK

/**
 * 把囤货条目映射成推荐层可复用的合成商家画像：只用于翻牌 / AI 卡片展示与排序，
 * 不会写入商家库，也不会进入商家详情。
 */
fun pantrySyntheticProfile(item: PantryItem, sourceMerchantName: String?): MerchantProfile =
    MerchantProfile(
        merchant = Merchant(
            id = pantrySyntheticMerchantId(item.id),
            name = item.itemName,
            aliases = listOfNotNull(sourceMerchantName?.takeIf { it.isNotBlank() }),
            supplyMode = SupplyMode.RETAIL_BRAND,
            stance = MerchantStance.NEUTRAL,
            noteUrl = null,
            notes = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = item.createdAtEpochMillis,
            updatedAtEpochMillis = item.updatedAtEpochMillis,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )

fun pantryReasons(
    item: PantryItem,
    todayEpochDay: Int,
    sourceName: String,
    includeFreshnessAlways: Boolean = false,
): List<RecommendationReason> = buildList {
    val freshness = item.freshness(todayEpochDay)
    val days = item.daysUntilExpiry(todayEpochDay)
    add(RecommendationReason.PantryStock(item.quantity, item.unit))
    add(RecommendationReason.PantrySource(sourceName))
    if (freshness == PantryFreshness.EXPIRED || freshness == PantryFreshness.EXPIRING || includeFreshnessAlways) {
        add(RecommendationReason.PantryExpiry(freshness, days))
    }
    add(RecommendationReason.PantryStorage(item.storageType.displayName))
}

/** 临期 / 过期优先往前排；普通现货仍保留被翻到的机会。 */
fun pantryScore(item: PantryItem, todayEpochDay: Int): Double {
    val freshness = item.freshness(todayEpochDay)
    val days = item.daysUntilExpiry(todayEpochDay) ?: 0
    return when (freshness) {
        PantryFreshness.EXPIRED -> 96.0 + (-days).coerceAtMost(10) * 0.2
        PantryFreshness.EXPIRING -> 90.0 - days.coerceIn(0, 7) * 0.8
        PantryFreshness.FRESH -> 62.0
        PantryFreshness.NO_EXPIRY -> 54.0
    }
}

fun pantryRecommendation(
    item: PantryItem,
    todayEpochDay: Int,
    sourceName: String,
): Recommendation = Recommendation(
    profile = pantrySyntheticProfile(item, sourceName),
    score = pantryScore(item, todayEpochDay),
    reasons = pantryReasons(item, todayEpochDay, sourceName),
    lastEatenAtEpochMillis = null,
    referencePriceCents = item.referencePriceCents,
    recentGoodCount = 0,
    urgentCutoffAtEpochMillis = null,
    pantryItem = item,
)

fun pantryRecalledCandidate(
    item: PantryItem,
    todayEpochDay: Int,
    sourceName: String,
    budgetVerdict: BudgetVerdict,
): RecalledCandidate = RecalledCandidate(
    profile = pantrySyntheticProfile(item, sourceName),
    bucket = CandidateBucket.PANTRY,
    urgentCutoffAtEpochMillis = null,
    lastEatenAtEpochMillis = null,
    daysSinceLastEaten = null,
    recentGoodCount = 0,
    recentBadCount = 0,
    slotHits = 0,
    referencePriceCents = item.referencePriceCents,
    likedItems = emptyList(),
    dislikedItems = emptyList(),
    oneShotMatched = false,
    pantryItem = item,
    budgetVerdict = budgetVerdict,
    pantryReason = pantryReasons(item, todayEpochDay, sourceName, includeFreshnessAlways = true)
        .joinToString("；") { it.describe() },
)

fun pantryRecommendedMerchant(
    item: PantryItem,
    todayEpochDay: Int,
    sourceName: String,
    slot: RecommendSlot = RecommendSlot.FIT,
    reason: String = pantryReasons(item, todayEpochDay, sourceName).joinToString("；") { it.describe() },
    modelReason: Boolean = false,
    budgetVerdict: BudgetVerdict = BudgetVerdict.NO_BUDGET,
): RecommendedMerchant = RecommendedMerchant(
    profile = pantrySyntheticProfile(item, sourceName),
    slot = slot,
    badge = SlotContract.badge(slot, CandidateBucket.PANTRY, isCampus = false),
    reason = reason,
    bucket = CandidateBucket.PANTRY,
    budgetVerdict = budgetVerdict,
    modelReason = modelReason,
    pantryItem = item,
)