package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CatalogWork
import com.campuseats.campus.adoptFeedback
import com.campuseats.campus.DraftMergeSelection
import com.campuseats.campus.DraftUpdatePreview
import com.campuseats.campus.applyDraftMerge
import com.campuseats.campus.buildDraftUpdatePreview
import com.campuseats.campus.catalog
import com.campuseats.campus.select
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.ui.merchant.NotificationSourceWizardHost
import com.campuseats.ui.merchant.rememberNotificationSourceWizardHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private inline fun <T> runCatchingUnlessCancelled(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        Result.failure(failure)
    }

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
    onStartFlipping: () -> Unit = onBack,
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
    // 商家多选带入创作中心：一次性读取待带入的商家 id，随后清空内存状态（不落库）。
    val initialSelectedIds = remember { container.merchantListSeed.consume() }
    var busy by remember { mutableStateOf(false) }
    var catalogWorks by remember { mutableStateOf(emptyList<CatalogWork>()) }
    var catalogCheckFailed by remember { mutableStateOf(false) }
    var mergePreview by remember { mutableStateOf<DraftUpdatePreview?>(null) }
    val authorAccount = container.authorAccount
    val author by authorAccount.author.collectAsState()
    var myPublishedWorks by remember { mutableStateOf(emptyList<AuthorWork>()) }
    var myWorksOwner by remember { mutableStateOf<String?>(null) }
    // 从「我的食单」待处理分组转到发现页续接的保留条目。
    var resumeCode by remember { mutableStateOf(false) }
    var pendingResume by remember { mutableStateOf<com.campuseats.storage.backup.PendingListImports.Entry?>(null) }
    // 导入成功引导状态持久化到 SavedStateHandle，查看商家详情返回时保留本次食单上下文。
    var importSuccessJson by rememberSaveable { mutableStateOf<String?>(null) }
    val importSuccess = remember(importSuccessJson) {
        importSuccessJson?.let { raw ->
            runCatching { Json.decodeFromString<CatalogImportSuccessState>(raw) }.getOrNull()
        }
    }
    val prefs by container.preferencesRepository.observePreferences().collectAsState(initial = UserPreferences())
    val onboardingDraft by container.preferencesRepository.observeOnboardingDraft().collectAsState(initial = null)
    val watchSources by container.watchSourceRepository.observeAll().collectAsState(initial = emptyList())
    val auditLogs by container.captureAuditLogRepository.observeLogs().collectAsState(initial = emptyList())
    val durableInboxEntries by container.durableInboxRepository.observeAll().collectAsState(initial = emptyList())
    val allMerchants by container.merchantRepository.observeAllMerchants().collectAsState(initial = emptyList())
    var showRecommendationDialog by remember { mutableStateOf(false) }
    var recommendationMerchantId by remember { mutableStateOf<String?>(null) }
    var submittingRecommendations by remember { mutableStateOf(false) }
    var hasNotificationAccess by remember { mutableStateOf(container.notificationGateway.isPermissionGranted()) }
    var activeNotificationSessions by remember { mutableStateOf(emptyList<com.campuseats.notify.ActiveNotificationSourceItem>()) }
    LaunchedEffect(importSuccessJson, showRecommendationDialog, watchSources) {
        if (importSuccessJson != null) {
            val granted = container.notificationGateway.isPermissionGranted()
            hasNotificationAccess = granted
            activeNotificationSessions = if (granted) {
                runCatchingUnlessCancelled { container.activeNotificationSource.activeSessions() }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }
    }
    val wizardHost = rememberNotificationSourceWizardHost(
        container = container,
        scope = scope,
        activeMerchants = allMerchants,
        auditLogs = auditLogs,
        watchSources = watchSources,
        preferences = prefs,
        onQuickCreateMerchant = { _, _ -> null },
        onOpenScreenshotImport = { onMessage("请打开商家详情从群列表截图选择") },
        onShowMessage = onMessage,
    )

    LaunchedEffect(authorAccount) {
        if (authorAccount.author.value == null) {
            runCatchingUnlessCancelled { authorAccount.restore() }
        }
    }

    fun edit(draft: CampusListDraft?) {
        busy = true
        scope.launch {
            runCatchingUnlessCancelled { container.backupService.rulePackCatalog() }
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
            runCatchingUnlessCancelled {
                val delivery = container.campusListService.select(work, work.merchants.map { it.id })
                buildDraftUpdatePreview(draft, delivery)
            }.onSuccess { mergePreview = it }
                .onFailure { onMessage("无法读取原食单最新版本，请检查网络后重试") }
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
            runCatchingUnlessCancelled {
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
                    result.alreadyApplied -> "原食单这一版已处理过，草稿未重复改动"
                    skipped -> "已跳过原食单第${preview.latestVersion}版更新，草稿内容未改变"
                    result.added.isEmpty() && result.updated.isEmpty() && result.removed.isEmpty() ->
                        "未合并条目，已记录查看原食单第${preview.latestVersion}版" +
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
            initialSelectedIds = initialSelectedIds,
            onSaveDraft = { draft ->
                busy = true
                scope.launch {
                    runCatchingUnlessCancelled { store.save(draft) }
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

    importSuccess?.let { successState ->
        val boundMerchantIds = remember(watchSources) {
            watchSources.mapNotNull { it.merchantId }.toSet()
        }
        val authorizedCandidates = remember(
            hasNotificationAccess,
            activeNotificationSessions,
            durableInboxEntries,
            watchSources,
            prefs.ignoredSources,
        ) {
            collectAuthorizedGroupCandidates(
                hasNotificationAccess = hasNotificationAccess,
                systemSessions = activeNotificationSessions,
                inboxEntries = durableInboxEntries,
                boundSourceNames = watchSources.map { it.sourceName }.toSet(),
                ignoredSourceNames = prefs.ignoredSources.toSet(),
                nowEpochMillis = container.clock.nowEpochMillis(),
            )
        }
        val recommendations = remember(
            successState.items,
            boundMerchantIds,
            authorizedCandidates,
            hasNotificationAccess,
        ) {
            GroupLinkRecommendationMatcher.match(
                importedMerchants = successState.items,
                boundMerchantIds = boundMerchantIds,
                candidates = authorizedCandidates,
                hasNotificationAccess = hasNotificationAccess,
            )
        }
        val unlinkedGroupBuyMerchants = remember(successState.groupBuyItems, boundMerchantIds) {
            successState.groupBuyItems.filter { it.localId !in boundMerchantIds }
        }
        val goal = remember(prefs.mealPlanning.enabledScenes, onboardingDraft?.scenes, successState.hasGroupBuyMerchants) {
            resolveImportGuideGoal(
                enabledScenes = prefs.mealPlanning.enabledScenes,
                draftScenes = onboardingDraft?.scenes.orEmpty(),
                hasGroupBuyMerchants = successState.hasGroupBuyMerchants,
            )
        }
        CatalogImportSuccessGuide(
            state = successState,
            goal = goal,
            boundMerchantIds = boundMerchantIds,
            groupRecommendations = recommendations,
            hasNotificationAccess = hasNotificationAccess,
            onLinkMerchant = { merchantId ->
                recommendationMerchantId = merchantId
                showRecommendationDialog = true
            },
            onBatchLink = {
                recommendationMerchantId = null
                showRecommendationDialog = true
            },
            onOpenRecommendations = {
                recommendationMerchantId = null
                showRecommendationDialog = true
            },
            onOpenMerchant = onMerchant,
            onStartFlipping = {
                importSuccessJson = null
                onStartFlipping()
            },
            onBrowseList = {
                importSuccessJson = null
                section = Section.IMPORTED
            },
            onSkipLater = {
                importSuccessJson = null
                section = Section.IMPORTED
            },
        )
        if (showRecommendationDialog) {
            GroupLinkRecommendationDialog(
                unlinkedMerchants = unlinkedGroupBuyMerchants,
                recommendations = recommendations,
                allAuthorizedCandidates = authorizedCandidates,
                hasNotificationAccess = hasNotificationAccess,
                zoneId = container.clock.zoneId(),
                scopedMerchantId = recommendationMerchantId,
                submitting = submittingRecommendations,
                onConfirm = { recommendedDrafts, manualDrafts ->
                    if (submittingRecommendations) return@GroupLinkRecommendationDialog
                    submittingRecommendations = true
                    scope.launch {
                        val liveGranted = container.notificationGateway.isPermissionGranted()
                        hasNotificationAccess = liveGranted
                        runCatchingUnlessCancelled {
                            commitRecommendedGroupLinks(
                                recommendedDrafts = recommendedDrafts,
                                manualDrafts = manualDrafts,
                                hasNotificationAccess = liveGranted,
                                watchSourceRepository = container.watchSourceRepository,
                                globalKeywords = prefs.globalKeywords,
                            )
                        }.onSuccess { result ->
                            showRecommendationDialog = false
                            recommendationMerchantId = null
                            onMessage(
                                when {
                                    result.rejectedNoPermission && result.boundCount == 0 ->
                                        "通知权限已失效，未自动绑定，请重新授权或手动填写"
                                    result.boundCount > 0 && result.skippedAlreadyBound > 0 ->
                                        "已关联 ${result.boundCount} 个群，另有 ${result.skippedAlreadyBound} 项已关联未覆盖"
                                    result.boundCount > 0 ->
                                        "已关联 ${result.boundCount} 个微信群"
                                    result.skippedAlreadyBound > 0 ->
                                        "所选商家或群已关联，未重复覆盖"
                                    else -> "未关联任何群"
                                },
                            )
                        }.onFailure {
                            onMessage(it.message ?: "关联失败，请重试")
                        }
                        submittingRecommendations = false
                    }
                },
                onOpenScreenshotImport = { scopedId ->
                    showRecommendationDialog = false
                    recommendationMerchantId = null
                    if (scopedId != null) {
                        wizardHost.openForMerchant(scopedId)
                    } else {
                        wizardHost.open()
                    }
                },
                onDismiss = {
                    showRecommendationDialog = false
                    recommendationMerchantId = null
                },
            )
        }
        NotificationSourceWizardHost(wizardHost)
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("食单") },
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
                        receiveFromInbox = startSection == "receive" || resumeCode,
                        onOpenDraft = { draft ->
                            section = Section.CREATOR
                            edit(draft)
                        },
                        onEditWork = { owner, work ->
                            section = Section.CREATOR
                            edit(work.correction(owner))
                        },
                        onImported = { section = Section.IMPORTED },
                        onImportSuccess = { state ->
                            importSuccessJson = Json.encodeToString(state)
                            section = Section.IMPORTED
                        },
                        pendingResume = pendingResume,
                        onResumeConsumed = { pendingResume = null },
                    )
                    Section.IMPORTED -> ImportedLists(
                        container, onMerchant, onMessage,
                        onResumeCode = { code ->
                            container.shareInbox.open(code)
                            resumeCode = true
                            section = Section.DISCOVER
                        },
                        onResumePending = { entry ->
                            pendingResume = entry
                            section = Section.DISCOVER
                        },
                    )
                    Section.CREATOR -> {
                        var login by remember { mutableStateOf(false) }
                        LaunchedEffect(store, draftRefresh) {
                            runCatchingUnlessCancelled { store.list() }
                                .onSuccess { drafts = it }
                                .onFailure { onMessage("无法读取本机草稿，请重试") }
                        }
                        val mine = drafts.filter { it.owner == null || it.owner == author?.id }
                        val hasLocalDraft = mine.isNotEmpty()
                        val needsCatalog = author != null || hasLocalDraft
                        LaunchedEffect(store, draftRefresh, needsCatalog) {
                            if (!needsCatalog) return@LaunchedEffect
                            catalogCheckFailed = false
                            runCatchingUnlessCancelled { container.campusListService.catalog() }
                                .onSuccess { catalogWorks = it; catalogCheckFailed = false }
                                .onFailure { catalogCheckFailed = true }
                        }

                        AuthorAccountSection(container, login) { login = false }

                        Button(onClick = { edit(null) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(if (author == null && !hasLocalDraft) "制作食单" else "制作新食单")
                        }

                        if (author != null && myWorksOwner == author?.id && myPublishedWorks.any { it.status != "removed" }) {
                            MyPublishedWorksSection(
                                works = myPublishedWorks,
                                busy = busy,
                                onEdit = { work ->
                                    author?.id?.let { owner -> edit(work.correction(owner)) }
                                },
                            )
                        }

                        if (author != null) {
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
                                    myPublishedWorks = loaded
                                    myWorksOwner = owner
                                    runCatchingUnlessCancelled {
                                        container.campusRuleSyncService.syncWorks(owner, loaded)
                                    }
                                    syncRefresh++
                                },
                                onWorkSubmitted = { owner, draft, submitted ->
                                    runCatchingUnlessCancelled {
                                        container.campusRuleSyncService.recordSubmittedWork(owner, draft, submitted)
                                    }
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
                            // 访客仅保留本机草稿续编、来源标注与差异合并；投稿、已发布作品与读者反馈区块需登录后再挂载。
                            Text(
                                "登录后可投稿、修订食单并接收读者反馈；本机草稿不会自动发布。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            Text(
                                "还没有本机食单草稿。可以先制作一份，本机草稿无需登录即可继续编辑；保存草稿不会投稿或发布。",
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
private fun MyPublishedWorksSection(
    works: List<AuthorWork>,
    busy: Boolean,
    onEdit: (AuthorWork) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("creator_my_published_works"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("我的已发布食单", style = MaterialTheme.typography.titleMedium)
        Text(
            "直接点编辑进入修订；保存后按审核规则提交，不必翻到投稿与审核区。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        works.filter { it.status != "removed" }.forEach { work ->
            key(work.id, work.contentVersion, work.status) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(work.content.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            when (work.status) {
                                "published" -> "已发布 · 第 ${work.contentVersion} 版"
                                "pending" -> "待审核"
                                "returned" -> "已退回 · 可修改"
                                else -> work.status
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when (work.status) {
                        "published" -> OutlinedButton(
                            onClick = { onEdit(work) },
                            enabled = !busy,
                            modifier = Modifier.testTag("creator_edit_work_${work.id}"),
                        ) { Text("编辑食单") }
                        "returned" -> OutlinedButton(
                            onClick = { onEdit(work) },
                            enabled = !busy,
                            modifier = Modifier.testTag("creator_edit_work_${work.id}"),
                        ) { Text("修改退回稿") }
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
        Text("无法检查原食单更新，请检查网络后重试。", style = MaterialTheme.typography.bodySmall)
    }
    drafts.forEach { draft ->
        OutlinedButton(onClick = { onEdit(draft) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(draft.name.ifBlank { draft.merchants.values.first().name + "等 ${draft.merchants.size} 家" })
        }
        if (draft.sourceWorkId != null) {
            val sourceWork = catalogWorks.firstOrNull { it.id == draft.sourceWorkId }
            if (sourceWork != null && sourceWork.contentVersion > draft.sourceVersion) {
                if (draft.sourceBaseline != null) {
                    Text("原食单《${sourceWork.name}》有更新：第${draft.sourceVersion}版 → 第${sourceWork.contentVersion}版")
                    OutlinedButton(
                        onClick = { onOpenMerge(draft, sourceWork) }, enabled = !busy,
                        modifier = Modifier.testTag("draft_view_update_${draft.id}"),
                    ) { Text("查看变化") }
                } else {
                    Text("原食单《${sourceWork.name}》有更新，但草稿缺少原版基线；请重新复制原食单后再合并。")
                }
            } else if (draft.sourceVersion > 0) {
                Text(
                    "派生自《${draft.sourceName}》· ${draft.sourceAuthor} · 第${draft.sourceVersion}版，已核对原食单。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
