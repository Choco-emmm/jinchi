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

    @Test fun ordinaryHistoryRespectsBothEndsOfEachMeal() {
        for ((slot, range) in mapOf(CampusMealSlot.BREAKFAST to 300..660, CampusMealSlot.LUNCH to 540..900, CampusMealSlot.DINNER to 720..1439)) {
            for (minute in listOf(range.first - 1, range.first, range.last, range.last + 1)) {
                assertThat(MealSlotTimeGuard.isPickupInverted(slot, minute)).isEqualTo(minute !in range)
            }
        }
    }
}
