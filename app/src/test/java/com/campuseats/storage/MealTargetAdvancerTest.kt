package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B34 翻牌推进规则纯函数测试：只在确认本人餐次后由上层调用；无当前目标不推进。
 */
class MealTargetAdvancerTest {

    private val usual = setOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER)
    private val todayEpochDay = 10_000L

    @Test
    fun `null current target returns today first usual slot without advancing`() {
        val next = MealTargetAdvancer.advance(null, usual, todayEpochDay)
        assertThat(next.epochDay).isEqualTo(todayEpochDay)
        assertThat(next.slot).isEqualTo(MealSlot.BREAKFAST)
    }

    @Test
    fun `lunch advances to dinner same day`() {
        val next = MealTargetAdvancer.advance(
            StoredMealTarget(todayEpochDay, MealSlot.LUNCH),
            usual,
            todayEpochDay,
        )
        assertThat(next.epochDay).isEqualTo(todayEpochDay)
        assertThat(next.slot).isEqualTo(MealSlot.DINNER)
    }

    @Test
    fun `last usual slot wraps to next day first slot`() {
        val next = MealTargetAdvancer.advance(
            StoredMealTarget(todayEpochDay, MealSlot.DINNER),
            usual,
            todayEpochDay,
        )
        assertThat(next.epochDay).isEqualTo(todayEpochDay + 1)
        assertThat(next.slot).isEqualTo(MealSlot.BREAKFAST)
    }

    @Test
    fun `advances within usual subset then wraps to next day`() {
        val subset = setOf(MealSlot.BREAKFAST, MealSlot.DINNER)
        val afterBreakfast = MealTargetAdvancer.advance(
            StoredMealTarget(todayEpochDay, MealSlot.BREAKFAST),
            subset,
            todayEpochDay,
        )
        assertThat(afterBreakfast.epochDay).isEqualTo(todayEpochDay)
        assertThat(afterBreakfast.slot).isEqualTo(MealSlot.DINNER)

        val afterDinner = MealTargetAdvancer.advance(
            StoredMealTarget(todayEpochDay, MealSlot.DINNER),
            subset,
            todayEpochDay,
        )
        assertThat(afterDinner.epochDay).isEqualTo(todayEpochDay + 1)
        assertThat(afterDinner.slot).isEqualTo(MealSlot.BREAKFAST)
    }

    @Test
    fun `unknown current slot falls back to today first usual`() {
        val next = MealTargetAdvancer.advance(
            StoredMealTarget(todayEpochDay, MealSlot.LATE_NIGHT),
            usual,
            todayEpochDay,
        )
        assertThat(next.epochDay).isEqualTo(todayEpochDay)
        assertThat(next.slot).isEqualTo(MealSlot.BREAKFAST)
    }
}
