package com.campuseats.ui.merchant

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.storage.ActivityStageRules
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.MerchantActiveActivitySummary
import com.campuseats.ui.components.StatusPill
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 商家详情「正在开的团」区块：展示该商家可订中 / 临近截单 / 待开订 / 待核实的活动；
 * 已跟团且仍有在途订单的线上团购也保留详情入口。
 */
@Composable
fun MerchantActiveActivitiesSection(
    merchantId: String,
    activities: List<GroupBuyActivity>,
    ordersByActivity: Map<String, List<GroupBuyOrder>>,
    nowEpochMillis: Long,
    importedOrderIds: Set<String> = emptySet(),
    onOpenActivity: (GroupBuyActivity) -> Unit,
) {
    val visible = activities.filter { activity ->
        activity.merchantId == merchantId &&
            MerchantActiveActivitySummary.isVisible(
                activity = activity,
                orders = ordersByActivity[activity.id].orEmpty(),
                importedOrderIds = importedOrderIds,
                nowMillis = nowEpochMillis,
            )
    }
    if (visible.isEmpty()) return

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("merchant_active_activities_section"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "正在开的团",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("merchant_active_activities_header"),
                )
                Text(
                    text = "${visible.size} 场",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            visible.forEachIndexed { index, activity ->
                val stage = ActivityStageRules.derive(activity, nowEpochMillis)
                val orders = ordersByActivity[activity.id].orEmpty()
                val inTransit = if (activity.activityMode == com.campuseats.storage.GroupBuyActivityMode.ONLINE_GROUP_BUY) {
                    orders.filter { it.isInTransit(importedOrderIds) }.sumOf { it.itemCount }
                } else 0
                val awaitingImport = if (activity.activityMode == com.campuseats.storage.GroupBuyActivityMode.ONLINE_GROUP_BUY) {
                    orders.filter { it.awaitingPantryImport(importedOrderIds) }.sumOf { it.itemCount }
                } else 0
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenActivity(activity) }
                        .testTag("merchant_active_activity_$index"),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = activity.summary.ifBlank { activity.title(orders) },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = activity.title(orders),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusPill(
                        text = when {
                            inTransit > 0 -> "在途 $inTransit 件"
                            awaitingImport > 0 -> "待入库 $awaitingImport 件"
                            else -> stage.displayName
                        },
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
    }
}

private val ACTIVITY_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun MerchantActivityStrips(
    merchantId: String,
    activities: List<GroupBuyActivity>,
    ordersByActivity: Map<String, List<GroupBuyOrder>>,
    nowEpochMillis: Long,
    zoneId: ZoneId,
    importedOrderIds: Set<String> = emptySet(),
    onOpenActivity: (GroupBuyActivity) -> Unit,
) {
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
    val visible = activities
        .filter { activity ->
            activity.merchantId == merchantId && (
                MerchantActiveActivitySummary.isVisible(
                    activity = activity,
                    orders = ordersByActivity[activity.id].orEmpty(),
                    importedOrderIds = importedOrderIds,
                    nowMillis = nowEpochMillis,
                ) || (activity.cutoffAtEpochMillis ?: activity.openAtEpochMillis)?.let {
                    Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate() == today
                } == true
            )
        }
        .take(3)
    if (visible.isEmpty()) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("merchant_activity_strips"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        visible.forEachIndexed { index, activity ->
            val stage = ActivityStageRules.derive(activity, nowEpochMillis)
            val orders = ordersByActivity[activity.id].orEmpty()
            val refMillis = activity.pickupAtEpochMillis ?: activity.cutoffAtEpochMillis ?: activity.openAtEpochMillis
            val dayLabel = refMillis?.let {
                when (Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate()) {
                    today -> "今天"
                    today.plusDays(1) -> "明天"
                    today.minusDays(1) -> "昨天"
                    else -> Instant.ofEpochMilli(it).atZone(zoneId).format(DateTimeFormatter.ofPattern("M/d"))
                }
            }.orEmpty()
            val statusText = if (activity.isClosed) "已截单" else stage.displayName
            val header = listOf(dayLabel, activity.title(orders))
                .filter { it.isNotBlank() }
                .joinToString(" ") + " · $statusText"
            val cutoffLabel = if (activity.cutoffIsEstimated) "按规律截单" else "截单"
            val cutoffTime = activity.cutoffAtEpochMillis?.let {
                Instant.ofEpochMilli(it).atZone(zoneId).format(ACTIVITY_TIME_FORMATTER)
            } ?: "待定"
            Surface(
                color = Paper.mint,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenActivity(activity) }
                    .testTag("merchant_activity_strip_$index"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = header,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Paper.green,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (activity.summary.isNotBlank()) {
                            Text(
                                text = activity.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = Paper.green,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = "$cutoffLabel\n$cutoffTime",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Paper.hot,
                        textAlign = TextAlign.End,
                    )
                    Text("›", color = Paper.green, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
