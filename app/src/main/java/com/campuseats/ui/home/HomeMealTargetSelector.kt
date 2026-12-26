package com.campuseats.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealSlot
import java.io.Serializable
import java.time.LocalDate

internal data class HomeMeal(val day: Long, val slot: MealSlot) : Serializable {
    fun label(today: Long): String =
        HomeGroupSummary.mealDayLabel(day, today) + slot.displayName
}

/**
 * 今日页翻牌卡的目标餐次入口：只显示当前选择，日期和餐段在底部弹层里分两步选。
 */
@Composable
internal fun MealTargetButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "⌄",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 共享的餐次选择底部弹层。日期栏只切换浏览日期，点餐段才提交选择。
 *
 * @param tagPrefix 测试 tag 前缀，例如 meal_target / bookable。
 * @param showAll 团餐筛选额外保留「全部可订」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MealTargetPickerSheet(
    title: String,
    todayEpochDay: Long,
    selected: HomeMeal?,
    availableSlots: List<MealSlot>,
    tagPrefix: String,
    showAll: Boolean = false,
    availableDays: List<Long>? = null,
    availableSlotsForDay: ((Long) -> List<MealSlot>)? = null,
    onSelect: (HomeMeal) -> Unit,
    onShowAll: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        MealTargetPickerContent(
            title = title,
            todayEpochDay = todayEpochDay,
            selected = selected,
            availableSlots = availableSlots,
            tagPrefix = tagPrefix,
            showAll = showAll,
            availableDays = availableDays,
            availableSlotsForDay = availableSlotsForDay,
            onSelect = onSelect,
            onShowAll = onShowAll,
        )
    }
}

@Composable
internal fun MealTargetPickerContent(
    title: String,
    todayEpochDay: Long,
    selected: HomeMeal?,
    availableSlots: List<MealSlot>,
    tagPrefix: String,
    showAll: Boolean = false,
    /** 仅展示这些真实可用日期；null 时沿用今天起 7 天。 */
    availableDays: List<Long>? = null,
    /** 按浏览日期返回可用餐段；null 时沿用全局 [availableSlots]。 */
    availableSlotsForDay: ((Long) -> List<MealSlot>)? = null,
    onSelect: (HomeMeal) -> Unit,
    onShowAll: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val dayList: List<Long> = availableDays?.takeIf { it.isNotEmpty() }
        ?: (todayEpochDay..todayEpochDay + 6).toList()
    var browsingDay by remember(selected?.day, todayEpochDay, dayList) {
        mutableLongStateOf((selected?.day ?: dayList.first()).coerceIn(dayList.first(), dayList.last()))
    }
    val browsingDate = LocalDate.ofEpochDay(browsingDay)
    val dayOffset = browsingDay - todayEpochDay
    val dayLabel = when {
        dayOffset == 0L -> "今天"
        dayOffset == 1L -> "明天"
        dayOffset in 2L..6L -> browsingDate.dayOfWeek.chineseLabel()
        else -> browsingDate.dayOfMonth.toString()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "${browsingDate.monthValue}月${browsingDate.dayOfMonth}日 · $dayLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            dayList.forEachIndexed { index, epochDay ->
                val date = LocalDate.ofEpochDay(epochDay)
                val offset = epochDay - todayEpochDay
                val topLabel = when (offset) {
                    0L -> "今天"
                    1L -> "明天"
                    else -> date.dayOfWeek.chineseLabel()
                }
                val active = browsingDay == epochDay
                val background = if (active) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                }
                val foreground = if (active) {
                    MaterialTheme.colorScheme.onSecondary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(background)
                        .selectable(
                            selected = active,
                            role = Role.Button,
                            onClick = { browsingDay = epochDay },
                        )
                        .testTag("${tagPrefix}_date_$index")
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = topLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (active) foreground else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = date.dayOfMonth.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = foreground,
                        maxLines = 1,
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        val slotsForDay = availableSlotsForDay?.invoke(browsingDay) ?: availableSlots
        val slotCount = slotsForDay.size + if (showAll) 1 else 0
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = LocalDensity.current.fontScale > 1.3f || slotCount > 4
            if (stacked) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showAll) {
                        MealSlotChoice(
                            label = "全部可订",
                            selected = selected == null,
                            onClick = { onShowAll?.invoke() },
                            modifier = Modifier.fillMaxWidth().testTag("${tagPrefix}_all"),
                        )
                    }
                    slotsForDay.forEach { slot ->
                        MealSlotChoice(
                            label = slot.displayName,
                            selected = selected?.day == browsingDay && selected.slot == slot,
                            onClick = { onSelect(HomeMeal(browsingDay, slot)) },
                            modifier = Modifier.fillMaxWidth().testTag("${tagPrefix}_slot_${slot.name.lowercase()}"),
                        )
                    }
                }
            } else {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                FlowRow(
                    maxItemsInEachRow = if (slotCount == 4 && maxWidth < 344.dp * LocalDensity.current.fontScale) 2 else 4,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showAll) {
                        MealSlotChoice(
                            label = "全部可订",
                            selected = selected == null,
                            onClick = { onShowAll?.invoke() },
                            modifier = Modifier.weight(1f).testTag("${tagPrefix}_all"),
                        )
                    }
                    slotsForDay.forEach { slot ->
                        MealSlotChoice(
                            label = slot.displayName,
                            selected = selected?.day == browsingDay && selected.slot == slot,
                            onClick = { onSelect(HomeMeal(browsingDay, slot)) },
                            modifier = Modifier.weight(1f).testTag("${tagPrefix}_slot_${slot.name.lowercase()}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MealSlotChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val foreground = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .selectable(
                selected = selected,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

private fun java.time.DayOfWeek.chineseLabel(): String = when (this) {
    java.time.DayOfWeek.MONDAY -> "周一"
    java.time.DayOfWeek.TUESDAY -> "周二"
    java.time.DayOfWeek.WEDNESDAY -> "周三"
    java.time.DayOfWeek.THURSDAY -> "周四"
    java.time.DayOfWeek.FRIDAY -> "周五"
    java.time.DayOfWeek.SATURDAY -> "周六"
    java.time.DayOfWeek.SUNDAY -> "周日"
}