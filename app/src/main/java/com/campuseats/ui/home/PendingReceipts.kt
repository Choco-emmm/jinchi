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
import com.campuseats.ui.components.StatusPill

/**
 * 首页待处理跟团订单一行：在途待收货与已收货待入库共用同一行口径。
 */
data class PendingReceiptEntry(
    val activityId: String,
    val orderId: String,
    val merchantName: String,
    val summary: String,
    val itemNames: List<String>,
    val itemCount: Int,
)

/**
 * 首页「待收货 / 待入库」分区：在途订单等待确认收货，已收货订单等待一键入库。
 * 两区分组展示，操作直达订单详情承载的收货 / 入库动作。
 */
@Composable
fun PendingReceiptsSection(
    pendingReceipts: List<PendingReceiptEntry>,
    awaitingImport: List<PendingReceiptEntry>,
    onOpenActivity: (String) -> Unit,
    onMarkReceived: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (pendingReceipts.isNotEmpty()) {
            PendingGroupCard(
                tag = "pending_receipts",
                title = "待收货 · ${pendingReceipts.size} 单",
                statusText = "在途",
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
                statusText = "待入库",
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
    actionTag: (String) -> String,
    actionLabel: String,
    opensActivity: Boolean,
    onAction: (String) -> Unit,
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
                    }
                    OutlinedButton(
                        onClick = {
                            if (opensActivity) onOpenActivity(entry.activityId) else onAction(entry.orderId)
                        },
                        modifier = Modifier.testTag(actionTag(entry.orderId)),
                    ) {
                        Text(actionLabel)
                    }
                }
            }
        }
    }
}
