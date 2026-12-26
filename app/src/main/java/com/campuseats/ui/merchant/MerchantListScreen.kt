package com.campuseats.ui.merchant

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.CustomGroup
import com.campuseats.storage.displayTitle
import com.campuseats.storage.GroupAssignMode
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantMatchReason
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.components.AddChannelEntryButton
import com.campuseats.ui.components.StancePill
import com.campuseats.ui.components.StatusPill
import com.campuseats.ui.components.SupplyModePill

/** 商家列表排序方式：默认收藏置顶，可按常吃、最近使用、开团优先或名称排序。 */
enum class MerchantSort(val label: String) {
    FAVORITE_FIRST("收藏置顶"),
    FREQUENT("常吃优先"),
    RECENT("最近使用"),
    RECENTLY_ADDED("最近添加"),
    ACTIVE_FIRST("正在开团优先"),
    NAME_ASC("按名称排序"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MerchantListScreen(
    merchants: List<MerchantProfile>,
    groups: List<CustomGroup>,
    filter: MerchantFilter,
    onFilterChange: (MerchantFilter) -> Unit,
    onCreateMerchant: () -> Unit,
    onOpenPlaces: () -> Unit = {},
    onOpenDetail: (String) -> Unit,
    onLaunchPreferred: (MerchantProfile) -> Unit,
    onEditMerchant: (String) -> Unit,
    onCreateGroup: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onRestoreMerchant: (String) -> Unit = {},
    onBatchDeleteMerchants: (List<String>) -> Unit = {},
    onBatchSetStance: (List<String>, MerchantStance) -> Unit = { _, _ -> },
    onBatchSetArchived: (List<String>, Boolean) -> Unit = { _, _ -> },
    onBatchAssignGroup: (List<String>, String, GroupAssignMode) -> Unit = { _, _, _ -> },
    onBringToListEditor: (List<String>) -> Unit = {},
    shareSelected: (@Composable (List<String>, () -> Unit) -> Unit)? = null,
    reasons: Map<String, List<MerchantMatchReason>> = emptyMap(),
    onImportFavorites: () -> Unit = {},
    onImportGroupList: () -> Unit = {},
    onOpenCampusLists: () -> Unit = {},
    onImportRulePack: () -> Unit = {},
    visionDecision: com.campuseats.core.VisionDecision? = null,
    campusLabel: String? = null,
    onBack: (() -> Unit)? = null,
    showTopBar: Boolean = true,
    smartIds: Set<String> = emptySet(),
    onOpenSmart: (String) -> Unit = onOpenDetail,
    onBatchSmartConfig: (List<String>) -> Unit = { ids -> ids.firstOrNull()?.let(onOpenSmart) },
    onIgnoreAllSmart: (List<String>) -> Unit = {},
    artHistory: Map<String, List<String>> = emptyMap(),
    sort: MerchantSort = MerchantSort.FAVORITE_FIRST,
    onSortChange: (MerchantSort) -> Unit = {},
    enabledScenes: Set<MealPlanningScene> = MealPlanningScene.entries.toSet(),
) {
    var showGroupDialog by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showBatchAddSheet by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var showBatchStanceDialog by remember { mutableStateOf(false) }
    var showBatchArchiveDialog by remember { mutableStateOf(false) }
    var showBatchGroupDialog by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf<List<String>?>(null) }
    sharing?.let { ids -> shareSelected?.invoke(ids) { sharing = null } }
    var showBatchActionsMenu by remember { mutableStateOf(false) }
    var pickedGroupId by remember { mutableStateOf<String?>(null) }
    var groupAttachMode by remember { mutableStateOf(GroupAssignMode.ATTACH) }
    var campusExpanded by rememberSaveable { mutableStateOf(false) }
    val useInlineCreateAction = LocalDensity.current.fontScale >= 1.25f ||
        LocalConfiguration.current.screenWidthDp <= 360
    val listState = rememberLazyListState()
    val visibleIds = remember(merchants) { merchants.mapTo(mutableSetOf()) { it.merchant.id } }
    val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }

    val groupBuyEnabled = MealPlanningScene.GROUP_BUYS in enabledScenes
    val favoritesImportEnabled = MealPlanningScene.DELIVERY in enabledScenes || groupBuyEnabled
    val visionEntriesHidden = visionDecision is com.campuseats.core.VisionDecision.EntryHidden

    fun exitSelectionMode() {
        selectionMode = false
        selectedIds = emptySet()
    }

