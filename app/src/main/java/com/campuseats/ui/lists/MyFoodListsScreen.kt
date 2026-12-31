package com.campuseats.ui.lists

import com.campuseats.campus.AuthorWork
import com.campuseats.campus.WorkComparison
import com.campuseats.campus.WorkVersion
import com.campuseats.campus.RestorePart
import com.campuseats.campus.authorTakedown
import com.campuseats.campus.takedownLabel
import com.campuseats.campus.merchantDiff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.campuseats.ui.theme.PosterPalette
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.R
import com.campuseats.campus.CatalogWork
import com.campuseats.update.AppVersion
import com.campuseats.campus.SavedPublicWork
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.foodPictures
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.ui.components.LocalFoodArt
import com.campuseats.ui.settings.HomeCream
import com.campuseats.ui.settings.HomeInk
import com.campuseats.ui.settings.HomeLine
import com.campuseats.ui.settings.HomeMuted
import com.campuseats.ui.settings.HomeYellow
import com.campuseats.ui.settings.toCoverDraft
import androidx.compose.foundation.Image

/**
 * 我的食单：按第二轮原型重做。
 * - 单顶栏：返回 + 标题 + 搜索 + 新建 `+` + 更多 `···` 管理菜单（已导入与更新、待处理分享、我的分享、作者账号、个人备份与恢复）；
 * - 仅在有真实待办时于顶部显示一条紧凑待办提示条；
 * - 黄色「我的收藏」横幅（展开复用收藏集合）；
 * - 「我创建的 / 我收藏的」双列食单封面；
 * - 空态只保留 1 个「新建食单」主按钮。
 */
