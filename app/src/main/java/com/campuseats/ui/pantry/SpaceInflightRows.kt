package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campuseats.foodart.FoodArtInput
import com.campuseats.storage.InflightOrderEntry
import com.campuseats.storage.ZoneSpaceSummary
import com.campuseats.ui.components.FoodArtImage

@Composable
internal fun PurchaseItemArt(merchantId: String?, itemNames: List<String>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // 只有商家信息时保留身份，但不从店名推测这次买了什么。
        itemNames.ifEmpty { listOf("") }.forEach { name ->
            FoodArtImage(
                FoodArtInput(item = name, merchantId = merchantId),
                modifier = Modifier.size(48.dp),
            )
        }
    }
}

/**
 * 温区现货摘要行：采购建议面板与囤货在途概览共用同一行口径，避免多处各自拼串。
 */
@Composable
fun ZoneSummaryLine(zone: ZoneSpaceSummary) {
    val note = zone.capacityNote?.takeIf { it.isNotBlank() }
    Text(
        text = buildString {
            append(zone.storageType.displayName)
            append("：现货 ").append(zone.currentItemCount).append(" 份")
            append("，").append(zone.effectiveStatus.displayName)
            if (note != null) append("，备注：").append(note)
        },
        style = MaterialTheme.typography.bodySmall,
    )
}

/**
 * 在途团购订单行：采购建议面板与囤货在途概览共用同一行口径；
 * 状态标签派生自订单真实证据，待发货 / 运输中 / 待入库互不混淆。
 */
@Composable
fun InflightOrderLine(order: InflightOrderEntry) {
    PurchaseItemArt(order.merchantId, order.itemNames)
    Text(
        text = order.state.displayName +
            " ${order.merchantName ?: order.merchantId}：" +
            "${order.itemNames.joinToString("、")}（${order.totalItemCount} 份）" +
            (order.notes?.let { "｜备注：$it" } ?: ""),
        style = MaterialTheme.typography.bodySmall,
    )
}
