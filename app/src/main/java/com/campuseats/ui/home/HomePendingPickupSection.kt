package com.campuseats.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyTimes
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.ui.groupbuy.ActivityFoodArt
import java.time.ZoneId

/**
 * 首页独立「待取餐」提示：与「现在可订」区块分开判断。
 * - 校园团餐已跟团且未结束时直接展示，支持一键「已取餐 / 结束」；
 * - 历史跟团订单与线上团购订单保持兼容回显，点击进入活动详情 / 编辑。
 * - 同类多条时默认折叠，先展示最急的一条（时间、地点、下一步动作），其余收入展开区；
 *   折叠与展开都保留原有打开活动、标记已取餐的操作路径。
 */
@Composable
fun HomePendingPickupSection(
    entries: List<PendingPickupEntry>,
    todayEpochDay: Long,
    zoneId: ZoneId,
    pickupPointName: (String?) -> String? = { null },
    onOpenActivity: (GroupBuyActivity) -> Unit,
    onCompleteCampusActivity: (String) -> Unit = {},
) {
    if (entries.isEmpty()) return

    val visible = entries
    var expanded by rememberSaveable { mutableStateOf(false) }
    val rows = if (visible.size <= 1 || expanded) visible else visible.take(1)

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_pending_pickup"),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 2.dp)) {
            rows.forEach { entry ->
                when (entry) {
                    is PendingPickupEntry.CampusActivityEntry -> CampusPendingPickupRow(
                        entry = entry,
                        todayEpochDay = todayEpochDay,
                        zoneId = zoneId,
                        pickupPointName = pickupPointName,
                        onOpen = { onOpenActivity(entry.activity) },
                        onComplete = { onCompleteCampusActivity(entry.activity.id) },
                    )
                    is PendingPickupEntry.LegacyOrderEntry -> LegacyPendingPickupRow(
                        entry = entry,
                        todayEpochDay = todayEpochDay,
                        pickupPointName = pickupPointName,
                        onClick = { entry.activity?.let(onOpenActivity) },
                    )
                }
            }
            if (visible.size > 1) {
                PickupExpandToggle(
                    collapsedCount = visible.size - 1,
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                )
            }
        }
    }
}

@Composable
private fun PickupExpandToggle(
    collapsedCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_pending_pickup_expand"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onToggle) {
            Text(
                text = if (expanded) "收起" else "还有 ${collapsedCount} 项待取餐 · 展开",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun CampusPendingPickupRow(
    entry: PendingPickupEntry.CampusActivityEntry,
    todayEpochDay: Long,
    zoneId: ZoneId,
    pickupPointName: (String?) -> String?,
    onOpen: () -> Unit,
    onComplete: () -> Unit,
) {
    val activity = entry.activity
    val dayLabel = HomeGroupSummary.displayMealDate(activity, zoneId)?.let {
        HomeGroupSummary.mealDayLabel(it.toEpochDay(), todayEpochDay)
    }
    val slotLabel = activity.mealSlot
        ?.takeIf { activity.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL }
        ?.displayName
    val pickupLabel = entry.actualPickupPoint?.name
        ?: pickupPointName(activity.actualPickupPointId)
    val pickupTimeLabel = activity.pickupAtEpochMillis?.let {
        "取餐 ${GroupBuyTimes.instantText(it, zoneId)}"
    }
    val legacySummary = if (entry.legacyOrders.isNotEmpty()) {
        val itemsText = entry.legacyOrders
            .flatMap { it.items }
            .joinToString("、") { "${it.name}×${it.quantity}" }
        val totalCents = entry.legacyOrders.sumOf { it.effectiveTotalCents }
        buildString {
            if (itemsText.isNotBlank()) {
                append(itemsText)
                append(" · ")
            }
            append("实付 ${Money.formatYuan(totalCents)}")
        }
    } else {
        null
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 6.dp)
            .testTag("home_pending_pickup_${activity.id}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (LocalDensity.current.fontScale < 1.3f) ActivityFoodArt(activity, entry.legacyOrders)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            PickupHeading(dayLabel, slotLabel, pickupTimeLabel, pickupLabel)
            Text(entry.merchantName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            activity.pickupNote?.takeIf { it.isNotBlank() }?.let { note ->
                Text(
                    text = "取餐速记：$note",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            legacySummary?.let { summary ->
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Button(
            contentPadding = PaddingValues(horizontal = 12.dp),
            onClick = onComplete,
            modifier = Modifier.testTag("home_pending_complete_${activity.id}"),
        ) {
            Text("已取餐")
        }
    }
}

@Composable
internal fun LegacyPendingPickupRow(
    entry: PendingPickupEntry.LegacyOrderEntry,
    todayEpochDay: Long,
    pickupPointName: (String?) -> String?,
    showPoint: Boolean = true,
    onClick: () -> Unit,
) {
    val activity = entry.activity
    val order = entry.order
    val dayLabel = activity?.mealDateEpochDay?.let {
        HomeGroupSummary.mealDayLabel(it, todayEpochDay)
    }
    val slotLabel = activity
        ?.takeIf { it.activityMode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL }
        ?.mealSlot?.displayName
    val itemSummary = order.items.joinToString("、") { "${it.name}×${it.quantity}" }
    val pickupLabel = entry.pickupPoint?.name
        ?: pickupPointName(order.pickupPointId)
        ?: order.pickupPointRaw?.takeIf { it.isNotBlank() }
        ?: activity?.pickupPointRaw?.takeIf { it.isNotBlank() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = activity != null, onClick = onClick)
            .padding(vertical = 6.dp)
            .testTag("home_pending_pickup_${order.id}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActivityFoodArt(activity, listOf(order))
        Column(Modifier.weight(1f)) {
            PickupHeading(dayLabel, slotLabel, null, if (showPoint) pickupLabel else null)
            Text(
                text = entry.merchantName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = buildString {
                    if (itemSummary.isNotBlank()) {
                        append(itemSummary)
                        append(" · ")
                    }
                    append("实付 ${Money.formatYuan(order.effectiveTotalCents)}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickupHeading(day: String?, slot: String?, time: String?, point: String?) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("待取餐", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        listOfNotNull(day, slot, time, point?.let { "取餐点：$it" }).forEach {
            Text(it, style = MaterialTheme.typography.labelMedium)
        }
    }
}
