package com.campuseats.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyTimes
import com.campuseats.storage.MealSlot
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.takeout.TakeoutOrder
import java.time.Instant
import java.time.ZoneId

/** 今日宿主传入随时钟刷新的时间、实验开关和已核实归属的证据。 */
@Composable
internal fun HomePickupReceiptsSection(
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
    ticketState: PickupTicketState? = null,
) {
    val state = ticketState ?: rememberPickupTicketState(
        pickupReceipts(entries, orders, takeoutEnabled, nowEpochMillis, evidence, zoneId, pickupPointName),
    )
    val receipts = state.receipts
    if (receipts.isEmpty()) return
    val distant = receipts.count { it.compact }
    var allDistant by rememberSaveable(distant > 1) { mutableStateOf(false) }
    val visible = if (allDistant || distant < 2) receipts else receipts.dropLast(distant - 1)
    Column(Modifier.fillMaxWidth().testTag("home_pickup_receipts"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        visible.forEach { receipt ->
            key(receipt.key) {
                val entry = receipt.entry
                if (entry is PendingPickupEntry.CampusActivityEntry && state.isOpen(receipt)) {
                    CampusPickupTicket(
                        receipt, entry, zoneId, todayEpochDay,
                        onDetails = { onOpenActivity(entry.activity) },
                        onComplete = { onCompleteCampusActivity(entry.activity.id) },
                        onCollapse = { state.toggle(receipt) },
                    )
                } else {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Box(Modifier.padding(horizontal = 12.dp)) {
                            if (entry is PendingPickupEntry.CampusActivityEntry) {
                                PickupSummary(receipt, zoneId, todayEpochDay) { state.toggle(receipt) }
                            } else ReceiptRow(receipt, zoneId, todayEpochDay) {
                                if (entry is PendingPickupEntry.LegacyOrderEntry) {
                                    LegacyPendingPickupRow(entry, todayEpochDay, pickupPointName, showPoint = false) {
                                        entry.activity?.let(onOpenActivity)
                                    }
                                } else TakeoutOrderRow(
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
        if (distant > 1) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                if (allDistant) "收起其余安排" else "还有 ${distant - 1} 单待取 · 展开",
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("pickup_more_distant").clickable { allDistant = !allDistant }
                    .padding(vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun ReceiptRow(
    receipt: PickupReceipt,
    zoneId: ZoneId,
    todayEpochDay: Long,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(receipt.compact) { mutableStateOf(false) }
    val time = receipt.eta?.let { GroupBuyTimes.instantText(it, zoneId) }
    val tone = MaterialTheme.colorScheme
    val accent = when {
        receipt.changes.isNotEmpty() -> tone.error
        receipt.arrived -> tone.primary
        else -> tone.secondary
    }
    val toggle = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pickup_toggle_${receipt.key}")
        .clickable(onClickLabel = (if (expanded) "收起" else "展开") + receipt.merchant + "的取餐凭条") {
            expanded = !expanded
        }
    if (receipt.compact && !expanded) {
        PickupSummary(receipt, zoneId, todayEpochDay) { expanded = true }
        return
    }
    if (receipt.entry == null && time == null && receipt.arrived) {
        content()
        return
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            if (receipt.compact) toggle else Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                if (receipt.entry != null) {
                    Text(
                        "取餐点：${receipt.pointName ?: "待确认"}",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = accent,
                    )
                    if (receipt.arrived) Text("已送达我的取餐点", color = tone.primary, fontWeight = FontWeight.Bold)
                }
                if (time != null) Text("预计取餐 $time", style = MaterialTheme.typography.bodyMedium)
                else if (!receipt.arrived) Text("取餐时间待确认", style = MaterialTheme.typography.bodyMedium)
            }
            if (receipt.compact) Icon(Icons.Default.KeyboardArrowUp, null, Modifier.size(20.dp))
        }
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
        Canvas(Modifier.fillMaxWidth().height(1.dp)) {
            drawLine(
                tone.outlineVariant, Offset.Zero, Offset(size.width, 0f),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
            )
        }
        content()
    }
}

@Composable
private fun PickupSummary(receipt: PickupReceipt, zoneId: ZoneId, todayEpochDay: Long, expand: () -> Unit) {
    val time = receipt.eta?.let { GroupBuyTimes.instantText(it, zoneId) }
    val tone = MaterialTheme.colorScheme
    val accent = if (receipt.stage == DeliveryStage.CANCELLED) tone.error else tone.secondary
    val toggle = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pickup_toggle_${receipt.key}")
        .clickable(onClickLabel = "展开${receipt.merchant}的取餐凭条", onClick = expand)
    val sameDay = receipt.eta?.let { Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate().toEpochDay() } == todayEpochDay
    Row(toggle, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(7.dp).background(accent, CircleShape))
        Text(
            if (receipt.stage == DeliveryStage.CANCELLED) "取消待核对"
            else if (sameDay) time.orEmpty().substringAfter(' ') else time.orEmpty(),
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1,
        )
        Text(
            receipt.pointName ?: "地点待定", Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            receipt.merchant, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = tone.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp))
    }
}
