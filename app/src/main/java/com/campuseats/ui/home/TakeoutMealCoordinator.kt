package com.campuseats.ui.home

import com.campuseats.core.AppContainer
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MealTargetAdvancer
import com.campuseats.storage.ResolvedMealTarget
import com.campuseats.storage.StoredMealTarget

internal suspend fun confirmTakeoutMeal(
    container: AppContainer,
    orderId: String,
    current: StoredMealTarget,
    slots: Set<MealSlot>,
    today: Long,
): ResolvedMealTarget? {
    val updated = container.takeoutOrderRepository.confirmOwnMeal(
        orderId, requireNotNull(current.epochDay), requireNotNull(current.slot),
    )
    if (updated?.advancesToNextMeal != true) return null
    val next = MealTargetAdvancer.advance(current, slots, today)
    container.preferencesRepository.setMealTarget(next.epochDay, next.slot)
    return next
}
