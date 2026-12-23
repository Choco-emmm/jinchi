package com.campuseats.ui.home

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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.OrderFulfillmentState
import com.campuseats.ui.components.StatusPill

/**
 * 首页待处理跟团订单一行：待发货、运输中、已收货待入库共用同一行口径，
 * 数量、备注与下一步取自同一笔订单，与订单详情、在途列表一致。
 */
data class PendingReceiptEntry(
    val activityId: String,
    val orderId: String,
    val merchantName: String,
    val summary: String,
    val itemNames: List<String>,
    val itemCount: Int,
    val notes: String? = null,
    val state: OrderFulfillmentState = OrderFulfillmentState.IN_TRANSIT,
    val nextAction: String? = null,
)

/**
 * 首页「待发货 / 在途 / 待入库」分区：待发货单独成组可查，运输中等待确认收货，
 * 已收货订单等待一键入库。分组与动作直达订单详情承载的收货 / 入库操作。
 */
@Composable
fun PendingReceiptsSection(
    pendingShipment: List<PendingReceiptEntry> = emptyList(),
    pendingReceipts: List<PendingReceiptEntry> = emptyList(),
    awaitingImport: List<PendingReceiptEntry> = emptyList(),
    onOpenActivity: (String) -> Unit,
    onMarkReceived: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (pendingShipment.isNotEmpty()) {
            PendingGroupCard(
                tag = "pending_receipts_shipment",
                title = "待发货 · ${pendingShipment.size} 单",
                statusText = OrderFulfillmentState.PENDING_SHIPMENT.displayName,
                entries = pendingShipment,
                actionLabel = null,
                onOpenActivity = onOpenActivity,
            )
        }
        if (pendingReceipts.isNotEmpty()) {
            PendingGroupCard(
                tag = "pending_receipts",
                title = "运输中 · ${pendingReceipts.size} 单",
                statusText = OrderFulfillmentState.IN_TRANSIT.displayName,
                entries = pendingReceipts,
                actionTag = { orderId -> "receive_$orderId" },
                actionLabel = "已收到货",
                opensActivity = false,
                onAction = onMarkReceived,
                onOpenActivity = onOpenActivity,
            )
        }
        if (awaitingImport.isNotEmpty()) {
            PendingGroupCard(
                tag = "pending_receipts_import",
                title = "待入库 · ${awaitingImport.size} 单",
                statusText = OrderFulfillmentState.AWAITING_IMPORT.displayName,
                entries = awaitingImport,
                actionTag = { orderId -> "import_$orderId" },
                actionLabel = "一键入库",
                opensActivity = true,
                onAction = onMarkReceived,
                onOpenActivity = onOpenActivity,
            )
        }
    }
}

@Composable
private fun PendingGroupCard(
    tag: String,
    title: String,
    statusText: String,
    entries: List<PendingReceiptEntry>,
    actionTag: ((String) -> String)? = null,
    actionLabel: String? = null,
    opensActivity: Boolean = false,
    onAction: (String) -> Unit = {},
    onOpenActivity: (String) -> Unit,
) {
    Card(
        modifier = Modifier.testTag(tag),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                StatusPill(
                    text = statusText,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            entries.forEach { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenActivity(entry.activityId) },
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = entry.merchantName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (entry.summary.isNotBlank()) {
                            Text(
                                text = entry.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "${entry.itemNames.joinToString("、")}（${entry.itemCount} 件）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!entry.notes.isNullOrBlank()) {
                            Text(
                                text = "备注：${entry.notes}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        entry.nextAction?.let { next ->
                            Text(
                                text = "下一步：$next",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (actionLabel != null) {
                        OutlinedButton(
                            onClick = {
                                if (opensActivity) onOpenActivity(entry.activityId) else onAction(entry.orderId)
                            },
                            modifier = Modifier.testTag(actionTag?.invoke(entry.orderId) ?: "action_${entry.orderId}"),
                        ) {
                            Text(actionLabel)
                        }
                    }
                }
            }
        }
    }
}
