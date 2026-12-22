package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.CatalogWork
import com.campuseats.campus.adoptFeedback
import com.campuseats.campus.DraftMergeSelection
import com.campuseats.campus.DraftUpdatePreview
import com.campuseats.campus.applyDraftMerge
import com.campuseats.campus.buildDraftUpdatePreview
import com.campuseats.campus.catalog
import com.campuseats.campus.select
import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackCatalog
import kotlinx.coroutines.launch

private enum class Section(val label: String) { DISCOVER("发现"), IMPORTED("已导入"), CREATOR("创作中心") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CampusListsHost(
    container: AppContainer,
    startInCreator: Boolean,
    onMerchant: (String) -> Unit,
    onUpdate: () -> Unit,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    startSection: String = "",
) {
    val store = container.campusListDraftStore
    val scope = rememberCoroutineScope()
    val initialSection = when (startSection) {
        "imported" -> Section.IMPORTED
        "create" -> Section.CREATOR
        "discover" -> Section.DISCOVER
        else -> if (startInCreator) Section.CREATOR else Section.DISCOVER
    }
    var section by rememberSaveable { mutableStateOf(initialSection) }
    var drafts by remember { mutableStateOf(emptyList<CampusListDraft>()) }
    var draftRefresh by remember { mutableIntStateOf(0) }
    var syncRefresh by remember { mutableIntStateOf(0) }
    var publicationRefresh by remember { mutableIntStateOf(0) }
    var catalog by remember { mutableStateOf<RulePackCatalog?>(null) }
    var editing by remember { mutableStateOf<CampusListDraft?>(null) }
    var busy by remember { mutableStateOf(false) }
    var catalogWorks by remember { mutableStateOf(emptyList<CatalogWork>()) }
    var catalogCheckFailed by remember { mutableStateOf(false) }
    var mergePreview by remember { mutableStateOf<DraftUpdatePreview?>(null) }

    fun edit(draft: CampusListDraft?) {
        busy = true
        scope.launch {
            runCatching { container.backupService.rulePackCatalog() }
                .onSuccess {
                    editing = draft
                    catalog = draft?.resume(it) ?: it
                }
                .onFailure { onMessage("无法读取商家，请重试") }
            busy = false
        }
    }

    fun openMerge(draft: CampusListDraft, work: CatalogWork) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                val delivery = container.campusListService.select(work, work.merchants.map { it.id })
                buildDraftUpdatePreview(draft, delivery)
            }.onSuccess { mergePreview = it }
                .onFailure { onMessage("无法读取原清单最新版本，请检查网络后重试") }
            busy = false
        }
    }

    fun saveMerged(selection: DraftMergeSelection, skipped: Boolean = false) {
        val preview = mergePreview ?: return
        val current = drafts.firstOrNull { it.id == preview.draftId }
        if (current == null) {
            mergePreview = null
            onMessage("草稿已不存在，请重新打开")
            return
        }
        busy = true
        scope.launch {
            runCatching {
                val result = applyDraftMerge(current, preview, selection)
                if (!result.alreadyApplied) {
                    container.campusListDraftStore.save(result.draft)
                    drafts = container.campusListDraftStore.list()
                }
                result
            }.onSuccess { result ->
                mergePreview = null
                draftRefresh++
                syncRefresh++
                onMessage(when {
                    result.alreadyApplied -> "原清单这一版已处理过，草稿未重复改动"
                    skipped -> "已跳过原清单第${preview.latestVersion}版更新，草稿内容未改变"
                    result.added.isEmpty() && result.updated.isEmpty() && result.removed.isEmpty() ->
                        "未合并条目，已记录查看原清单第${preview.latestVersion}版" +
                            if (result.preservedConflicts.isNotEmpty()) "；冲突字段保留你的修改" else ""
                    else -> buildString {
                        append("已合并到本机草稿：")
                        val parts = buildList {
                            if (result.added.isNotEmpty()) add("新增 ${result.added.joinToString("、")}")
                            if (result.updated.isNotEmpty()) add("更新 ${result.updated.joinToString("、")}")
                            if (result.removed.isNotEmpty()) add("移除 ${result.removed.joinToString("、")}")
                        }
                        append(parts.joinToString("；"))
                        if (result.preservedConflicts.isNotEmpty()) append("；冲突字段保留你的修改")
                        append("。未发布，投稿或修订后仍需审核")
                    }
                })
            }.onFailure { onMessage("无法保存合并后的草稿，请重试") }
            busy = false
        }
    }

    catalog?.let {
        RulePackExportHost(
            it, container, onCancel = { catalog = null }, onMessage = onMessage,
            draft = editing, savingDraft = busy,
            onSaveDraft = { draft ->
                busy = true
                scope.launch {
                    runCatching { store.save(draft) }
                        .onSuccess {
                            catalog = null
                            draftRefresh++
                            syncRefresh++
                        }
                        .onFailure { onMessage("无法保存草稿，请检查存储空间后重试") }
                    busy = false
                }
            },
        )
        return
    }

    mergePreview?.let { preview ->
        DraftMergeDialog(
            preview = preview, busy = busy,
            onCancel = { if (!busy) mergePreview = null },
            onSkip = { saveMerged(DraftMergeSelection(), skipped = true) },
            onConfirm = { selection -> saveMerged(selection) },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("同校清单") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("campus_lists_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = section.ordinal) {
                Section.entries.forEach { item ->
                    Tab(selected = section == item, onClick = { section = item }, text = { Text(item.label) })
                }
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (section) {
                    Section.DISCOVER -> DiscoverLists(
                        container, onUpdate, onMessage,
                        onOpenDraft = { draft ->
                            section = Section.CREATOR
                            edit(draft)
                        },
                    ) { section = Section.IMPORTED }
                    Section.IMPORTED -> ImportedLists(container, onMerchant, onMessage)
                    Section.CREATOR -> {
                        var login by remember { mutableStateOf(false) }
                        val author by container.authorAccount.author.collectAsState()
                        LaunchedEffect(store, draftRefresh) {
                            runCatching { store.list() }
                                .onSuccess { drafts = it }
                                .onFailure { onMessage("无法读取本机草稿，请重试") }
                        }
                        val mine = drafts.filter { it.owner == null || it.owner == author?.id }
                        val hasLocalDraft = mine.isNotEmpty()

                        AuthorAccountSection(container, login) { login = false }

                        Button(onClick = { edit(null) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(if (author == null && !hasLocalDraft) "制作清单" else "制作新清单")
                        }

                        if (author != null) {
                            LaunchedEffect(store, section, draftRefresh) {
                                runCatching { container.campusListService.catalog() }
                                    .onSuccess { catalogWorks = it; catalogCheckFailed = false }
                                    .onFailure { catalogCheckFailed = true }
                            }
                            PendingRuleSyncSection(
                                account = container.authorAccount,
                                syncService = container.campusRuleSyncService,
                                refreshSignal = syncRefresh,
                                onDraftsChanged = { draftRefresh++ },
                                onWorksChanged = { publicationRefresh++ },
                                onMessage = onMessage,
                            )
                            Text("本机草稿", style = MaterialTheme.typography.titleMedium)
                            Text("草稿只保存在这台设备上。无需登录，保存不会投稿。")
                            CreatorDraftRows(
                                drafts = mine,
                                catalogWorks = catalogWorks,
                                catalogCheckFailed = catalogCheckFailed,
                                busy = busy,
                                onEdit = { edit(it) },
                                onOpenMerge = { draft, work -> openMerge(draft, work) },
                            )
                            PublicationSection(
                                account = container.authorAccount,
                                drafts = mine,
                                onEdit = { edit(it) },
                                onLogin = { login = true },
                                refreshSignal = publicationRefresh,
                                onWorksLoaded = { owner, loaded ->
                                    runCatching { container.campusRuleSyncService.syncWorks(owner, loaded) }
                                    syncRefresh++
                                },
                                onWorkSubmitted = { owner, draft, submitted ->
                                    runCatching { container.campusRuleSyncService.recordSubmittedWork(owner, draft, submitted) }
                                    syncRefresh++
                                },
                                onAdoptFeedback = { ownerId, work, item ->
                                    val base = store.list().firstOrNull { it.workId == work.id && it.owner == ownerId }
                                        ?: work.correction(ownerId)
                                    val updated = base.adoptFeedback(item)
                                    if (updated != base) store.save(updated)
                                    draftRefresh++
                                    syncRefresh++
                                },
                            )
                        } else if (hasLocalDraft) {
                            LaunchedEffect(store, section, draftRefresh) {
                                runCatching { container.campusListService.catalog() }
                                    .onSuccess { catalogWorks = it; catalogCheckFailed = false }
                                    .onFailure { catalogCheckFailed = true }
                            }
                            Text("本机草稿", style = MaterialTheme.typography.titleMedium)
                            Text("草稿只保存在这台设备上。无需登录，保存不会投稿。")
                            CreatorDraftRows(
                                drafts = mine,
                                catalogWorks = catalogWorks,
                                catalogCheckFailed = catalogCheckFailed,
                                busy = busy,
                                onEdit = { edit(it) },
                                onOpenMerge = { draft, work -> openMerge(draft, work) },
                            )
                            PublicationSection(
                                account = container.authorAccount,
                                drafts = mine,
                                onEdit = { edit(it) },
                                onLogin = { login = true },
                                refreshSignal = publicationRefresh,
                                onWorksLoaded = { _, _ -> },
                                onWorkSubmitted = { _, _, _ -> },
                                onAdoptFeedback = { ownerId, work, item ->
                                    val base = store.list().firstOrNull { it.workId == work.id && it.owner == ownerId }
                                        ?: work.correction(ownerId)
                                    val updated = base.adoptFeedback(item)
                                    if (updated != base) store.save(updated)
                                    draftRefresh++
                                    syncRefresh++
                                },
                            )
                        } else {
                            Text(
                                "还没有本机清单草稿。可以先制作一份，本机草稿无需登录即可继续编辑；保存草稿不会投稿或发布。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreatorDraftRows(
    drafts: List<CampusListDraft>,
    catalogWorks: List<CatalogWork>,
    catalogCheckFailed: Boolean,
    busy: Boolean,
    onEdit: (CampusListDraft) -> Unit,
    onOpenMerge: (CampusListDraft, CatalogWork) -> Unit,
) {
    if (catalogCheckFailed) {
        Text("无法检查原清单更新，请检查网络后重试。", style = MaterialTheme.typography.bodySmall)
    }
    drafts.forEach { draft ->
        OutlinedButton(onClick = { onEdit(draft) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(draft.name.ifBlank { draft.merchants.values.first().name + "等 ${draft.merchants.size} 家" })
        }
        if (draft.sourceWorkId != null) {
            val sourceWork = catalogWorks.firstOrNull { it.id == draft.sourceWorkId }
            if (sourceWork != null && sourceWork.contentVersion > draft.sourceVersion) {
                if (draft.sourceBaseline != null) {
                    Text("原清单《${sourceWork.name}》有更新：第${draft.sourceVersion}版 → 第${sourceWork.contentVersion}版")
                    OutlinedButton(
                        onClick = { onOpenMerge(draft, sourceWork) }, enabled = !busy,
                        modifier = Modifier.testTag("draft_view_update_${draft.id}"),
                    ) { Text("查看变化") }
                } else {
                    Text("原清单《${sourceWork.name}》有更新，但草稿缺少原版基线；请重新复制原清单后再合并。")
                }
            } else if (draft.sourceVersion > 0) {
                Text(
                    "派生自《${draft.sourceName}》· ${draft.sourceAuthor} · 第${draft.sourceVersion}版，已核对原清单。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
