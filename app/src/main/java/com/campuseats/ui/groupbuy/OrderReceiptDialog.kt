package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.storage.GroupBuyOrder

/**
 * 部分收货对话框：默认按剩余未收数量全收，只调整本次实收件数。
 * 实收逐行累计，未收到的继续留在原订单在途；不询问送人或已吃。
 *
 * @param stockedByName 已入库件数按品名汇总（只读核对用）。
 * @param onConfirm 本次逐行实收增量（与 [GroupBuyOrder.items] 对齐，0 表示本行本次未收）。
 */
@Composable
fun OrderReceiptDialog(
    order: GroupBuyOrder,
    stockedByName: Map<String, Int> = emptyMap(),
    onDismiss: () -> Unit,
    onConfirm: (receivedQuantities: List<Int>) -> Unit,
) {
    val thisTime = remember(order.id) {
        mutableStateListOf<Int>().apply {
            addAll(order.items.map { it.remainingQuantity })
        }
    }
    var error by remember(order.id) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("记收货", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "默认收齐剩余件数，只调整本次实收；未收到的仍留在原订单。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                order.items.forEachIndexed { index, item ->
                    val ordered = item.quantity.coerceAtLeast(1)
                    val received = item.receivedQuantity.coerceIn(0, ordered)
                    val stocked = stockedByName[item.name.trim()] ?: 0
                    val maxThisTime = item.remainingQuantity
                    val current = thisTime[index].coerceIn(0, maxThisTime)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(item.name, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "购入 ×$ordered · 已收 $received · 已入库 $stocked · 余 ${ordered - received}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                enabled = current > 0,
                                onClick = { thisTime[index] = current - 1 },
                                modifier = Modifier.testTag("receipt_minus_$index"),
                            ) { Text("− 少收") }
                            Text(
                                "本次实收 $current",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.testTag("receipt_count_$index"),
                            )
                            TextButton(
                                enabled = current < maxThisTime,
                                onClick = { thisTime[index] = current + 1 },
                                modifier = Modifier.testTag("receipt_plus_$index"),
                            ) { Text("＋ 多收") }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val amounts = thisTime.map { it.coerceAtLeast(0) }
                    if (amounts.all { it == 0 }) {
                        error = "请至少实收一件，或点取消"
                        return@TextButton
                    }
                    onConfirm(amounts)
                },
                modifier = Modifier.testTag("receipt_confirm"),
            ) { Text("确认收货") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
