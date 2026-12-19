package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.storage.PRIVATE_SOURCE_FALLBACK
import com.campuseats.storage.PantryItem
import java.time.Instant
import java.time.ZoneId

internal fun todayEpochDayFrom(nowEpochMillis: Long, zoneId: ZoneId): Int? =
    if (nowEpochMillis == Long.MIN_VALUE) {
        null
    } else {
        Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate().toEpochDay().toInt()
    }

/** 从翻牌 / AI 帮我选直接吃囤货前的确认：说明扣减份数与是否带出记一笔草稿。 */
@Composable
internal fun PantryEatConfirmDialog(
    item: PantryItem,
    todayEpochDay: Int?,
    sourceName: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val days = todayEpochDay?.let(item::daysUntilExpiry)
    val expiryText = when {
        todayEpochDay == null && item.expiresOnEpochDay == null -> "无到期日"
        todayEpochDay == null -> "已记录到期日"
        days == null -> "无到期日"
        days < 0 -> "已过期 ${-days} 天"
        days == 0 -> "今天到期"
        else -> "${days} 天后到期"
    }
    val source = sourceName?.takeIf { it.isNotBlank() }
        ?: item.sourceLabel?.takeIf { it.isNotBlank() }
        ?: PRIVATE_SOURCE_FALLBACK
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("pantry_eat_dialog"),
        title = { Text("吃掉一份「${item.itemName}」？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "现有 ${item.quantity} ${item.unit} · 存放：${item.storageType.displayName} · $expiryText",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "来源：$source",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    if (item.merchantId != null) {
                        "确认后会扣减 1 ${item.unit}，并打开记一笔草稿。"
                    } else {
                        "确认后会扣减 1 ${item.unit}，私人来源不记到商家。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("pantry_eat_confirm"),
            ) { Text("吃掉一份") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("pantry_eat_cancel"),
            ) { Text("取消") }
        },
    )
}