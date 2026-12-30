package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.OutlinedTextField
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GroupMuteBatchDialog(
    groups: List<WatchSource>,
    onDismiss: () -> Unit,
    migration: Boolean = false,
    onApply: (Set<String>, GroupNotificationMuteOverride) -> Unit,
) {
    var selected by remember(groups.map { it.id }) { mutableStateOf(emptySet<String>()) }
    var search by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(GroupNotificationMuteOverride.MUTE) }
    val choices = mapOf(
        GroupNotificationMuteOverride.MUTE to "屏蔽",
        GroupNotificationMuteOverride.KEEP to "保留",
        GroupNotificationMuteOverride.FOLLOW_DEFAULT to "恢复跟随默认",
    )
    val query = search.trim()
    val visible = groups.filter { it.sourceName.contains(query, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (migration) "切到新版整群屏蔽" else "批量设置屏蔽群") },
        text = {
            Column {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    singleLine = true,
                    label = { Text("搜索群名") },
                    modifier = Modifier.fillMaxWidth().testTag("mute_search"),
                )
                if (migration) {
                    Text("仅勾选的群会收起所有微信通知，包括普通聊天。")
                } else {
                    FlowRow {
                        choices.forEach { (choice, label) ->
                            FilterChip(mode == choice, { mode = choice }, { Text(label) })
                        }
                    }
                }
                if (visible.isEmpty()) Text("没有匹配的群")
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(visible, key = { it.id }) { group ->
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
                    onApply(selected, mode)
                },
            ) { Text("确认${choices.getValue(mode)} ${selected.size} 个群") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
