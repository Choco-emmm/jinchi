package com.campuseats.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyTimes
import com.campuseats.storage.MealSlot
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.takeout.TakeoutOrder
import java.time.ZoneId

/** 今日宿主传入随时钟刷新的时间、实验开关和已核实归属的证据。 */
@Composable
fun HomePickupReceiptsSection(
    entries: List<PendingPickupEntry>,
    orders: List<TakeoutOrder>,
    takeoutEnabled: Boolean,
    todayEpochDay: Long,
    zoneId: ZoneId,
    nowEpochMillis: Long,
    onOpenActivity: (GroupBuyActivity) -> Unit,
    onCompleteCampusActivity: (String) -> Unit,
    onMarkedPickedUp: (String) -> Unit,
    onConfirmOwnMeal: (String) -> Unit,
    onMarkOtherPerson: (String) -> Unit,
    onMarkDrink: (String) -> Unit,
    pickupPointName: (String?) -> String? = { null },
    evidence: PickupEvidence = PickupEvidence(),
    onConfirmOwnMealSlot: ((TakeoutOrder, Long, MealSlot) -> Unit)? = null,
) {
    val receipts = pickupReceipts(entries, orders, takeoutEnabled, nowEpochMillis, evidence, pickupPointName)
    if (receipts.isEmpty()) return
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("home_pickup_receipts"),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            receipts.forEachIndexed { index, receipt ->
                if (index > 0) HorizontalDivider()
                key(receipt.key) {
                    ReceiptRow(receipt, zoneId, pickupPointName) {
                        when (val entry = receipt.entry) {
                            is PendingPickupEntry.CampusActivityEntry -> {
                                val activity = entry.activity
                                Column(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                        .clickable(onClickLabel = "查看活动") { onOpenActivity(activity) }
                                        .padding(vertical = 8.dp).testTag("home_pending_pickup_${activity.id}"),
                                ) {
                                    Text(
                                        listOfNotNull(entry.merchantName, activity.mealSlot?.displayName)
                                            .joinToString(" · "),
                                        fontWeight = FontWeight.Bold,
                                    )
                                    activity.pickupNote?.takeIf { it.isNotBlank() }?.let { Text(it) }
                                    entry.legacyOrders.filter { it.items.isNotEmpty() }.forEach { order ->
                                        Text(order.items.joinToString("、") { "${it.name}×${it.quantity}" })
                                    }
                                }
                                Button(
                                    onClick = { onCompleteCampusActivity(activity.id) },
                                    modifier = Modifier.testTag("home_pending_complete_${activity.id}"),
                                ) { Text("我拿到了") }
                            }
                            is PendingPickupEntry.LegacyOrderEntry -> LegacyPendingPickupRow(
                                entry, todayEpochDay, pickupPointName, showPoint = false,
                            ) { entry.activity?.let(onOpenActivity) }
                            null -> TakeoutOrderRow(
                                order = requireNotNull(receipt.order),
                                onMarkedPickedUp = onMarkedPickedUp,
                                onConfirmOwnMeal = onConfirmOwnMeal,
                                onMarkOtherPerson = onMarkOtherPerson,
                                onMarkDrink = onMarkDrink,
                                onConfirmOwnMealSlot = onConfirmOwnMealSlot,
                                todayEpochDay = todayEpochDay,
                                nowEpochMillis = nowEpochMillis,
                                zoneId = zoneId,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiptRow(
    receipt: PickupReceipt,
    zoneId: ZoneId,
    pickupPointName: (String?) -> String?,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(receipt.compact) { mutableStateOf(false) }
    val time = receipt.eta?.let { GroupBuyTimes.instantText(it, zoneId) }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (receipt.compact) {
            val action = if (expanded) "收起" else "展开"
            Text(
                if (expanded) "▾ 收起凭条" else "▸ $time · ${receipt.merchant}",
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("pickup_toggle_${receipt.key}")
                    .clickable(onClickLabel = "$action${receipt.merchant}的取餐凭条") { expanded = !expanded }
                    .padding(vertical = 10.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!expanded) return@Column
        }
        val entry = receipt.entry
        if (entry != null) {
            val point = when (entry) {
                is PendingPickupEntry.CampusActivityEntry ->
                    entry.actualPickupPoint?.name ?: pickupPointName(entry.activity.actualPickupPointId)
                is PendingPickupEntry.LegacyOrderEntry ->
                    entry.pickupPoint?.name ?: pickupPointName(entry.order.pickupPointId)
                        ?: entry.order.pickupPointRaw ?: entry.activity?.pickupPointRaw
            }
            Text(
                "取餐点：${point ?: "待确认"}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (receipt.changes.isEmpty()) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.error,
            )
            if (receipt.arrived) Text("已送达我的取餐点", color = MaterialTheme.colorScheme.primary)
        }
        if (time != null) Text("预计取餐 $time")
        else if (!receipt.arrived) Text("取餐时间待确认")
        if (receipt.changes.any { it.kind == ActivityChangeKind.PICKUP_POINT_CHANGED }) {
            Text("原取餐点：${receipt.previousPoint ?: "未记录"}")
        }
        receipt.changes.forEach { change ->
            Text(
                "${change.kind.displayName} · ${GroupBuyTimes.instantText(change.recordedAtEpochMillis, zoneId)} 更新",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error,
            )
            Text(listOfNotNull(change.evidenceSource.displayName, change.detail).joinToString(" · "))
        }
        content()
    }
}
