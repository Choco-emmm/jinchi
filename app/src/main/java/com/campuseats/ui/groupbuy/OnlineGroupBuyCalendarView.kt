package com.campuseats.ui.groupbuy

import com.campuseats.ui.theme.WarmPaperPalette
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.storage.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import java.time.ZoneId
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow

enum class OnlineCalendarViewMode(val label: String) {
    MONTH("月历"),
    WEEK("周历"),
}

@Composable
private fun EventMark(type: OnlineCalendarEventType) {
    val color = when (type) {
        OnlineCalendarEventType.OPEN -> WarmPaperPalette.ActionOrange
        OnlineCalendarEventType.CUTOFF -> WarmPaperPalette.CalendarCutoff
        OnlineCalendarEventType.SHIP -> WarmPaperPalette.DotJoined
        OnlineCalendarEventType.RECEIPT -> WarmPaperPalette.CalendarReceipt
    }
    val round = type == OnlineCalendarEventType.OPEN || type == OnlineCalendarEventType.RECEIPT
    Box(Modifier.size(7.dp).rotate(if (type == OnlineCalendarEventType.CUTOFF) 45f else 0f)
        .background(color, RoundedCornerShape(if (round) 50 else 10)))
}

@Composable
internal fun OnlineGroupBuyCalendarView(
    activities: List<GroupBuyActivity>,
    orders: List<GroupBuyOrder>,
    merchantNames: Map<String, String>,
    todayEpochDay: Long,
    zoneId: ZoneId,
    predictedSessions: List<PredictedSession> = emptyList(),
    onOpenActivity: (GroupBuyActivity) -> Unit,
    modifier: Modifier = Modifier,
    dayState: MutableState<Long> = rememberSaveable { mutableStateOf(todayEpochDay) },
) {
    val c = calendarColors()
    val model = remember(activities, orders, merchantNames, predictedSessions, todayEpochDay, zoneId) {
        OnlineGroupBuyCalendar.build(activities, orders, merchantNames, todayEpochDay, zoneId,
            predictedSessions = predictedSessions)
    }
    val byId = remember(activities) { activities.associateBy { it.id } }
    var enabled by rememberSaveable {
        mutableStateOf(OnlineGroupBuyCalendar.DEFAULT_ENABLED_TYPES.map { it.name })
    }
    var selectedDay by dayState
    var mode by rememberSaveable { mutableStateOf(OnlineCalendarViewMode.MONTH) }
    val filtered = remember(model, enabled) {
        OnlineGroupBuyCalendar.applyFilter(model, OnlineCalendarEventType.entries.filter { it.name in enabled }.toSet())
    }
    val schedule = remember(filtered) { filtered.known.groupBy { it.dayEpochDay } }
    Column(modifier.fillMaxWidth().background(c.paper), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CalendarFullScreenLink(online = true)
        Row {
            OnlineCalendarViewMode.entries.forEach { entry ->
                CalendarTab(entry.label, "online_cal_mode_${entry.name}", mode == entry) { mode = entry }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OnlineCalendarEventType.entries.forEach { type ->
                val active = type.name in enabled
                val shape = RoundedCornerShape(9.dp)
                Row(Modifier.weight(if (type.label.length > 2) 1.45f else 1f)
                    .heightIn(min = 36.dp).testTag("online_cal_filter_${type.name}")
                    .background(if (active) c.card else Color.Transparent, shape)
                    .then(if (active) Modifier.border(1.dp, c.line, shape) else Modifier.drawBehind {
                        drawRoundRect(c.line, cornerRadius = CornerRadius(9.dp.toPx()),
                            style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(4.dp.toPx(), 3.dp.toPx()),
                            )))
                    }).toggleable(active) {
                        enabled = if (it) enabled + type.name else enabled - type.name
                    }, horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    EventMark(type)
                    Text(type.label, color = if (active) c.ink else c.muted, fontSize = 12.sp,
                        textDecoration = if (active) TextDecoration.None else TextDecoration.LineThrough,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        CalendarGrid(selectedDay, todayEpochDay, mode == OnlineCalendarViewMode.WEEK, "online",
            { selectedDay = it }) { day ->
            schedule[day].orEmpty().flatMap { it.events }.map { it.type }.distinct().forEach { EventMark(it) }
        }
        @Composable
        fun eventRow(event: OnlineCalendarEvent) {
            val activity = byId[event.activityId]
            val canOpen = activity != null && !event.predicted && !event.canceled
            Row(Modifier.fillMaxWidth().calendarRule(c.line)
                .clickable(enabled = canOpen) { activity?.let(onOpenActivity) }.padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                com.campuseats.ui.components.FoodArtImage(
                    input = com.campuseats.foodart.FoodArtInput(
                        merchantId = event.merchantId,
                        merchant = merchantNames[event.merchantId].orEmpty(),
                        item = event.orderItems.firstOrNull()?.name.orEmpty(),
                        dish = event.summary,
                    ),
                    modifier = Modifier.size(46.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(merchantNames[event.merchantId] ?: "商家已删除", fontWeight = FontWeight.Bold, color = c.ink)
                    if (event.summary.isNotBlank()) Text(event.summary, color = c.muted, fontSize = 13.sp)
                    if (event.orderItems.isNotEmpty()) {
                        var expanded by remember(event.orderId, event.activityId, event.type) { mutableStateOf(false) }
                        Text(
                            event.orderItems.joinToString("、") { "${it.name}×${it.quantity}" },
                            color = c.ink,
                            maxLines = if (expanded) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (event.orderItems.size > 2) {
                            Text(
                                if (expanded) "收起" else "展开全部 ${event.orderItems.size} 项",
                                modifier = Modifier.clickable { expanded = !expanded },
                                color = c.green,
                                fontSize = 13.sp,
                            )
                        }
                        Text("待收 ${event.orderItems.sumOf { it.quantity }} 件", color = c.green, fontSize = 13.sp)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        EventMark(event.type)
                        Text(event.type.label, color = c.green, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    when {
                        event.canceled -> Text("本期取消", color = c.hot)
                        event.estimated || event.predicted -> Text("预计", color = c.muted)
                    }
                    event.epochMillis?.let { Text(formatLocalTimeShort(it, zoneId).orEmpty(), color = c.muted) }
                    event.etaEndEpochDay?.let { Text("至 ${calendarStamp(it)}", color = c.muted, fontSize = 12.sp) }
                }
                if (canOpen) Text("›", color = c.muted)
            }
        }
        CalendarHeading(selectedDay, todayEpochDay)
        if (schedule[selectedDay].isNullOrEmpty()) {
            Text("这天没有符合筛选的日程", Modifier.fillMaxWidth().testTag("online_cal_empty")
                .calendarRule(c.line).padding(vertical = 18.dp).wrapContentWidth(), color = c.muted)
        }
        schedule.forEach { (day, groups) ->
            if (day != null && day >= selectedDay) {
                if (day != selectedDay) CalendarHeading(day, todayEpochDay)
                groups.forEach { group ->
                    Column(Modifier.testTag("online_cal_group_${group.merchantId}_$day")) {
                        group.events.forEach { eventRow(it) }
                    }
                }
            }
        }
        if (filtered.pendingTime.isNotEmpty()) {
            Text("时间待定", color = c.ink, fontWeight = FontWeight.Bold)
            filtered.pendingTime.forEach { eventRow(it) }
        }
        if (filtered.shipPending.isNotEmpty()) {
            Text("发货待定", color = c.ink, fontWeight = FontWeight.Bold)
            filtered.shipPending.forEach { eventRow(it) }
        }
    }
}
