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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import com.campuseats.R

internal val LocalGroupCalendarNavigator = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }

@Composable
internal fun CalendarFullScreenLink(online: Boolean) {
    val navigate = LocalGroupCalendarNavigator.current ?: return
    Text("全屏查看日历  ↗", Modifier.clickable { navigate(online) }.padding(8.dp),
        color = calendarColors().hot, fontWeight = FontWeight.Bold)
}

internal class CalendarColors(dark: Boolean) {
    val ink = if (dark) WarmPaperPalette.InkDark else WarmPaperPalette.InkLight
    val paper = if (dark) WarmPaperPalette.PaperDark else WarmPaperPalette.PaperLight
    val card = if (dark) WarmPaperPalette.CardDark else WarmPaperPalette.CardLight
    val line = if (dark) WarmPaperPalette.LineDark else WarmPaperPalette.LineLight
    val muted = if (dark) WarmPaperPalette.MutedDark else WarmPaperPalette.MutedLight
    val green = if (dark) WarmPaperPalette.GreenDark else WarmPaperPalette.GreenLight
    val hot = if (dark) WarmPaperPalette.HotDark else WarmPaperPalette.HotLight
    val pale = if (dark) WarmPaperPalette.PaleDark else WarmPaperPalette.PaleLight
    val gold = WarmPaperPalette.Gold
    val orange = WarmPaperPalette.Orange
    val darkInk = WarmPaperPalette.InkLight
}

@Composable
internal fun calendarColors(): CalendarColors {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return remember(dark) { CalendarColors(dark) }
}

internal fun Modifier.calendarRule(color: Color, active: Boolean = false) = drawWithContent {
    drawContent()
    val width = if (active) 3.dp.toPx() else 1.dp.toPx()
    val y = size.height - width / 2
    drawLine(color, Offset(0f, y), Offset(size.width, y), width,
        pathEffect = if (active) null else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
}

@Composable
internal fun CalendarArt(online: Boolean, description: String? = null) {
    val id = when {
        description == null && online -> R.drawable.food_b06_toast_thick_square
        description == null -> R.drawable.food_c04_dumpling_boiled
        online && "可颂" in description -> R.drawable.food_b10_croissant
        online && "贝果" in description -> R.drawable.food_b04_bagel_filled
        online -> R.drawable.food_b01_rice_bread_plain
        "沙拉" in description || "轻食" in description -> R.drawable.food_w05_salad
        "鸡" in description -> R.drawable.food_r08_chicken
        else -> R.drawable.food_r01_rice_ball
    }
    Image(painterResource(id), contentDescription = null,
        modifier = Modifier.size(if (description == null) 36.dp else 50.dp))
}

@Composable
internal fun GroupBuyCalendarScreen(
    activities: List<GroupBuyActivity>,
    orders: List<GroupBuyOrder>,
    merchantNames: Map<String, String>,
    todayEpochDay: Long,
    nowEpochMillis: Long,
    zoneId: ZoneId,
    onBack: () -> Unit,
    onOpenActivity: (GroupBuyActivity) -> Unit,
    preferOnline: Boolean = false,
    predictions: List<PredictedSession> = emptyList(),
) {
    val c = calendarColors()
    var online by rememberSaveable { mutableStateOf(preferOnline) }
    val campusDay = rememberSaveable { mutableStateOf(todayEpochDay) }
    val onlineDay = rememberSaveable { mutableStateOf(todayEpochDay) }
    val views = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize().background(c.paper).safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("←", Modifier.clickable(onClick = onBack).semantics { contentDescription = "返回" }
                .padding(10.dp), color = c.ink, fontSize = 24.sp)
            Text("开团日历", Modifier.weight(1f), color = c.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("回今天", Modifier.clickable {
                (if (online) onlineDay else campusDay).value = todayEpochDay
            }.padding(10.dp), color = c.hot, fontWeight = FontWeight.Bold)
        }
        val shape = RoundedCornerShape(15.dp)
        Row(Modifier.drawBehind {
            drawRoundRect(c.ink, topLeft = Offset(0f, 2.dp.toPx()), cornerRadius = CornerRadius(15.dp.toPx()))
        }.background(c.card, shape).border(1.dp, c.ink, shape).padding(4.dp)) {
            listOf(false, true).forEach { web ->
                val active = online == web
                Row(Modifier.weight(1f).background(if (active) c.gold else Color.Transparent, RoundedCornerShape(11.dp))
                    .selectable(active, role = Role.Tab) { online = web }.heightIn(min = 42.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CalendarArt(web)
                    Text(if (web) "线上团购" else "校园团餐", color = if (active) c.darkInk else c.ink,
                        fontWeight = FontWeight.Bold)
                }
            }
        }
        CompositionLocalProvider(LocalGroupCalendarNavigator provides null) {
            views.SaveableStateProvider(online) {
                val scroll = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)
                if (online) {
                    OnlineGroupBuyCalendarView(activities, orders, merchantNames, todayEpochDay, zoneId,
                        predictions, onOpenActivity, scroll, onlineDay)
                } else {
                    CampusMealCalendarView(activities, merchantNames, todayEpochDay, zoneId, onOpenActivity,
                        scroll, nowEpochMillis, dayState = campusDay)
                }
            }
        }
    }
}

