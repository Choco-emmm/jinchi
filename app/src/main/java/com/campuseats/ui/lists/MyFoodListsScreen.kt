package com.campuseats.ui.lists

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.size
import com.campuseats.core.AppContainer
import com.campuseats.campus.SavedPublicWork
import com.campuseats.campus.FavoriteMenuItem
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.foodart.FoodArtInput
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.campus.CatalogWork
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.ui.components.JinchiCard

/**
 * 我的食单（A 版暖色扁平卡片）：
 * - 顶栏提供搜索与离线「新建」入口（无需登录）。
 * - 同一份已发布作品与本机修订草稿合并为单行展示。
 * - 空态直接提供「开始写第一份食单」入口。
 * - 搜索词与滚动位置由调用方托管，进出详情后自动恢复。
 */
@Composable
fun MyFoodListsScreen(
    items: List<MyFoodListItem>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    listState: LazyListState,
    busy: Boolean,
    catalogCheckFailed: Boolean = false,
    onCreateQuickDraft: (String) -> Unit,
    onOpenFullEditor: () -> Unit,
    onOpenItem: (MyFoodListItem) -> Unit,
    onOpenStatus: ((MyFoodListItem) -> Unit)? = null,
    onOpenMerge: (CampusListDraft, CatalogWork) -> Unit,
    onOpenImported: () -> Unit,
    onOpenPending: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenDraftBackup: () -> Unit = {},
    modifier: Modifier = Modifier,
    headerContent: (@Composable () -> Unit)? = null,
    footerContent: (@Composable () -> Unit)? = null,
    container: AppContainer? = null,
    onLibraryChanged: () -> Unit = {},
    onMessage: (String) -> Unit = {},
    onOpenSaved: (String) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var showingSaved by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(emptyList<SavedPublicWork>()) }
    var stars by remember { mutableStateOf(emptyList<FavoriteMenuItem>()) }
    var starType by remember { mutableStateOf<String?>(null) }
    if (container != null) {
        val revision by container.menuItemFavoriteStore.updates.collectAsState()
        LaunchedEffect(container, revision) {
            stars = container.menuItemFavoriteStore.list()
            saved = container.workFavoriteStore.list()
        }
    }
    var quickCreateOpen by remember { mutableStateOf(false) }
    val filteredItems = remember(items, searchQuery) {
        filterMyFoodLists(items, searchQuery)
    }

    if (quickCreateOpen) {
        QuickCreateFoodListDialog(
            busy = busy,
            onDismiss = { quickCreateOpen = false },
            onCreate = { name ->
                quickCreateOpen = false
                onCreateQuickDraft(name)
            },
            onSkipName = {
                quickCreateOpen = false
                onOpenFullEditor()
            },
        )
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .testTag("my_food_lists_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (headerContent != null) {
            item(key = "header") {
                headerContent()
            }
        }

        item(key = "toolbar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = {
                        Text(
                            "搜食单、作者或店名",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier.testTag("my_food_lists_search_clear"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "清空搜索")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("my_food_lists_search"),
                )
                Button(
                    onClick = { quickCreateOpen = true },
                    enabled = !busy,
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                    modifier = Modifier.testTag("my_food_lists_create"),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Text("新建", modifier = Modifier.padding(start = 4.dp))
                }
            }
        }

        item(key = "shortcuts") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SuggestionChip(
                    onClick = onOpenImported,
                    label = { Text("已导入") },
                    modifier = Modifier.testTag("my_food_lists_shortcut_imported"),
                )
                SuggestionChip(
                    onClick = onOpenPending,
                    label = { Text("待处理分享") },
                    modifier = Modifier.testTag("my_food_lists_shortcut_pending"),
                )
                SuggestionChip(
                    onClick = onOpenUpdates,
                    label = { Text("更新") },
                    modifier = Modifier.testTag("my_food_lists_shortcut_updates"),
                )
                SuggestionChip(
                    onClick = onOpenBackup,
                    label = { Text("个人备份") },
                    modifier = Modifier.testTag("my_food_lists_shortcut_backup"),
                )
                SuggestionChip(
                    onClick = onOpenDraftBackup,
                    label = { Text("草稿备份") },
                    modifier = Modifier.testTag("my_food_lists_shortcut_draft_backup"),
                )
            }
        }

        if (catalogCheckFailed) {
            item(key = "catalog_error") {
                Text(
                    "无法检查原食单更新，请检查网络后重试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (container != null) {
            item("favorites") {
                val author by container.authorAccount.author.collectAsState()
                val dish = com.campuseats.storage.backup.ListRecommendation.KIND_ITEM
                JinchiCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("我的收藏", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            stars.take(3).forEach {
                                FoodArtImage(input = FoodArtInput(item = it.name), modifier = Modifier.size(36.dp))
                            }
                        }
                        Row {
                            listOf("商家与场所", "单品").forEach { label ->
                                val count = stars.count { (it.kind == dish) == (label == "单品") }
                                TextButton(onClick = { starType = if (starType == label) null else label }) { Text("$label $count") }
                            }
                        }
                        if (starType != null) {
                            val shown = stars.filter {
                                (it.kind == dish) == (starType == "单品") && it.name.contains(searchQuery.trim(), true)
                            }
                            if (shown.isEmpty()) Text("暂无匹配的收藏")
                            com.campuseats.ui.settings.SavedItemsRows(container, author?.id, shown, onMessage, onLibraryChanged)
                        }
                    }
                }
            }
            item("switch") {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { showingSaved = false }, enabled = showingSaved) { Text("我创建的 ${items.size}") }
                    TextButton(onClick = { showingSaved = true }, enabled = !showingSaved,
                        modifier = Modifier.testTag("my_saved_works")) { Text("我收藏的 ${saved.size}") }
                }
            }
        }
        if (showingSaved && container != null) {
            val visible = saved.filter { (it.name + " " + it.author).contains(searchQuery.trim(), true) }
            if (visible.isEmpty()) item { Text("暂无匹配的收藏食单") }
            items(visible.chunked(2)) { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { entry ->
                        val gone = entry.statusCode == SavedPublicWork.TAKEN_DOWN
                        Column(Modifier.weight(1f)) {
                            JinchiCard(onClick = if (gone) null else ({ onOpenSaved(entry.workId) }),
                                modifier = Modifier.fillMaxWidth().testTag("my_saved_${entry.workId}")) {
                                Column(Modifier.padding(12.dp)) {
                                    FoodArtImage(input = FoodArtInput(item = entry.name), modifier = Modifier.size(64.dp))
                                    Text(entry.name, style = MaterialTheme.typography.titleMedium)
                                    Text(entry.author)
                                    if (gone) Text("已下架") else entry.entryCount?.let { Text("$it 条推荐") }
                                }
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    if (container.workFavoriteStore.remove(entry.workId)) {
                                        saved = container.workFavoriteStore.list()
                                    } else onMessage("未能移出收藏")
                                }
                            }) { Text("移出收藏") }
                        }
                    }
                    if (pair.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
        } else if (items.isEmpty()) {
            item(key = "empty_state") {
                JinchiCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("my_food_lists_empty"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        Text(
                            "我的食单",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "还没有本机食单草稿。可以先制作一份，本机草稿无需登录即可继续编辑；保存草稿不会投稿或发布。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = { quickCreateOpen = true },
                                enabled = !busy,
                                modifier = Modifier.testTag("my_food_lists_empty_cta"),
                            ) {
                                Text("开始写第一份食单")
                            }
                            TextButton(
                                onClick = onOpenFullEditor,
                                enabled = !busy,
                            ) {
                                Text("制作食单")
                            }
                        }
                    }
                }
            }
        } else if (filteredItems.isEmpty()) {
            item(key = "no_match") {
                JinchiCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("my_food_lists_no_match"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "没有找到匹配「${searchQuery.trim()}」的食单",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = { onSearchQueryChange("") }) {
                            Text("清空搜索")
                        }
                    }
                }
            }
        } else {
            items(filteredItems.chunked(2), key = { it.first().key }) { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { item ->
                        Column(Modifier.weight(1f)) {
                MyFoodListCard(
                    item = item,
                    busy = busy,
                    onClick = { onOpenItem(item) },
                    onOpenStatus = onOpenStatus?.let { handler -> { handler(item) } },
                    onOpenMerge = onOpenMerge,
                )
                        }
                    }
                    if (pair.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
        }

        if (footerContent != null) {
            item(key = "footer") {
                footerContent()
            }
        }
    }
}

