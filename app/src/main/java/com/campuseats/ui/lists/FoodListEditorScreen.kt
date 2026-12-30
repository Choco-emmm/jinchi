package com.campuseats.ui.lists

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.campuseats.campus.CampusScopeTarget
import com.campuseats.campus.GuangzhouUniversityTown
import com.campuseats.campus.REGION_GZ_UNIVERSITY_TOWN
import com.campuseats.campus.SCOPE_ANYWHERE
import com.campuseats.campus.SCOPE_MULTI_CAMPUS
import com.campuseats.campus.SCOPE_REGION
import com.campuseats.campus.SCOPE_SINGLE_CAMPUS
import com.campuseats.campus.UNIVERSITY_TOWN_CAMPUS
import com.campuseats.storage.MenuItem
import com.campuseats.storage.Place
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.displayTitle
import com.campuseats.storage.backup.kindDisplayLabel
import com.campuseats.campus.FavoriteMenuItem
import com.campuseats.core.AppContainer
import com.campuseats.storage.MealRecord
import java.util.UUID
import kotlinx.coroutines.launch

/**
 * 所见即所得食单编辑器（C02 · #644）。
 *
 * 视觉遵循 A 版暖调扁平卡片（无仿真书脊/叠页/持续倾斜），复用 WarmFood 明暗双主题色板，
 * 并预留 Wave 4 扩展插槽：
 * - [onAddRecommendation]：`#645` 批量勾选器入口（缺省使用内置快速添加弹窗）
 * - [coverContent] / [previewContent]：`#646` 插画封面与读者视角预览插槽
 * - [onOpenBackup]：`#648` 草稿备份入口
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoodListEditorScreen(
    controller: FoodListAutosaveController,
    catalog: RulePackCatalog? = null,
    onBack: () -> Unit,
    onShareAndPublish: (CampusListDraft) -> Unit,
    onAddRecommendation: (() -> Unit)? = null,
    onOpenBackup: (() -> Unit)? = null,
    coverContent: (@Composable (CampusListDraft) -> Unit)? = null,
    previewContent: (@Composable (CampusListDraft, () -> Unit) -> Unit)? = null,
    places: List<Place> = emptyList(),
    menuItems: List<MenuItem> = emptyList(),
    onSaveManualToMerchantLibrary: ((ManualRecommendationEntry) -> Unit)? = null,
    modifier: Modifier = Modifier,
    initialFixTarget: String? = null,
    onFixTargetOpened: () -> Unit = {},
    recommendationContainer: AppContainer? = null,
    initialFocusEntryKey: String? = null,
) {
    val draft by controller.currentDraft.collectAsState()
    val saveState by controller.saveState.collectAsState()
    val lastError by controller.lastErrorMessage.collectAsState()
    val hasUnsaved by controller.hasUnsavedChanges.collectAsState()
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var showMoreMenu by remember { mutableStateOf(false) }
    var showMetaDialog by remember { mutableStateOf(false) }
    var showScopeDialog by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showBatchDialog by remember { mutableStateOf(false) }
    var showBatchOrganize by remember { mutableStateOf(false) }
    var showSectionsDialog by remember { mutableStateOf(false) }
    var showShareDialog by remember { mutableStateOf(false) }
    var showPreview by remember { mutableStateOf(false) }
    var showCoverPicker by remember { mutableStateOf(false) }
    var editingMerchantKey by remember { mutableStateOf<String?>(null) }
    var editingRecommendation by remember { mutableStateOf<ListRecommendation?>(null) }
    val editorListState = rememberLazyListState()

    androidx.compose.runtime.LaunchedEffect(initialFixTarget) {
        val target = initialFixTarget ?: return@LaunchedEffect
        val key = target.substringAfter(':')
        when (target.substringBefore(':')) {
            "merchant" -> editingMerchantKey = key.takeIf { it in draft.merchants }
            "recommendation" -> editingRecommendation = draft.recommendations.find { it.id == key }
            "editor" -> showAddDialog = true
        }
        onFixTargetOpened()
    }

    val handleBack: () -> Unit = {
        scope.launch {
            controller.flushNow()
            onBack()
        }
    }

    BackHandler(onBack = handleBack)

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                scope.launch { controller.flushNow() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val sectionGroups = remember(draft) { FoodListSections.groupedEntries(draft, includeEmptySections = true) }
    val normalizedSections = remember(draft.sections) { FoodListSections.normalizedSections(draft.sections) }
    androidx.compose.runtime.LaunchedEffect(controller, initialFocusEntryKey) {
        val target = initialFocusEntryKey ?: return@LaunchedEffect
        // Cover, scope and recommendation heading precede the entry rows.
        var index = if (saveState == FoodListSaveState.FAILED && !lastError.isNullOrBlank()) 4 else 3
        for (group in sectionGroups) {
            if (normalizedSections.isNotEmpty()) index++
            val offset = group.entries.indexOfFirst { it.entryKey == target }
            if (offset >= 0) {
                editorListState.scrollToItem(index + offset)
                break
            }
            index += group.entries.size
            if (group.entries.isEmpty() && group.sectionName != null) index++
        }
    }
    val totalCount = draft.merchants.size + draft.recommendations.size

    Box(modifier = modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("food_list_editor_screen"),
        topBar = {
            TopAppBar(
                title = {
                    SaveStatusChip(
                        saveState = saveState,
                        hasUnsaved = hasUnsaved,
                        errorMessage = lastError,
                        onRetry = { controller.retry() },
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = handleBack,
                        modifier = Modifier.testTag("food_list_editor_back"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { showPreview = true },
                        modifier = Modifier.testTag("food_list_editor_preview"),
                    ) {
                        Text("预览")
                    }
                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                            modifier = Modifier.testTag("food_list_editor_more"),
                        ) {
                            Icon(Icons.Default.MoreVert, contentDescription = "更多操作")
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("编辑标题与简介") },
                                onClick = {
                                    showMoreMenu = false
                                    showMetaDialog = true
                                },
                                modifier = Modifier.testTag("food_list_editor_menu_meta"),
                            )
                            if (draft.merchants.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("批量整理") },
                                    onClick = {
                                        showMoreMenu = false
                                        showBatchOrganize = true
                                    },
                                    modifier = Modifier.testTag("food_list_editor_menu_batch"),
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("管理章节") },
                                onClick = {
                                    showMoreMenu = false
                                    showSectionsDialog = true
                                },
                                modifier = Modifier.testTag("food_list_editor_menu_sections"),
                            )
                            if (onOpenBackup != null) {
                                DropdownMenuItem(
                                    text = { Text("草稿备份") },
                                    onClick = {
                                        showMoreMenu = false
                                        scope.launch {
                                            controller.flushNow()
                                            onOpenBackup()
                                        }
                                    },
                                    modifier = Modifier.testTag("food_list_editor_menu_backup"),
                                )
                            }
                        }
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = { showBatchDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("food_list_editor_batch_manage"),
                    ) {
                        Text("批量整理")
                    }
                    Button(
                        onClick = { showShareDialog = true },
                        modifier = Modifier
                            .weight(1.3f)
                            .testTag("food_list_editor_share_publish"),
                    ) {
                        Icon(
                            Icons.Default.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("分享与发布")
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            state = editorListState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("food_list_editor_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (saveState == FoodListSaveState.FAILED && !lastError.isNullOrBlank()) {
                item(key = "save_error_banner") {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { controller.retry() }
                            .testTag("food_list_editor_error_banner"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "自动保存失败：$lastError（你的编辑仍保留在当前页面）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { controller.retry() },
                                modifier = Modifier.testTag("food_list_editor_retry_button"),
                            ) {
                                Text("重试")
                            }
                        }
                    }
                }
            }

            item(key = "header_cover") {
                EditorHeaderCard(
                    draft = draft,
                    totalCount = totalCount,
                    coverContent = coverContent,
                    onEditMeta = { showMetaDialog = true },
                    onCycleCover = {
                        controller.update { current ->
                            val nextTheme = FoodListCoverTheme.next(resolveCoverThemeCode(current))
                            FoodListAutoMetadata.applyManualCoverTheme(current, nextTheme)
                        }
                    },
                    onOpenCoverPicker = { showCoverPicker = true },
                )
            }

            item(key = "scope_row") {
                ScopeRowCard(
                    draft = draft,
                    onClick = { showScopeDialog = true },
                )
            }

            item(key = "recommendations_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "食单推荐（$totalCount）",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    TextButton(
                        onClick = { showSectionsDialog = true },
                        modifier = Modifier.testTag("food_list_editor_manage_sections"),
                    ) {
                        Text(
                            if (normalizedSections.isEmpty()) "管理章节"
                            else "章节（${normalizedSections.size}）",
                        )
                    }
                }
            }

            if (totalCount == 0) {
                item(key = "empty_entries") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("food_list_editor_empty_entries"),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "还没有添加推荐内容",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "你可以先起好名字慢慢补充，也可以现在添加商家、单品或场所；草稿会自动保存在本机。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (normalizedSections.isEmpty()) {
                val flatEntries = sectionGroups.firstOrNull()?.entries.orEmpty()
                items(flatEntries, key = { it.entryKey }) { entry ->
                    when (entry) {
                        is FoodListEntry.MerchantEntry -> MerchantRecommendationCard(
                            localId = entry.localId, focused = entry.entryKey == initialFocusEntryKey,
                            merchant = entry.merchant,
                            onClick = { editingMerchantKey = entry.localId },
                        )
                        is FoodListEntry.RecommendationEntry -> StandaloneRecommendationCard(
                            recommendation = entry.recommendation,
                            onClick = { editingRecommendation = entry.recommendation },
                        )
                    }
                }
            } else {
                sectionGroups.forEach { group ->
                    val headerKey = group.sectionName?.let { "section_header:$it" } ?: "ungrouped_header"
                    val headerTag = "food_list_editor_section_header_${group.sectionName ?: "unsectioned"}"
                    item(key = headerKey) {
                        FoodListSectionHeaderRow(
                            sectionName = group.sectionName,
                            itemCount = group.entries.size,
                            testTag = headerTag,
                        )
                    }
                    if (group.entries.isEmpty() && group.sectionName != null) {
                        item(key = "section_empty:${group.sectionName}") {
                            Text(
                                text = "该章节暂无推荐，可在「批量整理」中移入。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    } else {
                        items(group.entries, key = { it.entryKey }) { entry ->
                            when (entry) {
                                is FoodListEntry.MerchantEntry -> MerchantRecommendationCard(
                                    localId = entry.localId, focused = entry.entryKey == initialFocusEntryKey,
                                    merchant = entry.merchant,
                                    onClick = { editingMerchantKey = entry.localId },
                                )
                                is FoodListEntry.RecommendationEntry -> StandaloneRecommendationCard(
                                    recommendation = entry.recommendation,
                                    onClick = { editingRecommendation = entry.recommendation },
                                )
                            }
                        }
                    }
                }
            }

            item(key = "add_recommendation_cta") {
                OutlinedButton(
                    onClick = {
                        if (onAddRecommendation != null) {
                            onAddRecommendation()
                        } else {
                            showAddDialog = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("food_list_editor_add_recommendation"),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("添加推荐")
                }
            }

            item(key = "bottom_spacer") {
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showMetaDialog) {
        MetaEditDialog(
            draft = draft,
            onDismiss = { showMetaDialog = false },
            onConfirm = { newTitle, newIntro ->
                controller.update { current ->
                    val trimmedTitle = newTitle.trim()
                    val titleChanged = trimmedTitle != current.name.trim()
                    current.copy(
                        name = trimmedTitle,
                        note = newIntro.trim(),
                        titleCustomized = current.titleCustomized || (titleChanged && trimmedTitle.isNotEmpty()),
                    )
                }
                showMetaDialog = false
            },
        )
    }

    if (showScopeDialog) {
        ScopeEditDialog(
            draft = draft,
            onDismiss = { showScopeDialog = false },
            onConfirm = { scopeKind, school, campus, targets, region ->
                controller.update { current ->
                    current.copy(
                        scopeKind = scopeKind,
                        school = school.trim(),
                        campus = campus.trim(),
                        scopeTargets = targets,
                        region = region.trim(),
                    )
                }
                showScopeDialog = false
            },
        )
    }

    val records = if (recommendationContainer != null &&
        (showAddDialog || editingMerchantKey != null || editingRecommendation != null)) {
        val observed by remember(recommendationContainer) {
            recommendationContainer.mealRecordRepository.observeAllRecords()
        }.collectAsState(initial = emptyList())
        observed
    } else emptyList<MealRecord>()
    val zone = recommendationContainer?.clock?.zoneId() ?: java.time.ZoneId.systemDefault()

    if (showAddDialog) {
        var favorites by remember { mutableStateOf(emptyList<FavoriteMenuItem>()) }
        androidx.compose.runtime.LaunchedEffect(recommendationContainer) {
            if (recommendationContainer != null) {
                favorites = try {
                    recommendationContainer.menuItemFavoriteStore.list()
                } catch (_: java.io.IOException) {
                    emptyList()
                }
            }
        }
        Dialog(
            onDismissRequest = { showAddDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            AddRecommendationScreen(
                draft = draft,
                catalog = catalog,
                places = places,
                menuItems = menuItems,
                records = records,
                favorites = favorites,
                onCancel = { showAddDialog = false },
                onConfirm = { result ->
                    if (result.addedCount > 0) {
                        controller.update { current ->
                            val mergedMerchants = LinkedHashMap(current.merchants).apply {
                                result.updatedDraft.merchants.forEach { (id, m) -> putIfAbsent(id, m) }
                            }
                            val existingRecIds = current.recommendations.mapTo(mutableSetOf()) { it.id }
                            val addedRecs = result.updatedDraft.recommendations.filterNot { it.id in existingRecIds }
                            current.copy(
                                merchants = mergedMerchants,
                                recommendations = current.recommendations + addedRecs,
                            )
                        }
                        result.merchantsToSaveToLibrary.forEach { entry ->
                            onSaveManualToMerchantLibrary?.invoke(entry)
                        }
                    }
                    showAddDialog = false
                },
            )
        }
    }

    editingMerchantKey?.let { key ->
        val merchant = draft.merchants[key]
        if (merchant != null) {
            MerchantEditDialog(
                merchant = merchant,
                reviewPicker = { onQuote ->
                    val subject = if (merchant.isPlaceEntry) merchant.placeId?.let { ReviewSubject.Place(it) }
                        else ReviewSubject.Merchant(key)
                    ReviewPicker(records, subject, zone, onQuote)
                },
                sections = normalizedSections,
                currentSection = FoodListSections.sectionOf(draft, FoodListSections.merchantEntryKey(key)),
                onDismiss = { editingMerchantKey = null },
                onSave = { updated, selectedSection ->
                    controller.update { current ->
                        val withMerchant = current.copy(merchants = current.merchants + (key to updated))
                        if (normalizedSections.isEmpty()) withMerchant
                        else FoodListSections.assignSection(withMerchant, FoodListSections.merchantEntryKey(key), selectedSection)
                    }
                    editingMerchantKey = null
                },
                onRemove = {
                    controller.update { current ->
                        FoodListSections.cleanupEntryMetadata(
                            current.copy(
                                merchants = current.merchants - key,
                                entryIds = current.entryIds - key,
                            ),
                        )
                    }
                    editingMerchantKey = null
                },
            )
        } else {
            editingMerchantKey = null
        }
    }

    editingRecommendation?.let { rec ->
        RecommendationEditDialog(
            recommendation = rec,
            reviewPicker = { onQuote ->
                val subject = if (rec.kind == ListRecommendation.KIND_ITEM) {
                    rec.sourceMenuItemId?.let { ReviewSubject.Item(it) }
                } else {
                    rec.sourcePlaceId?.let { ReviewSubject.Place(it) }
                }
                ReviewPicker(records, subject, zone, onQuote)
            },
            sections = normalizedSections,
            currentSection = FoodListSections.sectionOf(draft, FoodListSections.recEntryKey(rec.id)),
            onDismiss = { editingRecommendation = null },
            onSave = { updated, selectedSection ->
                controller.update { current ->
                    val withRec = current.copy(
                        recommendations = current.recommendations.map {
                            if (it.id == rec.id) updated else it
                        },
                    )
                    if (normalizedSections.isEmpty()) withRec
                    else FoodListSections.assignSection(withRec, FoodListSections.recEntryKey(rec.id), selectedSection)
                }
                editingRecommendation = null
            },
            onRemove = {
                controller.update { current ->
                    FoodListSections.cleanupEntryMetadata(
                        current.copy(
                            recommendations = current.recommendations.filterNot { it.id == rec.id },
                        ),
                    )
                }
                editingRecommendation = null
            },
        )
    }

    if (showBatchOrganize) {
        BatchOrganizeScreen(
            draft = draft,
            onApply = { transform -> controller.update(transform) },
            onDismiss = { showBatchOrganize = false },
        )
    }

    if (showBatchDialog) {
        FoodListBatchOrganizeDialog(
            draft = draft,
            onDismiss = { showBatchDialog = false },
            onApply = { transform ->
                controller.update(transform)
                showBatchDialog = false
            },
        )
    }

    if (showSectionsDialog) {
        SectionManagerDialog(
            draft = draft,
            onUpdateDraft = { transform -> controller.update(transform) },
            onDismiss = { showSectionsDialog = false },
        )
    }

    if (showShareDialog) {
        SharePublishDialog(
            draft = draft,
            onDismiss = { showShareDialog = false },
            onProceedToExport = {
                showShareDialog = false
                scope.launch {
                    controller.flushNow()
                    onShareAndPublish(controller.currentDraft.value)
                }
            },
        )
    }

    if (showCoverPicker) {
        val currentTheme = resolveCoverThemeCode(draft)
        val drawables = rememberFoodEntryCoverDrawables(draft)
        FoodListCoverPickerSheet(
            selectedTheme = currentTheme,
            drawables = drawables,
            onSelect = { themeCode ->
                controller.update { current ->
                    FoodListAutoMetadata.applyManualCoverTheme(current, themeCode)
                }
            },
            onDismiss = { showCoverPicker = false },
        )
    }

    if (showPreview) {
        if (previewContent != null) {
            previewContent(draft) { showPreview = false }
        } else {
            FoodListReaderPreviewScreen(
                draft = draft,
                onExit = { showPreview = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    }
}

@Composable
private fun SaveStatusChip(
    saveState: String,
    hasUnsaved: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
) {
    val label = when (saveState) {
        FoodListSaveState.SAVING -> "保存中…"
        FoodListSaveState.FAILED -> "保存失败 · 点此重试"
        FoodListSaveState.SAVED -> "已保存"
        else -> if (hasUnsaved) "待保存" else "已保存"
    }
    val containerColor = when (saveState) {
        FoodListSaveState.FAILED -> MaterialTheme.colorScheme.errorContainer
        FoodListSaveState.SAVING -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when (saveState) {
        FoodListSaveState.FAILED -> MaterialTheme.colorScheme.onErrorContainer
        FoodListSaveState.SAVING -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .then(
                if (saveState == FoodListSaveState.FAILED) {
                    Modifier.clickable(onClick = onRetry)
                } else {
                    Modifier
                },
            )
            .testTag("food_list_editor_save_status"),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun EditorHeaderCard(
    draft: CampusListDraft,
    totalCount: Int,
    coverContent: (@Composable (CampusListDraft) -> Unit)?,
    onEditMeta: () -> Unit,
    onCycleCover: () -> Unit,
    onOpenCoverPicker: () -> Unit,
) {
    val autoMetadata = remember(draft.merchants, draft.recommendations, draft.scopeKind, draft.school, draft.campus, draft.region) {
        FoodListAutoMetadata.generate(draft)
    }
    val themeCode = resolveCoverThemeCode(draft)
    val coverDrawables = rememberCoverDrawables(draft, themeCode)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("food_list_editor_header"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val statusBadge = when {
                draft.restoredFromVersion != null -> "从第 ${draft.restoredFromVersion} 版恢复 · 待核对修订草稿"
                draft.isRevisionDraft -> "已发布作品修订草稿 · 仅本机保存"
                draft.isDerivedCopy -> "派生食单草稿 · 私人"
                else -> "私人食单 · 仅本机可见"
            }
            Text(
                text = statusBadge,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (coverContent != null) {
                coverContent(draft)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onEditMeta)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .testTag("food_list_editor_title"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = draft.displayTitle(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                        )
                        if (draft.name.isBlank()) {
                            Text(
                                text = "点此设置食单名称",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "编辑标题与简介",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                FoodListCoverCard(
                    title = draft.displayTitle(),
                    authorLabel = draft.author.trim().ifEmpty { "我" },
                    itemCountLabel = "$totalCount 条推荐",
                    themeCode = themeCode,
                    drawables = coverDrawables,
                    categories = autoMetadata.categories,
                    showActions = true,
                    onCycleCover = onCycleCover,
                    onOpenPicker = onOpenCoverPicker,
                    onEditTitle = onEditMeta,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onEditMeta)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .testTag("food_list_editor_title"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (draft.name.isBlank()) "点此设置食单名称" else "编辑标题与简介",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "编辑标题与简介",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Text(
                text = draft.note.ifBlank { "点此补充食单简介或推荐说明（可选）" },
                style = MaterialTheme.typography.bodyMedium,
                color = if (draft.note.isBlank()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onEditMeta)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .testTag("food_list_editor_intro"),
            )
        }
    }
}

@Composable
private fun ScopeRowCard(
    draft: CampusListDraft,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("food_list_editor_scope_row"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Default.LocationOn,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "适用范围",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = formatScopeSummary(draft),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (draft.scopeKind == SCOPE_REGION) {
                    Text(
                        text = "地域范围仅用于同地区发现，不承诺跨校区送达。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = "修改",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun MerchantRecommendationCard(
    focused: Boolean,
    localId: String,
    merchant: RulePackMerchant,
    onClick: () -> Unit,
) {
    val reasonText = merchant.publicIntro?.takeIf { it.isNotBlank() }
        ?: merchant.ruleNote?.takeIf { it.isNotBlank() }
    val locationParts = buildList {
        merchant.canteen?.takeIf { it.isNotBlank() }?.let { add(it) }
        merchant.floor?.takeIf { it.isNotBlank() }?.let { add(it) }
        merchant.stall?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (isEmpty() && merchant.pickupPoints.isNotEmpty()) {
            add(merchant.pickupPoints.take(2).joinToString("、"))
        }
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (focused) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("food_list_editor_merchant_$localId"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = merchant.name.ifBlank { "未命名商家" },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = supplyModeDisplayLabel(merchant.supplyMode),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (locationParts.isNotEmpty()) {
                Text(
                    text = locationParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!reasonText.isNullOrBlank()) {
                Text(
                    text = reasonText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            } else {
                Text(
                    text = "点此补充推荐理由（可选）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StandaloneRecommendationCard(
    recommendation: ListRecommendation,
    onClick: () -> Unit,
) {
    val kindLabel = recommendation.kindDisplayLabel()
    val subParts = listOf(recommendation.merchantName, recommendation.placeName)
        .filter { it.isNotBlank() }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("food_list_editor_rec_${recommendation.id}"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = recommendation.name.ifBlank { "未命名推荐" },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = kindLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                if (recommendation.priceText.isNotBlank()) {
                    Text(
                        text = recommendation.priceText,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (subParts.isNotEmpty()) {
                Text(
                    text = subParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (recommendation.reason.isNotBlank()) {
                Text(
                    text = recommendation.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            } else {
                Text(
                    text = "点此补充推荐理由（可选）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MetaEditDialog(
    draft: CampusListDraft,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    var title by remember(draft.id, draft.name) { mutableStateOf(draft.name) }
    var intro by remember(draft.id, draft.note) { mutableStateOf(draft.note) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_editor_meta_dialog"),
        title = { Text("编辑食单名称与简介") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("食单名称") },
                    placeholder = { Text("例如：三饭二楼吃什么") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("food_list_editor_title_input"),
                )
                OutlinedTextField(
                    value = intro,
                    onValueChange = { intro = it },
                    label = { Text("食单简介（可选）") },
                    placeholder = { Text("写一句为什么整理这份食单") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("food_list_editor_intro_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title, intro) },
                modifier = Modifier.testTag("food_list_editor_meta_confirm"),
            ) {
                Text("完成")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("food_list_editor_meta_cancel"),
            ) {
                Text("取消")
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScopeEditDialog(
    draft: CampusListDraft,
    onDismiss: () -> Unit,
    onConfirm: (String, String, String, List<CampusScopeTarget>, String) -> Unit,
) {
    var kind by remember(draft.id) { mutableStateOf(draft.scopeKind.ifBlank { SCOPE_SINGLE_CAMPUS }) }
    var school by remember(draft.id) { mutableStateOf(draft.school) }
    var campus by remember(draft.id) { mutableStateOf(draft.campus) }
    var region by remember(draft.id) { mutableStateOf(draft.region.ifBlank { REGION_GZ_UNIVERSITY_TOWN }) }
    val selectedTargets = remember(draft.id) {
        mutableStateListOf<CampusScopeTarget>().apply { addAll(draft.scopeTargets) }
    }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_editor_scope_dialog"),
        title = { Text("食单适用范围") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ScopeOptionChip(SCOPE_SINGLE_CAMPUS, "单校区", kind == SCOPE_SINGLE_CAMPUS) {
                        kind = SCOPE_SINGLE_CAMPUS
                    }
                    ScopeOptionChip(SCOPE_MULTI_CAMPUS, "多校区", kind == SCOPE_MULTI_CAMPUS) {
                        kind = SCOPE_MULTI_CAMPUS
                    }
                    ScopeOptionChip(SCOPE_REGION, "地域", kind == SCOPE_REGION) {
                        kind = SCOPE_REGION
                    }
                    ScopeOptionChip(SCOPE_ANYWHERE, "不限地点", kind == SCOPE_ANYWHERE) {
                        kind = SCOPE_ANYWHERE
                    }
                }

                when (kind) {
                    SCOPE_SINGLE_CAMPUS -> {
                        OutlinedTextField(
                            value = school,
                            onValueChange = { school = it },
                            label = { Text("学校（私人食单可选）") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("food_list_editor_scope_school"),
                        )
                        OutlinedTextField(
                            value = campus,
                            onValueChange = { campus = it },
                            label = { Text("校区（私人食单可选）") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("food_list_editor_scope_campus"),
                        )
                    }
                    SCOPE_MULTI_CAMPUS -> {
                        Text(
                            text = "选择覆盖的校区（例如大学城十校）：",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            GuangzhouUniversityTown.schools.forEach { s ->
                                val target = CampusScopeTarget(s, UNIVERSITY_TOWN_CAMPUS)
                                val checked = target in selectedTargets
                                FilterChip(
                                    selected = checked,
                                    onClick = {
                                        if (checked) selectedTargets.remove(target) else selectedTargets.add(target)
                                    },
                                    label = { Text(s) },
                                )
                            }
                        }
                    }
                    SCOPE_REGION -> {
                        OutlinedTextField(
                            value = region,
                            onValueChange = { region = it },
                            label = { Text("地域编码或名称") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("food_list_editor_scope_region"),
                        )
                        Text(
                            text = "地域范围仅用于同地区发现，不承诺跨校区送达。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SCOPE_ANYWHERE -> {
                        Text(
                            text = "适用于任意地点（例如网购回购单、通用早餐搭配等）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        kind,
                        if (kind == SCOPE_SINGLE_CAMPUS) school else "",
                        if (kind == SCOPE_SINGLE_CAMPUS) campus else "",
                        if (kind == SCOPE_MULTI_CAMPUS) selectedTargets.distinct() else emptyList(),
                        if (kind == SCOPE_REGION) region else "",
                    )
                },
                modifier = Modifier.testTag("food_list_editor_scope_confirm"),
            ) {
                Text("保存范围")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun ScopeOptionChip(
    code: String,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.testTag("food_list_editor_scope_option_$code"),
    )
}

@Composable
private fun QuickAddRecommendationDialog(
    draft: CampusListDraft,
    catalog: RulePackCatalog?,
    onDismiss: () -> Unit,
    onAddManual: (ListRecommendation) -> Unit,
    onAddMerchant: (String, RulePackMerchant) -> Unit,
) {
    val availableChoices = remember(catalog, draft.merchants) {
        catalog?.choices.orEmpty().filterNot { it.id in draft.merchants || it.isArchived }
    }
    var selectedTab by remember { mutableIntStateOf(0) }
    var kind by remember { mutableStateOf(ListRecommendation.KIND_ITEM) }
    var name by remember { mutableStateOf("") }
    var placeOrMerchant by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_editor_add_dialog"),
        title = { Text("添加推荐") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (availableChoices.isNotEmpty()) {
                    TabRow(selectedTabIndex = selectedTab) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("手动添加") },
                            modifier = Modifier.testTag("food_list_editor_add_tab_manual"),
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text("本机商家") },
                            modifier = Modifier.testTag("food_list_editor_add_tab_catalog"),
                        )
                    }
                }

                if (selectedTab == 0 || availableChoices.isEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = kind == ListRecommendation.KIND_ITEM,
                            onClick = { kind = ListRecommendation.KIND_ITEM },
                            label = { Text("单品") },
                            modifier = Modifier.testTag("food_list_editor_add_kind_item"),
                        )
                        FilterChip(
                            selected = kind == ListRecommendation.KIND_PLACE,
                            onClick = { kind = ListRecommendation.KIND_PLACE },
                            label = { Text("场所") },
                            modifier = Modifier.testTag("food_list_editor_add_kind_place"),
                        )
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(if (kind == ListRecommendation.KIND_PLACE) "场所名称" else "单品或店铺名称") },
                        placeholder = { Text(if (kind == ListRecommendation.KIND_PLACE) "例如：三饭二楼" else "例如：泰式打抛饭") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("food_list_editor_add_name"),
                    )
                    OutlinedTextField(
                        value = placeOrMerchant,
                        onValueChange = { placeOrMerchant = it },
                        label = { Text("所属商家或位置（可选）") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("food_list_editor_add_place"),
                    )
                    OutlinedTextField(
                        value = price,
                        onValueChange = { price = it },
                        label = { Text("参考价格（可选）") },
                        placeholder = { Text("例如：12元") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("food_list_editor_add_price"),
                    )
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text("推荐理由（可选）") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("food_list_editor_add_reason"),
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        availableChoices.take(20).forEach { choice ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onAddMerchant(choice.id, choice.merchant) }
                                    .testTag("food_list_editor_pick_choice_${choice.id}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(choice.merchant.name, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            supplyModeDisplayLabel(choice.merchant.supplyMode),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        "加入",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (selectedTab == 0 || availableChoices.isEmpty()) {
                Button(
                    enabled = name.trim().isNotEmpty(),
                    onClick = {
                        val trimmed = name.trim()
                        val loc = placeOrMerchant.trim()
                        onAddManual(
                            ListRecommendation(
                                id = UUID.randomUUID().toString(),
                                kind = kind,
                                name = trimmed,
                                merchantName = if (kind == ListRecommendation.KIND_ITEM) loc else "",
                                placeName = if (kind == ListRecommendation.KIND_PLACE) loc else "",
                                priceText = price.trim(),
                                reason = reason.trim(),
                            ),
                        )
                    },
                    modifier = Modifier.testTag("food_list_editor_add_confirm"),
                ) {
                    Text("加入食单")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun MerchantEditDialog(
    merchant: RulePackMerchant,
    reviewPicker: @Composable ((String) -> Unit) -> Unit,
    sections: List<String> = emptyList(),
    currentSection: String? = null,
    onDismiss: () -> Unit,
    onSave: (RulePackMerchant, String?) -> Unit,
    onRemove: () -> Unit,
) {
    var name by remember(merchant) { mutableStateOf(merchant.name) }
    var intro by remember(merchant) { mutableStateOf(merchant.publicIntro.orEmpty()) }
    var selectedSection by remember(merchant, currentSection) { mutableStateOf(currentSection) }
    var pickup by remember(merchant) { mutableStateOf(merchant.pickupPoints.joinToString("\n")) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_editor_item_dialog"),
        title = { Text("编辑推荐商家") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("商家名称") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("food_list_editor_item_name"),
                )
                OutlinedTextField(
                    value = intro,
                    onValueChange = { intro = it },
                    label = { Text("推荐理由（可选）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("food_list_editor_item_reason"),
                )
                reviewPicker { intro = it }
                SectionPickerChipsRow(
                    sections = sections,
                    selectedSection = selectedSection,
                    onSelect = { selectedSection = it },
                )
                if (!merchant.isPlaceEntry) {
                    OutlinedTextField(
                        value = pickup,
                        onValueChange = { pickup = it },
                        label = { Text("取餐点（每行一个）") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("food_list_editor_item_pickup"),
                    )
                }
                Text(
                    text = "只修改这份食单，不会改动本机商家库。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("food_list_editor_item_remove"),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("从本食单移除", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.trim().isNotEmpty(),
                onClick = {
                    onSave(
                        merchant.copy(
                            name = name.trim(),
                            publicIntro = intro.trim().ifEmpty { null },
                            pickupPoints = pickup.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                        ),
                        selectedSection,
                    )
                },
                modifier = Modifier.testTag("food_list_editor_item_confirm"),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun RecommendationEditDialog(
    recommendation: ListRecommendation,
    reviewPicker: @Composable ((String) -> Unit) -> Unit,
    sections: List<String> = emptyList(),
    currentSection: String? = null,
    onDismiss: () -> Unit,
    onSave: (ListRecommendation, String?) -> Unit,
    onRemove: () -> Unit,
) {
    var name by remember(recommendation.id) { mutableStateOf(recommendation.name) }
    var placeOrMerchant by remember(recommendation.id) {
        mutableStateOf(
            if (recommendation.kind == ListRecommendation.KIND_PLACE) {
                recommendation.placeName
            } else {
                recommendation.merchantName.ifBlank { recommendation.placeName }
            },
        )
    }
    var price by remember(recommendation.id) { mutableStateOf(recommendation.priceText) }
    var reason by remember(recommendation.id) { mutableStateOf(recommendation.reason) }
    var selectedSection by remember(recommendation.id, currentSection) { mutableStateOf(currentSection) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_editor_item_dialog"),
        title = { Text("编辑推荐条目") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("food_list_editor_item_name"),
                )
                OutlinedTextField(
                    value = placeOrMerchant,
                    onValueChange = { placeOrMerchant = it },
                    label = { Text("所属商家或位置（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it },
                    label = { Text("参考价格（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("推荐理由（可选）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("food_list_editor_item_reason"),
                )
                reviewPicker { reason = it }
                SectionPickerChipsRow(
                    sections = sections,
                    selectedSection = selectedSection,
                    onSelect = { selectedSection = it },
                )
                TextButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("food_list_editor_item_remove"),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("从本食单移除", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.trim().isNotEmpty(),
                onClick = {
                    val trimmedLoc = placeOrMerchant.trim()
                    onSave(
                        recommendation.copy(
                            name = name.trim(),
                            merchantName = if (recommendation.kind == ListRecommendation.KIND_ITEM) trimmedLoc else recommendation.merchantName,
                            placeName = if (recommendation.kind == ListRecommendation.KIND_PLACE) trimmedLoc else recommendation.placeName,
                            priceText = price.trim(),
                            reason = reason.trim(),
                        ),
                        selectedSection,
                    )
                },
                modifier = Modifier.testTag("food_list_editor_item_confirm"),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun SharePublishDialog(
    draft: CampusListDraft,
    onDismiss: () -> Unit,
    onProceedToExport: () -> Unit,
) {
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_editor_share_dialog"),
        title = { Text("分享与发布") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (draft.isRevisionDraft) {
                        "当前为已发布食单的本机修订草稿（基线第 ${draft.baseVersion} 版）。本地自动保存不会改动线上版本，进入下一步可核对对外字段并提交修订或导出分享。"
                    } else {
                        "当前食单默认仅保存在本机。进入下一步可勾选要对外分享的商家规则、生成分享文件或投稿发布。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onProceedToExport,
                modifier = Modifier.testTag("food_list_editor_open_export"),
            ) {
                Text("进入分享与发布")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("暂不分享") }
        },
    )
}

@Composable
private fun ReaderPreviewDialog(
    draft: CampusListDraft,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_editor_preview_dialog"),
        title = { Text("读者视角预览") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = draft.displayTitle(),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            text = formatScopeSummary(draft),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                        )
                        if (draft.note.isNotBlank()) {
                            Text(
                                text = draft.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }
                HorizontalDivider()
                if (draft.merchants.isEmpty() && draft.recommendations.isEmpty()) {
                    Text(
                        text = "暂无推荐条目",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    draft.merchants.values.forEach { merchant ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(merchant.name, style = MaterialTheme.typography.titleSmall)
                            merchant.publicIntro?.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    draft.recommendations.forEach { rec ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val titleLine = if (rec.priceText.isNotBlank()) "${rec.name} · ${rec.priceText}" else rec.name
                            Text(titleLine, style = MaterialTheme.typography.titleSmall)
                            if (rec.reason.isNotBlank()) {
                                Text(rec.reason, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("food_list_editor_preview_close"),
            ) {
                Text("返回编辑")
            }
        },
    )
}

internal fun formatScopeSummary(draft: CampusListDraft): String = when (draft.scopeKind) {
    SCOPE_ANYWHERE -> "不限地点"
    SCOPE_REGION -> when (draft.region) {
        REGION_GZ_UNIVERSITY_TOWN -> "地域 · 广州大学城"
        "" -> "地域（未指定）"
        else -> "地域 · ${draft.region}"
    }
    SCOPE_MULTI_CAMPUS -> {
        val count = draft.scopeTargets.distinct().size
        if (count > 0) "多校区 · 已选 $count 个校区" else "多校区（未选校区）"
    }
    else -> {
        val label = listOf(draft.school, draft.campus).filter { it.isNotBlank() }.joinToString(" · ")
        if (label.isNotBlank()) "单校区 · $label"
        else if (draft.isPrivateList) "未设置（私人食单可选）"
        else "单校区（未填写）"
    }
}

private fun supplyModeDisplayLabel(code: String): String = when (code) {
    "DELIVERY" -> "常驻外卖"
    "CAMPUS_GROUP_MEAL" -> "校园团餐"
    "ONLINE_GROUP_BUY" -> "线上团购"
    "RETAIL_BRAND" -> "零售品牌"
    "ON_SITE" -> "实体店（到店）"
    else -> "商家"
}