internal fun calendarStamp(day: Long): String = LocalDate.ofEpochDay(day).run { "${monthValue}月${dayOfMonth}日" }

@Composable
internal fun CalendarHeading(day: Long, today: Long) {
    val label = when (day - today) {
        -1L -> "昨天"
        0L -> "今天"
        1L -> "明天"
        2L -> "后天"
        else -> "周" + "一二三四五六日"[LocalDate.ofEpochDay(day).dayOfWeek.value - 1]
    }
    Text("${calendarStamp(day)} · $label", color = calendarColors().ink, fontSize = 18.sp,
        fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
}

@Composable
internal fun RowScope.CalendarTab(label: String, tag: String, active: Boolean, select: () -> Unit) {
    val c = calendarColors()
    Box(Modifier.weight(1f).testTag(tag).selectable(active, role = Role.Tab, onClick = select)
        .calendarRule(if (active) c.orange else c.line, active).heightIn(min = 42.dp), Alignment.Center) {
        Text(label, color = if (active) c.ink else c.muted, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun CalendarGrid(
    selected: Long,
    today: Long,
    week: Boolean,
    prefix: String,
    select: (Long) -> Unit,
    matrix: (@Composable (Long) -> Unit)? = null,
    showMonth: (() -> Unit)? = null,
    marks: @Composable (Long) -> Unit = {},
) {
    val c = calendarColors()
    val date = LocalDate.ofEpochDay(selected)
    val start = if (week) date.minusDays(date.dayOfWeek.value - 1L) else date.withDayOfMonth(1)
    val shape = RoundedCornerShape(11.dp)
    Column(Modifier.fillMaxWidth().background(c.card, shape).border(1.dp, c.line, shape).padding(5.dp)) {
        Row(Modifier.fillMaxWidth().calendarRule(c.line), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            @Composable
            fun arrow(next: Boolean) {
                val step = if (next) 1L else -1L
                val direction = if (next) "next" else "prev"
                Text(if (next) "→" else "←", Modifier.size(44.dp).testTag("${prefix}_cal_$direction").semantics {
                    contentDescription = (if (next) "下一" else "上一") + if (week) "周" else "月"
                }.clickable {
                    select((if (week) date.plusWeeks(step) else start.plusMonths(step)).toEpochDay())
                }.wrapContentSize(), color = c.ink, fontSize = 24.sp)
            }
            arrow(false)
            Text("${date.year}年${date.monthValue}月" + if (showMonth != null) " ⌄" else "",
                if (showMonth == null) Modifier else Modifier.clickable(onClick = showMonth).padding(8.dp),
                color = c.ink, fontWeight = FontWeight.Bold)
            arrow(true)
        }
        Spacer(Modifier.height(6.dp))
        if (matrix != null) {
            matrix(start.toEpochDay())
        } else {
            Row {
                "一二三四五六日".forEach {
                    Box(Modifier.weight(1f), Alignment.Center) { Text(it.toString(), color = c.muted, fontSize = 12.sp) }
                }
            }
            val offset = start.dayOfWeek.value - 1
            val count = if (week) 7 else date.lengthOfMonth()
            repeat((offset + count + 6) / 7) { row ->
                Row {
                    repeat(7) { column ->
                        val index = row * 7 + column - offset
                        if (index !in 0 until count) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            val day = start.toEpochDay() + index
                            val active = selected == day
                            Column(Modifier.weight(1f).heightIn(min = 42.dp)
                                .background(if (active) c.gold else Color.Transparent, RoundedCornerShape(10.dp))
                                .testTag("${prefix}_day_$day").semantics { contentDescription = calendarStamp(day) }
                                .selectable(active) { select(day) },
                                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (day == today) "今" else LocalDate.ofEpochDay(day).dayOfMonth.toString(),
                                    color = if (active) c.darkInk else c.ink, fontWeight = FontWeight.Bold)
                                Row(Modifier.height(9.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) { marks(day) }
                            }
                        }
                    }
                }
            }
        }
    }
}
