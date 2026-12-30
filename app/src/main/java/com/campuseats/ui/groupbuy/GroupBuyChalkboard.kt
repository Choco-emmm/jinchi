package com.campuseats.ui.groupbuy

import com.campuseats.ui.theme.WarmPaperPalette
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import com.campuseats.storage.MealBookingWindow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.storage.ActivityStage
import com.campuseats.storage.ActivityStageRules
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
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

internal class GroupPaper(dark: Boolean) {
    val paper = if (dark) WarmPaperPalette.PaperDark else WarmPaperPalette.PaperLight
    val card = if (dark) WarmPaperPalette.CardDark else WarmPaperPalette.CardLight
    val line = if (dark) WarmPaperPalette.LineDark else WarmPaperPalette.LineLight
    val ink = if (dark) WarmPaperPalette.InkDark else WarmPaperPalette.InkLight
    val muted = if (dark) WarmPaperPalette.MutedDark else WarmPaperPalette.MutedLight
    val green = if (dark) WarmPaperPalette.GreenDark else WarmPaperPalette.GreenLight
    val hot = if (dark) WarmPaperPalette.HotDark else WarmPaperPalette.HotLight
    val yellow = if (dark) WarmPaperPalette.PaleDark else WarmPaperPalette.PaleLight
    val mint = if (dark) WarmPaperPalette.MintDark else WarmPaperPalette.MintLight
}

@Composable
internal fun groupPaper(): GroupPaper {
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    return remember(dark) { GroupPaper(dark) }
}

@Composable
internal fun PaperDivider(notches: Boolean = false) {
    val p = groupPaper()
    Spacer(Modifier.fillMaxWidth().height(1.dp).drawBehind {
        drawLine(p.line, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
        if (notches) for (x in listOf(0f, size.width)) {
            drawCircle(p.line, 9.dp.toPx(), Offset(x, 0f))
            drawCircle(p.paper, 8.dp.toPx(), Offset(x, 0f))
        }
    })
}

@Composable
internal fun PaperButton(onClick: () -> Unit, modifier: Modifier = Modifier,
                         content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val edge = WarmPaperPalette.ActionEdge
    val shape = RoundedCornerShape(14.dp)
    Button(onClick = onClick, shape = shape, border = BorderStroke(1.5.dp, edge),
        colors = ButtonDefaults.buttonColors(containerColor = WarmPaperPalette.ActionOrange, contentColor = edge),
        modifier = modifier.padding(bottom = 2.dp).drawBehind {
            drawRoundRect(edge, topLeft = Offset(0f, 2.dp.toPx()), size = size,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()))
        }, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CutoffRuleSheet(activity: GroupBuyActivity, zone: ZoneId,
                             dismiss: () -> Unit, save: (Int) -> Unit) {
    var time by remember(activity.id) {
        mutableStateOf(activity.cutoffAtEpochMillis?.let { compactTimeText(it, zone) }.orEmpty())
    }
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = groupPaper().paper) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("改截单规律", style = MaterialTheme.typography.titleLarge)
            Text("${activity.mealSlot?.displayName.orEmpty()} · 只更新按规律推算的场次，群里明确的截单时间保持不变。")
            OutlinedTextField(time, { time = it }, singleLine = true, label = { Text("截单时间 HH:mm") })
            val minute = MealBookingWindow.parseMinute(time)
            Button(onClick = { minute?.let(save) }, enabled = minute != null) { Text("保存并重算") }
        }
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
            .heightIn(min = 32.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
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
                        text = "搜商家、群名或活动",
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
