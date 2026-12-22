package com.campuseats.ui.pantry

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.PRIVATE_SOURCE_FALLBACK
import com.campuseats.storage.PantryItem
import com.campuseats.storage.expiryRelativeLabel
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.foodArtInput

/**
 * 首页食品柜紧凑行：优先展示临期现货，品名下显示来源，右侧相邻加减数量控件。
 * 扣减仍走既有确认与撤回契约，不在这里伪造库存变化。
 */
@Composable
fun PantryHomeCard(
    urgent: List<PantryItem>,
    stock: List<PantryItem>,
    merchantNames: Map<String, String>,
    todayEpochDay: Int,
    onClick: () -> Unit,
    onConsume: ((PantryItem) -> Unit)? = null,
    onEdit: ((PantryItem) -> Unit)? = null,
) {
    val priority = urgent.firstOrNull()?.id
    val item = stock.firstOrNull { it.id == priority } ?: stock.firstOrNull() ?: return
    val source = merchantNames[item.merchantId]
        ?: item.sourceLabel?.takeIf(String::isNotBlank)
        ?: PRIVATE_SOURCE_FALLBACK

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "食品柜",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            TextButton(onClick = onClick) {
                Text("查看全部 ›", color = MaterialTheme.colorScheme.secondary)
            }
        }
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onClick)
                    .testTag("home_pantry_card")
                    .padding(start = 6.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FoodArtImage(item.foodArtInput(), Modifier.size(44.dp))
                Column(
                    Modifier.weight(1f).padding(start = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        item.itemName,
                        Modifier.testTag("home_pantry_item_${item.id}"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        source,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        expiryRelativeLabel(item.daysUntilExpiry(todayEpochDay)),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.id == priority) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.secondary
                        },
                    )
                }
                if (onConsume != null) {
                    IconButton(
                        onClick = { onConsume(item) },
                        enabled = item.quantity > 0,
                        modifier = Modifier.testTag("home_pantry_consume"),
                    ) {
                        Icon(Icons.Default.Remove, "吃掉一份")
                    }
                }
                Text(
                    "${item.quantity} ${item.unit}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (onEdit != null) {
                    IconButton(
                        { onEdit(item) },
                        Modifier.testTag("home_pantry_edit"),
                    ) {
                        Icon(Icons.Default.Add, "调整现货数量")
                    }
                }
            }
        }
    }
}
