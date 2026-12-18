package com.campuseats.ui.eat

import com.campuseats.recommend.Recommendation
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.MealAlternative
import com.campuseats.storage.MealSlot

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
