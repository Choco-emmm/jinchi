package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * B18（issue #512）校园归场规则：
 * - 前晚截单、次晨取餐归到次日早餐；
 * - 人工指定 > 原文明示 > 时刻推断；
 * - 只有截单 / 开团时刻不补造已确认用餐日。
 */
class MealIdentityB18Test {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun at(yyyy: Int, mm: Int, dd: Int, hh: Int, minute: Int): Long =
        ZonedDateTime.of(yyyy, mm, dd, hh, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun epochDay(yyyy: Int, mm: Int, dd: Int): Long =
        java.time.LocalDate.of(yyyy, mm, dd).atStartOfDay(zone).toLocalDate().toEpochDay()

    @Test
    fun `cutoff only does not fabricate confirmed meal date`() {
        // 已确认用餐日只认取餐时刻；调用方在只有截单 / 开团时刻时传入 null 取餐时刻。
        assertThat(MealIdentity.confirmedMealDateEpochDay(null, zone)).isNull()
    }

    @Test
    fun `pickup anchors confirmed meal date to pickup day`() {
        val pickup = at(2026, 12, 24, 7, 30)
        assertThat(MealIdentity.confirmedMealDateEpochDay(pickup, zone))
            .isEqualTo(epochDay(2026, 12, 24))
    }

    @Test
    fun `night cutoff with morning pickup maps to next-day breakfast`() {
        // 前晚 19:00 开订、22:00 截单；次日 07:30 取餐。
        val openAt = at(2026, 12, 23, 19, 0)
        val cutoffAt = at(2026, 12, 23, 22, 0)
        val pickupAt = at(2026, 12, 24, 7, 30)

        assertThat(MealIdentity.confirmedMealDateEpochDay(pickupAt, zone))
            .isEqualTo(epochDay(2026, 12, 24))
        assertThat(MealIdentity.mealSlot(openAt, cutoffAt, pickupAt, zone))
            .isEqualTo(CampusMealSlot.BREAKFAST)
    }

    @Test
    fun `slot priority manual beats declared beats inferred`() {
        val inferred = CampusMealSlot.LUNCH
        val declared = CampusMealSlot.DINNER
        val manual = CampusMealSlot.BREAKFAST

        assertThat(MealIdentity.resolveMealSlot(manual, declared, inferred)).isEqualTo(manual)
        assertThat(MealIdentity.resolveMealSlot(null, declared, inferred)).isEqualTo(declared)
        assertThat(MealIdentity.resolveMealSlot(null, null, inferred)).isEqualTo(inferred)
        assertThat(MealIdentity.resolveMealSlot(null, null, null)).isNull()
    }

    @Test
    fun `date priority manual beats existing beats pickup`() {
        val manual = epochDay(2026, 12, 25)
        val existing = epochDay(2026, 12, 24)
        val pickup = at(2026, 12, 24, 7, 30)

        assertThat(MealIdentity.resolveMealDate(manual, existing, pickup, zone)).isEqualTo(manual)
        assertThat(MealIdentity.resolveMealDate(null, existing, pickup, zone)).isEqualTo(existing)
        assertThat(MealIdentity.resolveMealDate(null, null, pickup, zone))
            .isEqualTo(epochDay(2026, 12, 24))
        // 截单 / 开团时刻不补造已确认用餐日：无取餐时刻时回退结果为 null。
        assertThat(MealIdentity.resolveMealDate(null, null, null, zone)).isNull()
    }
}
