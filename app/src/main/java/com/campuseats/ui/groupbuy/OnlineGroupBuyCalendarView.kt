package com.campuseats.ui.groupbuy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.OnlineCalendarEvent
import com.campuseats.storage.OnlineCalendarEventType
import com.campuseats.storage.OnlineCalendarGroup
import com.campuseats.storage.OnlineCalendarModel
import com.campuseats.storage.OnlineGroupBuyCalendar
import com.campuseats.storage.PredictedSession
import com.campuseats.storage.formatLocalTimeShort
import com.campuseats.ui.components.JinchiCard
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 线上日历视图模式：月历 / 收成一周。 */
enum class OnlineCalendarViewMode(val label: String) {
    MONTH("月历"),
    WEEK("周历"),
}

/**
 * B20 线上团购日历：月历 + 从今天起的连续日程。
 *
 * 只读本地活动 / 订单派生事件，不写系统日历；浏览位置与勾选在视图切换间保留。
 */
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
) {
    val model = remember(activities, orders, predictedSessions, todayEpochDay, zoneId) {
        OnlineGroupBuyCalendar.build(
            activities = activities,
            orders = orders,
            merchantNames = merchantNames,
            todayEpochDay = todayEpochDay,
            zoneId = zoneId,
            predictedSessions = predictedSessions,
        )
    }

    var enabledTypes by rememberSaveable { mutableStateOf(OnlineGroupBuyCalendar.DEFAULT_ENABLED_TYPES) }
    // 默认选中「今天」，保留「全部日期」入口查看所有日程。
    var selectedDay by rememberSaveable { mutableStateOf<Long?>(todayEpochDay) }
    var mode by rememberSaveable { mutableStateOf(OnlineCalendarViewMode.MONTH) }
    var expandedKeys by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }

    val filtered = remember(model, enabledTypes) {
        OnlineGroupBuyCalendar.applyFilter(model, enabledTypes)
    }

    val eventsByDay = remember(filtered) {
        filtered.known.flatMap { it.events }.groupBy { it.epochDay ?: Long.MAX_VALUE }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 四类事件独立筛选：默认高亮开团 / 发货 / 到货，截单按需勾选。
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OnlineCalendarEventType.entries.forEach { type ->
                FilterChip(
                    selected = type in enabledTypes,
                    onClick = {
                        enabledTypes = if (type in enabledTypes) {
                            enabledTypes - type
                        } else {
                            enabledTypes + type
                        }
                    },
                    label = { Text(type.label) },
                    modifier = Modifier.testTag("online_cal_filter_${type.name}"),
                )
            }
        }

        CalendarGrid(
            eventsByDay = eventsByDay,
            todayEpochDay = todayEpochDay,
            selectedDay = selectedDay,
            mode = mode,
            onSelectDay = { selectedDay = it },
            onShowAllDays = { selectedDay = null },
            onModeChange = { mode = it },
            onPrevious = {
                val anchor = LocalDate.ofEpochDay(selectedDay ?: todayEpochDay)
                selectedDay = if (mode == OnlineCalendarViewMode.WEEK) {
                    anchor.minusWeeks(1).toEpochDay()
                } else {
                    anchor.minusMonths(1).withDayOfMonth(1).toEpochDay()
                }
            },
            onNext = {
                val anchor = LocalDate.ofEpochDay(selectedDay ?: todayEpochDay)
                selectedDay = if (mode == OnlineCalendarViewMode.WEEK) {
                    anchor.plusWeeks(1).toEpochDay()
                } else {
                    anchor.plusMonths(1).withDayOfMonth(1).toEpochDay()
                }
            },
        )

        ScheduleList(
            model = filtered,
            selectedDay = selectedDay,
            todayEpochDay = todayEpochDay,
            zoneId = zoneId,
            expandedKeys = expandedKeys,
            onToggleExpand = { key ->
                expandedKeys = if (key in expandedKeys) expandedKeys - key else expandedKeys + key
            },
            onOpenActivity = { activityId ->
                activities.firstOrNull { it.id == activityId }?.let(onOpenActivity)
            },
        )
    }
}

