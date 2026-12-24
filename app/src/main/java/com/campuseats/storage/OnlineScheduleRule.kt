package com.campuseats.storage

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId
import java.time.Instant
import java.time.LocalDateTime

/**
 * B21（issue #515）线上团购发团规律重复节奏。
 *
 * - [WEEKLY]：按 [OnlineScheduleRule.weekDays] 指定星期重复；
 * - [MONTHLY]：按 [OnlineScheduleRule.monthDays] 指定日期重复；
 * - [IRREGULAR]：不定期，不生成预计场次（用户主动配置的例外说明走 [Merchant.ruleNote]）。
 */
@Serializable
enum class OnlineRepeat {
    WEEKLY,
    MONTHLY,
    IRREGULAR,
    ;

    companion object {
        /** 旧值 / 坏值回落不定期，不抛异常、不自动生成预计场次。 */
        fun fromRaw(raw: String?): OnlineRepeat =
            entries.firstOrNull { it.name == raw } ?: IRREGULAR
    }
}

/**
 * 单个线上商家的长期发团规律：开团 / 截单时刻与发货偏移。
 *
 * 规律只用于辅助识别、提醒和日历预计场次；**不会批量生成正式场次**，
 * 也不回写历史活动。本场的临时改期 / 取消只落在活动记录上，不覆盖长期规律。
 *
 * @param pattern 重复节奏；[OnlineRepeat.IRREGULAR] 时不生成预计场次。
 * @param weekDays 每周命中星期（ISO 1=周一 … 7=周日）；仅 [OnlineRepeat.WEEKLY] 生效。
 * @param monthDays 每月命中日期（1..31）；仅 [OnlineRepeat.MONTHLY] 生效。
 * @param openMinuteOfDay 开团时刻（当日分钟数 0..1439）；null 表示未配置。
 * @param cutoffMinuteOfDay 截单时刻（当日分钟数 0..1439）；null 表示未配置。
 * @param shipDayOffset 发货相对开团日的偏移天数；0 当日发货，负数非法。
 */
@Serializable
data class OnlineScheduleRule(
    val pattern: OnlineRepeat = OnlineRepeat.IRREGULAR,
    val weekDays: List<Int> = emptyList(),
    val monthDays: List<Int> = emptyList(),
    val openMinuteOfDay: Int? = null,
    val cutoffMinuteOfDay: Int? = null,
    val shipDayOffset: Int = 0,
) {
    /** 规律已主动配置：非不定期且至少填了开团或截单时刻。 */
    val isConfigured: Boolean
        get() = pattern != OnlineRepeat.IRREGULAR &&
            (openMinuteOfDay != null || cutoffMinuteOfDay != null) &&
            appliesDays().isNotEmpty()

    /** 该节奏下命中的日期是否落在 [date] 上。 */
    fun appliesOn(date: LocalDate): Boolean = when (pattern) {
        OnlineRepeat.WEEKLY -> date.dayOfWeek.value in weekDays
        OnlineRepeat.MONTHLY -> date.dayOfMonth in monthDays
        OnlineRepeat.IRREGULAR -> false
    }

    /** 规律覆盖的节奏日期集合（星期 / 月日），用于空规则校验。 */
    private fun appliesDays(): List<Int> = when (pattern) {
        OnlineRepeat.WEEKLY -> weekDays
        OnlineRepeat.MONTHLY -> monthDays
        OnlineRepeat.IRREGULAR -> emptyList()
    }

    /** 一行白话摘要，供商家配置页 / 详情展示「通常开团时间」。 */
    fun describe(): String {
        if (!isConfigured) return "不定期"
        val repeatLabel = when (pattern) {
            OnlineRepeat.WEEKLY -> weekDays.filter { it in 1..7 }
                .joinToString("、") { WEEKDAY_CHARS[it - 1] }
                .let { "每周$it" }
            OnlineRepeat.MONTHLY -> monthDays.filter { it in 1..31 }
                .joinToString("、") { "${it}日" }
                .let { "每月$it" }
            OnlineRepeat.IRREGULAR -> "不定期"
        }
        val open = MealBookingWindow.formatMinute(openMinuteOfDay)
        val cutoff = MealBookingWindow.formatMinute(cutoffMinuteOfDay)
        val window = when {
            open.isNotEmpty() && cutoff.isNotEmpty() -> "$open 开团 → $cutoff 截单"
            open.isNotEmpty() -> "$open 开团"
            cutoff.isNotEmpty() -> "$cutoff 截单"
            else -> ""
        }
        val ship = if (shipDayOffset > 0) " · 提前${shipDayOffset}天发货" else ""
        return listOf(repeatLabel, window).filter { it.isNotEmpty() }.joinToString("：") + ship
    }

    companion object {
        private val WEEKDAY_CHARS = listOf("一", "二", "三", "四", "五", "六", "日")
    }
}

