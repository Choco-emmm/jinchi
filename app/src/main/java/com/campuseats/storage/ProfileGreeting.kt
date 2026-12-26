package com.campuseats.storage

import java.time.Instant
import java.time.ZoneId

/**
 * 概览问候（B35 / 规格 129）。标题按时段 + 可选昵称，副标题由真实记录推导；
 * 没有资料或没有记录时回退通用文案，不伪造用餐数据。
 */
data class ProfileGreeting(
    val title: String,
    val subtitle: String,
)

object ProfileGreetingGenerator {

    fun generate(
        records: List<MealRecord>,
        profile: LocalProfile?,
        nowEpochMillis: Long,
        zoneId: ZoneId,
    ): ProfileGreeting {
        val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
        val hour = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).hour
        val profileName = profile?.displayName.orEmpty()

        val base = when (hour) {
            in 5..10 -> "上午好"
            in 11..13 -> "中午好"
            in 14..17 -> "下午好"
            else -> "晚上好"
        }
        val title = if (profileName.isNotBlank()) "$base，$profileName" else base

        val todayCount = records.count { record ->
            val date = Instant.ofEpochMilli(MealReviewAggregator.effectiveTime(record))
                .atZone(zoneId).toLocalDate()
            date == today
        }
        val weekStart = today.minusDays(6)
        val weekCount = records.count { record ->
            val date = Instant.ofEpochMilli(MealReviewAggregator.effectiveTime(record))
                .atZone(zoneId).toLocalDate()
            !date.isBefore(weekStart)
        }
        val recordHint = when {
            todayCount > 0 -> "今天已记 $todayCount 餐"
            weekCount > 0 -> "本周已记 $weekCount 餐"
            else -> "还没有用餐记录，记一餐开始吧"
        }
        val note = profile?.greetingNote?.trim().orEmpty()
        val subtitle = if (note.isNotBlank()) {
            if (profile?.isEmpty == true) note else "$recordHint · $note"
        } else {
            recordHint
        }
        return ProfileGreeting(title = title, subtitle = subtitle)
    }
}
