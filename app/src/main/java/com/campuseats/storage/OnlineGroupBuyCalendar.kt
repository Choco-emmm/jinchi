package com.campuseats.storage

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * B20 线上团购日历的事件类型。
 *
 * 开团 / 截单来自活动，发货 / 预计到货来自跟团订单；日历视图只读本地数据，不写系统日历。
 */
enum class OnlineCalendarEventType(val label: String, val defaultOn: Boolean) {
    /** 开团：活动开订时刻。 */
    OPEN("开团", defaultOn = true),

    /** 截单：活动停止接单时刻；默认不在日历高亮，临近截单仍由今日提醒承接。 */
    CUTOFF("截单", defaultOn = false),

    /** 预计发货：订单登记的发货日。 */
    SHIP("预计发货", defaultOn = true),

    /** 预计到货：订单预计收货区间起点。 */
    RECEIPT("预计到货", defaultOn = true),
}

/**
 * 日历上的一条日程事件。
 *
 * [epochDay] 为 null 表示「时间待定」，[epochMillis] 为 null 表示只有日期或时刻未知；
 * 两者都保持 null，绝不用当日零点补造未知时刻。
 */
data class OnlineCalendarEvent(
    val type: OnlineCalendarEventType,
    val epochDay: Long?,
    val epochMillis: Long?,
    val activityId: String,
    val merchantId: String,
    val summary: String,
    val orderId: String? = null,
    val orderItems: List<GroupBuyOrderItem> = emptyList(),
    val etaEndEpochDay: Long? = null,
    val estimated: Boolean = false,
    /** 由长期规律推得的预计场次；不计入可订，日历以虚线 / 「预计」标注。 */
    val predicted: Boolean = false,
    /** 本期已取消：既有正式活动本期停接 / 跳过，与预计 / 确认分开标注。 */
    val canceled: Boolean = false,
)

/** 同一店铺同一自然日归为一组；[dayEpochDay] 为 null 表示「时间待定」分组。 */
data class OnlineCalendarGroup(
    val dayEpochDay: Long?,
    val merchantId: String,
    val merchantName: String?,
    val events: List<OnlineCalendarEvent>,
)

/**
 * 日历派生结果：已知日期分组 + 时间待定活动 + 发货日待定订单。
 *
 * 视图位置与筛选选择由 Compose 层保留，本模型只负责把本地活动 / 订单归并为事件流。
 */
data class OnlineCalendarModel(
    val known: List<OnlineCalendarGroup>,
    val pendingTime: List<OnlineCalendarEvent>,
    val shipPending: List<OnlineCalendarEvent>,
)

/**
 * 线上团购日历纯派生层：
 * - 只取线上团购活动；已取消 / 已结束的活动不再进日历；
 * - 时刻缺失保留 null，不补零点；发货日未知的订单单列；
 * - 同一店铺同一天折叠为一组，组内可展开到每一笔订单明细。
 */
object OnlineGroupBuyCalendar {

    /** 默认高亮类型：开团、发货、到货；截单按需勾选。 */
    val DEFAULT_ENABLED_TYPES: Set<OnlineCalendarEventType> =
        OnlineCalendarEventType.entries.filter { it.defaultOn }.toSet()