    fun toggleSelect(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    BackHandler(enabled = selectionMode) {
        exitSelectionMode()
    }
    val activeFilterCount = listOf(
        filter.supplyMode != null,
        filter.venueKind != null,
        filter.stance != null,
        filter.groupId != null,
        filter.includeArchived,
    ).count { it }

    var previousFilter by remember { mutableStateOf(filter.copy(query = "")) }
    LaunchedEffect(filter.copy(query = "")) {
        val current = filter.copy(query = "")
        if (previousFilter != current) listState.scrollToItem(0)
        previousFilter = current
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = if (showTopBar) {
            ScaffoldDefaults.contentWindowInsets
        } else {
            WindowInsets(0, 0, 0, 0)
        },
        topBar = {
            if (showTopBar) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                        }
                    },
                    title = {
                        Text(
                            text = "商家管理",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // 顶部固定单行紧凑搜索栏 + 筛选按钮（带激活角标）+ 更多菜单
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("merchant_compact_top_bar"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedTextField(
                    value = filter.query,
                    onValueChange = { onFilterChange(filter.copy(query = it)) },
                    placeholder = {
                        Text(
                            text = "搜索商家或别名",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (filter.query.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { onFilterChange(filter.copy(query = "")) },
                                modifier = Modifier.testTag("merchant_search_clear"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "清空搜索")
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("merchant_search_input"),
                )

                IconButton(
                    onClick = { showFilterSheet = true },
                    modifier = Modifier.testTag("merchant_filter_sheet_button"),
                ) {
                    BadgedBox(
                        badge = {
                            if (activeFilterCount > 0) {
                                Badge(
                                    modifier = Modifier.testTag("merchant_filter_active_badge"),
                                ) {
                                    Text("$activeFilterCount")
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.FilterList,
                            contentDescription = "筛选",
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { showMoreMenu = true },
                        modifier = Modifier.testTag("merchant_more_menu_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "更多操作",
                        )
                    }
                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("批量添加") },
                            leadingIcon = {
                                Icon(Icons.Default.Add, contentDescription = null)
                            },
                            onClick = {
                                showMoreMenu = false
                                showBatchAddSheet = true
                            },
                            modifier = Modifier.testTag("merchant_batch_add_entry"),
                        )
                        DropdownMenuItem(
                            text = { Text("管理自定义分组") },
                            leadingIcon = {
                                Icon(Icons.Default.FolderOpen, contentDescription = null)
                            },
                            onClick = {
                                showMoreMenu = false
                                showGroupDialog = true
                            },
                            modifier = Modifier.testTag("merchant_manage_groups"),
                        )
                        DropdownMenuItem(
                            text = { Text("批量选择删除") },
                            leadingIcon = {
                                Icon(Icons.Default.Checklist, contentDescription = null)
                            },
                            onClick = {
                                showMoreMenu = false
                                selectionMode = true
                            },
                            modifier = Modifier.testTag("merchant_batch_select_menu"),
                        )
                    }
                }
            }

            if (selectionMode) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag("merchant_selection_bar"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        IconButton(
                            onClick = ::exitSelectionMode,
                            modifier = Modifier.testTag("merchant_selection_close"),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "退出多选")
                        }
                        Text(
                            text = "已选 ${selectedIds.size} 家",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("merchant_selection_count"),
                        )
                        TextButton(
                            onClick = {
                                selectedIds = if (allVisibleSelected) {
                                    selectedIds - visibleIds
                                } else {
                                    selectedIds + visibleIds
                                }
                            },
                            enabled = visibleIds.isNotEmpty(),
                            modifier = Modifier.testTag("merchant_selection_select_all"),
                        ) {
                            Text(if (allVisibleSelected) "取消全选" else "全选")
                        }
                        Box {
                            IconButton(
                                onClick = { showBatchActionsMenu = true },
                                enabled = selectedIds.isNotEmpty(),
                                modifier = Modifier.testTag("merchant_batch_actions_menu"),
                            ) {
                                Icon(Icons.Default.MoreVert, contentDescription = "批量操作")
                            }
                            DropdownMenu(
                                expanded = showBatchActionsMenu,
                                onDismissRequest = { showBatchActionsMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("批量改印象") },
                                    leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) },
                                    onClick = {
                                        showBatchActionsMenu = false
                                        showBatchStanceDialog = true
                                    },
                                    modifier = Modifier.testTag("merchant_batch_action_stance"),
                                )
                                DropdownMenuItem(
                                    text = { Text("批量改分组") },
                                    leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                                    onClick = {
                                        showBatchActionsMenu = false
                                        pickedGroupId = null
                                        showBatchGroupDialog = true
                                    },
                                    modifier = Modifier.testTag("merchant_batch_action_group"),
                                )
                                DropdownMenuItem(
                                    text = { Text("批量归档 / 恢复") },
                                    leadingIcon = { Icon(Icons.Default.Unarchive, contentDescription = null) },
                                    onClick = {
                                        showBatchActionsMenu = false
                                        showBatchArchiveDialog = true
                                    },
                                    modifier = Modifier.testTag("merchant_batch_action_archive"),
                                )
                                if (shareSelected != null) DropdownMenuItem(
                                    text = { Text("分享所选商家") },
                                    onClick = {
                                        showBatchActionsMenu = false
                                        sharing = selectedIds.toList()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("带入食单编辑器") },
                                    leadingIcon = { Icon(Icons.Default.Checklist, contentDescription = null) },
                                    onClick = {
                                        showBatchActionsMenu = false
                                        onBringToListEditor(selectedIds.toList())
                                        exitSelectionMode()
                                    },
                                    modifier = Modifier.testTag("merchant_batch_action_list"),
                                )
                            }
                        }
                        Button(
                            onClick = { showBatchDeleteConfirm = true },
                            enabled = selectedIds.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            modifier = Modifier.testTag("merchant_selection_delete"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("删除")
                        }
                    }
                }
            } else if (!useInlineCreateAction) {
                // Keep the creation action outside the scrolling cards, never over their actions.
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onOpenPlaces, modifier = Modifier.testTag("merchant_open_places")) {
                        Icon(Icons.Default.Place, contentDescription = null)
                        Text("场所")
                    }
                    TextButton(onClick = onCreateMerchant, modifier = Modifier.testTag("fab_create_merchant")) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Text("新建商家")
                    }
                }
            }
            if (!selectionMode && useInlineCreateAction) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onCreateMerchant,
                        modifier = Modifier.weight(1f).testTag("merchant_create_inline_action"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("新建商家")
                    }
                    OutlinedButton(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        onClick = onOpenPlaces,
                        modifier = Modifier.testTag("merchant_open_places"),
                    ) {
                        Icon(Icons.Default.Place, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("场所")
                    }
                }
            }

            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("merchant_list"),
            ) {
                item(key = "merchant_filter_header") {
                    // 多选沿用当前筛选结果，给选中的商家和批量操作留出空间。
                    if (selectionMode) return@item
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("merchant_filter_header"),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (campusExpanded) {
                            CampusListsBanner(
                                campusLabel = campusLabel,
                                onCollapse = { campusExpanded = false },
                                onOpen = onOpenCampusLists,
                            )
                        }
                        val ready = merchants.filter { it.merchant.id in smartIds }
                        if (ready.isNotEmpty()) {
                            val readyIds = ready.map { it.merchant.id }
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("smart_library_banner"),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "${ready.size} 家群通知已攒够",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("smart_library_count"),
                                    )
                                    TextButton(
                                        onClick = { onBatchSmartConfig(readyIds) },
                                        modifier = Modifier.testTag("smart_batch_configure"),
                                    ) { Text("一键配置") }
                                    TextButton(
                                        onClick = { onIgnoreAllSmart(readyIds) },
                                        modifier = Modifier.testTag("smart_ignore_all"),
                                    ) { Text("全部忽略") }
                                }
                            }
                        }

                        // 供给形态和实体店类型数量有限，窄屏换行，避免末项被截断。
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = filter.supplyMode == null,
                                onClick = {
                                    onFilterChange(filter.copy(supplyMode = null, venueKind = null))
                                },
                                label = { Text("全部形态") },
                            )
                            SupplyMode.all.forEach { mode ->
                                FilterChip(
                                    selected = filter.supplyMode == mode,
                                    onClick = {
                                        val nextMode = if (filter.supplyMode == mode) null else mode
                                        onFilterChange(
                                            filter.copy(
                                                supplyMode = nextMode,
                                                venueKind = if (nextMode == SupplyMode.ON_SITE) filter.venueKind else null,
                                            ),
                                        )
                                    },
                                    label = { Text(mode.displayName) },
                                )
                            }
                        }

                        // 到店子类型（仅到店形态有意义）：食堂 / 普通餐厅 / 饮品店 / 通用实体店。
                        if (filter.supplyMode == SupplyMode.ON_SITE) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(
                                    selected = filter.venueKind == null,
                                    onClick = { onFilterChange(filter.copy(venueKind = null)) },
                                    label = { Text("全部类型") },
                                )
                                OnSiteKind.entries.forEach { kind ->
                                    FilterChip(
                                        selected = filter.venueKind == kind,
                                        onClick = {
                                            onFilterChange(
                                                filter.copy(
                                                    venueKind = if (filter.venueKind == kind) null else kind,
                                                ),
                                            )
                                        },
                                        label = { Text(kind.displayName) },
                                    )
                                }
                            }
                        }

                        // 次级筛选与排序分层：排序入口 / 只看收藏 / 印象 / 分组 / 归档，单排横向滚动。
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!campusExpanded) {
                                FilterChip(
                                    selected = false,
                                    onClick = { campusExpanded = true },
                                    label = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("食单 ⌄")
                                        }
                                    },
                                    modifier = Modifier.testTag("merchant_campus_expand"),
                                )
                            }
                            FilterChip(
                                selected = false,
                                onClick = { showSortSheet = true },
                                label = { Text("排序：${sort.label}") },
                                modifier = Modifier.testTag("merchant_sort_button"),
                            )
                            FilterChip(
                                selected = filter.stance == MerchantStance.FAVORITE,
                                onClick = {
                                    onFilterChange(
                                        filter.copy(
                                            stance = if (filter.stance == MerchantStance.FAVORITE) {
                                                null
                                            } else {
                                                MerchantStance.FAVORITE
                                            },
                                        ),
                                    )
                                },
                                label = { Text("只看收藏") },
                                modifier = Modifier.testTag("merchant_favorite_only_toggle"),
                            )
                            MerchantStance.entries.forEach { stance ->
                                FilterChip(
                                    selected = filter.stance == stance,
                                    onClick = {
                                        onFilterChange(
                                            filter.copy(
                                                stance = if (filter.stance == stance) null else stance,
                                            ),
                                        )
                                    },
                                    label = { Text(stance.displayName) },
                                )
                            }
                            groups.forEach { group ->
                                FilterChip(
                                    selected = filter.groupId == group.id,
                                    onClick = {
                                        onFilterChange(
                                            filter.copy(
                                                groupId = if (filter.groupId == group.id) null else group.id,
                                            ),
                                        )
                                    },
                                    label = { Text("#${group.name}") },
                                )
                            }
                            FilterChip(
                                selected = filter.includeArchived,
                                onClick = {
                                    onFilterChange(filter.copy(includeArchived = !filter.includeArchived))
                                },
                                label = { Text("含已归档") },
                                modifier = Modifier.testTag("merchant_filter_include_archived"),
                            )
                        }
                    }
                }

                if (merchants.isEmpty()) {
                    item(key = "merchant_empty_state") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .testTag("merchant_empty_state"),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "暂无符合条件的商家",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showBatchAddSheet = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("merchant_empty_batch_add"),
                            ) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("批量添加")
                            }
                        }
                    }
                } else {
                    items(merchants, key = { it.merchant.id }) { profile ->
                        val id = profile.merchant.id
                        MerchantListCard(
                            profile = profile,
                            artHistory = artHistory[id].orEmpty(),
                            reasons = reasons[id].orEmpty(),
                            selectionMode = selectionMode,
                            selected = id in selectedIds,
                            onClick = {
                                if (selectionMode) {
                                    toggleSelect(id)
                                } else {
                                    onOpenDetail(id)
                                }
                            },
                            onLongClick = {
                                if (!selectionMode) {
                                    selectionMode = true
                                    selectedIds = setOf(id)
                                } else {
                                    toggleSelect(id)
                                }
                            },
                            onLaunchPreferred = { onLaunchPreferred(profile) },
                            onEdit = { onEditMerchant(id) },
                            onRestore = { onRestoreMerchant(id) },
                        )
                    }
                    item(key = "merchant_bottom_spacer") { Spacer(Modifier.height(72.dp)) }
                }
            }
        }
    }

    if (showSortSheet) {
        MerchantSortBottomSheet(
            sort = sort,
            favoriteOnly = filter.stance == MerchantStance.FAVORITE,
            onSortChange = onSortChange,
            onToggleFavoriteOnly = {
                onFilterChange(
                    filter.copy(
                        stance = if (filter.stance == MerchantStance.FAVORITE) {
                            null
                        } else {
                            MerchantStance.FAVORITE
                        },
                    ),
                )
            },
            onDismiss = { showSortSheet = false },
        )
    }

    if (showFilterSheet) {
        MerchantFilterBottomSheet(
            filter = filter,
            groups = groups,
            activeFilterCount = activeFilterCount,
            onFilterChange = onFilterChange,
            onDismiss = { showFilterSheet = false },
        )
    }

    if (showBatchAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBatchAddSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "批量添加商家",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "按数据来源选择导入方式；进入后都可先预览、去重、合并，确认后才会写入商家库。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (favoritesImportEnabled && !visionEntriesHidden) {
                    BatchAddSourceRow(
                        title = "导入收藏商家",
                        description = "选择美团 / 淘宝闪购收藏截图，AI 提取店名后逐条预览确认",
                        icon = Icons.Default.PhotoLibrary,
                        tag = "merchant_batch_add_favorites",
                        onClick = {
                            showBatchAddSheet = false
                            onImportFavorites()
                        },
                    )
                }
                if (groupBuyEnabled && !visionEntriesHidden) {
                    BatchAddSourceRow(
                        title = "导入微信群列表",
                        description = "选择群列表截图，识别群聊并绑定为商家的发团来源",
                        icon = Icons.Default.Checklist,
                        tag = "merchant_batch_add_group_list",
                        onClick = {
                            showBatchAddSheet = false
                            onImportGroupList()
                        },
                    )
                }
                BatchAddSourceRow(
                    title = "从食单导入",
                    description = "浏览共享食单，预览差异后增量导入商家与资料",
                    icon = Icons.Default.Star,
                    tag = "merchant_batch_add_campus",
                    onClick = {
                        showBatchAddSheet = false
                        onOpenCampusLists()
                    },
                )
                BatchAddSourceRow(
                    title = "从文件批量导入",
                    description = "选择规则包 / JSON / ZIP 文件，预览差异后仅新增商家或补缺",
                    icon = Icons.Default.FolderOpen,
                    tag = "merchant_batch_add_file",
                    onClick = {
                        showBatchAddSheet = false
                        onImportRulePack()
                    },
                )
                TextButton(
                    onClick = {
                        showBatchAddSheet = false
                        onOpenCampusLists()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merchant_batch_add_campus_manage"),
                ) {
                    Text("食单管理与浏览")
                }
            }
        }
    }

    if (showGroupDialog) {
        ManageGroupsDialog(
            groups = groups,
            onDismiss = { showGroupDialog = false },
            onCreateGroup = onCreateGroup,
            onDeleteGroup = onDeleteGroup,
        )
    }

    if (showBatchDeleteConfirm && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            modifier = Modifier.testTag("merchant_batch_delete_dialog"),
            title = { Text("删除所选 $count 家商家？") },
            text = {
                Text("删除后将从商家库、推荐与翻牌候选中移除这 $count 家商家，操作后可在顶部提示中立即撤销。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val toDelete = selectedIds.toList()
                        showBatchDeleteConfirm = false
                        exitSelectionMode()
                        onBatchDeleteMerchants(toDelete)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("merchant_batch_delete_confirm"),
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBatchDeleteConfirm = false },
                    modifier = Modifier.testTag("merchant_batch_delete_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showBatchStanceDialog && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchStanceDialog = false },
            modifier = Modifier.testTag("merchant_batch_stance_dialog"),
            title = { Text("批量修改印象 · $count 家") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MerchantStance.entries.forEach { stance ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        val ids = selectedIds.toList()
                                        showBatchStanceDialog = false
                                        exitSelectionMode()
                                        onBatchSetStance(ids, stance)
                                    }
                                )
                                .testTag("merchant_stance_option_${stance.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StancePill(stance)
                            Text(stance.displayName, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { showBatchStanceDialog = false },
                    modifier = Modifier.testTag("merchant_batch_stance_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showBatchArchiveDialog && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchArchiveDialog = false },
            modifier = Modifier.testTag("merchant_batch_archive_dialog"),
            title = { Text("批量归档 · $count 家") },
            text = { Text("将所选商家归档或恢复归档；选择取消则不做任何修改。") },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val ids = selectedIds.toList()
                            showBatchArchiveDialog = false
                            exitSelectionMode()
                            onBatchSetArchived(ids, false)
                        },
                        modifier = Modifier.testTag("merchant_batch_archive_restore"),
                    ) {
                        Text("恢复归档")
                    }
                    Button(
                        onClick = {
                            val ids = selectedIds.toList()
                            showBatchArchiveDialog = false
                            exitSelectionMode()
                            onBatchSetArchived(ids, true)
                        },
                        modifier = Modifier.testTag("merchant_batch_archive_confirm"),
                    ) {
                        Text("归档")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBatchArchiveDialog = false },
                    modifier = Modifier.testTag("merchant_batch_archive_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showBatchGroupDialog && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBatchGroupDialog = false },
            modifier = Modifier.testTag("merchant_batch_group_dialog"),
            title = { Text("批量改分组 · $count 家") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = groupAttachMode == GroupAssignMode.ATTACH,
                            onClick = { groupAttachMode = GroupAssignMode.ATTACH },
                            label = { Text("加入分组") },
                            modifier = Modifier.testTag("merchant_batch_group_mode_attach"),
                        )
                        FilterChip(
                            selected = groupAttachMode == GroupAssignMode.DETACH,
                            onClick = { groupAttachMode = GroupAssignMode.DETACH },
                            label = { Text("移出分组") },
                            modifier = Modifier.testTag("merchant_batch_group_mode_detach"),
                        )
                    }
                    if (groups.isEmpty()) {
                        Text("暂无自定义分组", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        groups.forEach { group ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(onClick = { pickedGroupId = group.id })
                                    .testTag("merchant_batch_group_option_${group.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Checkbox(checked = pickedGroupId == group.id, onCheckedChange = { pickedGroupId = group.id })
                                Text("#${group.name}", style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val groupId = pickedGroupId ?: return@Button
                        val ids = selectedIds.toList()
                        showBatchGroupDialog = false
                        exitSelectionMode()
                        onBatchAssignGroup(ids, groupId, groupAttachMode)
                    },
                    enabled = pickedGroupId != null,
                    modifier = Modifier.testTag("merchant_batch_group_confirm"),
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBatchGroupDialog = false },
                    modifier = Modifier.testTag("merchant_batch_group_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun BatchAddSourceRow(
    title: String,
    description: String,
    icon: ImageVector,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CampusListsBanner(
    campusLabel: String?,
    onCollapse: () -> Unit,
    onOpen: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(onClick = onOpen)
            .testTag("merchant_campus_entry"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Star,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "食单",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = campusLabel?.let { "当前：$it" } ?: "浏览食单与同学推荐",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onOpen,
                modifier = Modifier.testTag("merchant_campus_open").size(36.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "进入食单")
            }
            TextButton(
                onClick = onCollapse,
                modifier = Modifier.testTag("merchant_campus_collapse"),
            ) {
                Text("收起")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MerchantSortBottomSheet(
    sort: MerchantSort,
    favoriteOnly: Boolean,
    onSortChange: (MerchantSort) -> Unit,
    onToggleFavoriteOnly: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("merchant_sort_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "商家排序",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            MerchantSort.entries.forEach { option ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(onClick = { onSortChange(option) })
                        .testTag("merchant_sort_option_${option.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (sort == option) Icons.Default.Check else Icons.Default.Star,
                        contentDescription = null,
                        tint = if (sort == option) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp),
                    )
                    Text(option.label, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(onClick = onToggleFavoriteOnly)
                    .testTag("merchant_sort_sheet_favorite_only"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(checked = favoriteOnly, onCheckedChange = { onToggleFavoriteOnly() })
                Text("只看收藏", style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun MerchantListCard(
    profile: MerchantProfile,
    artHistory: List<String>,
    reasons: List<MerchantMatchReason>,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onLaunchPreferred: () -> Unit,
    onEdit: () -> Unit,
    onRestore: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val border = if (selected) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    Card(
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .testTag("merchant_card_${profile.merchant.id}"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectionMode) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { onClick() },
                        modifier = Modifier.testTag("merchant_select_checkbox_${profile.merchant.id}"),
                    )
                }
                MerchantArt(profile, 48.dp, artHistory)
                Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = profile.merchant.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (profile.merchant.isArchived) {
                            StatusPill(
                                text = "已归档",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    val summary = profile.merchant.notes?.takeIf { it.isNotBlank() }
                        ?: profile.merchant.aliases.joinToString(" / ")
                    if (summary.isNotBlank()) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (reasons.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            reasons.take(4).forEach { reason ->
                                StatusPill(
                                    text = reason.label,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                    }
                }
                if (selectionMode) {
                    // 多选状态下隐藏单卡跳转 / 编辑按钮，避免误触外链。
                } else if (profile.merchant.isArchived) {
                    FilledTonalButton(
                        onClick = onRestore,
                        modifier = Modifier.testTag("merchant_restore_${profile.merchant.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Unarchive,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("恢复")
                    }
                } else if (profile.channels.isEmpty()) {
                    AddChannelEntryButton(onEdit = onEdit)
                } else {
                    FilledTonalButton(
                        onClick = onLaunchPreferred,
                        modifier = Modifier.testTag("launch_preferred_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("直达入口")
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SupplyModePill(profile.merchant.supplyMode)
                StancePill(profile.merchant.stance)
                profile.groups.forEach { group ->
                    StatusPill(
                        text = "#${group.name}",
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            profile.preferredChannel?.let { preferred ->
                Text(
                    text = "首选渠道：${preferred.displayTitle()}（共 ${profile.channels.size} 个入口）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ManageGroupsDialog(
    groups: List<CustomGroup>,
    onDismiss: () -> Unit,
    onCreateGroup: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
) {
    var newGroupName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理自定义分组") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        placeholder = { Text("如：午饭 / 夜宵 / 面包") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            if (newGroupName.isNotBlank()) {
                                onCreateGroup(newGroupName)
                                newGroupName = ""
                            }
                        },
                    ) {
                        Text("添加")
                    }
                }
                if (groups.isEmpty()) {
                    Text(
                        text = "还没有自定义分组",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    groups.forEach { group ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AssistChip(onClick = {}, label = { Text(group.name) })
                            IconButton(onClick = { onDeleteGroup(group.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除分组")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MerchantFilterBottomSheet(
    filter: MerchantFilter,
    groups: List<CustomGroup>,
    activeFilterCount: Int,
    onFilterChange: (MerchantFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("merchant_filter_bottom_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "筛选商家",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(
                    onClick = {
                        onFilterChange(
                            filter.copy(
                                supplyMode = null,
                                stance = null,
                                groupId = null,
                                includeArchived = false,
                            ),
                        )
                    },
                    enabled = activeFilterCount > 0,
                    modifier = Modifier.testTag("merchant_filter_sheet_reset"),
                ) {
                    Text("重置")
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "供给形态",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = filter.supplyMode == null,
                        onClick = { onFilterChange(filter.copy(supplyMode = null)) },
                        label = { Text("全部形态") },
                    )
                    SupplyMode.all.forEach { mode ->
                        FilterChip(
                            selected = filter.supplyMode == mode,
                            onClick = {
                                onFilterChange(
                                    filter.copy(
                                        supplyMode = if (filter.supplyMode == mode) null else mode,
                                    ),
                                )
                            },
                            label = { Text(mode.displayName) },
                            modifier = Modifier.testTag("merchant_sheet_supply_${mode.code}"),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "商家印象",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MerchantStance.entries.forEach { stance ->
                        FilterChip(
                            selected = filter.stance == stance,
                            onClick = {
                                onFilterChange(
                                    filter.copy(
                                        stance = if (filter.stance == stance) null else stance,
                                    ),
                                )
                            },
                            label = { Text(stance.displayName) },
                            modifier = Modifier.testTag("merchant_sheet_stance_${stance.name}"),
                        )
                    }
                }
            }

            if (groups.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "自定义分组",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        groups.forEach { group ->
                            FilterChip(
                                selected = filter.groupId == group.id,
                                onClick = {
                                    onFilterChange(
                                        filter.copy(
                                            groupId = if (filter.groupId == group.id) null else group.id,
                                        ),
                                    )
                                },
                                label = { Text("#${group.name}") },
                                modifier = Modifier.testTag("merchant_sheet_group_${group.id}"),
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "归档状态",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilterChip(
                    selected = filter.includeArchived,
                    onClick = {
                        onFilterChange(filter.copy(includeArchived = !filter.includeArchived))
                    },
                    label = { Text("含已归档") },
                    modifier = Modifier.testTag("merchant_sheet_include_archived"),
                )
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("merchant_filter_sheet_done"),
            ) {
                Text("完成")
            }
        }
    }
}
