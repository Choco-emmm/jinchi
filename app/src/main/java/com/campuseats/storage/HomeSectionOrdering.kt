package com.campuseats.storage

/** Sorts only enabled home sections; smart ordering uses local interaction counts and never changes switches. */
fun orderHomeSections(
    enabled: Set<MealHomeSection>,
    savedOrder: List<MealHomeSection>,
    usage: Map<MealHomeSection, Int>,
    smart: Boolean,
    flipPinned: Boolean = false,
): List<MealHomeSection> = orderHomeSections(enabled, savedOrder, usage, smart, flipPinned, emptyList())

/** 当前行动只调整智能排序，固定顺序与固定翻牌仍由用户控制。 */
internal fun orderHomeSections(
    enabled: Set<MealHomeSection>,
    savedOrder: List<MealHomeSection>,
    usage: Map<MealHomeSection, Int>,
    smart: Boolean,
    flipPinned: Boolean,
    priority: List<MealHomeSection>,
): List<MealHomeSection> {
    val baseline = (savedOrder + MealHomeSection.entries).distinct().filter { it in enabled }
    if (!smart && !flipPinned) return baseline
    val ranks = if (smart) priority.withIndex().associate { it.value to it.index } else emptyMap()
    return baseline.sortedWith(
        compareByDescending<MealHomeSection> { flipPinned && it == MealHomeSection.FLIP_CARDS }
            .thenBy { ranks[it] ?: priority.size }
            .thenByDescending { if (smart) usage[it] ?: 0 else 0 }
            .thenBy { baseline.indexOf(it) },
    )
}
