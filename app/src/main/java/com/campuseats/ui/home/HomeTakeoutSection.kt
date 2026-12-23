package com.campuseats.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderStatus

/**
 * 首页外卖待办区块（B32）。沿用既有「待取餐」卡片层级与比例，不另起版式；
 * 仅展示进行中的外卖订单，「我拿到了」只置终态，不自动写用餐记录。
 */
@Composable
fun HomeTakeoutSection(
    orders: List<TakeoutOrder>,
    onMarkedPickedUp: (String) -> Unit,
) {
    if (orders.isEmpty()) return

    val visible = orders
    var expanded by rememberSaveable { mutableStateOf(false) }
    val rows = if (visible.size <= 1 || expanded) visible else visible.take(1)

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_takeout"),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 2.dp)) {
            rows.forEach { order ->
                TakeoutOrderRow(
                    order = order,
                    onMarkedPickedUp = onMarkedPickedUp,
                )
            }
            if (visible.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_takeout_expand"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(
                            text = if (expanded) "收起" else "还有 ${visible.size - 1} 单外卖 · 展开",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TakeoutOrderRow(
    order: TakeoutOrder,
    onMarkedPickedUp: (String) -> Unit,
) {
    val statusLabel = when (order.status) {
        TakeoutOrderStatus.PENDING_DELIVERY -> "待送达"
        TakeoutOrderStatus.AWAITING_PICKUP -> "待取餐"
        TakeoutOrderStatus.PICKED_UP -> "已取餐"
        TakeoutOrderStatus.CANCELLED -> "已取消"
    }
    val itemSummary = order.items.joinToString("、") { "${it.name}×${it.quantity}" }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .testTag("home_takeout_${order.id}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(order.platform.displayName, style = MaterialTheme.typography.labelMedium)
                Text(statusLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                order.pickupPointRaw?.let { point ->
                    Text("取餐点：$point", style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(
                order.merchantName ?: "外卖订单",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
            )
            if (itemSummary.isNotBlank()) {
                Text(
                    itemSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (order.status == TakeoutOrderStatus.PENDING_DELIVERY ||
            order.status == TakeoutOrderStatus.AWAITING_PICKUP
        ) {
            Button(
                contentPadding = PaddingValues(horizontal = 12.dp),
                onClick = { onMarkedPickedUp(order.id) },
                modifier = Modifier.testTag("home_takeout_picked_up_${order.id}"),
            ) {
                Text("我拿到了")
            }
        }
    }
}
