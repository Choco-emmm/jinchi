package com.campuseats.ui.eat

import com.campuseats.core.Money
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationReason
import com.campuseats.recommend.isPantrySyntheticMerchantId
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.MealAlternative
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 解析一条开团活动加入「本餐备选」时应写入的目标日期与餐段：
 * 校园团餐优先使用活动自身的用餐日与餐段（避免在「今天午餐」视图加入「晚餐」活动后错位为不可订）。
 */
internal fun resolveActivityAlternativeTarget(
    activity: GroupBuyActivity,
    fallbackDay: Long,
    fallbackSlot: MealSlot,
): Pair<Long, MealSlot> {
    if (activity.activityMode != GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
        return fallbackDay to fallbackSlot
    }
    val day = activity.mealDateEpochDay ?: fallbackDay
    val slot = when (activity.mealSlot) {
        CampusMealSlot.BREAKFAST -> MealSlot.BREAKFAST
        CampusMealSlot.LUNCH -> MealSlot.LUNCH
        CampusMealSlot.DINNER -> MealSlot.DINNER
        null -> fallbackSlot
    }
    return day to slot
}

/**
 * 统一的本餐备选对比条目，用于并排与逐行视图共用同一份口径。
 * 无可靠数据时字段保持 null（界面留空，不按 0 展示）。
 */
internal data class MealComparisonEntry(
    val key: String,
    val title: String,
    val sourceLabel: String,
    val priceText: String?,
    val pickupText: String?,
    val cutoffText: String?,
    val lastReviewText: String?,
    val isAvailable: Boolean,
)

/** Selects only saved options that still belong to the live target-meal pool. */
internal fun validMealAlternatives(
    keys: List<Pair<String, String?>>,
    recommendations: List<Recommendation>,
    nowEpochMillis: Long,
): List<Recommendation> {
    val saved = keys.toSet()
    return recommendations.asSequence()
        .filter { (it.profile.merchant.id to it.activityId) in saved }
        .filter { it.profile.merchant.stance != MerchantStance.AVOID }
        .filter { it.session?.cutoff?.let { cutoff -> cutoff > nowEpochMillis } ?: true }
        .distinctBy { it.profile.merchant.id to it.activityId }
        .toList()
}

internal fun mealAlternativeKeysForTarget(
    alternatives: List<MealAlternative>,
    epochDay: Long,
    slot: MealSlot,
): List<Pair<String, String?>> = alternatives.asSequence()
    .filter { it.day == epochDay && it.slot == slot }
    .map { it.merchantId to it.activityId }
    .distinct()
    .toList()

internal fun buildMealComparisonEntries(
    alternatives: List<Recommendation>,
    dishAlternatives: List<DishAlternative>,
    unavailableKeys: List<Pair<String, String?>>,
    merchantNames: Map<String, String>,
    pickupLocations: Map<String, String>,
    zone: ZoneId,
): List<MealComparisonEntry> {
    val stamp = DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(zone)
    val result = mutableListOf<MealComparisonEntry>()

    alternatives.forEach { item ->
        val pantry = item.pantryItem
        if (pantry != null) {
            result += MealComparisonEntry(
                key = "pantry:${pantry.id}",
                title = pantry.itemName,
                sourceLabel = "囤货现货",
                priceText = pantry.referencePriceCents?.takeIf { it > 0L }?.let(Money::formatYuan),
                pickupText = "${pantry.storageType.displayName} · 现货 ${pantry.quantity}${pantry.unit}",
                cutoffText = null,
                lastReviewText = null,
                isAvailable = true,
            )
        } else {
            val merchant = item.profile.merchant
            val sourceLabel = when (merchant.supplyMode) {
                SupplyMode.CAMPUS_GROUP_MEAL -> "校园团餐"
                SupplyMode.ONLINE_BAKERY -> "线上团购"
                SupplyMode.RETAIL_BRAND -> "零售品牌"
                SupplyMode.DELIVERY -> "外卖"
                SupplyMode.ON_SITE -> if (merchant.venueKind == OnSiteKind.CANTEEN) "食堂" else "到店"
            }
            val pickupLocation = item.activityId?.let(pickupLocations::get)?.takeIf { it.isNotBlank() }
            val pickupText = when {
                pickupLocation != null -> pickupLocation
                merchant.supplyMode == SupplyMode.DELIVERY -> "配送"
                merchant.supplyMode == SupplyMode.ON_SITE -> listOfNotNull(
                    merchant.canteen?.takeIf { it.isNotBlank() },
                    merchant.floor?.takeIf { it.isNotBlank() },
                    merchant.stall?.takeIf { it.isNotBlank() },
                ).distinct().joinToString(" · ").ifBlank { "到店" }
                else -> null
            }
            val cutoffText = item.session?.cutoff?.let { stamp.format(Instant.ofEpochMilli(it)) }
            result += MealComparisonEntry(
                key = "${merchant.id}:${item.activityId}",
                title = item.merchantName,
                sourceLabel = sourceLabel,
                priceText = item.referencePriceCents?.takeIf { it > 0L }?.let(Money::formatYuan),
                pickupText = pickupText,
                cutoffText = cutoffText,
                lastReviewText = extractLastReviewText(item),
                isAvailable = item.activityId == null || item.session != null,
            )
        }
    }

    dishAlternatives.forEach { dish ->
        val location = listOfNotNull(
            dish.canteen?.takeIf { it.isNotBlank() },
            dish.floor?.takeIf { it.isNotBlank() },
            dish.stall?.takeIf { it.isNotBlank() },
        ).distinct().joinToString(" · ").ifBlank {
            dish.merchantName?.takeIf { it.isNotBlank() }
        }
        result += MealComparisonEntry(
            key = "dish:${dish.identity}",
            title = dish.dishName,
            sourceLabel = "食堂档口",
            priceText = dish.referencePriceCents?.takeIf { it > 0L }?.let(Money::formatYuan),
            pickupText = location,
            cutoffText = null,
            lastReviewText = null,
            isAvailable = true,
        )
    }

    unavailableKeys.forEach { key ->
        val pantry = isPantrySyntheticMerchantId(key.first)
        result += MealComparisonEntry(
            key = "stale:${key.first}:${key.second}",
            title = merchantNames[key.first] ?: if (pantry) "囤货条目" else "原商家",
            sourceLabel = if (pantry) "囤货现货" else "已失效",
            priceText = null,
            pickupText = null,
            cutoffText = if (pantry) "已吃完或无现货" else "已截单或不可订",
            lastReviewText = null,
            isAvailable = false,
        )
    }

    return result
}

internal fun extractLastReviewText(item: Recommendation): String? {
    val bad = item.reasons.filterIsInstance<RecommendationReason.RecentBad>().firstOrNull()
    if (bad != null && bad.count > 0) return "近 14 天 ${bad.count} 次踩雷"
    val good = item.reasons.filterIsInstance<RecommendationReason.RecentGood>().firstOrNull()
    if (good != null && good.count > 0) return "近 14 天 ${good.count} 次好评"
    if (item.recentGoodCount > 0) return "近 14 天 ${item.recentGoodCount} 次好评"
    return item.profile.merchant.personalReview?.trim()?.takeIf { it.isNotEmpty() }
}
