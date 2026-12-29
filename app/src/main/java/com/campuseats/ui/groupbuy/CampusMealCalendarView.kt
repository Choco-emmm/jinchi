package com.campuseats.ui.groupbuy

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
import com.campuseats.ui.theme.WarmPaperPalette
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap

@Composable
internal fun CampusMealCalendarView(
    activities: List<GroupBuyActivity>,
    merchantNames: Map<String, String>,
    todayEpochDay: Long,
    zoneId: ZoneId,
    onOpenActivity: (GroupBuyActivity) -> Unit,
    modifier: Modifier = Modifier,
    nowEpochMillis: Long,
    isHistory: (GroupBuyActivity) -> Boolean = { it.isClosed },
    dayState: MutableState<Long> = rememberSaveable { mutableStateOf(todayEpochDay) },
) {
    val c = calendarColors()
    val model = remember(activities, nowEpochMillis, zoneId, isHistory) {
        CampusMealCalendar.build(activities, nowEpochMillis, zoneId, isHistory)
    }
    val groups = remember(model) { model.known.groupBy { it.dayEpochDay } }
    var mode by rememberSaveable { mutableStateOf(CampusCalendarViewMode.NEAR) }
    var slot by rememberSaveable { mutableStateOf(CampusMealSlot.LUNCH) }
    var day by dayState
    val near = CampusCalendarViewMode.NEAR.range(todayEpochDay)!!
    LaunchedEffect(mode, todayEpochDay) {
        if (mode == CampusCalendarViewMode.NEAR && day !in near) day = todayEpochDay
    }
    val meals = groups[day].orEmpty().associateBy { it.slot }
    Column(modifier.fillMaxWidth().background(c.paper), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CalendarFullScreenLink(online = false)
        Row {
            listOf(CampusCalendarViewMode.NEAR, CampusCalendarViewMode.WEEK, CampusCalendarViewMode.MONTH).forEach {
                CalendarTab(it.label, "calendar_mode_${it.name}", mode == it) {
                    if (it == CampusCalendarViewMode.NEAR && day !in near) day = todayEpochDay
                    mode = it
                }
            }
        }
        if (mode == CampusCalendarViewMode.NEAR) {
            Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                near.forEach { target ->
                    val label = listOf("今天", "明天", "后天")[(target - todayEpochDay).toInt()]
                    val active = target == day
                    val count = groups[target].orEmpty().sumOf { it.items.size }
                    val shape = RoundedCornerShape(11.dp)
                    Column(Modifier.weight(1f).testTag("calendar_quick_$label")
                        .background(if (active) c.pale else c.card, shape)
                        .border(1.dp, if (active) c.ink else c.line, shape)
                        .drawBehind {
                            for (x in listOf(size.width * .2f, size.width * .8f)) {
                                drawLine(c.ink, Offset(x, -4.dp.toPx()), Offset(x, 4.dp.toPx()), 4.dp.toPx(), StrokeCap.Round)
                            }
                        }.selectable(active) { day = target }.padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text(calendarStamp(target), color = c.ink, fontSize = 13.sp)
                        Text(if (count == 0) "暂无团餐" else "$count 场", color = c.muted, fontSize = 12.sp)
                    }
                }
            }
        } else if (mode == CampusCalendarViewMode.WEEK) {
            CalendarGrid(day, todayEpochDay, true, "campus", { day = it },
                matrix = { monday ->
                    CampusMatrix(monday, todayEpochDay, day, slot, groups) { target, meal ->
                        day = target
                        slot = meal
                    }
                }, showMonth = { mode = CampusCalendarViewMode.MONTH })
        } else {
            CalendarGrid(day, todayEpochDay, false, "campus", { day = it }) { target ->
                groups[target].orEmpty().take(3).forEach {
                    Box(Modifier.size(6.dp).background(if (it.joinedCount > 0) WarmPaperPalette.DotJoined else c.orange,
                        RoundedCornerShape(50)))
                }
            }
        }
        CalendarHeading(day, todayEpochDay)
        Row {
            CampusMealSlot.entries.forEach { meal ->
                val count = meals[meal]?.items?.size ?: 0
                CalendarTab("${meal.displayName} $count", "calendar_slot_${meal.name}", slot == meal) { slot = meal }
            }
        }
        @Composable
        fun rows(group: CampusCalendarGroup) {
            group.items.sortedByDescending { it.joined }.forEach { item ->
                val activity = item.activity
                Row(Modifier.fillMaxWidth().testTag("calendar_card_${activity.id}")
                    .clickable { onOpenActivity(activity) }.calendarRule(c.line).padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.campuseats.ui.components.FoodArtImage(
                        input = com.campuseats.foodart.FoodArtInput(
                            merchantId = activity.merchantId,
                            merchant = merchantNames[activity.merchantId].orEmpty(),
                            dish = activity.summary,
                        ),
                        modifier = Modifier.size(46.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(merchantNames[activity.merchantId] ?: "商家已删除", color = c.ink, fontWeight = FontWeight.Bold)
                        val cutoff = activity.cutoffAtEpochMillis?.let { "${formatLocalTimeShort(it, zoneId)} 截单" } ?: "截单待定"
                        val point = activity.pickupPointRaw?.takeIf { it.isNotBlank() }
                        Text(listOfNotNull(cutoff, point).joinToString(" · "), color = c.muted, fontSize = 13.sp)
                        if (activity.summary.isNotBlank()) Text(activity.summary, color = c.ink, fontSize = 13.sp)
                    }
                    Text(if (item.joined) "✓ 已跟团" else item.status.label,
                        color = if (item.joined || item.status == CampusCalendarStatus.BOOKABLE) c.green else c.muted,
                        fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("›", color = c.muted)
                }
            }
        }
        val selected = meals[slot]
        if (selected == null) Text("这餐暂无团餐", Modifier.testTag("calendar_empty"), color = c.muted)
        else rows(selected)
        meals[null]?.let {
            Text("餐次待定", color = c.ink)
            rows(it)
        }
        if (model.datePending.isNotEmpty()) {
            Text("日期待定", Modifier.testTag("calendar_date_pending_header"), color = c.ink)
            model.datePending.forEach { rows(it) }
        }
    }
}

@Composable
private fun CampusMatrix(
    monday: Long,
    today: Long,
    selected: Long,
    slot: CampusMealSlot,
    groups: Map<Long?, List<CampusCalendarGroup>>,
    select: (Long, CampusMealSlot) -> Unit,
) {
    val c = calendarColors()
    Row(Modifier.fillMaxWidth().testTag("calendar_matrix")) {
        Column(Modifier.weight(1f)) {
            Spacer(Modifier.height(64.dp))
            CampusMealSlot.entries.forEach {
                Box(Modifier.fillMaxWidth().height(44.dp).calendarRule(c.line), Alignment.Center) {
                    Text(it.displayName.take(1), fontWeight = FontWeight.Bold, color = c.ink)
                }
            }
        }
        repeat(7) { index ->
            val day = monday + index
            val highlighted = day == selected
            Column(Modifier.weight(1f).testTag("calendar_column_$day")
                .semantics { this.selected = highlighted }
                .background(if (highlighted) c.pale else Color.Transparent, RoundedCornerShape(9.dp))) {
                Column(Modifier.fillMaxWidth().height(64.dp).testTag("campus_day_$day")
                    .selectable(highlighted) { select(day, slot) }.calendarRule(c.line),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.height(22.dp), Alignment.Center) {
                        Text("一二三四五六日"[index].toString(), color = c.muted, fontSize = 12.sp)
                    }
                    Box(Modifier.height(42.dp), Alignment.Center) {
                        Text(if (day == today) "今" else LocalDate.ofEpochDay(day).dayOfMonth.toString(),
                            color = c.ink, fontWeight = FontWeight.Bold)
                    }
                }
                CampusMealSlot.entries.forEach { meal ->
                    val active = highlighted && meal == slot
                    val group = groups[day]?.find { it.slot == meal }
                    val items = group?.items.orEmpty()
                    val joined = group?.joinedCount ?: 0
                    val open = items.count { it.status == CampusCalendarStatus.BOOKABLE }
                    val closed = items.count { it.status == CampusCalendarStatus.CUTOFF || it.status == CampusCalendarStatus.CLOSED }
                    val count = when {
                        joined > 0 -> joined
                        open > 0 -> open
                        else -> closed
                    }
                    val symbol = when {
                        joined > 0 -> "✓"
                        open > 0 -> "●"
                        else -> "○"
                    }
                    Box(
                        Modifier.fillMaxWidth().height(44.dp).testTag("calendar_cell_${day}_${meal.name}")
                            .semantics { contentDescription = "${calendarStamp(day)}${meal.displayName} ${items.size} 场" }
                            .calendarRule(c.line)
                            .selectable(active) { select(day, meal) }
                            .padding(horizontal = 3.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            Modifier.fillMaxWidth().height(40.dp)
                                .background(if (active) c.gold.copy(alpha = 0.28f) else Color.Transparent, RoundedCornerShape(8.dp))
                                .then(
                                    if (active) Modifier.border(1.dp, c.line, RoundedCornerShape(8.dp))
                                    else Modifier,
                                ),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val tint = if (active) c.ink else if (joined + open > 0) c.green else c.muted
                            if (count > 0) Text("$symbol$count", color = tint, fontSize = 12.sp, lineHeight = 15.sp)
                            if (items.size > count) Text("+${items.size - count}", color = tint, fontSize = 11.sp, lineHeight = 14.sp)
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.SpaceEvenly) {
        listOf("✓ 已跟团", "● 可订", "○ 已截单", "+ 其他场次").forEach {
            Text(it, color = c.muted, fontSize = 12.sp)
        }
    }
}
