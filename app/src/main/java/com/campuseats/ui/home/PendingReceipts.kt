package com.campuseats.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyOrder

@Composable
internal fun PendingReceipts(
    entries: List<Pair<GroupBuyActivity, GroupBuyOrder>>,
    names: Map<String, String>,
    open: (String) -> Unit,
    receive: (String) -> Unit,
) {
    Card(
        Modifier.fillMaxWidth().testTag("pending_receipts"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text("待收货 · ${entries.size} 单", style = MaterialTheme.typography.titleSmall)
            entries.forEach { (activity, order) ->
                Row(Modifier.fillMaxWidth().clickable { open(activity.id) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(names[activity.merchantId] ?: "线上团购")
                        Text(order.items.joinToString("、") { "${it.name} ×${it.quantity}" },
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    Button(contentPadding = PaddingValues(horizontal = 10.dp), onClick = { receive(order.id) }, modifier = Modifier.testTag("receive_${order.id}")) {
                        Text("已收到货")
                    }
                }
            }
        }
    }
}
