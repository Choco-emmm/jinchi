package com.campuseats.ui.groupbuy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.CampusCalendarGroup
import com.campuseats.storage.CampusCalendarStatus
import com.campuseats.storage.CampusCalendarViewMode
import com.campuseats.storage.CampusMealCalendar
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealSlot
import com.campuseats.ui.home.HomeMeal
import java.time.ZoneId

/**
 * B18 校园团餐日历视图：本地活动按「用餐日 + 餐段」归场展示。
 *
 * 浏览（切换今天 / 明天 / 后天、周 / 月）只改内部状态，不会带回翻牌目标；
 * 只有点某场活动的「去翻这顿」才通过 [onPickMeal] 把日期与餐段交回宿主。
 * 视图只读本地活动，不写入系统日历。
 */
@Composable
internal fun CampusMealCalendarView(
    activities: List<GroupBuyActivity>,
    merchantNames: Map<String, String>,
    todayEpochDay: Long,
    zoneId: ZoneId,
    onOpenActivity: (GroupBuyActivity) -> Unit,
    onPickMeal: (HomeMeal) -> Unit,
    modifier: Modifier = Modifier,
    nowEpochMillis: Long = System.currentTimeMillis(),
    isHistory: (GroupBuyActivity) -> Boolean = { it.isClosed },
) {
    val model = remember(activities, nowEpochMillis, zoneId, isHistory) {
        CampusMealCalendar.build(activities, nowEpochMillis, zoneId, isHistory)
    }

    // 快捷定位偏移：0 今天、1 明天、2 后天；null 表示展示全部。
    var quickOffset by rememberSaveable { mutableStateOf<Int?>(null) }
    var mode by rememberSaveable { mutableStateOf(CampusCalendarViewMode.WEEK) }

    val selectedDay = quickOffset?.let { todayEpochDay + it }
    val visible = remember(model, selectedDay) {
        CampusMealCalendar.filterByDay(model, selectedDay)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CalendarQuickRow(
            quickOffset = quickOffset,
            onQuickChange = { quickOffset = it },
            mode = mode,
            onModeChange = { mode = it },
        )

        if (visible.totalCount == 0) {
            Text(
                text = "当前范围暂无可订团餐",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("calendar_empty"),
            )
        } else {
            visible.known.forEach { group ->
            CalendarGroupCard(
                group = group,
                merchantNames = merchantNames,
                todayEpochDay = todayEpochDay,
                zoneId = zoneId,
                onOpenActivity = onOpenActivity,
                onPickMeal = onPickMeal,
            )
        }

        if (visible.datePending.isNotEmpty()) {
            Text(
                text = "日期待定",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("calendar_date_pending_header"),
            )
            visible.datePending.forEach { group ->
                CalendarGroupCard(
                    group = group,
                    merchantNames = merchantNames,
                    todayEpochDay = todayEpochDay,
                    zoneId = zoneId,
                    onOpenActivity = onOpenActivity,
                    onPickMeal = onPickMeal,
                    datePending = true,
                )
            }
        }
        }
    }
}

@Composable
private fun CalendarQuickRow(
    quickOffset: Int?,
    onQuickChange: (Int?) -> Unit,
    mode: CampusCalendarViewMode,
    onModeChange: (CampusCalendarViewMode) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val quickLabels = listOf(0 to "今天", 1 to "明天", 2 to "后天")
        quickLabels.forEach { (offset, label) ->
            FilterChip(
                selected = quickOffset == offset,
                onClick = { onQuickChange(if (quickOffset == offset) null else offset) },
                label = { Text(label) },
                modifier = Modifier.testTag("calendar_quick_$label"),
            )
        }
        FilterChip(
            selected = quickOffset == null,
            onClick = { onQuickChange(null) },
            label = { Text("全部") },
            modifier = Modifier.testTag("calendar_quick_all"),
        )
        CampusCalendarViewMode.entries.forEach { entry ->
            FilterChip(
                selected = mode == entry,
                onClick = { onModeChange(entry) },
                label = { Text(entry.label) },
                modifier = Modifier.testTag("calendar_mode_${entry.name}"),
            )
        }
    }
}

@Composable
private fun CalendarGroupCard(
    group: CampusCalendarGroup,
    merchantNames: Map<String, String>,
    todayEpochDay: Long,
    zoneId: ZoneId,
    onOpenActivity: (GroupBuyActivity) -> Unit,
    onPickMeal: (HomeMeal) -> Unit,
    datePending: Boolean = false,
) {
    val day = group.dayEpochDay
    val slot = group.slot
    val dayLabel = day?.let { HomeGroupSummary.mealDayLabel(it, todayEpochDay) } ?: "日期待定"
    val slotLabel = slot?.displayName ?: "餐次待定"
    val withinWindow = day != null && CampusMealCalendar.isWithinPicker(day, todayEpochDay)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$slotLabel · $dayLabel",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "已跟 ${group.joinedCount} · 其他 ${group.otherCount}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        group.items.forEach { item ->
            val activity = item.activity
            Card(
                onClick = { onOpenActivity(activity) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("calendar_card_${activity.id}"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(item.status)
                            Text(
                                text = item.status.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = statusColor(item.status),
                            )
                        }
                        Text(
                            text = activity.summary.ifBlank { merchantNames[activity.merchantId] ?: "商家已删除" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = merchantNames[activity.merchantId] ?: "商家已删除",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    val canPick = !datePending && day != null && slot != null && withinWindow
                    if (!withinWindow && day != null) {
                        Text(
                            text = "超出可选范围",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("calendar_out_of_range_${activity.id}"),
                        )
                    } else {
                        TextButton(
                            onClick = {
                                if (day != null && slot != null) {
                                    onPickMeal(HomeMeal(day, slot.toMealSlot()))
                                }
                            },
                            enabled = canPick,
                            modifier = Modifier.testTag("calendar_pick_${activity.id}"),
                        ) {
                            Text("去翻这顿")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusDot(status: CampusCalendarStatus) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(statusColor(status)),
    )
}

@Composable
private fun statusColor(status: CampusCalendarStatus) = when (status) {
    CampusCalendarStatus.JOINED -> MaterialTheme.colorScheme.primary
    CampusCalendarStatus.UPCOMING, CampusCalendarStatus.CUTOFF, CampusCalendarStatus.CLOSED -> MaterialTheme.colorScheme.onSurfaceVariant
    CampusCalendarStatus.PENDING -> MaterialTheme.colorScheme.tertiary
    CampusCalendarStatus.BOOKABLE -> MaterialTheme.colorScheme.secondary
}

private fun CampusMealSlot.toMealSlot(): MealSlot = when (this) {
    CampusMealSlot.BREAKFAST -> MealSlot.BREAKFAST
    CampusMealSlot.LUNCH -> MealSlot.LUNCH
    CampusMealSlot.DINNER -> MealSlot.DINNER
}
