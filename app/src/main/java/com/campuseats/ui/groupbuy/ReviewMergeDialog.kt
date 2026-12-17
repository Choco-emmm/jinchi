package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.campuseats.capture.MergeField
import com.campuseats.capture.ReviewMatch
import com.campuseats.storage.formatLocalTimeShort
import java.time.ZoneId

@Composable
internal fun ReviewMergeDialog(
    matches: List<ReviewMatch>,
    zone: ZoneId,
    pointNames: Map<String, String>,
    busy: Boolean,
    error: String?,
    cancel: () -> Unit,
    confirm: (ReviewMatch?, Set<MergeField>) -> Unit,
) {
    var target by remember(matches) { mutableStateOf(matches.singleOrNull()) }
    var fields by remember(target) { mutableStateOf(target?.defaults.orEmpty()) }
    fun display(value: Any?): String = when (value) {
        is Long -> formatLocalTimeShort(value, zone).orEmpty()
        is List<*> -> value.joinToString("、") { pointNames[it as? String] ?: "未命名取餐点" }
        else -> value?.toString() ?: "未填"
    }
    AlertDialog(
        onDismissRequest = { if (!busy) cancel() },
        title = { Text("发现可能重复的开团") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("选中要更新的活动和字段，未勾选的内容保持原样。")
                matches.forEachIndexed { index, match ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = target == match, enabled = !busy,
                            onClick = { target = match }, modifier = Modifier.testTag("merge_target_$index"))
                        val old = match.old
                        Text(listOfNotNull(old.summary.ifBlank { "活动 ${index + 1}" }, old.bookingKey,
                            formatLocalTimeShort(old.cutoffAtEpochMillis, zone)?.let { "$it 截单" },
                            old.disposition.displayName).joinToString(" · "))
                    }
                }
                target?.let { match ->
                    if (match.changes.isEmpty()) Text("内容一致，可直接查看已有活动。")
                    match.changes.forEach { (key, values) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = key in fields, enabled = !busy,
                                onCheckedChange = { fields = if (it) fields + key else fields - key },
                                modifier = Modifier.testTag("merge_${key.name}"))
                            Text("${key.label}  ${display(values.first)} → ${display(values.second)}")
                        }
                    }
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && target != null, onClick = { confirm(target, fields) },
                modifier = Modifier.testTag("merge_confirm")) {
                Text(if (fields.isEmpty()) "查看已有活动" else "更新所选")
            }
        },
        dismissButton = {
            Row {
                TextButton(enabled = !busy, onClick = cancel) { Text("返回校对") }
                TextButton(enabled = !busy, onClick = { confirm(null, emptySet()) }) { Text("另建活动") }
            }
        },
    )
}
