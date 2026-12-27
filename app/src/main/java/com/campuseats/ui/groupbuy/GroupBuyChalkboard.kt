package com.campuseats.ui.groupbuy

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.ActivityListSegment
import com.campuseats.storage.ActivityStage
import com.campuseats.storage.ActivityStageRules
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyTimes
import com.campuseats.ui.theme.LocalSemanticColors
import com.campuseats.ui.theme.tabularNumerals
import java.time.ZoneId

/** 临近截单黑板触发窗口（分钟）。 */
internal const val CHALKBOARD_URGENT_MINUTES = 30L

/**
 * 筛选需要上开团黑板的临近截单活动：
 * 仅保留未关闭、未跟团、未跳过、非预计截单且距截单 0..30 分钟内的可订活动，按截单先后排序。
 */
internal fun findUrgentChalkboardActivities(
    activities: List<GroupBuyActivity>,
    nowEpochMillis: Long,
    zoneId: ZoneId,
): List<GroupBuyActivity> = activities
    .asSequence()
    .filter { it.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL }
    .filter { !it.isClosed }
    .filter { it.disposition != GroupBuyDisposition.JOINED && it.disposition != GroupBuyDisposition.SKIPPED }
    .filter { !it.cutoffIsEstimated && it.cutoffAtEpochMillis != null }
    .filter { ActivityStageRules.derive(it, nowEpochMillis, zoneId) == ActivityStage.BOOKABLE }
    .filter {
        val left = (it.cutoffAtEpochMillis!! - nowEpochMillis) / 60_000L
        left in 0L..CHALKBOARD_URGENT_MINUTES
    }
    .sortedBy { it.cutoffAtEpochMillis }
    .toList()

private val COMPACT_TIME_FORMATTER: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("HH:mm")

internal fun compactTimeText(epochMillis: Long, zoneId: ZoneId): String =
    java.time.Instant.ofEpochMilli(epochMillis).atZone(zoneId).format(COMPACT_TIME_FORMATTER)

/**
 * Q14 开团黑板：仅在存在临近截单活动时渲染，无紧急活动时直接读列表不占首屏高度。
 */
@Composable
internal fun GroupBuyChalkboard(
    urgentActivities: List<GroupBuyActivity>,
    merchantNames: Map<String, String>,
    pickupPointName: (String?) -> String?,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    onOpenActivity: (GroupBuyActivity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val first = urgentActivities.firstOrNull() ?: return
    val semantic = LocalSemanticColors.current
    val cutoff = first.cutoffAtEpochMillis ?: return
    val minutesLeft = ((cutoff - nowEpochMillis) / 60_000L).coerceAtLeast(0L)
    val merchantName = merchantNames[first.merchantId] ?: "团餐商家"
    val shape = RoundedCornerShape(10.dp)
    val pointsText = if (first.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
        first.offeredPickupPointIds.mapNotNull(pickupPointName).take(2).joinToString("、")
    } else {
        ""
    }
    val metaLine = buildList {
        add(if (minutesLeft <= 0L) "即将截单" else "${minutesLeft} 分钟后截单")
        add("截单 ${compactTimeText(cutoff, zoneId)}")
        first.pickupAtEpochMillis?.let { add("取 ${compactTimeText(it, zoneId)}") }
    }.joinToString(" · ")

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 3.dp),
    ) {
        // 底部硬边偏移，复现 follow.html 的手账黑板质感
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(y = 3.dp)
                .clip(shape)
                .background(semantic.chalkboardBorder),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(semantic.chalkboard)
                .border(BorderStroke(1.5.dp, semantic.chalkboardBorder), shape)
                .clickable { onOpenActivity(first) }
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("group_chalkboard"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val modeText = if (first.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
                        first.mealSlot?.displayName ?: "团餐"
                    } else {
                        "线上团购"
                    }
                    Text(
                        text = "$modeText · 临近截单",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = semantic.chalkboardAccent,
                    )
                    if (urgentActivities.size > 1) {
                        Text(
                            text = "共 ${urgentActivities.size} 场",
                            style = MaterialTheme.typography.labelSmall.tabularNumerals(),
                            color = semantic.onChalkboard.copy(alpha = 0.8f),
                        )
                    }
                }
                Text(
                    text = merchantName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = semantic.onChalkboard,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelMedium.tabularNumerals(),
                    fontWeight = FontWeight.SemiBold,
                    color = semantic.chalkboardAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (pointsText.isNotBlank()) {
                    Text(
                        text = "取餐：$pointsText",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.onChalkboard.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ActivityFoodArt(activity = first, orders = emptyList())
        }
    }
}

/**
 * Q6 / Q16 单行筛选与视图切换条：
 * 将全部活动、类型切换、餐次/日期筛选与列表/团餐日历/团购日历收拢为一行文字控件，减少胶囊堆积。
 */
@Composable
internal fun GroupBuyFilterStrip(
    segment: ActivityListSegment,
    selectedMode: GroupBuyActivityMode?,
    showModeFilter: Boolean,
    showMealFilter: Boolean,
    mealFilterText: String,
    activeViewTag: String,
    onSelectAllSegment: () -> Unit,
    onSelectMode: (GroupBuyActivityMode?) -> Unit,
    onOpenMealFilter: () -> Unit,
    onSelectView: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("group_filter_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showModeFilter) {
            InlineTextToggle(
                label = "全部",
                selected = selectedMode == null,
                onClick = { onSelectMode(null) },
                tag = "filter_mode_ALL",
            )
            GroupBuyActivityMode.entries.forEach { mode ->
                InlineTextToggle(
                    label = if (mode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL) "团餐" else "团购",
                    selected = selectedMode == mode,
                    onClick = { onSelectMode(mode) },
                    tag = "filter_mode_${mode.name}",
                )
            }
        }
        InlineTextToggle(
            label = "全部活动",
            selected = segment == ActivityListSegment.ALL,
            onClick = onSelectAllSegment,
            tag = "segment_ALL",
        )
        if (showMealFilter) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onOpenMealFilter)
                    .padding(horizontal = 2.dp, vertical = 5.dp)
                    .testTag("group_meal_filter"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = mealFilterText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(14.dp)
                .background(MaterialTheme.colorScheme.outlineVariant),
        )
        InlineTextToggle(
            label = "列表",
            selected = activeViewTag == "group_view_list",
            onClick = { onSelectView("group_view_list") },
            tag = "group_view_list",
        )
        InlineTextToggle(
            label = "团餐日历",
            selected = activeViewTag == "section_view_calendar",
            onClick = { onSelectView("section_view_calendar") },
            tag = "section_view_calendar",
        )
        InlineTextToggle(
            label = "团购日历",
            selected = activeViewTag == "group_view_calendar",
            onClick = { onSelectView("group_view_calendar") },
            tag = "group_view_calendar",
        )
    }
}

@Composable
private fun InlineTextToggle(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier
            .testTag(tag)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) activeColor else inactiveColor,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .width(16.dp)
                .height(2.dp)
                .background(if (selected) activeColor else activeColor.copy(alpha = 0f)),
        )
    }
}

/**
 * 紧凑单行搜索栏：保留清晰可见入口，避免占满大块垂直高度挤走首屏活动。
 */
@Composable
internal fun GroupBuyCompactSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = "搜索商家 / 别名 / 群名 / 摘要",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activity_search"),
                )
            }
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(20.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "清空搜索",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}