/** 预计场次与既有正式活动的对应状态。 */
enum class PredictionStatus {
    /** 已有确认活动：预计场次被正式活动替代，日历不重复展示。 */
    CONFIRMED,

    /** 按长期规律推得的尚未确认场次；只在日历以虚线 / 「预计」呈现，不计入可订。 */
    PREDICTED,

    /** 本期已取消：既有正式活动本期停接 / 跳过，单独标注，不与预计混排。 */
    CANCELED,
}

/**
 * 规律推得的一场线上预计场次（派生模型，不落库）。
 *
 * @param merchantId 所属商家。
 * @param epochDay 预计开团自然日（本地时区 epochDay）。
 * @param status 与既有正式活动的对应状态。
 * @param openMinuteOfDay 规律推得的开团时刻；null 表示时刻未知，不补零点。
 * @param cutoffMinuteOfDay 规律推得的截单时刻；null 表示时刻未知。
 */
@Serializable
data class PredictedSession(
    val merchantId: String,
    val epochDay: Long,
    val status: PredictionStatus,
    val openMinuteOfDay: Int? = null,
    val cutoffMinuteOfDay: Int? = null,
)

/**
 * B21 线上规律预计场次规划器（纯派生，无副作用）。
 *
 * 口径：
 * - 只对主动配置了 [OnlineScheduleRule.isConfigured] 的线上商家生成预计；
 * - 已存在同商家同日的确认活动 → 该场记为 [PredictionStatus.CONFIRMED]，避免重复展示；
 * - 已停接 / 已跳过的同商家同日活动 → [PredictionStatus.CANCELED]；
 * - 其余落在规划窗口内的规律日期 → [PredictionStatus.PREDICTED]；
 * - 预计场次永不写入活动表，因此不会进入可订池。
 */
object OnlineSchedulePlanner {

    /** 默认从今天起往后推 14 天的预计窗口。 */
    const val DEFAULT_HORIZON_DAYS: Long = 14

    /**
     * 生成未来窗口内的预计场次。
     *
     * @param merchants 全部商家；内部读取 [Merchant.onlineScheduleRule]。
     * @param activities 全部线上正式活动，用于去重 / 确认 / 本期取消判定。
     * @param todayEpochDay 今天（本地时区 epochDay）。
     * @param horizonDays 预计窗口天数（含今天）。
     * @param zoneId 本地时区，用于把活动开团时刻归到自然日。
     */
    fun predict(
        merchants: List<Merchant>,
        activities: List<GroupBuyActivity>,
        todayEpochDay: Long,
        horizonDays: Long = DEFAULT_HORIZON_DAYS,
        zoneId: ZoneId,
    ): List<PredictedSession> {
        val online = activities.filter {
            it.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY
        }
        val confirmedByDay = online
            .filter { !it.isClosed && it.disposition != GroupBuyDisposition.SKIPPED }
            .groupBy { it.merchantId }
        val canceledByDay = online
            .filter { it.isClosed || it.disposition == GroupBuyDisposition.SKIPPED }
            .groupBy { it.merchantId }

        val sessions = mutableListOf<PredictedSession>()
        merchants.forEach { merchant ->
            val rule = merchant.onlineScheduleRule
            if (!rule.isConfigured) return@forEach
            val confirmed = confirmedByDay[merchant.id].orEmpty()
            val canceled = canceledByDay[merchant.id].orEmpty()
            var offset = 0L
            while (offset < horizonDays) {
                val date = LocalDate.ofEpochDay(todayEpochDay + offset)
                if (rule.appliesOn(date)) {
                    val epochDay = date.toEpochDay()
                    val status = when {
                        confirmed.any { dayOf(it.openAtEpochMillis, zoneId) == epochDay } -> PredictionStatus.CONFIRMED
                        canceled.any { dayOf(it.openAtEpochMillis, zoneId) == epochDay } -> PredictionStatus.CANCELED
                        else -> PredictionStatus.PREDICTED
                    }
                    sessions += PredictedSession(
                        merchantId = merchant.id,
                        epochDay = epochDay,
                        status = status,
                        openMinuteOfDay = rule.openMinuteOfDay,
                        cutoffMinuteOfDay = rule.cutoffMinuteOfDay,
                    )
                }
                offset += 1
            }
        }
        return sessions.sortedWith(compareBy({ it.epochDay }, { it.merchantId }))
    }

    private fun dayOf(epochMillis: Long?, zoneId: ZoneId): Long? =
        epochMillis?.let {
            runCatching {
                LocalDateTime.ofInstant(Instant.ofEpochMilli(it), zoneId).toLocalDate().toEpochDay()
            }.getOrNull()
        }
}
