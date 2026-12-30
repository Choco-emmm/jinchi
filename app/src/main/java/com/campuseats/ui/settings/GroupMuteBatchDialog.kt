package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.storage.WatchSource

@Composable
internal fun GroupMuteBatchDialog(
    groups: List<WatchSource>,
    onDismiss: () -> Unit,
    onApply: (Set<String>, GroupNotificationMuteOverride) -> Unit,
) {
    var selected by remember(groups.map { it.id }) { mutableStateOf(emptySet<String>()) }
    var mute by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量管理群原通知") },
        text = {
            Column {
                Row {
                    FilterChip(mute, { mute = true }, { Text("屏蔽") })
                    FilterChip(!mute, { mute = false }, { Text("保留") })
                }
                Text("仅修改勾选的已绑定群，单独设置优先于全局默认。")
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(groups, key = { it.id }) { group ->
                        val checked = group.id in selected
                        Row(
                            Modifier.fillMaxWidth().testTag("mute_select_${group.id}")
                                .toggleable(checked, role = Role.Checkbox) {
                                    selected = if (it) selected + group.id else selected - group.id
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                            Text(group.sourceName + if (group.enabled) "" else "（已停用）")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty(),
                onClick = {
                    onApply(selected, if (mute) GroupNotificationMuteOverride.MUTE else GroupNotificationMuteOverride.KEEP)
                },
            ) { Text("确认${if (mute) "屏蔽" else "保留"} ${selected.size} 个群") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
