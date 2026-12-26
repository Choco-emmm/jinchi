package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate

/**
 * B21（issue #515）校园餐工作日节奏测试：
 * 周一至周五生效、周末不命中、摘要标注「工作日」，与指定星期规则区分。
 */
class BookingRuleWorkdayTest {

    private val rule = BookingWindowRule(
        id = "workday-lunch",
        slot = CampusMealSlot.LUNCH,
        repeat = BookingRepeat.WEEKLY,
        weekDays = WORKDAY_WEEKDAYS,
        openMinuteOfDay = 9 * 60,
        cutoffMinuteOfDay = 10 * 30,
        openDayOffset = 1,
    )

    @Test
    fun workdayRuleAppliesMondayToFridayOnly() {
        val monday = LocalDate.of(2026, 12, 21) // 周一
        val saturday = LocalDate.of(2026, 12, 26) // 周六
        val sunday = LocalDate.of(2026, 12, 27) // 周日

        assertThat(rule.appliesOn(monday)).isTrue()
        assertThat(rule.appliesOn(saturday)).isFalse()
        assertThat(rule.appliesOn(sunday)).isFalse()
        assertThat(rule.isWorkdays).isTrue()
    }

    @Test
    fun describeRuleLabelsWorkdays() {
        assertThat(describeRule(rule)).contains("工作日")
        assertThat(describeRule(rule)).contains("09:00")
    }

    @Test
    fun selectedWeekdaysAreNotTreatedAsWorkdays() {
        val custom = rule.copy(weekDays = listOf(1, 3, 5))
        assertThat(custom.isWorkdays).isFalse()
        assertThat(describeRule(custom)).doesNotContain("工作日")
    }
}
