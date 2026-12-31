package com.campuseats.campus

import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyDisposition
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val GROUP_INFO_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

/**
 * 把本机当前正在接单或即将开团的团购活动压成一条可公开带出的摘要。
 * 只使用结构化时间和取餐点原文，不带群名、群链接、备注或联系方式。
 */
fun groupBuyInfoByMerchant(
    activities: List<GroupBuyActivity>,
    nowMillis: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Map<String, String> = activities
    .filter { activity ->
        activity.merchantId.isNotBlank() &&
            !activity.isClosed &&
            activity.disposition != GroupBuyDisposition.SKIPPED &&
            (activity.isAccepting || activity.isUpcomingPreview(nowMillis))
    }
    .groupBy { it.merchantId }
    .mapNotNull { (merchantId, candidates) ->
        val primary = candidates.sortedWith(
            compareBy<GroupBuyActivity>(
                { if (it.isAccepting) 0 else 1 },
                { it.cutoffAtEpochMillis ?: Long.MAX_VALUE },
                { it.openAtEpochMillis ?: Long.MAX_VALUE },
                { it.createdAtEpochMillis },
            ),
        ).firstOrNull() ?: return@mapNotNull null
        val text = primary.publicGroupBuyInfo(zoneId, nowMillis)
        if (text.isBlank()) null else merchantId to text
    }
    .toMap()

fun GroupBuyActivity.publicGroupBuyInfo(zoneId: ZoneId, nowMillis: Long): String {
    val parts = buildList {
        add(activityMode.displayName)
        when {
            isAccepting -> add("正在接单")
            isUpcomingPreview(nowMillis) -> add("即将开团")
        }
        openAtEpochMillis?.let { add("开团 ${formatGroupInfoTime(it, zoneId)}") }
        cutoffAtEpochMillis?.let { add((if (cutoffIsEstimated) "预计截单 " else "截单 ") + formatGroupInfoTime(it, zoneId)) }
        pickupAtEpochMillis?.let { add("取餐 ${formatGroupInfoTime(it, zoneId)}") }
        pickupPointRaw?.trim()?.takeIf { it.isNotEmpty() }?.let { add("取餐点 $it") }
    }
    return parts.joinToString(" · ").take(240)
}

private fun formatGroupInfoTime(epochMillis: Long, zoneId: ZoneId): String =
    Instant.ofEpochMilli(epochMillis).atZone(zoneId).format(GROUP_INFO_TIME_FORMAT)
