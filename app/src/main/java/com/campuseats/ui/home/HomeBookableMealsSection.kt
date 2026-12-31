package com.campuseats.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.FoodArtSource
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.LocalFoodArt
import java.time.Instant
import java.time.format.DateTimeFormatter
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
    val visible = remember(activities) { activities.sortedBy { it.cutoffAtEpochMillis ?: Long.MAX_VALUE } }
    var expanded by rememberSaveable(targetLabel) { mutableStateOf(false) }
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
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        if (otherCount > 0) {
            Text("其他餐次可订 $otherCount 场", style = MaterialTheme.typography.labelMedium)
        }
        if (visible.isEmpty()) HomeBookableMealsFoldedEmpty(targetLabel)
        val previewCount = 2
        val rows = if (expanded) visible else visible.take(previewCount)
        rows.forEachIndexed { index, activity ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BookableMealRow(
                activity, merchantNames[activity.merchantId] ?: "商家已删除", todayEpochDay, zoneId,
                pickupPointName(activity.pickupPointId) ?: activity.pickupPointRaw,
                onClick = { onOpenActivity(activity) },
            )
        }
        if (visible.size > previewCount) {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.align(Alignment.CenterHorizontally).testTag("home_bookable_expand"),
            ) {
                Text(if (expanded) "收起场次" else "展开其余 ${visible.size - previewCount} 场")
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

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookableMealRow(
    activity: GroupBuyActivity,
    name: String,
    todayEpochDay: Long,
    zoneId: ZoneId,
    pickupPoint: String?,
    onClick: () -> Unit,
) {
    val mealDay = HomeGroupSummary.displayMealDate(activity, zoneId)?.toEpochDay()
    val cutoffLabel = activity.cutoffAtEpochMillis?.let { epoch ->
        val time = Instant.ofEpochMilli(epoch).atZone(zoneId)
        val cutoffDay = time.toLocalDate().toEpochDay()
        // A tomorrow meal can close today. Show the cutoff day only when it differs.
        val prefix = if (mealDay == cutoffDay) "" else HomeGroupSummary.mealDayLabel(cutoffDay, todayEpochDay)
        prefix + (if (activity.cutoffIsEstimated) "预计截单 " else "截单 ") + time.format(clockFormat)
    } ?: GroupBuyTimes.cutoffMissingLabel(activity.bookingState)
    val pickupTime = activity.pickupAtEpochMillis?.let { Instant.ofEpochMilli(it).atZone(zoneId).format(clockFormat) }
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().testTag("home_bookable_meal_${activity.id}")
            .clickable(role = Role.Button, onClickLabel = "查看开团详情", onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val art = FoodArtInput(merchantId = activity.merchantId.takeIf { it.isNotBlank() }, dish = activity.summary)
        val choices = LocalFoodArt.current
        val picture = remember(art, choices) {
            if (choices.resolve(art).source != FoodArtSource.FALLBACK) art
            else com.campuseats.ui.eat.posterCategoryArt("", activity.summary)
        }
        if (choices.resolve(picture).source == FoodArtSource.FALLBACK) {
            Box(
                Modifier.size(38.dp).background(scheme.secondaryContainer, CircleShape).clearAndSetSemantics { },
                contentAlignment = Alignment.Center,
            ) {
                val title = name.trim().ifEmpty { "店" }
                Text(title.substring(0, title.offsetByCodePoints(0, 1)), color = scheme.onSecondaryContainer,
                    style = MaterialTheme.typography.titleSmall)
            }
        } else FoodArtImage(picture, Modifier.size(38.dp))
        BoxWithConstraints(Modifier.weight(1f)) {
            val stacked = maxWidth < 245.dp * LocalDensity.current.fontScale || cutoffLabel.length > 11
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!stacked) Cutoff(activity, cutoffLabel)
                }
                if (stacked) Cutoff(activity, cutoffLabel)
                androidx.compose.material3.ProvideTextStyle(
                    MaterialTheme.typography.bodySmall.copy(color = scheme.onSurfaceVariant),
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        mealDay?.let { Text(HomeGroupSummary.mealDayLabel(it, todayEpochDay)) }
                        if (activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
                            Text(activity.mealSlot?.displayName ?: "未指定")
                        }
                        pickupTime?.let { Text("取餐 $it") }
                        pickupPoint?.takeIf { it.isNotBlank() }?.let { point ->
                            Text(if (pickupTime == null) "取餐 $point" else point,
                                Modifier.testTag("home_bookable_pickup_${activity.id}"),
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Cutoff(activity: GroupBuyActivity, label: String) {
    Text(
        label, Modifier.testTag("home_bookable_cutoff_${activity.id}"),
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        color = if (activity.cutoffAtEpochMillis != null) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
