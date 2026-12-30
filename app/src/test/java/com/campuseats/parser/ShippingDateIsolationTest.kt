package com.campuseats.parser

import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ShippingDateIsolationTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun clockAt(dt: LocalDateTime) =
        FakeClock(dt.atZone(zone).toInstant().toEpochMilli(), zone)

    @Test
    fun minimumPortionsDoNotHideLunchPickupButShippingDatesStayIsolated() {
        val text = "12.20 周日午餐 11:00-11:30 取餐 10份起送，12.22 顺丰发货 5份起送"
        val slots = GroupBuyTimeParser.parse(text, clockAt(LocalDateTime.of(2026, 12, 18, 10, 0)))
        assertThat(slots.map { it.dateEpochDay }).containsExactly(LocalDate.of(2026, 12, 20).toEpochDay())
        assertThat(slots.single().hasSpecificTime).isTrue()
    }

    @Test
    fun dajuMantouShippingDateDoesNotPolluteOpenDate() {
        val text = """
            小程序开售咯！  需要的宝宝可以点进朋友圈小程序购买了。也可微信公众号搜大橘馒头购买

            开团时间：十点开接400单关团

            发货时间：截团后现制作、制作时间四天左右。第四天或者第五天发出快递（1.1号左右发出） 重庆周边次日达 其他地方基本两天左右到

            快递：顺丰 除偏远地区外满79包邮（79以下6元邮费42起送） 内蒙、东北三省、宁夏、海南、甘肃、青海邮费12。 新疆邮费20（3公斤内）。西藏邮费50元（3公斤以内 ） 发空运
        """.trimIndent()
        val slots = GroupBuyTimeParser.parse(text, clockAt(LocalDateTime.of(2026, 12, 28, 10, 15)))
        val openSlot = slots.firstOrNull { it.openMinuteOfDay != null }
        assertThat(openSlot).isNotNull()
        assertThat(openSlot!!.dateEpochDay).isEqualTo(LocalDate.of(2026, 12, 28).toEpochDay())
        assertThat(openSlot.openMinuteOfDay).isEqualTo(10 * 60)
        assertThat(slots.none { it.dateEpochDay == LocalDate.of(2027, 1, 1).toEpochDay() }).isTrue()
    }

    @Test
    fun explicitFutureOpenDateIsKeptWhileLaterShippingDateIsIgnored() {
        val text = "1月1日十点开团，1月5日发货"
        val slots = GroupBuyTimeParser.parse(text, clockAt(LocalDateTime.of(2026, 12, 28, 10, 15)))
        val openSlot = slots.firstOrNull { it.openMinuteOfDay != null }
        assertThat(openSlot).isNotNull()
        assertThat(openSlot!!.dateEpochDay).isEqualTo(LocalDate.of(2027, 1, 1).toEpochDay())
        assertThat(openSlot.openMinuteOfDay).isEqualTo(10 * 60)
        assertThat(slots.none { it.dateEpochDay == LocalDate.of(2027, 1, 5).toEpochDay() }).isTrue()
    }

    @Test
    fun courierAndPostageClauseDoesNotBecomeDateAnchor() {
        val text = "顺丰12.30发出，邮费6元，今日10点开团"
        val slots = GroupBuyTimeParser.parse(text, clockAt(LocalDateTime.of(2026, 12, 28, 9, 0)))
        val openSlot = slots.firstOrNull { it.openMinuteOfDay != null }
        assertThat(openSlot).isNotNull()
        assertThat(openSlot!!.dateEpochDay).isEqualTo(LocalDate.of(2026, 12, 28).toEpochDay())
        assertThat(openSlot.openMinuteOfDay).isEqualTo(10 * 60)
    }
}
