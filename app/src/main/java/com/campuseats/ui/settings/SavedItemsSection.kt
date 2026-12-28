package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.FavoriteMenuItem
import com.campuseats.campus.addFavoriteToPrivateLists
import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.displayTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SavedItemsSection(container: AppContainer, owner: String?, onMessage: (String) -> Unit, embedded: Boolean = false) {
    val store = container.menuItemFavoriteStore
    val drafts = container.campusListDraftStore
    var items by remember(store) { mutableStateOf(emptyList<FavoriteMenuItem>()) }
    var expanded by remember { mutableStateOf(embedded) }
    var picking by remember(owner) { mutableStateOf<FavoriteMenuItem?>(null) }
    var targets by remember(owner) { mutableStateOf(emptyList<CampusListDraft>()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(store) { items = store.list() }
    fun edit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onMessage("未能完成操作，请检查本机食单和存储空间")
            } finally {
                busy = false
            }
        }
    }
    if (items.isEmpty()) return
    if (!embedded) {
        TextButton({ expanded = !expanded }, Modifier.testTag("saved_items")) {
            Text("收藏的推荐（${items.size}）" + if (expanded) " 收起" else " 展开")
        }
    }
    if (expanded) items.forEach { item ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name)
                Text(item.workName, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(
                enabled = !busy,
                onClick = {
                    edit {
                        targets = drafts.list().filter { it.isPrivateList && (it.owner == null || it.owner == owner) }
                        if (container.authorAccount.author.value?.id == owner) picking = item
                    }
                },
                modifier = Modifier.testTag("add_favorite_${item.key}"),
            ) { Text("加入食单") }
            TextButton(
                enabled = !busy,
                onClick = {
                    edit {
                        check(store.remove(item.workId, item.recommendationId))
                        items = store.list()
                    }
                },
                modifier = Modifier.testTag("remove_favorite_${item.key}"),
            ) { Text("移出") }
        }
        if (picking == item) {
            FavoriteTargets(item, targets, busy, onDismiss = { picking = null }) { ids, name ->
                edit {
                    check(container.authorAccount.author.value?.id == owner)
                    val added = drafts.addFavoriteToPrivateLists(
                        item, ids, listOf(name).filter { it.isNotBlank() }, container.clock.nowEpochMillis(), owner,
                    )
                    picking = null
                    onMessage(if (added.isEmpty()) "所选食单已包含这条推荐" else "已加入 ${added.size} 份私人食单")
                }
            }
        }
    }
}

@Composable
private fun FavoriteTargets(
    item: FavoriteMenuItem,
    drafts: List<CampusListDraft>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>, String) -> Unit,
) {
    var ids by remember(item) { mutableStateOf(emptySet<String>()) }
    var name by remember(item) { mutableStateOf("") }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("加入私人食单", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                enabled = !busy, label = { Text("新建食单名称（可选）") },
                modifier = Modifier.fillMaxWidth().testTag("favorite_new_list"),
            )
            drafts.forEach { draft ->
                val selected = draft.id in ids
                TextButton(
                    onClick = { ids = if (selected) ids - draft.id else ids + draft.id },
                    enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("target_${draft.id}"),
                ) {
                    Checkbox(selected, onCheckedChange = null)
                    Text(draft.displayTitle(), Modifier.weight(1f))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
                Button(
                    onClick = { onConfirm(ids, name.trim()) },
                    enabled = !busy && (ids.isNotEmpty() || name.isNotBlank()),
                    modifier = Modifier.testTag("favorite_add_confirm"),
                ) { Text("加入") }
            }
        }
    }
}