@Composable
fun MyFoodListsScreen(
    items: List<MyFoodListItem>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    listState: androidx.compose.foundation.ScrollState,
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
    onOpenShares: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    onOpenSync: (() -> Unit)? = null,
    todoBannerText: String? = null,
    onOpenTodo: () -> Unit = {},
    modifier: Modifier = Modifier,
    headerContent: (@Composable () -> Unit)? = null,
    footerContent: (@Composable () -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    savedWorks: List<SavedPublicWork> = emptyList(),
    onOpenSavedWork: (String) -> Unit = {},
    onRemoveSavedWork: (String) -> Unit = {},
    favoritePlaces: Int = 0,
    favoriteItems: Int = 0,
    importedCount: Int = 0,
    pendingCount: Int = 0,
    favoritesContent: (@Composable () -> Unit)? = null,
    workActions: (@Composable (AuthorWork) -> Unit)? = null,
    onDeleteDraft: ((CampusListDraft) -> Unit)? = null,
) {
    var searchOpen by remember { mutableStateOf(searchQuery.isNotEmpty()) }
    val searchFocus = remember { FocusRequester() }
    var quickCreateOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var draftFolderOpen by remember { mutableStateOf(false) }
    var pendingDeleteDraft by remember { mutableStateOf<CampusListDraft?>(null) }
    var showFavorites by remember { mutableStateOf(false) }
    var tabSaved by remember { mutableStateOf(false) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    val cream = if (dark) PosterPalette.darkCream else HomeCream
    val ink = if (dark) PosterPalette.cream else HomeInk
    val muted = if (dark) PosterPalette.darkMuted else HomeMuted
    val line = if (dark) PosterPalette.darkLine else HomeLine
    val filteredItems = remember(items, searchQuery) {
        filterMyFoodLists(items, searchQuery)
    }
    // 草稿箱只收纳已发布作品的修订稿 / 历史恢复稿；用户自己新建、未发布的私人食单
    // 直接留在「我创建的」主列表里可查看和继续编辑，不再只藏在草稿箱。
    val draftOnlyItems = remember(items) { items.filter { it.isPublishingDraftItem() } }
    val visibleCreatedItems = filteredItems.filterNot { it.isPublishingDraftItem() }
    val visibleDraftItems = if (searchQuery.isBlank()) draftOnlyItems else filterMyFoodLists(draftOnlyItems, searchQuery)
    val filteredSaved = remember(savedWorks, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) savedWorks else savedWorks.filter {
            listOf(it.name, it.author, it.school.orEmpty(), it.campus.orEmpty()).any { s -> s.contains(q, true) }
        }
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(cream)
            .then(if (onBack != null) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
            .verticalScroll(listState)
            .testTag("my_food_lists_list")
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(36.dp).testTag("my_food_lists_back"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = ink, modifier = Modifier.size(22.dp))
                }
            } else {
                Spacer(Modifier.size(12.dp))
            }
            Spacer(Modifier.width(2.dp))
            Text(
                "我的食单",
                modifier = Modifier.weight(1f),
                fontSize = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.ExtraBold,
                color = ink,
            )
            IconButton(
                onClick = {
                    if (searchOpen) onSearchQueryChange("")
                    searchOpen = !searchOpen
                },
                modifier = Modifier.size(38.dp).testTag("my_food_lists_search_toggle"),
            ) {
                Icon(
                    if (searchOpen) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = if (searchOpen) "退出搜索" else "搜索食单",
                    tint = ink,
                )
            }
            IconButton(
                onClick = { draftFolderOpen = true },
                enabled = !busy,
                modifier = Modifier.size(38.dp).testTag("my_food_lists_drafts_button"),
            ) {
                Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.TopEnd) {
                    Icon(Icons.Default.FolderOpen, contentDescription = "草稿箱", tint = ink, modifier = Modifier.align(Alignment.BottomStart).size(24.dp))
                    if (draftOnlyItems.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .background(HomeYellow, RoundedCornerShape(8.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                .testTag("my_food_lists_drafts_badge"),
                        ) {
                            Text(
                                draftOnlyItems.size.coerceAtMost(99).toString(),
                                color = HomeInk,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
            IconButton(
                onClick = { quickCreateOpen = true },
                enabled = !busy,
                modifier = Modifier.size(38.dp).testTag("my_food_lists_create"),
            ) {
                Icon(Icons.Default.Add, contentDescription = "新建食单", tint = ink)
            }
            Box {
                IconButton(
                    onClick = { moreMenuOpen = true },
                    enabled = !busy,
                    modifier = Modifier.size(38.dp).testTag("my_food_lists_more"),
                ) {
                    Icon(Icons.Default.MoreVert, contentDescription = "更多", tint = ink)
                }
                DropdownMenu(
                    expanded = moreMenuOpen,
                    onDismissRequest = { moreMenuOpen = false },
                ) {
                    listOfNotNull(
                        Triple("已导入与更新", "my_food_lists_menu_imported", onOpenImported),
                        Triple("待处理分享", "my_food_lists_menu_pending", onOpenPending),
                        Triple("我的分享", "my_food_lists_menu_shares", onOpenShares),
                        onOpenSync?.let { Triple("同步本机商家改动", "my_food_lists_menu_sync", it) },
                        Triple("作者账号", "my_food_lists_menu_account", onOpenAccount),
                        Triple("个人备份与恢复", "my_food_lists_menu_backup", onOpenBackup),
                    ).forEach { (label, tag, action) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                moreMenuOpen = false
                                action()
                            },
                            modifier = Modifier.testTag(tag),
                        )
                    }
                }
            }
        }

        if (!todoBannerText.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(HomeYellow)
                    .clickable(onClick = onOpenTodo)
                    .testTag("my_food_lists_action_banner")
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    todoBannerText,
                    color = HomeInk,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text("›", color = HomeInk, fontSize = 18.sp)
            }
        }

        if (searchOpen) {
            androidx.compose.runtime.LaunchedEffect(Unit) {
                if (searchQuery.isEmpty()) searchFocus.requestFocus()
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = cream,
                border = androidx.compose.foundation.BorderStroke(1.dp, line),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, tint = muted, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.size(8.dp))
                    Box(Modifier.weight(1f).padding(vertical = 9.dp)) {
                        if (searchQuery.isEmpty()) {
                            Text("搜食单、作者或店名", color = muted, style = MaterialTheme.typography.bodySmall)
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = TextStyle(color = ink, fontSize = 14.sp),
                            cursorBrush = SolidColor(ink),
                            modifier = Modifier.fillMaxWidth().focusRequester(searchFocus).testTag("my_food_lists_search"),
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier.testTag("my_food_lists_search_clear"),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "清空搜索", tint = muted)
                        }
                    }
                }
            }
        }

        FavoritesBanner(
            places = favoritePlaces,
            items = favoriteItems,
            onClick = { showFavorites = !showFavorites },
        )

        if (showFavorites) {
            Column(
                modifier = Modifier.fillMaxWidth().testTag("my_favorites_panel"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (favoritesContent != null) {
                    favoritesContent()
                } else {
                    Text("还没有收藏的商家或单品", color = muted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MyListsTab(
                label = "我创建的 ${items.count { !it.isPublishingDraftItem() }}",
                selected = !tabSaved,
                tag = "my_lists_tab_created",
                ink = ink,
                muted = muted,
                onClick = { tabSaved = false },
            )
            MyListsTab(
                label = "我收藏的 ${savedWorks.size}",
                selected = tabSaved,
                tag = "saved_works",
                ink = ink,
                muted = muted,
                onClick = { tabSaved = true },
            )
        }

        if (catalogCheckFailed) {
            Text(
                "无法检查原食单更新，请检查网络后重试。",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
        }

        if (!tabSaved) {
            if (visibleCreatedItems.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("my_food_lists_empty")
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        if (searchQuery.isNotBlank()) "没有找到匹配的食单" else "还没有创建或发布食单",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ink,
                    )
                    if (searchQuery.isBlank()) {
                        Text(
                            "可以先新建一份，未发布的私人食单和已发布作品都会留在「我创建的」里；保存草稿不会发布。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = muted,
                        )
                        Button(
                            onClick = { quickCreateOpen = true },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = HomeYellow, contentColor = HomeInk),
                            modifier = Modifier.testTag("my_food_lists_empty_cta"),
                        ) { Text("新建食单", fontWeight = FontWeight.Bold) }
                    }
                }
            } else {
                visibleCreatedItems.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowItems.forEach { item ->
                            MyFoodListGridCard(
                                item = item,
                                modifier = Modifier.weight(1f),
                                busy = busy,
                                onClick = { onOpenItem(item) },
                                onDeletePrivate = if (onDeleteDraft == null) null else { draft -> pendingDeleteDraft = draft },
                                onOpenStatus = onOpenStatus?.let { handler -> { handler(item) } },
                                onOpenMerge = onOpenMerge,
                                workActions = workActions,
                                ink = ink,
                                muted = muted,
                            )
                        }
                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else {
            if (filteredSaved.isEmpty()) {
                Text(
                    if (savedWorks.isEmpty()) "还没有收藏的食单，看到喜欢的食单点星就收在这里。" else "没有找到匹配的收藏食单",
                    color = muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                filteredSaved.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowItems.forEach { work ->
                            SavedWorkGridCard(
                                work = work,
                                modifier = Modifier.weight(1f),
                                onOpen = { onOpenSavedWork(work.workId) },
                                onRemove = { onRemoveSavedWork(work.workId) },
                                ink = ink,
                                muted = muted,
                                dark = dark,
                            )
                        }
                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        if (headerContent != null) {
            headerContent()
        }

        if (footerContent != null) {
            footerContent()
        }
    }

    if (draftFolderOpen) {
        AlertDialog(
            onDismissRequest = { draftFolderOpen = false },
            title = { Text("草稿箱（${draftOnlyItems.size}）") },
            text = {
                if (visibleDraftItems.isEmpty()) {
                    Text(
                        if (draftOnlyItems.isEmpty()) "还没有草稿。已发布作品的修订稿或历史版本恢复稿会收纳在这里。"
                        else "草稿箱里没有匹配当前搜索的食单。",
                        color = muted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Column(
                        modifier = Modifier.height(360.dp).verticalScroll(rememberScrollState())
                            .testTag("my_food_lists_drafts_list"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        visibleDraftItems.forEach { item ->
                            val draft = item.draft
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = cream,
                                border = androidx.compose.foundation.BorderStroke(1.dp, line),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable(enabled = !busy) {
                                                draftFolderOpen = false
                                                onOpenItem(item)
                                            }
                                            .testTag("my_food_list_draft_item_${item.key}"),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(item.title, fontWeight = FontWeight.Bold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        item.statusNote?.takeIf { it.isNotBlank() }?.let {
                                            Text(it, style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    if (draft != null && onDeleteDraft != null) {
                                        IconButton(
                                            onClick = { pendingDeleteDraft = draft },
                                            enabled = !busy,
                                            modifier = Modifier.size(40.dp).testTag("my_food_list_draft_delete_${item.key}"),
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "删除草稿${item.title}",
                                                tint = muted,
                                                modifier = Modifier.size(19.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { draftFolderOpen = false }) { Text("关闭") }
            },
        )
    }
    pendingDeleteDraft?.let { draft ->
        val target = items.firstOrNull { it.work == null && it.draft == draft }
        val privateList = target != null && !target.isPublishingDraftItem()
        AlertDialog(
            onDismissRequest = { pendingDeleteDraft = null },
            title = { Text(if (privateList) "删除私人食单？" else "删除草稿？") },
            text = { Text("「${draft.name.trim().ifEmpty { "未命名食单" }}」删除后无法恢复，也不会影响已经公开发布的作品。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteDraft = null
                        onDeleteDraft?.invoke(draft)
                    },
                    enabled = !busy && target != null,
                    modifier = Modifier.testTag("my_food_list_draft_delete_confirm"),
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDraft = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun MyListsTab(
    label: String,
    selected: Boolean,
    tag: String,
    ink: Color,
    muted: Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
            color = if (selected) ink else muted,
        )
        Box(
            Modifier
                .width(if (selected) 68.dp else 0.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(HomeYellow),
        )
    }
}

@Composable
private fun FavoritesBanner(places: Int, items: Int, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = PosterPalette.posterYellow,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("saved_items"),
    ) {
        Box(Modifier.fillMaxWidth()) {
            Canvas(Modifier.fillMaxWidth().height(10.dp).align(Alignment.BottomCenter)) {
                val cell = 8.dp.toPx()
                val cols = (size.width / cell).toInt() + 1
                val rows = (size.height / cell).toInt() + 1
                for (r in 0 until rows) for (c in 0 until cols) {
                    if ((r + c) % 2 == 0) {
                        drawRect(PosterPalette.inkShade, topLeft = Offset(c * cell, r * cell), size = Size(cell, cell))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.Star, contentDescription = null, tint = HomeInk, modifier = Modifier.size(19.dp))
                        Text("我的收藏", fontWeight = FontWeight.ExtraBold, color = HomeInk, fontSize = 19.sp)
                    }
                    Text(
                        "$places 家商家 · $items 个单品",
                        style = MaterialTheme.typography.bodySmall,
                        color = HomeInk.copy(alpha = 0.78f),
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(modifier = Modifier.size(width = 120.dp, height = 80.dp)) {
                    Image(
                        painter = painterResource(R.drawable.food_b10_croissant),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(75.dp).align(Alignment.BottomStart).offset(y = 9.dp),
                    )
                    Image(
                        painter = painterResource(R.drawable.jubao_loaf),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(70.dp).align(Alignment.TopEnd),
                    )
                }
            }
        }
    }
}

@Composable
internal fun WorkActions(
    work: AuthorWork,
    versions: suspend () -> List<WorkVersion>,
    compare: suspend (Int) -> WorkComparison,
    onRestore: suspend (WorkComparison, Set<RestorePart>) -> Unit,
    onResubmit: () -> Unit,
    onTakeDown: suspend () -> Unit,
    onError: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var takingDown by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<WorkVersion>?>(null) }
    var comparison by remember { mutableStateOf<WorkComparison?>(null) }
    var parts by remember { mutableStateOf(RestorePart.values().toSet()) }
    var confirming by remember { mutableStateOf(false) }
    fun request(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onError()
            } finally {
                busy = false
            }
        }
    }
    Box {
        TextButton(onClick = { menu = true }, enabled = !busy, contentPadding = PaddingValues(0.dp)) {
            Text("更多")
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            work.takedownLabel?.let { label ->
                Text("$label · ${work.removalReason.ifBlank { work.reason }}", Modifier.padding(12.dp))
                Text(
                    if (work.authorTakedown) "可随时重新发布" else "如需恢复请联系管理员",
                    Modifier.padding(horizontal = 12.dp),
                )
            }
            DropdownMenuItem(text = { Text("历史版本") }, onClick = {
                menu = false
                request { history = versions() }
            })
            if (work.takedownLabel == null) {
                DropdownMenuItem(text = { Text("自行下架") }, onClick = { menu = false; takingDown = true })
            } else if (work.authorTakedown) {
                DropdownMenuItem(text = { Text("重新发布") }, onClick = { menu = false; onResubmit() })
            }
        }
    }
    if (takingDown) AlertDialog(
        onDismissRequest = { takingDown = false },
        title = { Text("确认自行下架？") },
        text = { Text("《${work.content.name}》将从公开目录移除，作者内容和本机草稿保留，可随时重新发布。") },
        confirmButton = { Button(onClick = { takingDown = false; request(onTakeDown) }) { Text("确认下架") } },
        dismissButton = { TextButton(onClick = { takingDown = false }) { Text("取消") } },
    )
    history?.let { rows ->
        val selected = comparison
        fun close() {
            if (!busy) {
                history = null
                comparison = null
                confirming = false
            }
        }
        AlertDialog(
            onDismissRequest = { close() },
            title = { Text(if (confirming) "新建待核对修订草稿？" else "历史版本") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (selected == null) {
                        if (rows.isEmpty()) Text("暂无历史版本")
                        rows.forEach { row ->
                            val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.published * 1000))
                            TextButton(enabled = !busy, onClick = {
                                request {
                                    comparison = compare(row.version)
                                    parts = RestorePart.values().toSet()
                                }
                            }) { Text("第 ${row.version} 版 · $date\n${row.summary}") }
                        }
                    } else if (confirming) {
                        Text("恢复第 ${selected.snapshot.contentVersion} 版的${parts.joinToString("、") { it.label }}。原草稿和未提交修改保留。核对后可直接发布。")
                    } else {
                        val snapshot = selected.snapshot
                        Text("当前内容 → 第 ${snapshot.contentVersion} 版 · ${snapshot.content.name}")
                        Text(snapshot.content.note)
                        val changes = selected.merchantDiff()
                        Text("商家新增 ${changes.added.size} 家，移除 ${changes.removed.size} 家，修改 ${changes.modified.size} 家")
                        val names = (selected.current.entryIds.zip(selected.current.content.merchants) +
                            snapshot.entryIds.zip(snapshot.content.merchants)).toMap()
                        fun describe(path: String): String {
                            val id = path.split('.').getOrNull(1)
                            val name = id?.let { names[it]?.name }
                            val label = when (path.substringAfterLast('.')) {
                                "phone" -> "电话"
                                "wechatId" -> "微信号"
                                "joinInstructions" -> "加入说明"
                                "contacts" -> "联系方式"
                                "name" -> "名称"
                                "note" -> "说明"
                                "ruleNote" -> "规则说明"
                                "pickupPoints" -> "取餐点"
                                "merchantOrder" -> "商家顺序"
                                "admin_takedown" -> "管理员下架"
                                "recommendations" -> "推荐"
                                "entryOrder" -> "条目排序"
                                "sections" -> "章节"
                                "themes" -> "主题"
                                "cover" -> "封面"
                                else -> path.substringAfterLast('.')
                            }
                            return if (name == null) label else "$name · $label"
                        }
                        with(selected.diff) {
                            listOf("新增" to added, "移除" to removed, "修改" to modified, "受限（不可恢复）" to restricted)
                                .forEach { (label, fields) ->
                                    Text("$label · " + fields.joinToString("、") { describe(it) }.ifBlank { "无" })
                                }
                        }
                        if (selected.current.takedownLabel == null || selected.current.authorTakedown) {
                            Text("默认整份恢复，取消勾选可部分恢复")
                            RestorePart.values().forEach { part ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(part in parts, onCheckedChange = {
                                        parts = if (it) parts + part else parts - part
                                    })
                                    Text(part.label)
                                }
                            }
                        } else Text("管理员下架 · 请联系管理员复核")
                    }
                }
            },
            confirmButton = {
                if (selected != null && (selected.current.takedownLabel == null || selected.current.authorTakedown)) {
                    Button(enabled = parts.isNotEmpty() && !busy, onClick = {
                        if (!confirming) confirming = true else request {
                            onRestore(selected, parts)
                            confirming = false
                            comparison = null
                            history = null
                        }
                    }) { Text(if (confirming) "确认新建草稿" else "恢复到草稿") }
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = {
                    if (confirming) confirming = false else if (selected != null) comparison = null else close()
                }) { Text(if (selected == null) "关闭" else "返回") }
            },
        )
    }
}

/** 双列缩略图上下排版，标题可使用完整宽度。 */
@Composable
private fun MyListThumbnail(title: String, themeCode: String, drawables: List<Int>) {
    val palette = coverPaletteFor(themeCode, MaterialTheme.colorScheme.surface.luminance() < 0.4f)
    val choices = LocalFoodArt.current
    val art = remember(title, drawables, choices, themeCode) {
        val key = choices.resolve(FoodArtInput(item = title)).id
        val titleArt = foodPictures[key]?.drawable?.takeUnless {
            key == "food_g01_plate" || themeCode == FoodListCoverTheme.JUBAO_THEME
        }
        (listOfNotNull(titleArt) + drawables).distinct().take(2)
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("food_list_cover_card"),
        shape = RoundedCornerShape(14.dp),
        color = palette.background,
        border = androidx.compose.foundation.BorderStroke(1.dp, palette.border),
    ) {
        Column(Modifier.padding(top = 9.dp)) {
            Text(
                title,
                modifier = Modifier.padding(horizontal = 10.dp),
                fontWeight = FontWeight.ExtraBold,
                color = palette.content,
                fontSize = 16.sp,
                lineHeight = 19.sp,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Box(Modifier.fillMaxWidth().height(53.dp).padding(horizontal = 12.dp)) {
                Text(
                    "✦", color = palette.sparkle, fontSize = 22.sp,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
                )
                art.firstOrNull()?.let {
                    Image(painterResource(it), null, Modifier.align(Alignment.CenterEnd).size(53.dp))
                }
                art.getOrNull(1)?.let {
                    Image(painterResource(it), null, Modifier.align(Alignment.BottomEnd).offset(x = (-46).dp).size(38.dp))
                }
            }
            Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                val side = size.height
                for (index in 0..(size.width / side).toInt() step 2) {
                    drawRect(palette.stripeAccent, Offset(index * side, 0f), Size(side, side))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MyFoodListGridCard(
    item: MyFoodListItem,
    modifier: Modifier = Modifier,
    busy: Boolean,
    onClick: () -> Unit,
    onDeletePrivate: ((CampusListDraft) -> Unit)?,
    onOpenStatus: (() -> Unit)? = null,
    workActions: (@Composable (AuthorWork) -> Unit)? = null,
    onOpenMerge: (CampusListDraft, CatalogWork) -> Unit,
    ink: Color,
    muted: Color,
) {
    val draft = remember(item.draft, item.work) {
        item.draft ?: item.work?.let { work ->
            val ids = work.entryIds
            val merchantMap = work.content.merchants.mapIndexed { index, merchant ->
                (ids.getOrNull(index)?.takeIf { it.isNotBlank() } ?: "entry-$index") to merchant
            }.toMap()
            CampusListDraft(
                id = work.id,
                name = work.content.name,
                author = work.content.author,
                note = work.content.note,
                merchants = merchantMap,
                recommendations = work.content.recommendations,
                cover = work.content.cover,
            )
        }
    }
    val themeCode = remember(draft) { draft?.let(::resolveCoverThemeCode) ?: FoodListCoverTheme.STICKER_COLLAGE }
    val drawables = if (draft != null) rememberCoverDrawables(draft, themeCode) else emptyList()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !busy, onClick = onClick)
            .testTag("my_food_list_item_${item.key}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        MyListThumbnail(item.title, themeCode, drawables)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val count = (draft?.merchants?.size ?: 0) + (draft?.recommendations?.size ?: 0)
            val cardCaption = if (count > 0) "$count 条推荐" else "暂无条目"
            Text(
                cardCaption,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val removal = item.work?.takedownLabel
            if (removal != null) Text(removal, style = MaterialTheme.typography.labelSmall)
            else if (item.status != MyFoodListStatus.PRIVATE) StatusPill(status = item.status)
            else if (item.work == null && item.draft != null && onDeletePrivate != null) {
                IconButton(
                    onClick = { onDeletePrivate(item.draft) },
                    enabled = !busy,
                    modifier = Modifier.size(40.dp).testTag("my_food_list_draft_delete_${item.key}"),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "删除食单${item.title}", tint = muted, modifier = Modifier.size(19.dp))
                }
            }
        }
        item.statusNote?.let { note ->
            Text(
                note,
                style = MaterialTheme.typography.labelSmall,
                color = if (item.status == MyFoodListStatus.NEEDS_CHANGES) MaterialTheme.colorScheme.error else muted,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onOpenStatus != null && item.work != null) {
                val statusActionLabel = when (item.status) {
                    MyFoodListStatus.REMOVED -> "下架详情"
                    MyFoodListStatus.NEEDS_CHANGES -> "退回原因"
                    else -> "发布状态"
                }
                TextButton(
                    onClick = onOpenStatus,
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    modifier = Modifier.testTag("my_food_list_status_${item.key}"),
                ) {
                    Text(statusActionLabel, style = MaterialTheme.typography.labelSmall)
                }
            }
            item.work?.takeIf { it.contentVersion > 0 }?.let { workActions?.invoke(it) }
            val d = item.draft
            val sourceWork = item.sourceWork
            if (item.hasSourceUpdate && d != null && sourceWork != null && d.sourceBaseline != null) {
                TextButton(
                    onClick = { onOpenMerge(d, sourceWork) },
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    modifier = Modifier.testTag("draft_view_update_${d.id}"),
                ) {
                    Text("查看变化", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun SavedWorkGridCard(
    work: SavedPublicWork,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    ink: Color,
    muted: Color,
    dark: Boolean,
) {
    val gone = work.statusCode == SavedPublicWork.TAKEN_DOWN
    val dummy = remember(work) {
        CatalogWork(
            id = work.workId,
            school = work.school.orEmpty(),
            campus = work.campus.orEmpty(),
            name = work.name,
            author = work.author,
            note = "",
            contentVersion = work.contentVersion ?: 1,
            updated = work.savedAtEpochMillis ?: 0L,
            schemaVersion = 1,
            senderAppVersion = AppVersion.current,
            merchants = emptyList(),
        )
    }
    val draft = remember(dummy) { dummy.toCoverDraft() }
    val themeCode = remember(draft) { resolveCoverThemeCode(draft) }
    val drawables = rememberCoverDrawables(draft, themeCode)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !gone, onClick = onOpen)
            .testTag("saved_open_${work.workId}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        MyListThumbnail(work.name, themeCode, drawables)
        if (!gone && work.entryCount != null) {
            Text("${work.entryCount} 条推荐", style = MaterialTheme.typography.labelSmall, color = ink)
        }
        Text(
            if (gone) "${work.author} · 已下架" else listOfNotNull(
                work.school?.takeIf { it.isNotBlank() }, work.author, work.contentVersion?.let { "第${it}版" },
            ).joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        TextButton(
            onClick = onRemove,
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
            modifier = Modifier.testTag("saved_remove_${work.workId}"),
        ) {
            Text("移除收藏", style = MaterialTheme.typography.labelSmall, color = muted)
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
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun statusColors(status: MyFoodListStatus): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (status) {
        MyFoodListStatus.PRIVATE -> scheme.surfaceVariant to scheme.onSurfaceVariant
        MyFoodListStatus.UNSUBMITTED_CHANGES -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        MyFoodListStatus.REMOVED -> scheme.errorContainer to scheme.onErrorContainer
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
