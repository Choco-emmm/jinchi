package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.storage.PantryItem

/**
 * 现货单次扣减后的短时反馈：非阻断浮条，不遮罩连续扣减；
 * 保留 撤回与 记一笔，关闭后不再拦截列表操作。撤回仍走既有批次快照，
 * 记一笔沿用原有用餐草稿跨页传参契约。
 */
@Composable
internal fun PantryConsumeResultBar(
    item: PantryItem,
    onUndo: () -> Unit,
    onLogMeal: () -> Unit,
    onDismiss: () -> Unit,
    count: Int = 1,
    onWant: (() -> Unit)? = null,
) {
    val remaining = (item.quantity - 1).coerceAtLeast(0)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pantry_consume_notice"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (count > 1) {
                    "本轮已扣减 $count 份"
                } else if (remaining > 0) {
                    "已消耗 1 ${item.unit} ${item.itemName}，这批还剩 $remaining ${item.unit}。"
                } else {
                    "已消耗 1 ${item.unit} ${item.itemName}，这批已吃完，移入历史批次。"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onWant != null) TextButton(onWant) { Text("加入想买") }
                TextButton(
                    onClick = onUndo,
                    modifier = Modifier.testTag("pantry_notice_undo"),
                ) {
                    Text("撤回")
                }
                TextButton(
                    onClick = onLogMeal,
                    modifier = Modifier.testTag("pantry_notice_log"),
                ) {
                    Text("记一笔")
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("pantry_notice_close"),
                ) {
                    Text("关闭")
                }
            }
        }
    }
}
