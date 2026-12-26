package com.campuseats.ui.home

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.campuseats.core.Clock
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyTimes
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealSlot
import com.campuseats.storage.nextActivityChange
import com.campuseats.ui.groupbuy.ActivityFoodArt
import java.time.ZoneId
import kotlinx.coroutines.delay

/** 活动阶段不依赖数据库写入。回到前台立即刷新，前台仅等到下一次阶段变化或跨日。 */
@Composable
internal fun rememberActivityStageTime(activities: List<GroupBuyActivity>, clock: Clock): Long {
    var now by remember(activities, clock) { mutableLongStateOf(clock.nowEpochMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(activities, clock, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = clock.nowEpochMillis()
                val next = nextActivityChange(activities, clock, now)
                delay((next - clock.nowEpochMillis()).coerceAtLeast(1L))
            }
        }
    }
    return now
}

/**
 * 先展示最早截单的校园团餐。没有截单时间的场次放在最后。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeBookableMealsSection(
    activities: List<GroupBuyActivity>,
    merchantNames: Map<String, String>,
    todayEpochDay: Long,
    zoneId: ZoneId,
    onOpenActivity: (GroupBuyActivity) -> Unit,
    onOpenAll: () -> Unit,
    targetLabel: String = "全部可订",
    otherCount: Int = 0,
    onFilter: (@Composable (dismiss: () -> Unit) -> Unit)? = null,
    pickupPointName: (String?) -> String? = { null },
) {
    if (activities.isEmpty() && onFilter == null) return
    val visible = activities.sortedBy { it.cutoffAtEpochMillis ?: Long.MAX_VALUE }
    var filtering by rememberSaveable { mutableStateOf(false) }
    if (filtering) onFilter?.invoke { filtering = false }

    Column(Modifier.fillMaxWidth().testTag("home_bookable_meals")) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("开团速览", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (onFilter != null) {
                TextButton(
                    onClick = { filtering = true },
                    modifier = Modifier.testTag("home_group_filter"),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.textButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                ) {
                    Text(targetLabel, style = MaterialTheme.typography.labelMedium)
                    Text("${visible.size} 场", Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelMedium)
                    Text(" ⌄")
                }
            }
            TextButton(onClick = onOpenAll, modifier = Modifier.testTag("home_bookable_view_all")) {
                Text("查看全部 ›", color = MaterialTheme.colorScheme.secondary)
            }
        }
        if (otherCount > 0) {
            Text("其他餐次可订 $otherCount 场", style = MaterialTheme.typography.labelMedium)
        }
        if (visible.isEmpty()) HomeBookableMealsFoldedEmpty(targetLabel)
        val cardWidth = 216.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.2f)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            visible.forEach { activity ->
                Card(
                    onClick = { onOpenActivity(activity) },
                    modifier = Modifier
                        .width(cardWidth)
                        .fillMaxHeight()
                        .testTag("home_bookable_meal_${activity.id}"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BookableMealInfo(
                            activity, todayEpochDay, zoneId,
                            pickupPointName(activity.pickupPointId) ?: activity.pickupPointRaw,
                        )
                        Text(
                            merchantNames[activity.merchantId] ?: "商家已删除",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (activity.summary.isNotBlank()) {
                            Text(
                                activity.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CampusMealFilter(
    today: Long,
    selected: HomeMeal?,
    onChange: (HomeMeal?) -> Unit,
    dismiss: () -> Unit,
) {
    MealTargetPickerSheet(
        title = "筛选校园团餐",
        todayEpochDay = today,
        selected = selected,
        availableSlots = CampusMealSlot.entries.map { MealSlot.valueOf(it.name) },
        tagPrefix = "bookable",
        showAll = true,
        onSelect = { picked ->
            onChange(picked)
            dismiss()
        },
        onShowAll = {
            onChange(null)
            dismiss()
        },
        onDismiss = dismiss,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookableMealInfo(
    activity: GroupBuyActivity,
    todayEpochDay: Long,
    zoneId: ZoneId,
    pickupPoint: String?,
) {
    val dayLabel = HomeGroupSummary.displayMealDate(activity, zoneId)?.let {
        HomeGroupSummary.mealDayLabel(it.toEpochDay(), todayEpochDay)
    }
    val slotLabel = if (activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
        activity.mealSlot?.displayName ?: "未指定"
    } else null
    val cutoffLabel = activity.cutoffAtEpochMillis
        ?.let { (if (activity.cutoffIsEstimated) "预计截单 " else "截单 ") + GroupBuyTimes.instantText(it, zoneId) }
        ?: GroupBuyTimes.cutoffMissingLabel(activity.bookingState)

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        ActivityFoodArt(activity)
        Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                dayLabel?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                slotLabel?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Text(
                text = cutoffLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (activity.cutoffAtEpochMillis != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("home_bookable_cutoff_${activity.id}"),
            )
            activity.pickupAtEpochMillis?.let {
                Text("取餐 ${GroupBuyTimes.instantText(it, zoneId)}", style = MaterialTheme.typography.bodySmall)
            }
            pickupPoint?.takeIf { it.isNotBlank() }?.let { point ->
                Text(
                    text = "取餐 $point",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("home_bookable_pickup_${activity.id}"),
                )
            }
        }
    }
}

@Composable
private fun HomeBookableMealsFoldedEmpty(targetLabel: String) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_bookable_meals_empty"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "${targetLabel}暂无可订团餐",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "对应日期和餐段的活动会显示在这里",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
