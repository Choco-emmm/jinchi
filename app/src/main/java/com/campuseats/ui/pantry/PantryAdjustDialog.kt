package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.storage.PantryConsumeReason
import com.campuseats.storage.PantryItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 批次余量校正对话框：点数量后批量改本批剩余数量并选择原因。
 * 送人 / 丢弃等非自用原因只写库存与原因标记，不写入用餐记录，也不进入饮食偏好；
 * 取消或保存失败不改动既有库存。
 */
@Composable
fun PantryAdjustDialog(
    item: PantryItem,
    batches: List<PantryItem> = listOf(item),
    onSelect: (PantryItem) -> Unit = {},
    expired: Boolean = false,
    onDismiss: () -> Unit,
    onSave: suspend (newQuantity: Int, reason: PantryConsumeReason) -> Unit,
) {
    var quantityText by remember(item.id) { mutableStateOf(if (expired) "0" else item.quantity.toString()) }
    var reason by remember(item.id) { mutableStateOf(if (expired) PantryConsumeReason.DISCARDED else PantryConsumeReason.EATEN) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (saving) return
        val qty = quantityText.trim().toIntOrNull() ?: -1
        when {
            qty < 0 -> error = "请填写非负整数"
            else -> {
                saving = true
                error = null
                scope.launch {
                    try {
                        onSave(qty, reason)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IllegalArgumentException) {
                        error = e.message ?: "保存失败，请重试"
                    } catch (_: Exception) {
                        error = "保存失败，请重试"
                    } finally {
                        saving = false
                    }
                }
            }
        }
    }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.92f),
        onDismissRequest = { if (!saving) onDismiss() },
        title = {
            Column {
                Text(
                    text = "调整余量 · ${item.itemName}",
                    modifier = Modifier.testTag("pantry_adjust_title"),
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (batches.size > 1) FlowRow {
                    batches.forEachIndexed { index, batch ->
                        FilterChip(
                            selected = item.id == batch.id, enabled = !saving,
                            onClick = { onSelect(batch) },
                            label = { Text("第 ${index + 1} 批 · ${batch.quantity}${batch.unit}") },
                        )
                    }
                }
                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { quantityText = it; error = null },
                    label = { Text("剩余数量（${item.unit}）") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pantry_adjust_quantity_input"),
                )
                Text("处置原因", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PantryConsumeReason.entries.forEach { option ->
                        FilterChip(
                            selected = reason == option,
                            onClick = { reason = option },
                            label = { Text(if (expired && option == PantryConsumeReason.DISCARDED) "过期丢弃" else option.displayName) },
                            modifier = Modifier.testTag("pantry_adjust_reason_${option.name}"),
                        )
                    }
                }
                if (!reason.recordsMeal) {
                    Text(
                        "该原因不计入用餐记录与饮食偏好。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = ::submit,
                enabled = !saving,
                modifier = Modifier.testTag("pantry_adjust_save"),
            ) {
                Text(if (saving) "保存中…" else "保存")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !saving,
                modifier = Modifier.testTag("pantry_adjust_cancel"),
            ) {
                Text("取消")
            }
        },
    )
}
