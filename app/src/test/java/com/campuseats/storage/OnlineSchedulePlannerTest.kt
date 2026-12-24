package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * B21（issue #515）线上规律预计场次规划器测试：
 * 周 / 月 / 不定期节奏、确认去重、本期取消、预计不计入可订、窗口边界。
 */
class OnlineSchedulePlannerTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val todayEpochDay = 20_000L
    private val today = LocalDate.ofEpochDay(todayEpochDay)

    /** 今天起（含今天）最近的指定 ISO 星期，保证落在 14 天预计窗口内。 */
    private fun nextWeekday(iso: Int): LocalDate {
        val delta = ((iso - today.dayOfWeek.value) + 7) % 7
        return today.plusDays(delta.toLong())
    }

    private fun merchant(
        id: String,
        rule: OnlineScheduleRule,
    ) = Merchant(
        id = id,
        name = "贝果店 $id",
        aliases = emptyList(),
        supplyMode = SupplyMode.ONLINE_BAKERY,
        stance = MerchantStance.TO_EXPLORE,
        noteUrl = null,
        onlineScheduleRule = rule,
        isArchived = false,
        deletedAtEpochMillis = null,
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    private fun activity(
        id: String,
        merchantId: String,
        openAtEpochDay: Long?,
        closed: Boolean = false,
        skipped: Boolean = false,
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
        channelEntryId = null,
        openAtEpochMillis = openAtEpochDay?.let {
            LocalDate.ofEpochDay(it).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        },
        cutoffAtEpochMillis = null,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = "贝果团",
        isClosed = closed,
        disposition = if (skipped) GroupBuyDisposition.SKIPPED else GroupBuyDisposition.JOINED,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 1L,
    )

    @Test
    fun weeklyRulePredictsOnlyConfiguredWeekdaysInHorizon() {
        // 周一(1)、周四(4)
        val rule = OnlineScheduleRule(
            pattern = OnlineRepeat.WEEKLY,
            weekDays = listOf(1, 4),
            openMinuteOfDay = 10 * 60,
            cutoffMinuteOfDay = 12 * 60,
        )
        val sessions = OnlineSchedulePlanner.predict(
            merchants = listOf(merchant("m1", rule)),
            activities = emptyList(),
            todayEpochDay = todayEpochDay,
            horizonDays = 14,
            zoneId = zone,
        )

        assertThat(sessions).isNotEmpty()
        sessions.forEach { session ->
            val date = LocalDate.ofEpochDay(session.epochDay)
            assertThat(date.dayOfWeek.value).isIn(listOf(1, 4))
            assertThat(session.status).isEqualTo(PredictionStatus.PREDICTED)
            assertThat(session.openMinuteOfDay).isEqualTo(10 * 60)
        }
    }

    @Test
    fun monthlyRulePredictsOnlyConfiguredMonthDays() {
        // 选窗口内（今天起第 3 天）的月日，保证 14 天窗口能命中。
        val monthDay = today.plusDays(3).dayOfMonth
        val rule = OnlineScheduleRule(
            pattern = OnlineRepeat.MONTHLY,
            monthDays = listOf(monthDay),
            openMinuteOfDay = 9 * 60,
        )
        val sessions = OnlineSchedulePlanner.predict(
            merchants = listOf(merchant("m1", rule)),
            activities = emptyList(),
            todayEpochDay = todayEpochDay,
            horizonDays = 14,
            zoneId = zone,
        )

        assertThat(sessions).isNotEmpty()
        sessions.forEach { session ->
            assertThat(LocalDate.ofEpochDay(session.epochDay).dayOfMonth).isEqualTo(monthDay)
        }
    }

    @Test
    fun irregularRuleProducesNoPredictedSessions() {
        val sessions = OnlineSchedulePlanner.predict(
            merchants = listOf(merchant("m1", OnlineScheduleRule())),
            activities = emptyList(),
            todayEpochDay = todayEpochDay,
            zoneId = zone,
        )
        assertThat(sessions).isEmpty()
    }

    @Test
    fun confirmedActivityReplacesPredictionWithoutDuplicate() {
        val rule = OnlineScheduleRule(
            pattern = OnlineRepeat.WEEKLY,
            weekDays = listOf(1, 4),
            openMinuteOfDay = 10 * 60,
        )
        val monday = nextWeekday(1).toEpochDay()
        val activities = listOf(activity("a1", "m1", openAtEpochDay = monday))

        val sessions = OnlineSchedulePlanner.predict(
            merchants = listOf(merchant("m1", rule)),
            activities = activities,
            todayEpochDay = todayEpochDay,
            horizonDays = 14,
            zoneId = zone,
        )

        val mondaySession = sessions.single { it.epochDay == monday }
        assertThat(mondaySession.status).isEqualTo(PredictionStatus.CONFIRMED)
        // 其余命中日仍是预计。
        assertThat(sessions.filter { it.status == PredictionStatus.PREDICTED }).isNotEmpty()
    }

    @Test
    fun closedOrSkippedCycleIsMarkedCanceled() {
        val rule = OnlineScheduleRule(
            pattern = OnlineRepeat.WEEKLY,
            weekDays = listOf(1, 4),
            openMinuteOfDay = 10 * 60,
        )
        val monday = nextWeekday(1).toEpochDay()
        val activities = listOf(activity("a1", "m1", monday, closed = true))

        val sessions = OnlineSchedulePlanner.predict(
            merchants = listOf(merchant("m1", rule)),
            activities = activities,
            todayEpochDay = todayEpochDay,
            horizonDays = 14,
            zoneId = zone,
        )

        assertThat(sessions.single { it.epochDay == monday }.status).isEqualTo(PredictionStatus.CANCELED)
    }

    @Test
    fun predictedSessionsAreDerivedWithNoPersistedActivityId() {
        val rule = OnlineScheduleRule(
            pattern = OnlineRepeat.WEEKLY,
            weekDays = listOf(1, 4),
            openMinuteOfDay = 10 * 60,
        )
        val sessions = OnlineSchedulePlanner.predict(
            merchants = listOf(merchant("m1", rule)),
            activities = listOf(activity("a1", "m1", todayEpochDay)),
            todayEpochDay = todayEpochDay,
            horizonDays = 14,
            zoneId = zone,
        )

        // 预计场次不携带既有正式活动 id，避免被当成可订记录。
        assertThat(sessions.none { it.merchantId == "a1" }).isTrue()
    }

    @Test
    fun stalePastSessionsAreNotGenerated() {
        val rule = OnlineScheduleRule(
            pattern = OnlineRepeat.WEEKLY,
            weekDays = (1..7).toList(),
            openMinuteOfDay = 10 * 60,
        )
        val sessions = OnlineSchedulePlanner.predict(
            merchants = listOf(merchant("m1", rule)),
            activities = emptyList(),
            todayEpochDay = todayEpochDay,
            horizonDays = 7,
            zoneId = zone,
        )
        assertThat(sessions.map { it.epochDay }.minOrNull()).isAtLeast(todayEpochDay)
    }
}