    @Suppress("UNUSED_PARAMETER")
    fun build(
        activities: List<GroupBuyActivity>,
        orders: List<GroupBuyOrder>,
        merchantNames: Map<String, String>,
        todayEpochDay: Long,
        zoneId: ZoneId,
        importedOrderIds: Set<String> = emptySet(),
        predictedSessions: List<PredictedSession> = emptyList(),
    ): OnlineCalendarModel {
        val events = mutableListOf<OnlineCalendarEvent>()
        val pendingTime = mutableListOf<OnlineCalendarEvent>()
        val shipPending = mutableListOf<OnlineCalendarEvent>()

        predictedSessions.forEach { session ->
            // 已被确认活动替代的预计场次不重复展示；本期取消单独标注。
            if (session.status == PredictionStatus.CONFIRMED) return@forEach
            val summary = merchantNames[session.merchantId] ?: "预计场次"
            events += OnlineCalendarEvent(
                type = OnlineCalendarEventType.OPEN,
                epochDay = session.epochDay,
                epochMillis = minuteMillis(session.epochDay, session.openMinuteOfDay, zoneId),
                activityId = "predicted-${session.merchantId}-${session.epochDay}",
                merchantId = session.merchantId,
                summary = summary,
                estimated = session.status == PredictionStatus.PREDICTED,
                predicted = session.status == PredictionStatus.PREDICTED,
                canceled = session.status == PredictionStatus.CANCELED,
            )
        }

        activities
            .filter { it.activityMode == GroupBuyActivityMode.ONLINE_GROUP_BUY && !it.isClosed }
            .forEach { activity ->
                val openDay = activity.openAtEpochMillis?.let { dayOf(it, zoneId) }
                if (activity.openAtEpochMillis != null && openDay != null && openDay >= todayEpochDay) {
                    events += OnlineCalendarEvent(
                        type = OnlineCalendarEventType.OPEN,
                        epochDay = openDay,
                        epochMillis = activity.openAtEpochMillis,
                        activityId = activity.id,
                        merchantId = activity.merchantId,
                        summary = activity.summary,
                    )
                } else if (activity.openAtEpochMillis == null) {
                    // 只知道开团、具体时刻待定：进入待定分组，不补零点。
                    pendingTime += OnlineCalendarEvent(
                        type = OnlineCalendarEventType.OPEN,
                        epochDay = null,
                        epochMillis = null,
                        activityId = activity.id,
                        merchantId = activity.merchantId,
                        summary = activity.summary,
                    )
                }

                if (activity.cutoffAtEpochMillis != null) {
                    val cutoffDay = dayOf(activity.cutoffAtEpochMillis, zoneId)
                    if (cutoffDay == null || cutoffDay >= todayEpochDay) {
                        events += OnlineCalendarEvent(
                            type = OnlineCalendarEventType.CUTOFF,
                            epochDay = cutoffDay,
                            epochMillis = activity.cutoffAtEpochMillis,
                            activityId = activity.id,
                            merchantId = activity.merchantId,
                            summary = activity.summary,
                            estimated = activity.cutoffIsEstimated,
                        )
                    }
                }
            }

        orders
            .filter { it.remainingCount > 0 && it.awaitsReceipt(importedOrderIds) }
            .forEach { order ->
                val activity = activities.firstOrNull { it.id == order.activityId }
                val remaining = order.items.filter { it.remainingQuantity > 0 }.map {
                    it.copy(quantity = it.remainingQuantity, receivedQuantity = 0)
                }
                val summary = activity?.summary.orEmpty()
                val merchantId = activity?.merchantId ?: ""

                if (order.shipDateEpochDay != null) {
                    events += OnlineCalendarEvent(
                        type = OnlineCalendarEventType.SHIP,
                        epochDay = order.shipDateEpochDay,
                        epochMillis = null,
                        activityId = order.activityId,
                        merchantId = merchantId,
                        summary = summary,
                        orderId = order.id,
                        orderItems = remaining,
                    )
                } else {
                    // 发货日未知：单列到「发货待定」，不补到某个自然日。
                    shipPending += OnlineCalendarEvent(
                        type = OnlineCalendarEventType.SHIP,
                        epochDay = null,
                        epochMillis = null,
                        activityId = order.activityId,
                        merchantId = merchantId,
                        summary = summary,
                        orderId = order.id,
                        orderItems = remaining,
                    )
                }

                if (order.etaStartEpochDay != null) {
                    events += OnlineCalendarEvent(
                        type = OnlineCalendarEventType.RECEIPT,
                        epochDay = order.etaStartEpochDay,
                        epochMillis = null,
                        activityId = order.activityId,
                        merchantId = merchantId,
                        summary = summary,
                        orderId = order.id,
                        orderItems = remaining,
                        etaEndEpochDay = order.etaEndEpochDay,
                    )
                }
            }

        val known = groupEvents(events, merchantNames)
        return OnlineCalendarModel(
            known = known,
            pendingTime = pendingTime.sortedBy { it.activityId },
            shipPending = shipPending.sortedBy { it.orderId ?: it.activityId },
        )
    }

    /** 按勾选类型过滤事件；空分组整体移除，待定分组同步按类型裁剪。 */
    fun applyFilter(model: OnlineCalendarModel, enabled: Set<OnlineCalendarEventType>): OnlineCalendarModel {
        val known = model.known.map { group ->
            group.copy(events = group.events.filter { it.type in enabled })
        }.filter { it.events.isNotEmpty() }
        return model.copy(
            known = known,
            pendingTime = model.pendingTime.filter { it.type in enabled },
            shipPending = model.shipPending.filter { it.type in enabled },
        )
    }

    private fun groupEvents(
        events: List<OnlineCalendarEvent>,
        merchantNames: Map<String, String>,
    ): List<OnlineCalendarGroup> {
        val grouped = linkedMapOf<Pair<Long?, String>, MutableList<OnlineCalendarEvent>>()
        events.forEach { event ->
            val key = event.epochDay to event.merchantId
            grouped.getOrPut(key) { mutableListOf() } += event
        }
        return grouped.map { (key, list) ->
            OnlineCalendarGroup(
                dayEpochDay = key.first,
                merchantId = key.second,
                merchantName = merchantNames[key.second],
                events = list.sortedWith(
                    compareBy({ it.type.ordinal }, { it.epochMillis ?: Long.MAX_VALUE }),
                ),
            )
        }.sortedWith(compareBy({ it.dayEpochDay ?: Long.MAX_VALUE }, { it.merchantId }))
    }

    private fun dayOf(epochMillis: Long, zoneId: ZoneId): Long? =
        runCatching {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), zoneId)
                .toLocalDate().toEpochDay()
        }.getOrNull()

    /** 规律推得的当日分钟数归到指定自然日；时刻未知返回 null，不用零点补造。 */
    private fun minuteMillis(epochDay: Long, minuteOfDay: Int?, zoneId: ZoneId): Long? {
        if (minuteOfDay == null) return null
        return runCatching {
            LocalDate.ofEpochDay(epochDay)
                .atTime(minuteOfDay / 60, minuteOfDay % 60)
                .atZone(zoneId).toInstant().toEpochMilli()
        }.getOrNull()
    }
}
