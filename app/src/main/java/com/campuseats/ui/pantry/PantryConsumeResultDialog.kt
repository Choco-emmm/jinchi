package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.storage.PantryItem

/**
 * 现货消耗后的统一弹窗：明确告诉用户扣了哪一批、还剩多少，并提供「撤回」与「记一笔」。
 * 囤货页、商家详情内嵌现货区、首页翻牌 / AI 帮我选共用，避免消耗后无反馈或无法撤回。
 */
@Composable
internal fun PantryConsumeResultDialog(
    item: PantryItem,
    onUndo: () -> Unit,
    onLogMeal: () -> Unit,
    onDismiss: () -> Unit,
) {
    val remaining = (item.quantity - 1).coerceAtLeast(0)
    AlertDialog(
        modifier = Modifier.testTag("pantry_consume_notice"),
        onDismissRequest = onDismiss,
        title = { Text("已消耗 1 ${item.unit}「${item.itemName}」") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (remaining > 0) "这批还剩 $remaining ${item.unit}。"
                    else "这批已吃完，移入历史批次。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "可以撤回这次扣减，或顺手记一笔；不记也可直接关闭。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onLogMeal, modifier = Modifier.testTag("pantry_notice_log")) {
                Text("记一笔")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onUndo, modifier = Modifier.testTag("pantry_notice_undo")) {
                    Text("撤回")
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("pantry_notice_close")) {
                    Text("关闭")
                }
            }
        },
    )
}