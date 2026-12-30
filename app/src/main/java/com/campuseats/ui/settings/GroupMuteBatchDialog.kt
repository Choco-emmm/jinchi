package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.MaterialTheme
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
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource

private fun effectiveMute(
    override: GroupNotificationMuteOverride,
    globalDefault: Boolean,
): Boolean = when (override) {
    GroupNotificationMuteOverride.MUTE -> true
    GroupNotificationMuteOverride.KEEP -> false
    GroupNotificationMuteOverride.FOLLOW_DEFAULT -> globalDefault
}

private fun targetOverrideFor(
    initialOverride: GroupNotificationMuteOverride,
    globalDefault: Boolean,
    wantMuted: Boolean,
): GroupNotificationMuteOverride {
    val initialMuted = effectiveMute(initialOverride, globalDefault)
    return when {
        wantMuted == initialMuted -> initialOverride
        wantMuted == globalDefault -> GroupNotificationMuteOverride.FOLLOW_DEFAULT
        wantMuted -> GroupNotificationMuteOverride.MUTE
        else -> GroupNotificationMuteOverride.KEEP
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GroupMuteChecklistDialog(
    groups: List<WatchSource>,
    prefs: UserPreferences,
    onDismiss: () -> Unit,
    onSave: (Map<GroupNotificationMuteOverride, Set<String>>) -> Unit,
) {
    val globalDefault = prefs.globalGroupNotificationMuteDefault
    val initialOverrides = remember(groups.map { it.id }, prefs.groupMuteBySourceId, globalDefault) {
        groups.associate { it.id to prefs.groupMuteOverrideFor(it.id) }
    }
    var draftOverrides by remember(initialOverrides) { mutableStateOf(initialOverrides) }
    var search by remember { mutableStateOf("") }

    val query = search.trim()
    val visible = groups.filter { it.sourceName.contains(query, ignoreCase = true) }
    val mutedCount = groups.count { group ->
        val override = draftOverrides[group.id] ?: GroupNotificationMuteOverride.FOLLOW_DEFAULT
        effectiveMute(override, globalDefault)
    }
    val changedEntries = groups.mapNotNull { group ->
        val next = draftOverrides[group.id] ?: return@mapNotNull null
        if (next != initialOverrides[group.id]) group.id to next else null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量设置屏蔽群") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "已勾选屏蔽 $mutedCount/${groups.size} 个群（当前默认：${if (globalDefault) "屏蔽" else "保留"}）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    singleLine = true,
                    label = { Text("搜索群名") },
                    modifier = Modifier.fillMaxWidth().testTag("mute_search"),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            val updates = visible.associate { group ->
                                group.id to targetOverrideFor(
                                    initialOverrides.getValue(group.id),
                                    globalDefault,
                                    wantMuted = true,
                                )
                            }
                            draftOverrides = draftOverrides + updates
                        },
                        enabled = visible.isNotEmpty(),
                        modifier = Modifier.testTag("mute_batch_all_mute"),
                    ) { Text("全选屏蔽") }
                    TextButton(
                        onClick = {
                            val updates = visible.associate { group ->
                                group.id to targetOverrideFor(
                                    initialOverrides.getValue(group.id),
                                    globalDefault,
                                    wantMuted = false,
                                )
                            }
                            draftOverrides = draftOverrides + updates
                        },
                        enabled = visible.isNotEmpty(),
                        modifier = Modifier.testTag("mute_batch_all_keep"),
                    ) { Text("全部保留") }
                    TextButton(
                        onClick = {
                            val updates = visible.associate { group ->
                                group.id to GroupNotificationMuteOverride.FOLLOW_DEFAULT
                            }
                            draftOverrides = draftOverrides + updates
                        },
                        enabled = visible.isNotEmpty(),
                        modifier = Modifier.testTag("mute_batch_all_follow"),
                    ) { Text("恢复默认") }
                }
                if (visible.isEmpty()) Text("没有匹配的群")
                LazyColumn(Modifier.heightIn(max = 320.dp).testTag("mute_list")) {
                    items(visible, key = { it.id }) { group ->
                        val override = draftOverrides[group.id] ?: GroupNotificationMuteOverride.FOLLOW_DEFAULT
                        val checked = effectiveMute(override, globalDefault)
                        val statusLabel = when (override) {
                            GroupNotificationMuteOverride.FOLLOW_DEFAULT ->
                                if (checked) "屏蔽 · 跟随默认" else "保留 · 跟随默认"
                            GroupNotificationMuteOverride.MUTE -> "屏蔽 · 单独设置"
                            GroupNotificationMuteOverride.KEEP -> "保留 · 单独设置"
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .testTag("mute_select_${group.id}")
                                .toggleable(checked, role = Role.Checkbox) { wantMuted ->
                                    val next = targetOverrideFor(
                                        initialOverrides.getValue(group.id),
                                        globalDefault,
                                        wantMuted,
                                    )
                                    draftOverrides = draftOverrides + (group.id to next)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                            Column {
                                Text(group.sourceName + if (group.enabled) "" else "（已停用）")
                                Text(
                                    statusLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = changedEntries.isNotEmpty(),
                onClick = {
                    val buckets = linkedMapOf<GroupNotificationMuteOverride, Set<String>>()
                    for (mode in listOf(
                        GroupNotificationMuteOverride.MUTE,
                        GroupNotificationMuteOverride.KEEP,
                        GroupNotificationMuteOverride.FOLLOW_DEFAULT,
                    )) {
                        val ids = changedEntries.filter { it.second == mode }.map { it.first }.toSet()
                        if (ids.isNotEmpty()) buckets[mode] = ids
                    }
                    onSave(buckets)
                },
            ) {
                Text(if (changedEntries.isEmpty()) "保存" else "保存（${changedEntries.size} 项变更）")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun GroupMuteMigrationDialog(
    groups: List<WatchSource>,
    onDismiss: () -> Unit,
    onApply: (Set<String>) -> Unit,
) {
    var selected by remember(groups.map { it.id }) { mutableStateOf(emptySet<String>()) }
    var search by remember { mutableStateOf("") }
    val query = search.trim()
    val visible = groups.filter { it.sourceName.contains(query, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("切到新版整群屏蔽") },
        text = {
            Column {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    singleLine = true,
                    label = { Text("搜索群名") },
                    modifier = Modifier.fillMaxWidth().testTag("mute_search"),
                )
                Text("仅勾选的群会收起所有微信通知，包括普通聊天。")
                if (visible.isEmpty()) Text("没有匹配的群")
                LazyColumn(Modifier.heightIn(max = 320.dp).testTag("mute_list")) {
                    items(visible, key = { it.id }) { group ->
                        val checked = group.id in selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .testTag("mute_select_${group.id}")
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
                onClick = { onApply(selected) },
            ) { Text("确认屏蔽 ${selected.size} 个群") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
