package com.campuseats.ui.home

import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealHomeSection
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MealTargetWindow
import com.campuseats.storage.orderHomeSections
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderStatus
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

internal object TodayDynamicLayoutPolicy {
    fun sections(
        prefs: MealPlanningPreferences,
        usage: Map<MealHomeSection, Int>,
        campusAvailable: Boolean = false,
    ): List<MealHomeSection> {
        val enabled = prefs.homeSections.filterTo(mutableSetOf()) {
            when (it) {
                MealHomeSection.FLIP_CARDS -> MealPlanningScene.DELIVERY in prefs.enabledScenes ||
                    (campusAvailable && MealPlanningScene.GROUP_BUYS in prefs.enabledScenes)
                else -> MealPlanningScene.GROUP_BUYS in prefs.enabledScenes
            }
        }
        return orderHomeSections(
            enabled, prefs.homeSectionOrder, usage, prefs.smartHomeOrder, prefs.flipCardsPinned,
            priority = listOf(MealHomeSection.FLIP_CARDS),
        )
    }

    // 只认明确归属，不从通知到达时间、备选、关注或取餐状态推断本人餐次。
    fun arranged(
        activities: List<GroupBuyActivity>,
        orders: List<TakeoutOrder>,
        zone: ZoneId,
    ): Set<HomeMeal> = buildSet {
        for (activity in activities) {
            if (activity.activityMode != GroupBuyActivityMode.CAMPUS_GROUP_MEAL ||
                activity.disposition != GroupBuyDisposition.JOINED
            ) continue
            val slot = MealSlot.entries.find { it.name == activity.mealSlot?.name } ?: continue
            val day = HomeGroupSummary.displayMealDate(activity, zone)?.toEpochDay() ?: continue
            add(HomeMeal(day, slot))
        }
        for (order in orders) {
            if (!order.advancesToNextMeal || order.status == TakeoutOrderStatus.CANCELLED ||
                order.cancelledAtEpochMillis != null
            ) continue
            add(HomeMeal(order.mealDateEpochDay ?: continue, order.mealSlot ?: continue))
        }
    }

    fun target(
        current: HomeMeal,
        today: Long,
        prefs: MealPlanningPreferences,
        arranged: Set<HomeMeal>,
        manual: Boolean,
        nowEpochMillis: Long,
        zone: ZoneId,
        startAtCurrent: Boolean = false,
    ): HomeMeal {
        if (manual) return current
        val slots = MealTargetWindow.availableSlots(prefs.usualMealSlots, null)
        val now = Instant.ofEpochMilli(nowEpochMillis).atZone(zone)
        // 决策时间用于选定初始焦点。午夜后仍可继续昨天的夜宵。
        val sameDay = now.toLocalDate().toEpochDay() == today
        val late = sameDay && now.hour < 5 && MealSlot.LATE_NIGHT in slots
        val start = when {
            startAtCurrent -> current
            late -> HomeMeal(today - 1, MealSlot.LATE_NIGHT)
            !sameDay || current.day > today -> current
            else -> {
                val decision = slots.associateWith { slot ->
                    prefs.decisionTimes[slot]?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                }
                val active = slots.firstOrNull { slot ->
                    val end = when (slot) {
                        MealSlot.BREAKFAST -> 10
                        MealSlot.BRUNCH -> 12
                        MealSlot.LUNCH -> 14
                        MealSlot.SNACK -> 17
                        MealSlot.DINNER -> 21
                        MealSlot.LATE_NIGHT -> 24
                    }
                    val next = slots.getOrNull(slots.indexOf(slot) + 1)
                    val nextDecision = next?.let { decision[it] }
                    when {
                        nextDecision != null -> now.toLocalTime() < nextDecision
                        else -> now.hour < end || decision[slot]?.let { now.toLocalTime() <= it } == true
                    }
                }
                if (active == null) HomeMeal(today + 1, slots.first()) else HomeMeal(today, active)
            }
        }
        for (day in start.day until today + MealTargetWindow.WINDOW_DAYS) {
            for (slot in slots) {
                if (day == start.day && slot < start.slot) continue
                val meal = HomeMeal(day, slot)
                if (meal !in arranged) return meal
            }
        }
        return current
    }

    fun overview(activities: List<GroupBuyActivity>, now: Long, urgentBannerVisible: Boolean = false): String {
        if (urgentBannerVisible) return ""
        val closing = activities.count { activity ->
            activity.cutoffAtEpochMillis?.let { it - now in 1L..30 * 60_000L } == true
        }
        val followed = activities.count { it.followed }
        // Counts of orders and available offers already appear in their own sections.
        return when {
            closing > 0 -> "$closing 场即将截单"
            followed > 0 -> "已关注 $followed 场"
            else -> ""
        }
    }
}
