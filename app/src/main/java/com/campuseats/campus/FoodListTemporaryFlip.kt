package com.campuseats.campus

import kotlin.random.Random

/** Immutable session. Only the caller's current list can supply cards. */
class FoodListTemporaryFlip<T : Any> private constructor(
    private val cards: List<T>,
    private val index: Int,
    val tentativePick: T?,
) {
    val current: T? get() = cards.getOrNull(index)
    val canFlip: Boolean get() = cards.size > 1

    fun flip(): FoodListTemporaryFlip<T> =
        if (canFlip) FoodListTemporaryFlip(cards, (index + 1) % cards.size, null) else this

    fun choose(): FoodListTemporaryFlip<T> = FoodListTemporaryFlip(cards, index, current)

    companion object {
        fun <T : Any> start(
            listEntries: List<T>,
            visibleApplicableKeys: Set<String>,
            random: Random = Random.Default,
            keyOf: (T) -> String,
        ): FoodListTemporaryFlip<T> {
            val cards = listEntries.filter { keyOf(it) in visibleApplicableKeys }
                .distinctBy(keyOf)
                .shuffled(random)
            return FoodListTemporaryFlip(cards, 0, null)
        }
    }
}
