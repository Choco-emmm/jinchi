package com.campuseats.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
import com.campuseats.ui.theme.PosterPalette
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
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
                if (!state.isOpen(receipt)) {
                    PickupSummary(receipt, zoneId, todayEpochDay) { state.toggle(receipt) }
                } else {
                    PickupTicket(
                        receipt, zoneId, todayEpochDay,
                        onDetails = onOpenActivity,
                        onComplete = onCompleteCampusActivity,
                        onCollapse = { state.toggle(receipt) },
                    ) {
                        if (entry is PendingPickupEntry.LegacyOrderEntry) {
                            LegacyPendingPickupRow(entry, todayEpochDay, pickupPointName, showPoint = false) {
                                entry.activity?.let(onOpenActivity)
                            }
                        } else {
                            TakeoutOrderRow(
                                order = requireNotNull(receipt.order),
                                onMarkedPickedUp = onMarkedPickedUp,
                                onConfirmOwnMeal = onConfirmOwnMeal,
                                onMarkOtherPerson = onMarkOtherPerson,
                                onMarkDrink = onMarkDrink,
                                onConfirmOwnMealSlot = onConfirmOwnMealSlot,
                                todayEpochDay = todayEpochDay,
                                nowEpochMillis = nowEpochMillis,
                                zoneId = zoneId,
                                inTicket = true,
                            )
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
private fun PickupSummary(receipt: PickupReceipt, zoneId: ZoneId, todayEpochDay: Long, expand: () -> Unit) {
    val time = receipt.eta?.let { GroupBuyTimes.instantText(it, zoneId) }
    val tone = MaterialTheme.colorScheme
    val dark = tone.surface.luminance() < 0.5f
    val ink = if (dark) PosterPalette.cream else PosterPalette.ink
    val cancelled = receipt.stage == DeliveryStage.CANCELLED
    val accent = if (cancelled) PosterPalette.ticketWarning else PosterPalette.ticketGreen
    val sameDay = receipt.eta?.let { Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate().toEpochDay() } == todayEpochDay
    val stamp = when {
        cancelled -> "取消待核对"
        time == null -> "待定"
        sameDay -> time.substringAfter(' ')
        else -> time
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("ticket_${receipt.key}").padding(bottom = 2.dp)
            .drawBehind { drawRect(ink.copy(alpha = 0.18f), Offset(0f, 2.dp.toPx()), size) },
        color = if (dark) PosterPalette.darkPaper else PosterPalette.ticketPaper,
        contentColor = ink,
        border = BorderStroke(1.dp, ink.copy(alpha = 0.16f)),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pickup_toggle_${receipt.key}")
                .clickable(onClickLabel = "展开${receipt.merchant}的取餐凭条", onClick = expand)
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text(stamp, Modifier.background(accent).padding(horizontal = 6.dp, vertical = 3.dp),
                color = PosterPalette.onAction, style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold, maxLines = 1)
            Canvas(Modifier.width(1.dp).height(34.dp)) {
                drawLine(ink.copy(alpha = 0.35f), Offset.Zero, Offset(0f, size.height), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
            }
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
}
