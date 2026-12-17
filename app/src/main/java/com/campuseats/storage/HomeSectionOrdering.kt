package com.campuseats.storage

/** Sorts only enabled home sections; smart ordering uses local interaction counts and never changes switches. */
fun orderHomeSections(
    enabled: Set<MealHomeSection>,
    savedOrder: List<MealHomeSection>,
    usage: Map<MealHomeSection, Int>,
    smart: Boolean,
    flipPinned: Boolean = false,
): List<MealHomeSection> {
    val baseline = (savedOrder + MealHomeSection.entries).distinct().filter { it in enabled }
    if (!smart && !flipPinned) return baseline
    return baseline.sortedWith(
        compareByDescending<MealHomeSection> { flipPinned && it == MealHomeSection.FLIP_CARDS }
            .thenByDescending { if (smart) usage[it] ?: 0 else 0 }
            .thenBy { baseline.indexOf(it) },
    )
}
