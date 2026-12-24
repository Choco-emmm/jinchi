package com.campuseats.delivery

import com.campuseats.storage.DeliveryEvent

/**
 * 由本机已落库配送证据归纳出的常见路线 / 间隔（B31 · 纯本地历史规律）。
 *
 * 边界（spec 第 45、48、53 条）：
 * - 规律只来自明确识别、已落到点位的历史配送证据；出发 / 未知 / 纯图片 / 歧义证据不计入；
 * - 常见路线与间隔只是参考，当天变更优先，绝不据此确认本次已送达；
 * - 不含任何实时定位坐标或精确倒计时；样本不足时不给出路线与间隔判断。
 *
 * @property commonPointIds 历史上出现过的取餐点 id（常见路线顺序）；按出现频次、最早出现先后排序。
 * @property typicalIntervalMillis 相邻位置证据之间的典型间隔（毫秒，中位数）；样本不足为 null。
 * @property sampleSize 参与归纳的位置证据条数。
 * @property sufficientSample 是否达到最小样本量；不足时 [commonPointIds] 仍可展示观察到的点，但不给出间隔规律。
 * @property chosenPointId 本场本人实选取餐点 id，与历史规律、本次实际证据分层展示。
 * @property cautionNote 样本不足或需要保守提示时的可读说明；否则为 null。
 */
data class DeliveryPatternSummary(
    val commonPointIds: List<String>,
    val typicalIntervalMillis: Long?,
    val sampleSize: Int,
    val sufficientSample: Boolean,
    val chosenPointId: String?,
    val cautionNote: String?,
) {
    /** 历史规律始终只是参考，不能充当本次送达证据。 */
    val isReferenceOnly: Boolean get() = true
}

/**
 * 配送历史规律归纳器（纯 Kotlin，零 Android / 依赖，不碰库）。
 *
 * 只消费已经落库的 [DeliveryEvent]；不读取订单、固定间隔或他处送达结果去推断本人到餐。
 */
object DeliveryPatternAnalyzer {

    /** 最小有效样本量：低于此数量不声称存在稳定路线 / 间隔规律。 */
    const val MIN_SAMPLE = 3

    /**
     * 从历史配送证据归纳常见路线与典型间隔。
     *
     * @param events 某来源 / 商家相关的全部配送证据（最早在前更佳，按到达时间排序由归纳器内部完成）。
     * @param chosenPointId 本场本人实选取餐点 id；仅用于在分层视图里保留实选点信息，不参与规律推断。
     */
    fun summarize(events: List<DeliveryEvent>, chosenPointId: String?): DeliveryPatternSummary {
        val locationEvents = events
            .filter { it.pointId != null && (it.stage == DeliveryStage.NEAR || it.stage == DeliveryStage.ARRIVED) }
            .sortedBy { it.recordedAtEpochMillis }

        val sampleSize = locationEvents.size
        val sufficientSample = sampleSize >= MIN_SAMPLE

        // 点位频次 + 首次出现时刻：频次优先，并列时最早出现的点排在前面。
        val firstSeen = linkedMapOf<String, Long>()
        val frequency = linkedMapOf<String, Int>()
        locationEvents.forEach { event ->
            val pointId = event.pointId ?: return@forEach
            firstSeen.putIfAbsent(pointId, event.recordedAtEpochMillis)
            frequency[pointId] = (frequency[pointId] ?: 0) + 1
        }
        val commonPointIds = frequency.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { firstSeen[it.key] ?: Long.MAX_VALUE },
            )
            .map { it.key }

        val typicalInterval = if (sufficientSample) medianConsecutiveGap(locationEvents) else null

        val cautionNote = when {
            sampleSize == 0 -> "尚无明确配送消息记录，历史规律暂不可用"
            !sufficientSample -> "配送样本不足，常见路线与时间仅作参考"
            else -> null
        }

        return DeliveryPatternSummary(
            commonPointIds = commonPointIds,
            typicalIntervalMillis = typicalInterval,
            sampleSize = sampleSize,
            sufficientSample = sufficientSample,
            chosenPointId = chosenPointId,
            cautionNote = cautionNote,
        )
    }

    /**
     * 同一活动内相邻位置证据的时间差中位数；跨活动的时间差不计入，避免把不同场次的间隔当成稳定规律。
     */
    private fun medianConsecutiveGap(events: List<DeliveryEvent>): Long? {
        val gaps = mutableListOf<Long>()
        events.groupBy { it.activityId }.forEach { _, rows ->
            val ordered = rows.sortedBy { it.recordedAtEpochMillis }
            for (index in 1 until ordered.size) {
                val gap = ordered[index].recordedAtEpochMillis - ordered[index - 1].recordedAtEpochMillis
                if (gap > 0) gaps += gap
            }
        }
        if (gaps.isEmpty()) return null
        gaps.sort()
        val middle = gaps.size / 2
        return if (gaps.size % 2 == 1) {
            gaps[middle]
        } else {
            (gaps[middle - 1] + gaps[middle]) / 2
        }
    }
}
