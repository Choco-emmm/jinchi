package com.campuseats.ui.lists

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.campuseats.ui.settings.HomePaper
import com.campuseats.ui.settings.HomeYellow
import com.campuseats.ui.settings.toCoverDraft
import androidx.compose.foundation.Image

/**
 * 我的食单：按第二轮原型重做。
 * - 顶栏返回 + 标题 + 搜索/新建；
 * - 黄色「我的收藏」横幅（展开复用收藏集合）；
 * - 「我创建的 / 我收藏的」双列食单封面；
 * - 底部「我的记录」折叠低频入口（已导入、待处理、备份）。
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
) {
    var quickCreateOpen by remember { mutableStateOf(false) }
    var showFavorites by remember { mutableStateOf(false) }
    var tabSaved by remember { mutableStateOf(false) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    val cream = if (dark) PosterPalette.darkCream else HomeCream
    val paper = if (dark) PosterPalette.darkPaper else HomePaper
    val ink = if (dark) PosterPalette.cream else HomeInk
    val muted = if (dark) PosterPalette.darkMuted else HomeMuted
    val line = if (dark) PosterPalette.darkLine else HomeLine
    val filteredItems = remember(items, searchQuery) {
        filterMyFoodLists(items, searchQuery)
    }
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
            .verticalScroll(listState)
            .testTag("my_food_lists_list")
            .padding(horizontal = 16.dp, vertical = 8.dp),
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
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                color = ink,
            )
            IconButton(
                onClick = { quickCreateOpen = true },
                enabled = !busy,
                modifier = Modifier.size(38.dp).testTag("my_food_lists_create"),
            ) {
                Icon(Icons.Default.Add, contentDescription = "新建食单", tint = ink)
            }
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
                        modifier = Modifier.fillMaxWidth().testTag("my_food_lists_search"),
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
                label = "我创建的 ${items.size}",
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
            if (items.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("my_food_lists_empty")
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("还没有本机食单草稿", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = ink)
                    Text(
                        "可以先制作一份，本机草稿无需登录即可继续编辑；保存草稿不会投稿或发布。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { quickCreateOpen = true },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = HomeYellow, contentColor = HomeInk),
                            modifier = Modifier.testTag("my_food_lists_empty_cta"),
                        ) { Text("开始写第一份食单", fontWeight = FontWeight.Bold) }
                        TextButton(onClick = onOpenFullEditor, enabled = !busy) { Text("制作食单") }
                    }
                }
            } else if (filteredItems.isEmpty()) {
                Column(modifier = Modifier.fillMaxWidth().testTag("my_food_lists_no_match")) {
                    Text("没有找到匹配「${searchQuery.trim()}」的食单", color = ink)
                    TextButton(onClick = { onSearchQueryChange("") }) { Text("清空搜索") }
                }
            } else {
                filteredItems.chunked(2).forEach { rowItems ->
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
                                onOpenStatus = onOpenStatus?.let { handler -> { handler(item) } },
                                onOpenMerge = onOpenMerge,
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

        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("我的记录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = ink)
            RecordRow("已导入 ${importedCount} 家", tag = "my_food_lists_shortcut_imported", ink = ink, muted = muted, onClick = onOpenImported)
            RecordRow("待处理分享 ${pendingCount} 项", tag = "my_food_lists_shortcut_pending", ink = ink, muted = muted, onClick = onOpenPending)
            RecordRow("关注更新", tag = "my_food_lists_shortcut_updates", ink = ink, muted = muted, onClick = onOpenUpdates)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TextButton(onClick = onOpenBackup, modifier = Modifier.testTag("my_food_lists_shortcut_backup")) {
                    Text("个人备份与恢复", color = muted)
                }
                TextButton(onClick = onOpenDraftBackup, modifier = Modifier.testTag("my_food_lists_shortcut_draft_backup")) {
                    Text("草稿备份", color = muted)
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
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
            color = if (selected) ink else muted,
        )
        Box(
            Modifier
                .width(if (selected) 34.dp else 0.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(HomeYellow),
        )
    }
}

private fun Modifier.widthNoop() = this

@Composable
private fun FavoritesBanner(places: Int, items: Int, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = HomeYellow,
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
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 20.dp),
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
                Box(modifier = Modifier.size(width = 130.dp, height = 92.dp)) {
                    Image(
                        painter = painterResource(R.drawable.food_b10_croissant),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(88.dp).align(Alignment.BottomStart),
                    )
                    Image(
                        painter = painterResource(R.drawable.jubao_loaf),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(72.dp).align(Alignment.BottomEnd),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordRow(label: String, tag: String, ink: Color, muted: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = ink, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text("›", color = muted, fontSize = 20.sp)
    }
}

@Composable
private fun MyFoodListGridCard(
    item: MyFoodListItem,
    modifier: Modifier = Modifier,
    busy: Boolean,
    onClick: () -> Unit,
    onOpenStatus: (() -> Unit)? = null,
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
        if (draft != null) {
            FoodListCoverCard(
                title = item.title,
                authorLabel = "",
                itemCountLabel = "",
                themeCode = themeCode,
                drawables = drawables,
                compact = true,
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(88.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(HomeYellow)
                    .padding(10.dp),
            ) {
                Text(item.title, fontWeight = FontWeight.ExtraBold, color = HomeInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val cardCaption = item.subtitle.split(" · ").firstOrNull().orEmpty().ifBlank { "私人食单" }
            Text(
                cardCaption,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (item.status != MyFoodListStatus.PRIVATE) StatusPill(status = item.status)
        }
        item.statusNote?.let { note ->
            Text(
                note,
                style = MaterialTheme.typography.labelSmall,
                color = if (item.status == MyFoodListStatus.NEEDS_CHANGES) MaterialTheme.colorScheme.error else muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenStatus != null && item.work != null) {
                val statusActionLabel = when (item.status) {
                    MyFoodListStatus.PENDING_REVIEW -> "查看进度"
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
        FoodListCoverCard(
            title = work.name,
            authorLabel = work.author,
            itemCountLabel = if (gone) "" else work.entryCount?.let { "$it 条推荐" }.orEmpty(),
            themeCode = themeCode,
            drawables = drawables,
            compact = true,
        )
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
