package com.campuseats.takeout

import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MealSlot
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B34 翻牌推进判定：只有「已确认属于本人某餐」的订单才推进默认翻牌；
 * 代他人下单、单点饮料、未确认都不推进。
 */
class TakeoutOrderAdvancementTest {

    private fun order(
        role: TakeoutOrderRole,
        confirmed: Boolean,
    ) = TakeoutOrder(
        id = "o-1",
        platform = ChannelPlatform.MEITUAN,
        platformOrderId = "12345678",
        merchantName = "东门轻食",
        status = TakeoutOrderStatus.PENDING_DELIVERY,
        mealDateEpochDay = 10_000L,
        mealSlot = MealSlot.LUNCH,
        mealConfirmed = confirmed,
        role = role,
        createdAtEpochMillis = 1_000L,
        updatedAtEpochMillis = 1_000L,
    )

    @Test
    fun `confirmed own meal advances`() {
        assertThat(order(TakeoutOrderRole.OWN_MEAL, confirmed = true).advancesToNextMeal).isTrue()
    }

    @Test
    fun `own meal not confirmed yet does not advance`() {
        assertThat(order(TakeoutOrderRole.OWN_MEAL, confirmed = false).advancesToNextMeal).isFalse()
    }

    @Test
    fun `other person order does not advance`() {
        assertThat(order(TakeoutOrderRole.OTHER_PERSON, confirmed = true).advancesToNextMeal).isFalse()
    }

    @Test
    fun `drink does not advance`() {
        assertThat(order(TakeoutOrderRole.DRINK, confirmed = true).advancesToNextMeal).isFalse()
    }

    @Test
    fun `unconfirmed order does not advance`() {
        assertThat(order(TakeoutOrderRole.UNCONFIRMED, confirmed = false).advancesToNextMeal).isFalse()
    }
}
