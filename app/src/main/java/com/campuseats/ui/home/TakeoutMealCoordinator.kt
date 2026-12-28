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
): ResolvedMealTarget? = confirmTakeoutMealForSlot(
    container = container,
    orderId = orderId,
    current = current,
    slots = slots,
    today = today,
    epochDay = requireNotNull(current.epochDay),
    slot = requireNotNull(current.slot),
)

/**
 * 把外卖订单明确绑定到用户选择的 (epochDay, slot)，只有该餐次正好是当前翻牌目标时
 * 才推进默认翻牌；绑定到明天早餐等其它餐次时绝不改写当前目标。
 */
internal suspend fun confirmTakeoutMealForSlot(
    container: AppContainer,
    orderId: String,
    current: StoredMealTarget,
    slots: Set<MealSlot>,
    today: Long,
    epochDay: Long,
    slot: MealSlot,
): ResolvedMealTarget? {
    val updated = container.takeoutOrderRepository.confirmOwnMeal(orderId, epochDay, slot)
    if (updated?.advancesToNextMeal != true) return null
    val next = advanceMealTargetForConfirmedSlot(current, slots, today, epochDay, slot) ?: return null
    container.preferencesRepository.setMealTarget(next.epochDay, next.slot)
    return next
}

/** 仅当确认的餐次等于当前翻牌目标时才推进；不匹配时返回 null，由宿主保持当前目标不动。 */
internal fun advanceMealTargetForConfirmedSlot(
    current: StoredMealTarget,
    slots: Set<MealSlot>,
    today: Long,
    epochDay: Long,
    slot: MealSlot,
): ResolvedMealTarget? {
    if (current.epochDay != epochDay || current.slot != slot) return null
    return MealTargetAdvancer.advance(current, slots, today)
}