@Composable
private fun MyFoodListCard(
    item: MyFoodListItem,
    busy: Boolean,
    onClick: () -> Unit,
    onOpenStatus: (() -> Unit)? = null,
    onOpenMerge: (CampusListDraft, CatalogWork) -> Unit,
) {
    JinchiCard(
        onClick = if (!busy) onClick else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("my_food_list_item_${item.key}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FoodArtImage(input = FoodArtInput(item = item.title), modifier = Modifier.size(56.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (item.status != MyFoodListStatus.PRIVATE) StatusPill(status = item.status)
            }

            Text(
                text = item.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            item.statusNote?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.status == MyFoodListStatus.NEEDS_CHANGES) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedButton(
                    onClick = onClick,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("my_food_list_action_${item.key}"),
                ) {
                    Text(item.actionLabel)
                }

                if (onOpenStatus != null && item.work != null) {
                    val statusActionLabel = when (item.status) {
                        MyFoodListStatus.PENDING_REVIEW -> "查看进度"
                        MyFoodListStatus.NEEDS_CHANGES -> "退回原因"
                        else -> "发布状态"
                    }
                    TextButton(
                        onClick = onOpenStatus,
                        enabled = !busy,
                        modifier = Modifier.testTag("my_food_list_status_${item.key}"),
                    ) {
                        Text(statusActionLabel)
                    }
                }

                val draft = item.draft
                val sourceWork = item.sourceWork
                if (item.hasSourceUpdate && draft != null && sourceWork != null && draft.sourceBaseline != null) {
                    TextButton(
                        onClick = { onOpenMerge(draft, sourceWork) },
                        enabled = !busy,
                        modifier = Modifier.testTag("draft_view_update_${draft.id}"),
                    ) {
                        Text("查看变化")
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(status: MyFoodListStatus) {
    val (container, content) = statusColors(status)
    Surface(
        shape = RoundedCornerShape(50),
        color = container,
        contentColor = content,
    ) {
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun statusColors(status: MyFoodListStatus): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (status) {
        MyFoodListStatus.PRIVATE -> scheme.surfaceVariant to scheme.onSurfaceVariant
        MyFoodListStatus.UNSUBMITTED_CHANGES -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        MyFoodListStatus.PENDING_REVIEW -> scheme.secondaryContainer to scheme.onSecondaryContainer
        MyFoodListStatus.NEEDS_CHANGES -> scheme.errorContainer to scheme.onErrorContainer
        MyFoodListStatus.PUBLISHED -> scheme.primaryContainer to scheme.onPrimaryContainer
    }
}

@Composable
private fun QuickCreateFoodListDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
    onSkipName: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.92f),
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("新建食单") },
        text = {
            Column(
                modifier = Modifier.testTag("my_food_lists_quick_create_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 40) name = it },
                    label = { Text("食单名称") },
                    placeholder = { Text("例如，学校附近的面包店") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("my_food_lists_quick_create_name"),
                )
                Text(
                    "无需登录，将先创建为本机私人食单，保存不会自动发布。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = onSkipName,
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("my_food_lists_quick_create_skip"),
                ) {
                    Text("跳过名称直接写")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.trim()) },
                enabled = !busy && name.trim().isNotEmpty(),
                modifier = Modifier.testTag("my_food_lists_quick_create_confirm"),
            ) {
                Text("创建")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
            ) {
                Text("取消")
            }
        },
    )
}
