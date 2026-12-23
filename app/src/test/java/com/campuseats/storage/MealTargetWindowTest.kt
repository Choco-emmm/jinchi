package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 翻牌目标的七天窗口解析与餐次门控（ADR-0022「选餐默认展示今天和明天，可查看未来七天」）。
 *
 * 接缝：纯函数 [MealTargetWindow]，不触碰 DataStore 或 Compose；过期目标不静默改选，
 * 越界时回到今天并由展示层给出明确提示。
 */
class MealTargetWindowTest {

    private val today = 19_000L
    private val usual = setOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER)

    @Test
    fun `no stored target resolves to today and first usual slot`() {
        val resolved = MealTargetWindow.resolve(stored = null, usualSlots = usual, today = today)

        assertThat(resolved.epochDay).isEqualTo(today)
        assertThat(resolved.slot).isEqualTo(MealSlot.LUNCH)
        assertThat(resolved.wasOutOfRange).isFalse()
    }

    @Test
    fun `in-window stored target is kept`() {
        val resolved = MealTargetWindow.resolve(
            stored = StoredMealTarget(19_002L, MealSlot.DINNER),
            usualSlots = usual,
            today = today,
        )

        assertThat(resolved.epochDay).isEqualTo(19_002L)
        assertThat(resolved.slot).isEqualTo(MealSlot.DINNER)
        assertThat(resolved.wasOutOfRange).isFalse()
    }

    @Test
    fun `yesterday target falls back to today and keeps stored valid slot`() {
        val resolved = MealTargetWindow.resolve(
            stored = StoredMealTarget(18_999L, MealSlot.DINNER),
            usualSlots = usual,
            today = today,
        )

        assertThat(resolved.epochDay).isEqualTo(today)
        assertThat(resolved.slot).isEqualTo(MealSlot.DINNER)
        assertThat(resolved.wasOutOfRange).isTrue()
    }

    @Test
    fun `day beyond seven days is flagged out of range`() {
        val resolved = MealTargetWindow.resolve(
            stored = StoredMealTarget(19_007L, MealSlot.DINNER),
            usualSlots = usual,
            today = today,
        )

        assertThat(resolved.epochDay).isEqualTo(today)
        assertThat(resolved.wasOutOfRange).isTrue()
    }

    @Test
    fun `late-night slot that is not enabled in usual slots falls back to usual`() {
        val resolved = MealTargetWindow.resolve(
            stored = StoredMealTarget(19_001L, MealSlot.LATE_NIGHT),
            usualSlots = usual,
            today = today,
        )

        assertThat(resolved.slot).isNotEqualTo(MealSlot.LATE_NIGHT)
        assertThat(resolved.slot).isEqualTo(MealSlot.LUNCH)
    }

    @Test
    fun `available slots hide late-night unless it is enabled`() {
        val slots = MealTargetWindow.availableSlots(usualSlots = usual, activeSlot = MealSlot.LUNCH)

        assertThat(slots).containsExactly(
            MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER,
        )
        assertThat(slots).doesNotContain(MealSlot.LATE_NIGHT)
    }

    @Test
    fun `available slots keep active late-night once enabled`() {
        val slots = MealTargetWindow.availableSlots(
            usualSlots = usual + MealSlot.LATE_NIGHT,
            activeSlot = MealSlot.LATE_NIGHT,
        )

        assertThat(slots).containsExactly(
            MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER, MealSlot.LATE_NIGHT,
        )
    }

    @Test
    fun `available slots drop active late-night after it is disabled`() {
        val slots = MealTargetWindow.availableSlots(usualSlots = usual, activeSlot = MealSlot.LATE_NIGHT)

        assertThat(slots).doesNotContain(MealSlot.LATE_NIGHT)
    }

    @Test
    fun `empty usual slots fall back to the three default meals`() {
        val resolved = MealTargetWindow.resolve(
            stored = StoredMealTarget(null, null),
            usualSlots = emptySet(),
            today = today,
        )

        assertThat(resolved.epochDay).isEqualTo(today)
        assertThat(resolved.slot).isEqualTo(MealSlot.LUNCH)
    }
}
