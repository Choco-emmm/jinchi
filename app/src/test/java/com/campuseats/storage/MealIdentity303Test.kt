package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class MealIdentity303Test {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(minute: Int) = LocalDate.of(2026, 12, 17).atStartOfDay(zone).plusMinutes(minute.toLong()).toInstant().toEpochMilli()

    @Test fun onlyPickupCanInferMealAndAllEdgesAreInclusive() {
        assertThat(MealIdentity.mealSlot(at(1140), at(1320), null, zone)).isNull()
        for (minute in listOf(0, 330, 359, 360, 599, 600, 899, 900, 1439)) {
            val expected = when (minute) {
                360, 599 -> CampusMealSlot.BREAKFAST
                600, 899 -> CampusMealSlot.LUNCH
                900, 1439 -> CampusMealSlot.DINNER
                else -> null
            }
            assertThat(MealIdentity.mealSlot(null, null, at(minute), zone)).isEqualTo(expected)
        }
    }

    @Test fun shelfLifeAdviceIsNotMealSessionEvidence() {
        val text = "[小程序] 进来看看吧！\n同学们，今天🈶新鲜烘烤的面包和雪媚娘～中午大部分就截单转移库存啦\n💗这么冷的天，面包可以常温放到周二早餐吃"
        assertThat(MealIdentity.declaredMeal(text)).isNull()
        assertThat(MealIdentity.declaredMeal("面包最近天冷常温保存可到周二早餐")).isNull()
        assertThat(MealIdentity.declaredMeal("可以当午餐吃")).isNull()
        assertThat(MealIdentity.declaredMeal("明天早餐接龙")).isEqualTo(CampusMealSlot.BREAKFAST)
        assertThat(MealIdentity.declaredMeal("常温面包早餐开团啦")).isEqualTo(CampusMealSlot.BREAKFAST)
        assertThat(MealIdentity.declaredMeal("明天午餐接龙")).isEqualTo(CampusMealSlot.LUNCH)
    }

    @Test fun ordinaryHistoryRespectsBothEndsOfEachMeal() {
        for ((slot, range) in mapOf(CampusMealSlot.BREAKFAST to 300..660, CampusMealSlot.LUNCH to 540..900, CampusMealSlot.DINNER to 720..1439)) {
            for (minute in listOf(range.first - 1, range.first, range.last, range.last + 1)) {
                assertThat(MealSlotTimeGuard.isPickupInverted(slot, minute)).isEqualTo(minute !in range)
            }
        }
    }
}
