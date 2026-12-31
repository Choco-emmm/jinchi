package com.campuseats.ui.lists

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.campus.FavoriteMenuItem
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MenuItem
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChoice

/**
 * 独立的「添加推荐」批量选择页（C03 · #645）。
 *
 * 支持商家、场所与档口、现有单品、手写未建档、我的收藏及最近吃过。
 * 切换标签或改变筛选词均保留跨来源勾选；「全选当前结果」与「取消当前选择」仅作用于当前可见筛选结果。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddRecommendationScreen(
    draft: CampusListDraft,
    catalog: RulePackCatalog? = null,
    places: List<Place> = emptyList(),
    menuItems: List<MenuItem> = emptyList(),
    onCancel: () -> Unit,
    onConfirm: (AddRecommendationResult) -> Unit,
    modifier: Modifier = Modifier,
    favorites: List<FavoriteMenuItem> = emptyList(),
    records: List<MealRecord> = emptyList(),
    groupBuyInfoByMerchant: Map<String, String> = emptyMap(),
) {
    // 异步数据返回时只更新候选，保留用户的搜索词和已选项。
    var selections by remember(draft.id) { mutableStateOf(AddRecommendationState(draft)) }
    val state = selections.copy(
        existingDraft = draft, catalog = catalog, places = places, menuItems = menuItems,
        favorites = favorites, records = records, groupBuyInfoByMerchant = groupBuyInfoByMerchant,
    )

    var manualKind by remember { mutableStateOf(ListRecommendation.KIND_ITEM) }
    var manualName by remember { mutableStateOf("") }
    var manualLocation by remember { mutableStateOf("") }
    var manualPrice by remember { mutableStateOf("") }
    var manualReason by remember { mutableStateOf("") }
    var manualSaveToLibrary by remember { mutableStateOf(false) }

    BackHandler(onBack = onCancel)

    val pendingCount = state.pendingCount()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("add_recommendation_screen"),
        topBar = {
            TopAppBar(
                title = { Text("添加推荐") },
                navigationIcon = {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("add_recommendation_back"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "本次将加入 $pendingCount 项",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (pendingCount > 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.testTag("add_recommendation_pending_count"),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("add_recommendation_cancel"),
                        ) {
                            Text("取消")
                        }
                        Button(
                            enabled = pendingCount > 0,
                            onClick = { onConfirm(state.applyToDraft(draft)) },
                            modifier = Modifier
                                .weight(1.4f)
                                .testTag("add_recommendation_confirm"),
                        ) {
                            Text("确认加入")
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            ScrollableTabRow(
                selectedTabIndex = AddRecommendationSource.entries.indexOf(state.activeSource),
                edgePadding = 12.dp,
            ) {
                AddRecommendationSource.entries.forEach { source ->
                    Tab(
                        selected = state.activeSource == source,
                        onClick = { selections = state.copy(activeSource = source) },
                        text = { Text(source.label, maxLines = 1) },
                        modifier = Modifier.testTag("add_recommendation_tab_${source.code}"),
                    )
                }
            }

            if (state.activeSource != AddRecommendationSource.MANUAL) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = { selections = state.copy(searchQuery = it) },
                    placeholder = {
                        Text(
                            when (state.activeSource) {
                                AddRecommendationSource.MERCHANTS -> "搜索商家名或别名"
                                AddRecommendationSource.PLACES -> "搜索场所、档口名或别名"
                                AddRecommendationSource.MENU_ITEMS -> "搜索单品名、别名或商家"
                                AddRecommendationSource.FAVORITES -> "搜索收藏或来源食单"
                                AddRecommendationSource.RECENT -> "搜索最近吃过的商家或单品"
                                AddRecommendationSource.MANUAL -> ""
                            },
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { selections = state.copy(searchQuery = "") },
                                modifier = Modifier.testTag("add_recommendation_search_clear"),
                            ) {
                                Icon(Icons.Default.Clear, contentDescription = "清空搜索")
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("add_recommendation_search"),
                )

                SourceFilterRow(
                    state = state,
                    onUpdate = { selections = it },
                )

                BatchSelectionToolbar(
                    visibleCount = when (state.activeSource) {
                        AddRecommendationSource.MERCHANTS -> state.visibleMerchants().size
                        AddRecommendationSource.PLACES -> state.visiblePlaces().size
                        AddRecommendationSource.MENU_ITEMS -> state.visibleMenuItems().size
                        AddRecommendationSource.MANUAL -> state.visibleManualEntries().size
                        AddRecommendationSource.FAVORITES, AddRecommendationSource.RECENT -> state.visiblePersonalRows().size
                    },
                    onSelectAll = { selections = state.selectAllVisible() },
                    onClearVisible = { selections = state.clearVisibleSelection() },
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            when (state.activeSource) {
                AddRecommendationSource.FAVORITES, AddRecommendationSource.RECENT -> {
                    val visible = remember(state) { state.visiblePersonalRows() }
                    if (visible.isEmpty()) {
                        EmptySourceHint(
                            title = if (state.searchQuery.isNotBlank()) "没有匹配的推荐"
                                else if (state.activeSource == AddRecommendationSource.FAVORITES) "还没有收藏"
                                else "暂无关联的用餐记录",
                            subtitle = "也可以从商家、场所或单品中挑选。",
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth().testTag("add_recommendation_list_${state.activeSource.code}"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(visible, key = { it.key }) { row ->
                                SelectableSourceRow(
                                    title = row.title, subtitle = row.subtitle,
                                    checked = row.checked, alreadyInDraft = row.inDraft,
                                    onToggle = { selections = state.togglePersonal(row) },
                                    testTag = "add_personal_${row.key}",
                                )
                            }
                        }
                    }
                }
                AddRecommendationSource.MERCHANTS -> {
                    val visible = state.visibleMerchants()
                    if (visible.isEmpty()) {
                        EmptySourceHint(
                            title = if (catalog?.choices.isNullOrEmpty()) "本机商家库暂无商家" else "没有匹配的商家",
                            subtitle = if (catalog?.choices.isNullOrEmpty()) {
                                "可以切换到「手写未建档」直接录入。"
                            } else {
                                "换个关键词或别名试试，或清空筛选条件。"
                            },
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("add_recommendation_list_MERCHANTS"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(visible, key = { "m:${it.id}" }) { choice ->
                                val inDraft = state.isMerchantInDraft(choice)
                                val checked = choice.id in state.selectedMerchantIds
                                val subtitleParts = buildList {
                                    add(supplyModeLabel(choice.merchant.supplyMode))
                                    if (choice.merchant.aliases.isNotEmpty()) {
                                        add("别名：${choice.merchant.aliases.joinToString("、")}")
                                    }
                                    if (choice.isArchived) add("已归档")
                                }
                                SelectableSourceRow(
                                    title = choice.merchant.name,
                                    subtitle = subtitleParts.joinToString(" · "),
                                    checked = checked,
                                    alreadyInDraft = inDraft,
                                    onToggle = { selections = state.toggleMerchant(choice.id) },
                                    testTag = "add_recommendation_merchant_${choice.id}",
                                )
                            }
                        }
                    }
                }

                AddRecommendationSource.PLACES -> {
                    val visible = state.visiblePlaces()
                    if (visible.isEmpty()) {
                        EmptySourceHint(
                            title = if (places.isEmpty()) "暂无已记录的场所与档口" else "没有匹配的场所或档口",
                            subtitle = if (places.isEmpty()) {
                                "可以切换到「手写未建档」直接录入场所或档口名称。"
                            } else {
                                "换个关键词、别名或场所类型筛选试试。"
                            },
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("add_recommendation_list_PLACES"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(visible, key = { "p:${it.id}" }) { place ->
                                val inDraft = state.isPlaceInDraft(place)
                                val checked = place.id in state.selectedPlaceIds
                                val parentName = state.parentCanteenName(place)
                                val subtitleParts = buildList {
                                    add(place.kind.displayName)
                                    if (!parentName.isNullOrBlank()) add("位于 $parentName")
                                    place.floor?.takeIf { it.isNotBlank() }?.let { add(it) }
                                    place.stallNumber?.takeIf { it.isNotBlank() }?.let { add("${it}号档") }
                                    if (place.aliases.isNotEmpty()) {
                                        add("别名：${place.aliases.joinToString("、")}")
                                    }
                                }
                                SelectableSourceRow(
                                    title = place.name,
                                    subtitle = subtitleParts.joinToString(" · "),
                                    checked = checked,
                                    alreadyInDraft = inDraft,
                                    onToggle = { selections = state.togglePlace(place.id) },
                                    testTag = "add_recommendation_place_${place.id}",
                                )
                            }
                        }
                    }
                }

                AddRecommendationSource.MENU_ITEMS -> {
                    val visible = state.visibleMenuItems()
                    if (visible.isEmpty()) {
                        EmptySourceHint(
                            title = if (menuItems.isEmpty()) "暂无已记录的菜单单品" else "没有匹配的单品",
                            subtitle = if (menuItems.isEmpty()) {
                                "可以切换到「手写未建档」直接填写推荐单品。"
                            } else {
                                "换个单品名、别名或商家名试试。"
                            },
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("add_recommendation_list_MENU_ITEMS"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(visible, key = { "i:${it.id}" }) { item ->
                                val inDraft = state.isMenuItemInDraft(item)
                                val checked = item.id in state.selectedMenuItemIds
                                val subtitleParts = buildList {
                                    state.merchantNameFor(item).takeIf { it.isNotBlank() }?.let { add(it) }
                                    state.placeNameFor(item).takeIf { it.isNotBlank() }?.let { add(it) }
                                    val priceText = formatReferencePrice(item.referencePriceCents)
                                    if (priceText.isNotEmpty()) add("参考价 $priceText")
                                    if (item.aliases.isNotEmpty()) {
                                        add("别名：${item.aliases.joinToString("、")}")
                                    }
                                }
                                SelectableSourceRow(
                                    title = item.name,
                                    subtitle = subtitleParts.joinToString(" · ").ifBlank { "菜单单品" },
                                    checked = checked,
                                    alreadyInDraft = inDraft,
                                    onToggle = { selections = state.toggleMenuItem(item.id) },
                                    testTag = "add_recommendation_menu_item_${item.id}",
                                )
                            }
                        }
                    }
                }

                AddRecommendationSource.MANUAL -> {
                    ManualEntryPane(
                        modifier = Modifier.weight(1f),
                        kind = manualKind,
                        onKindChange = { manualKind = it },
                        name = manualName,
                        onNameChange = { manualName = it },
                        location = manualLocation,
                        onLocationChange = { manualLocation = it },
                        price = manualPrice,
                        onPriceChange = { manualPrice = it },
                        reason = manualReason,
                        onReasonChange = { manualReason = it },
                        saveToLibrary = manualSaveToLibrary,
                        onSaveToLibraryChange = { manualSaveToLibrary = it },
                        onQueueManualEntry = {
                            val entry = ManualRecommendationEntry(
                                kind = manualKind,
                                name = manualName,
                                merchantOrPlace = manualLocation,
                                priceText = manualPrice,
                                reason = manualReason,
                                saveToLocalMerchantLibrary = manualSaveToLibrary,
                            )
                            selections = state.addManualEntry(entry)
                            manualName = ""
                            manualLocation = ""
                            manualPrice = ""
                            manualReason = ""
                            manualSaveToLibrary = false
                        },
                        queuedEntries = state.manualEntries,
                        selectedIds = state.selectedManualEntryIds,
                        isEntryInDraft = state::isManualEntryInDraft,
                        onToggleEntry = { selections = state.toggleManualEntry(it) },
                        onRemoveEntry = { selections = state.removeManualEntry(it) },
                        onSelectAll = { selections = state.selectAllVisible() },
                        onClearAll = { selections = state.clearVisibleSelection() },
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceFilterRow(
    state: AddRecommendationState,
    onUpdate: (AddRecommendationState) -> Unit,
) {
    when (state.activeSource) {
        AddRecommendationSource.MERCHANTS -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.supplyModeFilter == null,
                    onClick = { onUpdate(state.copy(supplyModeFilter = null)) },
                    label = { Text("全部形态") },
                )
                SupplyMode.all.forEach { mode ->
                    FilterChip(
                        selected = state.supplyModeFilter == mode,
                        onClick = {
                            val next = if (state.supplyModeFilter == mode) null else mode
                            onUpdate(state.copy(supplyModeFilter = next))
                        },
                        label = { Text(mode.displayName) },
                    )
                }
                FilterChip(
                    selected = state.includeArchived,
                    onClick = { onUpdate(state.copy(includeArchived = !state.includeArchived)) },
                    label = { Text("含已归档") },
                    modifier = Modifier.testTag("add_recommendation_filter_archived"),
                )
            }
        }
        AddRecommendationSource.PLACES -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.placeKindFilter == null,
                    onClick = { onUpdate(state.copy(placeKindFilter = null)) },
                    label = { Text("全部场所") },
                )
                PlaceKind.entries.filterNot { it == PlaceKind.GENERIC }.forEach { kind ->
                    FilterChip(
                        selected = state.placeKindFilter == kind,
                        onClick = {
                            val next = if (state.placeKindFilter == kind) null else kind
                            onUpdate(state.copy(placeKindFilter = next))
                        },
                        label = { Text(kind.displayName) },
                        modifier = Modifier.testTag("add_recommendation_filter_place_${kind.code}"),
                    )
                }
            }
        }
        AddRecommendationSource.MENU_ITEMS, AddRecommendationSource.MANUAL,
        AddRecommendationSource.FAVORITES, AddRecommendationSource.RECENT -> Unit
    }
}

@Composable
private fun BatchSelectionToolbar(
    visibleCount: Int,
    onSelectAll: () -> Unit,
    onClearVisible: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "当前结果 $visibleCount 项",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                enabled = visibleCount > 0,
                onClick = onSelectAll,
                modifier = Modifier.testTag("add_recommendation_select_all_visible"),
            ) {
                Text("全选当前结果")
            }
            TextButton(
                enabled = visibleCount > 0,
                onClick = onClearVisible,
                modifier = Modifier.testTag("add_recommendation_clear_visible"),
            ) {
                Text("取消当前选择")
            }
        }
    }
}

@Composable
private fun SelectableSourceRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    alreadyInDraft: Boolean,
    onToggle: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (alreadyInDraft) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else if (checked) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (checked && !alreadyInDraft) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = !alreadyInDraft, onClick = onToggle)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked || alreadyInDraft,
                enabled = !alreadyInDraft,
                onCheckedChange = { if (!alreadyInDraft) onToggle() },
            )
            Spacer(Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title.ifBlank { "未命名" },
                    style = MaterialTheme.typography.titleSmall,
                    color = if (alreadyInDraft) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (alreadyInDraft) {
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = "已在食单中",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ManualEntryPane(
    kind: String,
    onKindChange: (String) -> Unit,
    name: String,
    onNameChange: (String) -> Unit,
    location: String,
    onLocationChange: (String) -> Unit,
    price: String,
    onPriceChange: (String) -> Unit,
    reason: String,
    onReasonChange: (String) -> Unit,
    saveToLibrary: Boolean,
    onSaveToLibraryChange: (Boolean) -> Unit,
    onQueueManualEntry: () -> Unit,
    queuedEntries: List<ManualRecommendationEntry>,
    selectedIds: Set<String>,
    isEntryInDraft: (ManualRecommendationEntry) -> Boolean,
    onToggleEntry: (String) -> Unit,
    onRemoveEntry: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "直接写入当前食单草稿，默认不会改动本机商家库。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = kind == ListRecommendation.KIND_ITEM,
                onClick = { onKindChange(ListRecommendation.KIND_ITEM) },
                label = { Text("店铺 / 单品") },
                modifier = Modifier.testTag("add_recommendation_manual_kind_item"),
            )
            FilterChip(
                selected = kind == ListRecommendation.KIND_PLACE,
                onClick = { onKindChange(ListRecommendation.KIND_PLACE) },
                label = { Text("场所 / 档口") },
                modifier = Modifier.testTag("add_recommendation_manual_kind_place"),
            )
        }
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text(if (kind == ListRecommendation.KIND_PLACE) "场所或档口名称" else "店铺或单品名称") },
            placeholder = { Text(if (kind == ListRecommendation.KIND_PLACE) "例如：三饭二楼" else "例如：泰式打抛饭") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_recommendation_manual_name"),
        )
        OutlinedTextField(
            value = location,
            onValueChange = onLocationChange,
            label = { Text("所属商家或位置（可选）") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_recommendation_manual_location"),
        )
        OutlinedTextField(
            value = price,
            onValueChange = onPriceChange,
            label = { Text("参考价格（可选）") },
            placeholder = { Text("例如：12元") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_recommendation_manual_price"),
        )
        OutlinedTextField(
            value = reason,
            onValueChange = onReasonChange,
            label = { Text("推荐理由（可选）") },
            minLines = 2,
            maxLines = 3,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_recommendation_manual_reason"),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSaveToLibraryChange(!saveToLibrary) }
                .testTag("add_recommendation_manual_save_to_library"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = saveToLibrary,
                onCheckedChange = onSaveToLibraryChange,
            )
            Text(
                text = "同时保存到本机商家库",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        FilledTonalButton(
            enabled = name.trim().isNotEmpty(),
            onClick = onQueueManualEntry,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_recommendation_manual_add"),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("加入待选清单")
        }

        if (queuedEntries.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BatchSelectionToolbar(
                visibleCount = queuedEntries.size,
                onSelectAll = onSelectAll,
                onClearVisible = onClearAll,
            )
            queuedEntries.forEach { entry ->
                val inDraft = isEntryInDraft(entry)
                val checked = entry.id in selectedIds
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BoxSelectableManualCard(
                        modifier = Modifier.weight(1f),
                        entry = entry,
                        checked = checked,
                        alreadyInDraft = inDraft,
                        onToggle = { onToggleEntry(entry.id) },
                    )
                    IconButton(
                        onClick = { onRemoveEntry(entry.id) },
                        modifier = Modifier.testTag("add_recommendation_manual_remove_${entry.id}"),
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "移除待选条目",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxSelectableManualCard(
    entry: ManualRecommendationEntry,
    checked: Boolean,
    alreadyInDraft: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val details = buildList {
        add(if (entry.kind == ListRecommendation.KIND_PLACE) "场所" else "店铺/单品")
        entry.merchantOrPlace.takeIf { it.isNotBlank() }?.let { add(it) }
        entry.priceText.takeIf { it.isNotBlank() }?.let { add(it) }
        if (entry.saveToLocalMerchantLibrary) add("同时保存到本机商家库")
    }
    SelectableSourceRow(
        title = entry.name,
        subtitle = details.joinToString(" · "),
        checked = checked,
        alreadyInDraft = alreadyInDraft,
        onToggle = onToggle,
        testTag = "add_recommendation_manual_item_${entry.id}",
        modifier = modifier,
    )
}

@Composable
private fun EmptySourceHint(
    title: String,
    subtitle: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun supplyModeLabel(code: String): String =
    runCatching { SupplyMode.fromCode(code).displayName }.getOrDefault(code)