@Composable
private fun CalendarGrid(
    eventsByDay: Map<Long, List<OnlineCalendarEvent>>,
    todayEpochDay: Long,
    selectedDay: Long?,
    mode: OnlineCalendarViewMode,
    onSelectDay: (Long) -> Unit,
    onShowAllDays: () -> Unit,
    onModeChange: (OnlineCalendarViewMode) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val anchor = LocalDate.ofEpochDay(selectedDay ?: todayEpochDay)
    val days = remember(anchor, mode) {
        if (mode == OnlineCalendarViewMode.WEEK) {
            val monday = anchor.minusDays(anchor.dayOfWeek.value - 1L)
            (0 until 7).map { monday.plusDays(it.toLong()) }
        } else {
            val month = YearMonth.from(anchor)
            val first = month.atDay(1)
            val leading = first.dayOfWeek.value - 1
            val blanks = (0 until leading).map { null }
            val daysInMonth = (1..month.lengthOfMonth()).map { first.withDayOfMonth(it) }
            val trailing = (7 - (leading + month.lengthOfMonth()) % 7) % 7
            blanks + daysInMonth + List(trailing) { null }
        }
    }
    val monthLabel = YearMonth.from(anchor).format(DateTimeFormatter.ofPattern("yyyy年M月"))

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious, modifier = Modifier.testTag("online_cal_prev")) {
                Icon(Icons.Default.ChevronLeft, contentDescription = if (mode == OnlineCalendarViewMode.WEEK) "上一周" else "上一月")
            }
            Text(monthLabel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            IconButton(onClick = onNext, modifier = Modifier.testTag("online_cal_next")) {
                Icon(Icons.Default.ChevronRight, contentDescription = if (mode == OnlineCalendarViewMode.WEEK) "下一周" else "下一月")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OnlineCalendarViewMode.entries.forEach { entry ->
                FilterChip(
                    selected = mode == entry,
                    onClick = { onModeChange(entry) },
                    label = { Text(entry.label) },
                    modifier = Modifier.testTag("online_cal_mode_${entry.name}"),
                )
            }
            FilterChip(
                selected = selectedDay == null,
                onClick = onShowAllDays,
                label = { Text("全部日期") },
                modifier = Modifier.testTag("online_cal_all_days"),
            )
        }

        // 在窄屏上让星期和日期同步滚动，避免相邻日期的点击区域重叠。
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gridWidth = maxOf(maxWidth, 48.dp * 7)
            Column(Modifier.horizontalScroll(rememberScrollState()).width(gridWidth)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    listOf("一", "二", "三", "四", "五", "六", "日").forEach { label ->
                        Text(
                            label,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 每周一行；月历 6 行，周历 1 行。
                days.chunked(7).forEach { week ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        week.forEach { day ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (day != null) {
                                    val epochDay = day.toEpochDay()
                                    val isToday = epochDay == todayEpochDay
                                    val isSelected = epochDay == selectedDay
                                    val events = eventsByDay[epochDay].orEmpty()
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("online_day_$epochDay")
                                            .semantics {
                                                selected = isSelected
                                                contentDescription = buildString {
                                                    append("${day.monthValue}月${day.dayOfMonth}日")
                                                    if (isToday) append("，今天")
                                                    events.groupingBy { it.type }.eachCount().forEach { (type, count) ->
                                                        append("，${type.label}${count}项")
                                                    }
                                                }
                                            }
                                            .clickable { onSelectDay(epochDay) }
                                            .padding(4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isSelected) {
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)),
                                            )
                                        }
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(
                                                day.dayOfMonth.toString(),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal,
                                                color = when {
                                                    isSelected -> MaterialTheme.colorScheme.onPrimary
                                                    isToday -> MaterialTheme.colorScheme.primary
                                                    else -> MaterialTheme.colorScheme.onSurface
                                                },
                                            )
                                            if (events.isNotEmpty()) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                                    events.distinctBy { it.type }.forEach { event ->
                                                        Box(
                                                            modifier = Modifier
                                                                .size(6.dp)
                                                                .background(eventColor(event.type), RoundedCornerShape(50)),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScheduleList(
    model: OnlineCalendarModel,
    selectedDay: Long?,
    todayEpochDay: Long,
    zoneId: ZoneId,
    expandedKeys: Set<String>,
    onToggleExpand: (String) -> Unit,
    onOpenActivity: (String) -> Unit,
) {
    val visibleGroups = if (selectedDay != null) {
        model.known.filter { it.dayEpochDay == selectedDay }
    } else {
        model.known
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (visibleGroups.isEmpty() && model.pendingTime.isEmpty() && model.shipPending.isEmpty()) {
            Text(
                "所选条件下暂无线上日程",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("online_cal_empty"),
            )
        }

        visibleGroups.forEach { group ->
            DayGroupCard(
                group = group,
                todayEpochDay = todayEpochDay,
                zoneId = zoneId,
                expanded = group.key in expandedKeys,
                onToggleExpand = { onToggleExpand(group.key) },
                onOpenActivity = onOpenActivity,
            )
        }

        if (model.pendingTime.isNotEmpty()) {
            Text("时间待定", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            model.pendingTime.forEach { event ->
                PendingEventCard(event = event, onOpenActivity = onOpenActivity)
            }
        }

        if (model.shipPending.isNotEmpty()) {
            Text("发货待定", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            model.shipPending.forEach { event ->
                PendingEventCard(event = event, onOpenActivity = onOpenActivity)
            }
        }
    }
}

@Composable
private fun DayGroupCard(
    group: OnlineCalendarGroup,
    todayEpochDay: Long,
    zoneId: ZoneId,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenActivity: (String) -> Unit,
) {
    val dayLabel = group.dayEpochDay?.let { HomeGroupSummary.mealDayLabel(it, todayEpochDay) } ?: "时间待定"
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("online_cal_group_${group.merchantId}_${group.dayEpochDay}"),
    ) {
        JinchiCard(onClick = null, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        dayLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        group.merchantName ?: "商家已删除",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.testTag("online_cal_toggle_${group.dayEpochDay}_${group.merchantId}"),
                ) {
                    Text(
                        if (expanded) "收起" else "展开 ${group.events.size} 项",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            if (expanded) {
                group.events.forEach { event ->
                    EventRow(event = event, zoneId = zoneId, onOpenActivity = onOpenActivity)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.events.distinctBy { it.type }.forEach { event ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(8.dp).background(eventColor(event.type), RoundedCornerShape(50)),
                            )
                            Text(event.type.label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun PendingEventCard(
    event: OnlineCalendarEvent,
    onOpenActivity: (String) -> Unit,
) {
    JinchiCard(
        onClick = { onOpenActivity(event.activityId) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(8.dp).background(eventColor(event.type), RoundedCornerShape(50)))
                Text(event.type.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                event.summary.ifBlank { "线上团购" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (event.orderItems.isNotEmpty()) {
                Text(
                    event.orderItems.joinToString("、") { "${it.name}×${it.quantity}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EventRow(event: OnlineCalendarEvent, zoneId: ZoneId, onOpenActivity: (String) -> Unit) {
    val clickable = !event.predicted && !event.canceled
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (clickable) Modifier.clickable { onOpenActivity(event.activityId) } else Modifier),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(8.dp).background(eventColor(event.type), RoundedCornerShape(50)))
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    event.type.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when {
                    event.canceled -> Text(
                        "本期取消",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    event.predicted -> Text(
                        "预计",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                event.summary.ifBlank { "线上团购" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (event.orderItems.isNotEmpty()) {
                Text(
                    event.orderItems.joinToString("、") { "${it.name}×${it.quantity}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        event.epochMillis?.let { millis ->
            Text(
                formatLocalTimeShort(millis, zoneId).orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        event.etaEndEpochDay?.let { end ->
            Text(
                "至 ${LocalDate.ofEpochDay(end).format(DateTimeFormatter.ofPattern("M月d日"))}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun eventColor(type: OnlineCalendarEventType) = when (type) {
    OnlineCalendarEventType.OPEN -> MaterialTheme.colorScheme.secondary
    OnlineCalendarEventType.CUTOFF -> MaterialTheme.colorScheme.onSurfaceVariant
    OnlineCalendarEventType.SHIP -> MaterialTheme.colorScheme.primary
    OnlineCalendarEventType.RECEIPT -> MaterialTheme.colorScheme.tertiary
}

private val OnlineCalendarGroup.key: String
    get() = "${dayEpochDay ?: "pending"}|$merchantId"
