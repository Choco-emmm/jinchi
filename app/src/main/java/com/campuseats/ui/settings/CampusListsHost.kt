package com.campuseats.ui.settings

import com.campuseats.campus.workVersions
import com.campuseats.campus.compareVersion
import com.campuseats.campus.restoreDraft
import com.campuseats.campus.takeDown
import com.campuseats.ui.lists.WorkActions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CatalogWork
import com.campuseats.campus.FavoriteMenuItem
import com.campuseats.campus.PartialSubmitOutcome
import com.campuseats.campus.recoverRevision
import com.campuseats.campus.SavedPublicWork
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.campus.adoptFeedback
import com.campuseats.campus.works
import com.campuseats.campus.DraftMergeSelection
import com.campuseats.campus.DraftUpdatePreview
import com.campuseats.campus.applyDraftMerge
import com.campuseats.campus.buildDraftUpdatePreview
import com.campuseats.campus.catalog
import com.campuseats.campus.findRevisionDraft
import com.campuseats.campus.hasUpdate
import com.campuseats.campus.select
import com.campuseats.campus.rebuiltRevisionDraftAfterDiscard
import com.campuseats.campus.submitPartialRevision
import com.campuseats.core.AppContainer
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.backup.CREATOR_DRAFT_BACKUP_DEFAULT_FILENAME
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CreatorDraftBackup
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.displayTitle
import com.campuseats.ui.lists.DraftBackupDialog
import com.campuseats.ui.lists.FoodListAutosaveController
import com.campuseats.ui.lists.FoodListEditorScreen
import com.campuseats.ui.lists.MyFoodListsScreen
import com.campuseats.ui.lists.PublishFoodListScreen
import com.campuseats.ui.lists.PublishedRevisionSubmitScreen
import com.campuseats.ui.lists.mergeMyFoodLists
import com.campuseats.ui.lists.createPrivate
import com.campuseats.ui.lists.newPrivateDraft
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

private enum class Section { DISCOVER, IMPORTED, CREATOR }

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
    onOpenBackup: () -> Unit = {},
    onStartFlipping: () -> Unit = onBack,
    embedded: Boolean = false,
    createRequest: Int = 0,
    onCreateRequestHandled: () -> Unit = {},
) {
    val store = container.campusListDraftStore
    val locations = container.preferencesRepository.browseLocations
    val scope = rememberCoroutineScope()
    val initialSection = when (startSection) {
        "imported" -> Section.IMPORTED
        "create", "my_lists", "mine" -> Section.CREATOR
        "discover" -> Section.DISCOVER
        else -> if (startInCreator) Section.CREATOR else Section.DISCOVER
    }
    var section by rememberSaveable { mutableStateOf(initialSection) }
    var savedToOpen by remember { mutableStateOf<String?>(null) }
    var myListsSearchQuery by rememberSaveable { mutableStateOf("") }
    val myListsScrollState = rememberScrollState()
    var drafts by remember { mutableStateOf(emptyList<CampusListDraft>()) }
    var draftRefresh by remember { mutableIntStateOf(0) }
    var syncRefresh by remember { mutableIntStateOf(0) }
    var publicationRefresh by remember { mutableIntStateOf(0) }
    var catalog by remember { mutableStateOf<RulePackCatalog?>(null) }
    var editing by remember { mutableStateOf<CampusListDraft?>(null) }
    var publishingDraft by remember { mutableStateOf<CampusListDraft?>(null) }
    var publishingShowStatus by remember { mutableStateOf(false) }
    var feedbackFocus by remember { mutableStateOf<String?>(null) }
    var editorTarget by remember { mutableStateOf<String?>(null) }
    var publishingWork by remember { mutableStateOf<AuthorWork?>(null) }
    var exportDraft by remember { mutableStateOf<CampusListDraft?>(null) }
    var exportCatalog by remember { mutableStateOf<RulePackCatalog?>(null) }
    var editorSessionVersion by remember { mutableIntStateOf(0) }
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
    var showDraftBackupDialog by remember { mutableStateOf(false) }
    var mySavedWorks by remember { mutableStateOf(emptyList<SavedPublicWork>()) }
    var myFavorites by remember { mutableStateOf(emptyList<FavoriteMenuItem>()) }
    var savedEntryFavorites by remember {
        mutableStateOf(emptyList<com.campuseats.campus.SavedEntryFavorite>())
    }
    var favoriteGroupInfo by remember { mutableStateOf(emptyMap<String, String>()) }
    var myImportedCount by remember { mutableIntStateOf(0) }
    var myPendingCount by remember { mutableIntStateOf(0) }
    var pendingShareCodeCount by remember { mutableIntStateOf(0) }
    var importedVersions by remember { mutableStateOf(emptyMap<String, Int>()) }
    val pendingUpdateCount = remember(catalogWorks, importedVersions) {
        catalogWorks.count { work -> importedVersions[work.id]?.let { it < work.contentVersion } == true }
    }
    var pendingNoticeCount by remember { mutableIntStateOf(0) }
    var pendingSyncWorks by remember { mutableIntStateOf(0) }
    var pendingSyncStaged by remember { mutableIntStateOf(0) }
    // 二级页返回目标：从「我的食单」/「已导入与更新」进入对应页面时记录来路。
    var importedReturn by remember { mutableStateOf<Section?>(null) }
    var discoverReturn by remember { mutableStateOf<Section?>(null) }
    var showAccountDialog by remember { mutableStateOf(false) }
    var showSyncDialog by remember { mutableStateOf(false) }
    val editorMenuItems by container.menuItemRepository.observeAllMenuItems().collectAsState(initial = emptyList())
    val editorPlaces by container.placeRepository.observePlaces().collectAsState(initial = emptyList())

    val exportDraftBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            runCatchingUnlessCancelled {
                val result = CreatorDraftBackup.export(store, container.clock.nowEpochMillis())
                val documentStore = container.backupDocumentStore ?: error("文档存储未初始化")
                documentStore.writeText(uri.toString(), result.json)
                result
            }.onSuccess { result ->
                showDraftBackupDialog = false
                onMessage("已导出创作者草稿备份（共 ${result.draftCount} 份）")
            }.onFailure { error ->
                onMessage(error.message ?: "导出草稿备份失败，请重试")
            }
            busy = false
        }
    }

    val restoreDraftBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            runCatchingUnlessCancelled {
                val documentStore = container.backupDocumentStore ?: error("文档存储未初始化")
                val text = documentStore.readText(uri.toString())
                val summary = CreatorDraftBackup.restoreIncremental(store, text)
                val refreshed = store.list()
                summary to refreshed
            }.onSuccess { (summary, refreshed) ->
                drafts = refreshed
                draftRefresh++
                syncRefresh++
                showDraftBackupDialog = false
                onMessage(CreatorDraftBackup.formatRestoreSummary(summary))
            }.onFailure { error ->
                onMessage(error.message ?: "恢复草稿备份失败，请检查文件格式")
            }
            busy = false
        }
    }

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
            runCatchingUnlessCancelled {
                val loaded = container.backupService.rulePackCatalog()
                val now = container.clock.nowEpochMillis()
                val target = draft ?: newPrivateDraft("", author?.id, locations.open().location).let { fresh ->
                    val seededMerchants = if (initialSelectedIds.isNotEmpty()) {
                        loaded.choices
                            .filter { it.id in initialSelectedIds }
                            .associate { it.id to it.merchant }
                    } else {
                        emptyMap()
                    }
                    fresh.copy(
                        merchants = seededMerchants,
                        createdAtEpochMillis = now,
                        updatedAtEpochMillis = now,
                    )
                }
                loaded to target
            }.onSuccess { (loaded, target) ->
                val merchantModes = loaded.choices.associate { it.id to it.merchant.supplyMode }
                val withAuthor = if (target.author.isBlank() && !author?.nickname.isNullOrBlank()) {
                    target.copy(author = author!!.nickname)
                } else target
                val groupInfo = runCatching {
                    com.campuseats.campus.groupBuyInfoByMerchant(
                        container.groupBuyRepository.getAllActivities(),
                        container.clock.nowEpochMillis(),
                        container.clock.zoneId(),
                    )
                }.getOrDefault(emptyMap())
                val localMenuItems = runCatching { container.menuItemRepository.allMenuItems() }
                    .getOrDefault(editorMenuItems)
                val enriched = com.campuseats.campus.linkLocalMerchants(
                    com.campuseats.campus.backfillLocalMerchantSupplyModes(withAuthor, merchantModes),
                    loaded,
                    localMenuItems,
                    groupInfo,
                )
                if (enriched != target) {
                    runCatching { store.save(enriched) }
                    drafts = store.list()
                    draftRefresh++
                }
                editing = enriched
                catalog = enriched.resume(loaded)
            }.onFailure { onMessage("无法读取商家，请重试") }
            busy = false
        }
    }

    fun editPublishedWork(owner: String, work: AuthorWork) {
        val ordinary = drafts.filter { it.restoredFromVersion == null }
        val existingRevision = findRevisionDraft(ordinary, owner, work.id, work.contentVersion)
            ?: ordinary.firstOrNull { it.workId == work.id && it.owner == owner }
        edit(existingRevision ?: work.correction(owner))
    }

    /** 用户已确认放弃基线过期的旧修订草稿：覆盖为线上最新版的干净草稿并直接进入编辑页。 */
    fun abandonStaleRevision(owner: String, work: AuthorWork, stale: CampusListDraft) {
        if (busy) return
        busy = true
        scope.launch {
            runCatchingUnlessCancelled {
                val fresh = work.rebuiltRevisionDraftAfterDiscard(stale, owner, container.clock.nowEpochMillis())
                store.save(fresh)
                fresh to container.backupService.rulePackCatalog()
            }.onSuccess { (fresh, loaded) ->
                publishingDraft = null
                publishingWork = null
                publishingShowStatus = false
                drafts = store.list()
                draftRefresh++
                syncRefresh++
                editing = fresh
                catalog = fresh.resume(loaded)
                editorSessionVersion++
                onMessage("已放弃旧草稿，正在编辑线上第 ${work.contentVersion} 版")
            }.onFailure { onMessage("无法保存草稿，请检查存储空间后重试") }
            busy = false
        }
    }

    LaunchedEffect(createRequest) {
        if (createRequest > 0) {
            onCreateRequestHandled()
            if (editing != null || busy) return@LaunchedEffect
            section = Section.CREATOR
            edit(null)
        }
    }

    val favoriteRevision by container.menuItemFavoriteStore.updates.collectAsState()
    val savedEntryRevision by container.savedEntryFavoriteStore.changes.collectAsState()
    LaunchedEffect(section, favoriteRevision, savedEntryRevision, allMerchants.size) {
        if (section == Section.CREATOR) {
            runCatchingUnlessCancelled { container.menuItemFavoriteStore.list() }
                .onSuccess { myFavorites = it }
            runCatchingUnlessCancelled { container.savedEntryFavoriteStore.list() }
                .onSuccess { savedEntryFavorites = it }
            runCatchingUnlessCancelled {
                com.campuseats.campus.groupBuyInfoByMerchant(
                    container.groupBuyRepository.getAllActivities(),
                    container.clock.nowEpochMillis(),
                    container.clock.zoneId(),
                )
            }.onSuccess { favoriteGroupInfo = it }
        }
    }

    // One request serves both revision checks and the update count, including during session restore.
    val needsCatalog = (section == Section.CREATOR && (author != null || drafts.any { it.owner == null })) ||
        ((section == Section.CREATOR || embedded) && importedVersions.isNotEmpty())
    LaunchedEffect(store, needsCatalog, draftRefresh, publicationRefresh) {
        if (!needsCatalog) return@LaunchedEffect
        catalogCheckFailed = false
        runCatchingUnlessCancelled { container.campusListService.catalog() }
            .onSuccess { catalogWorks = it }
            .onFailure { catalogCheckFailed = true }
    }

    LaunchedEffect(section, draftRefresh, publicationRefresh, syncRefresh) {
        if (section == Section.CREATOR || embedded) {
            runCatchingUnlessCancelled { container.workFavoriteStore.list() }
                .onSuccess { mySavedWorks = it }
            runCatchingUnlessCancelled { container.database.catalogImportDao().all() }
                .onSuccess { imports ->
                    myImportedCount = imports.size
                    importedVersions = imports.groupBy { it.workId }.mapValues { (_, rows) -> rows.minOf { it.contentVersion } }
                }
            runCatchingUnlessCancelled { container.pendingListImports.entries().size }
                .onSuccess { myPendingCount = it }
            runCatchingUnlessCancelled { container.pendingShareCodes.entries().size }
                .onSuccess { pendingShareCodeCount = it }
            val currentOwner = author?.id
            if (currentOwner != null) {
                runCatchingUnlessCancelled { container.campusRuleSyncService.pendingDiffs(currentOwner).size }
                    .onSuccess { pendingSyncWorks = it }
            } else {
                pendingSyncWorks = 0
                pendingSyncStaged = 0
            }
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
                        append("。未发布，可在编辑页随时直接发布生效")
                    }
                })
            }.onFailure { onMessage("无法保存合并后的草稿，请重试") }
            busy = false
        }
    }

    exportCatalog?.let { activeExportCatalog ->
        RulePackExportHost(
            activeExportCatalog,
            container,
            onCancel = {
                exportCatalog = null
                exportDraft = null
            },
            onMessage = onMessage,
            draft = exportDraft,
            savingDraft = busy,
            initialSelectedIds = initialSelectedIds,
            onSaveDraft = { draft ->
                busy = true
                scope.launch {
                    runCatchingUnlessCancelled { store.save(draft) }
                        .onSuccess {
                            exportCatalog = null
                            exportDraft = null
                            editing = draft
                            editorSessionVersion++
                            catalog = activeExportCatalog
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

    if (showDraftBackupDialog) {
        DraftBackupDialog(
            draftCount = drafts.size,
            busy = busy,
            onExport = {
                runCatching {
                    exportDraftBackupLauncher.launch(CREATOR_DRAFT_BACKUP_DEFAULT_FILENAME)
                }.onFailure {
                    onMessage("无法打开文件选择器，请重试")
                }
            },
            onRestore = {
                runCatching {
                    restoreDraftBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                }.onFailure {
                    onMessage("无法打开文件选择器，请重试")
                }
            },
            onDismiss = { showDraftBackupDialog = false },
        )
    }

    val activePublishingDraft = publishingDraft
    if (activePublishingDraft != null) {
        val revisionBaseWork = publishingWork
            ?: myPublishedWorks.firstOrNull { it.id == activePublishingDraft.workId }
        val revisionOwner = author?.id ?: activePublishingDraft.owner
        if (activePublishingDraft.isRevisionDraft && revisionBaseWork != null && revisionOwner != null &&
            activePublishingDraft.restoredFromVersion == null && revisionBaseWork.removedBy == null && !publishingShowStatus
        ) {
            PublishedRevisionSubmitScreen(
                baseWork = revisionBaseWork,
                draft = activePublishingDraft,
                nickname = author?.nickname?.ifBlank { activePublishingDraft.author }
                    ?: activePublishingDraft.author,
                onSubmit = { selection, _ ->
                    val outcome = submitPartialRevision(
                        authorAccount = container.authorAccount,
                        draftStore = store,
                        owner = revisionOwner,
                        nickname = author?.nickname?.ifBlank { activePublishingDraft.author }
                            ?: activePublishingDraft.author,
                        baseWork = revisionBaseWork,
                        draft = activePublishingDraft,
                        selection = selection,
                        ruleSyncService = container.campusRuleSyncService,
                    )
                    when (outcome) {
                        is PartialSubmitOutcome.Published -> {
                            myPublishedWorks = (myPublishedWorks.filterNot { it.id == outcome.updatedWork.id } + outcome.updatedWork)
                            myWorksOwner = revisionOwner
                            publishingWork = outcome.updatedWork
                            // 发布完返回编辑器时也必须使用新版本，避免下一次编辑又写回旧草稿。
                            val next = outcome.rebase.remainingDraft ?: outcome.updatedWork.correction(revisionOwner)
                            publishingDraft = next
                            if (editing?.id == activePublishingDraft.id) {
                                editing = next
                                catalog = catalog?.let { next.resume(it) }
                                editorSessionVersion++
                            }
                            drafts = store.list()
                            draftRefresh++
                            syncRefresh++
                            publicationRefresh++
                        }
                        is PartialSubmitOutcome.PendingReview -> {
                            myPublishedWorks = (myPublishedWorks.filterNot { it.id == outcome.pendingWork.id } + outcome.pendingWork)
                            myWorksOwner = revisionOwner
                            publishingWork = outcome.pendingWork
                            draftRefresh++
                            syncRefresh++
                            publicationRefresh++
                        }
                        is PartialSubmitOutcome.Conflict -> {
                            // 服务端版本冲突时拉一次最新作品，让页面切换到线上最新版并提供逐项核对入口。
                            runCatchingUnlessCancelled { container.authorAccount.works(revisionOwner) }
                                .onSuccess { loaded ->
                                    myPublishedWorks = loaded
                                    myWorksOwner = revisionOwner
                                    publishingWork = loaded.firstOrNull { it.id == revisionBaseWork.id } ?: publishingWork
                                    publicationRefresh++
                                }
                        }
                        is PartialSubmitOutcome.Failed -> Unit
                    }
                    outcome
                },
                onBack = {
                    publishingDraft = null
                    publishingWork = null
                    publishingShowStatus = false
                    draftRefresh++
                    publicationRefresh++
                },
                onResumeEdit = {
                    val resumeDraft = activePublishingDraft
                    publishingDraft = null
                    publishingWork = null
                    publishingShowStatus = false
                    edit(resumeDraft)
                },
                onViewStatus = { publishingShowStatus = true },
                onRecover = if (author?.id == revisionOwner && revisionOwner == activePublishingDraft.owner) {
                    { chosen ->
                        val next = revisionBaseWork.recoverRevision(
                            activePublishingDraft, revisionOwner, chosen, container.clock.nowEpochMillis(),
                        )
                        store.saveRecoveredRevision(activePublishingDraft, next)
                        editing = next
                        catalog = catalog?.let { next.resume(it) }
                        editorSessionVersion++
                        publishingDraft = next
                        draftRefresh++
                        onMessage("已保留旧稿备份，请核对新版草稿后发布")
                    }
                } else null,
                onAbandonStaleDraft = {
                    abandonStaleRevision(revisionOwner, revisionBaseWork, activePublishingDraft)
                },
            )
            return
        }
        var pendingSyncCount by remember(activePublishingDraft.id) { mutableIntStateOf(0) }
        LaunchedEffect(activePublishingDraft.workId, author?.id) {
            val owner = author?.id ?: return@LaunchedEffect
            val workId = activePublishingDraft.workId ?: return@LaunchedEffect
            runCatchingUnlessCancelled {
                container.campusRuleSyncService.pendingDiffs(owner)
                    .firstOrNull { it.work.id == workId }?.fieldCount ?: 0
            }.onSuccess { pendingSyncCount = it }
        }
        PublishFoodListScreen(
            localPendingSyncCount = pendingSyncCount,
            initialDraft = activePublishingDraft,
            account = container.authorAccount,
            initialWork = publishingWork
                ?: myPublishedWorks.firstOrNull { it.id == activePublishingDraft.workId },
            onBack = {
                publishingDraft = null
                publishingWork = null
                draftRefresh++
                publicationRefresh++
            },
            onUpdateDraft = { updated ->
                store.save(updated)
                publishingDraft = updated
                if (editing?.id == updated.id) {
                    editing = updated
                    editorSessionVersion++
                }
                drafts = store.list()
                draftRefresh++
                syncRefresh++
            },
            onPrivateShare = { latest ->
                publishingDraft = null
                publishingWork = null
                val existingCatalog = catalog
                if (existingCatalog != null) {
                    exportDraft = latest
                    exportCatalog = latest.resume(existingCatalog)
                } else {
                    busy = true
                    scope.launch {
                        runCatchingUnlessCancelled { container.backupService.rulePackCatalog() }
                            .onSuccess { loaded ->
                                exportDraft = latest
                                exportCatalog = latest.resume(loaded)
                            }
                            .onFailure { onMessage("无法读取商家，请重试") }
                        busy = false
                    }
                }
            },
            onBackupExport = {
                showDraftBackupDialog = true
            },
            onResumeEdit = { latest ->
                publishingDraft = null
                publishingWork = null
                edit(latest)
            },
            onJumpToFix = { target, latest ->
                publishingDraft = null
                publishingWork = null
                if (target == "diff:local_sync") {
                    editing = null
                    catalog = null
                    scope.launch { myListsScrollState.scrollTo(0) }
                } else {
                    editorTarget = target
                    if (editing?.id == latest.id && catalog != null) editing = latest else edit(latest)
                }
            },
            onWorkSubmitted = { owner, submittedDraft, submitted ->
                runCatchingUnlessCancelled {
                    container.campusRuleSyncService.recordSubmittedWork(owner, submittedDraft, submitted)
                }
                myPublishedWorks = (myPublishedWorks.filterNot { it.id == submitted.id } + submitted)
                myWorksOwner = owner
                publishingWork = submitted
                draftRefresh++
                syncRefresh++
                publicationRefresh++
            },
            onWorkStatusLoaded = { owner, loadedWork ->
                myPublishedWorks = (myPublishedWorks.filterNot { it.id == loadedWork.id } + loadedWork)
                myWorksOwner = owner
                publishingWork = loadedWork
            },
        )
        return
    }

    val activeEditingDraft = editing
    val activeEditorCatalog = catalog
    if (activeEditingDraft != null && activeEditorCatalog != null) {
        val autosaveController = remember(activeEditingDraft.id, editorSessionVersion) {
            FoodListAutosaveController(
                initialDraft = activeEditingDraft,
                scope = scope,
                saveFn = { draftToSave -> store.save(draftToSave) },
                clock = { container.clock.nowEpochMillis() },
            )
        }
        FoodListEditorScreen(
            controller = autosaveController,
            recommendationContainer = container,
            initialFocusEntryKey = feedbackFocus,
            initialFixTarget = editorTarget,
            onFixTargetOpened = { editorTarget = null },
            catalog = activeEditorCatalog,
            onBack = {
                feedbackFocus = null
                editing = null
                catalog = null
                draftRefresh++
                syncRefresh++
            },
            onShareAndPublish = { latestDraft ->
                feedbackFocus = null
                publishingShowStatus = false
                publishingDraft = latestDraft
                publishingWork = myPublishedWorks.firstOrNull { it.id == latestDraft.workId }
            },
            onOpenBackup = { showDraftBackupDialog = true },
            places = editorPlaces,
            menuItems = editorMenuItems,
            onSaveManualToMerchantLibrary = { entry ->
                scope.launch {
                    runCatchingUnlessCancelled {
                        val merchantName = entry.merchantOrPlace.ifBlank { entry.name }
                        container.merchantRepository.createQuickMerchant(
                            name = merchantName,
                            supplyMode = SupplyMode.ON_SITE,
                        )
                        container.backupService.rulePackCatalog()
                    }.onSuccess { refreshed ->
                        catalog = autosaveController.currentDraft.value.resume(refreshed)
                        onMessage("已同步保存到本机商家库")
                    }.onFailure {
                        onMessage("未能保存到本机商家库，请重试")
                    }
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
        var flipping by remember(successState) { mutableStateOf(false) }
        if (flipping && successState.items.isNotEmpty()) {
            val deck = remember(successState) { successState.items.distinctBy { it.localId }.shuffled() }
            var index by remember { mutableStateOf(0) }
            val item = deck[index]
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { flipping = false },
                title = { Text(item.name) },
                text = { Text("来自《${successState.listName}》 · 本次导入 ${deck.size} 家") },
                confirmButton = {
                    androidx.compose.material3.Button(onClick = { flipping = false; onMerchant(item.localId) }) {
                        Text("查看商家")
                    }
                },
                dismissButton = {
                    if (deck.size > 1) TextButton(onClick = { index = (index + 1) % deck.size }) { Text("再翻一张") }
                    else TextButton(onClick = { flipping = false }) { Text("返回") }
                },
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
                if (successState.items.isNotEmpty()) flipping = true else onStartFlipping()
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
                publicTemplates = rememberGroupLinkTemplates(
                    container.watchSourceRepository,
                    recommendationMerchantId?.let { listOf(it) } ?: unlinkedGroupBuyMerchants.map { it.localId },
                    onMessage,
                ),
                globalKeywords = prefs.globalKeywords,
                defaultTriggerAtAll = prefs.newSourceAtAll,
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
                                } + if (result.appliedRuleCount > 0) "，已为 ${result.appliedRuleCount} 个群套用食单规则" else "",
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

    var showSharesDialog by remember { mutableStateOf(false) }
    val showOuterTopBar = !embedded && section != Section.CREATOR
    val outerTitle = when (section) {
        Section.IMPORTED -> "已导入与更新"
        else -> "发现食单"
    }
    val outerBack: () -> Unit = {
        when (section) {
            Section.IMPORTED -> {
                val target = importedReturn
                importedReturn = null
                if (target != null) section = target else onBack()
            }
            Section.DISCOVER -> {
                val target = discoverReturn
                discoverReturn = null
                if (target != null) section = target else onBack()
            }
            Section.CREATOR -> onBack()
        }
    }

    Scaffold(
        contentWindowInsets = if (embedded || section == Section.CREATOR) androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)
            else androidx.compose.material3.ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (showOuterTopBar) TopAppBar(
                title = { Text(outerTitle) },
                navigationIcon = {
                    IconButton(onClick = outerBack, modifier = Modifier.testTag("campus_lists_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (section) {
                Section.DISCOVER -> {
                    val readerScroll = rememberScrollState()
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val detailHeight = (maxHeight - if (embedded) 0.dp else 32.dp).coerceAtLeast(1.dp)
                        Column(
                            Modifier.verticalScroll(readerScroll).padding(if (embedded) 0.dp else 16.dp),
                            verticalArrangement = Arrangement.spacedBy(if (embedded) 0.dp else 12.dp),
                        ) {
                            DiscoverLists(
                                container, onUpdate, onMessage,
                                onOpenMyLists = { section = Section.CREATOR },
                                savedToOpen = savedToOpen,
                                onSavedConsumed = { savedToOpen = null },
                                readerScroll = readerScroll,
                                detailModifier = Modifier.height(detailHeight),
                                onCreateList = { section = Section.CREATOR; edit(null) },
                                receiveFromInbox = startSection == "receive" || resumeCode,
                                onOpenDraft = { draft ->
                                    section = Section.CREATOR
                                    edit(draft)
                                },
                                onLocateFeedback = locate@{ owner, item ->
                                    val work = authorAccount.works(owner).singleOrNull { it.id == item.workId }
                                        ?: return@locate false
                                    val revisions = store.list().filter {
                                        it.owner == owner && it.workId == work.id && it.restoredFromVersion == null
                                    }
                                    val draft = findRevisionDraft(revisions, owner, work.id, work.contentVersion)
                                        ?: revisions.firstOrNull() ?: work.correction(owner)
                                    val focus = feedbackEntryKey(owner, work, draft, item)
                                        ?: return@locate false
                                    val loaded = container.backupService.rulePackCatalog()
                                    check(authorAccount.author.value?.id == owner)
                                    catalog = draft.resume(loaded)
                                    feedbackFocus = focus
                                    editing = draft
                                    section = Section.CREATOR
                                    true
                                },
                                onEditWork = { owner, work ->
                                    section = Section.CREATOR
                                    editPublishedWork(owner, work)
                                },
                                onImported = { importedReturn = Section.DISCOVER; section = Section.IMPORTED },
                                onImportSuccess = { state ->
                                    importSuccessJson = Json.encodeToString(state)
                                    importedReturn = Section.DISCOVER
                                    section = Section.IMPORTED
                                },
                                pendingResume = pendingResume,
                                onResumeConsumed = { pendingResume = null },
                            )
                        }
                    }
                }
                Section.IMPORTED -> Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ImportedLists(
                        container, onMerchant, onMessage,
                        onResumeCode = { code ->
                            container.shareInbox.open(code)
                            resumeCode = true
                            discoverReturn = Section.IMPORTED
                            section = Section.DISCOVER
                        },
                        onResumePending = { entry ->
                            pendingResume = entry
                            discoverReturn = Section.IMPORTED
                            section = Section.DISCOVER
                        },
                    )
                }
                Section.CREATOR -> {
                    var login by remember { mutableStateOf(false) }
                    LaunchedEffect(store, draftRefresh) {
                        runCatchingUnlessCancelled { store.list() }
                            .onSuccess { drafts = it }
                            .onFailure { onMessage("无法读取本机草稿，请重试") }
                    }
                    val mine = drafts.filter { it.owner == null || it.owner == author?.id }
                    val activeWorks = if (author != null && myWorksOwner == author?.id) {
                        myPublishedWorks
                    } else {
                        emptyList()
                    }
                    LaunchedEffect(author?.id, publicationRefresh) {
                        val owner = author?.id ?: return@LaunchedEffect
                        runCatchingUnlessCancelled { authorAccount.works(owner) }
                            .onSuccess { loaded ->
                                myPublishedWorks = loaded
                                myWorksOwner = owner
                                runCatchingUnlessCancelled {
                                    container.campusRuleSyncService.syncWorks(owner, loaded)
                                }
                                syncRefresh++
                            }
                    }
                    val localSavedFavorites = remember(
                        savedEntryFavorites, allMerchants, favoriteGroupInfo, myFavorites,
                    ) {
                        val existing = myFavorites.mapTo(mutableSetOf()) { it.workId to it.recommendationId }
                        savedEntryFavorites
                            .filter { it.key.sourceId == "local" }
                            .mapNotNull { favorite ->
                                val item = when (favorite.key.kind) {
                                    com.campuseats.campus.SavedEntryKind.MERCHANT -> {
                                        val profile = allMerchants.firstOrNull {
                                            it.merchant.id == favorite.key.entryId
                                        }
                                        localFavorite(
                                            "merchant", favorite.key.entryId, favorite.name,
                                            merchant = favorite.name,
                                            supplyMode = profile?.merchant?.supplyMode?.code.orEmpty(),
                                            groupBuyInfo = favoriteGroupInfo[favorite.key.entryId].orEmpty(),
                                        )
                                    }
                                    com.campuseats.campus.SavedEntryKind.PLACE,
                                    com.campuseats.campus.SavedEntryKind.STALL -> localFavorite(
                                        "place", favorite.key.entryId, favorite.name,
                                        place = favorite.sourceName,
                                    )
                                    com.campuseats.campus.SavedEntryKind.ITEM -> localFavorite(
                                        "item", favorite.key.entryId, favorite.name,
                                    )
                                }
                                item.takeUnless { (it.workId to it.recommendationId) in existing }
                            }
                    }
                    val allFavorites = remember(myFavorites, localSavedFavorites, favoriteGroupInfo) {
                        myFavorites.map { favorite ->
                            if (favorite.groupBuyInfo.isNotBlank() || favorite.workId != "local:merchant") favorite
                            else favorite.copy(
                                groupBuyInfo = favoriteGroupInfo[favorite.recommendationId].orEmpty(),
                            )
                        } + localSavedFavorites
                    }
                    val mergedItems = remember(mine, activeWorks, author?.id, catalogWorks) {
                        mergeMyFoodLists(
                            drafts = mine,
                            works = activeWorks,
                            ownerId = author?.id,
                            catalogWorks = catalogWorks,
                        )
                    }
                    val todoParts = buildList {
                        if (pendingUpdateCount > 0) add("有 $pendingUpdateCount 份食单可更新")
                        if (myPendingCount + pendingShareCodeCount > 0) add("待处理分享 ${myPendingCount + pendingShareCodeCount} 项")
                        if (pendingNoticeCount > 0) add("有 $pendingNoticeCount 条停用提醒")
                        if (pendingSyncWorks > 0) add("有 $pendingSyncWorks 份食单可同步商家改动")
                    }
                    val todoText = todoParts.joinToString(" · ").takeIf { it.isNotEmpty() }
                    val openTodo: () -> Unit = {
                        when {
                            pendingUpdateCount > 0 || myPendingCount + pendingShareCodeCount > 0 || pendingNoticeCount > 0 -> {
                                importedReturn = Section.CREATOR
                                section = Section.IMPORTED
                            }
                            pendingSyncWorks > 0 -> showSyncDialog = true
                        }
                    }

                    MyFoodListsScreen(
                        workActions = { work ->
                            author?.id?.let { owner ->
                                androidx.compose.runtime.key(owner, work.id, work.status, work.contentVersion) {
                                    WorkActions(
                                        work = work,
                                        versions = { authorAccount.workVersions(owner, work.id) },
                                        compare = { authorAccount.compareVersion(owner, work.id, it) },
                                        onRestore = { comparison, parts ->
                                            val latest = authorAccount.compareVersion(owner, work.id, comparison.snapshot.contentVersion)
                                            check(latest == comparison)
                                            val fresh = latest.restoreDraft(owner, parts)
                                            check(authorAccount.author.value?.id == owner)
                                            store.save(fresh)
                                            draftRefresh++
                                            edit(fresh)
                                        },
                                        onResubmit = {
                                            publishingDraft = work.correction(owner)
                                            publishingWork = work
                                            publishingShowStatus = true
                                        },
                                        onTakeDown = {
                                            val updated = authorAccount.takeDown(owner, work)
                                            myPublishedWorks = myPublishedWorks.map { if (it.id == work.id) updated else it }
                                            publicationRefresh++
                                        },
                                        onError = { onMessage("操作失败，请刷新后重试") },
                                    )
                                }
                            }
                        },
                        items = mergedItems,
                        searchQuery = myListsSearchQuery,
                        onSearchQueryChange = { myListsSearchQuery = it },
                        listState = myListsScrollState,
                        busy = busy,
                        catalogCheckFailed = catalogCheckFailed,
                        onBack = if (embedded && section == Section.CREATOR) {
                            { section = Section.DISCOVER }
                        } else {
                            onBack
                        },
                        savedWorks = mySavedWorks,
                        favoritePlaces = allFavorites.count { it.kind != ListRecommendation.KIND_ITEM },
                        favoriteItems = allFavorites.count { it.kind == ListRecommendation.KIND_ITEM },
                        importedCount = myImportedCount,
                        pendingCount = myPendingCount,
                        favoritesContent = {
                            var dishesOnly by rememberSaveable { mutableStateOf<Boolean?>(null) }
                            val shown = allFavorites.filter { star ->
                                val isDish = star.kind == ListRecommendation.KIND_ITEM
                                (dishesOnly == null || dishesOnly == isDish) &&
                                    star.name.contains(myListsSearchQuery.trim(), ignoreCase = true)
                            }
                            Row {
                                listOf(false, true).forEach { dishes ->
                                    val label = if (dishes) "单品" else "商家"
                                    TextButton(onClick = { dishesOnly = if (dishesOnly == dishes) null else dishes }) {
                                        Text(if (dishesOnly == dishes) "✓ $label" else label)
                                    }
                                }
                            }
                            if (shown.isEmpty()) Text(if (allFavorites.isEmpty()) "还没有收藏的商家或单品" else "暂无匹配的收藏")
                            SavedItemsRows(container, author?.id, shown, onMessage) { draftRefresh++ }
                        },
                        onDeleteDraft = { draft ->
                            if (!busy) {
                                busy = true
                                scope.launch {
                                    runCatchingUnlessCancelled {
                                        store.delete(draft.id)
                                        store.list()
                                    }.onSuccess { refreshed ->
                                        drafts = refreshed
                                        draftRefresh++
                                        syncRefresh++
                                        onMessage("已删除草稿「${draft.name.trim().ifEmpty { "未命名食单" }}」")
                                    }.onFailure {
                                        onMessage("删除草稿失败，请重试")
                                    }
                                    busy = false
                                }
                            }
                        },
                        onRemoveSavedWork = { id ->
                            scope.launch {
                                runCatchingUnlessCancelled {
                                    check(container.workFavoriteStore.remove(id))
                                    container.workFavoriteStore.list()
                                }.onSuccess { mySavedWorks = it }
                                    .onFailure { onMessage("未能移出收藏，请重试") }
                            }
                        },
                        onOpenSavedWork = { id ->
                            savedToOpen = id
                            discoverReturn = Section.CREATOR
                            section = Section.DISCOVER
                        },
                        onCreateQuickDraft = { name ->
                            if (!busy) {
                                busy = true
                                scope.launch {
                                    runCatchingUnlessCancelled {
                                        val now = container.clock.nowEpochMillis()
                                        store.createPrivate(
                                            name, now, owner = author?.id, location = locations.open().location,
                                        ) to store.list()
                                    }.onSuccess { (draft, updated) ->
                                        drafts = updated
                                        draftRefresh++
                                        syncRefresh++
                                        onMessage("已创建私人食单「${draft.displayTitle()}」")
                                    }.onFailure {
                                        onMessage("无法保存草稿，请检查存储空间后重试")
                                    }
                                    busy = false
                                }
                            }
                        },
                        onOpenFullEditor = { edit(null) },
                        onOpenItem = { item ->
                            val draft = item.draft
                            val work = item.work
                            when {
                                draft != null -> edit(draft)
                                work != null -> author?.id?.let { owner -> editPublishedWork(owner, work) }
                            }
                        },
                        onOpenStatus = { item ->
                            val work = item.work ?: return@MyFoodListsScreen
                            val owner = author?.id
                            val targetDraft = item.draft
                                ?: owner?.let { drafts.firstOrNull { d -> d.workId == work.id && d.owner == it } }
                                ?: work.correction(owner.orEmpty())
                            publishingShowStatus = true
                            publishingDraft = targetDraft
                            publishingWork = work
                        },
                        onOpenMerge = { draft, work -> openMerge(draft, work) },
                        onOpenImported = { importedReturn = Section.CREATOR; section = Section.IMPORTED },
                        onOpenPending = { importedReturn = Section.CREATOR; section = Section.IMPORTED },
                        onOpenUpdates = { importedReturn = Section.CREATOR; section = Section.IMPORTED },
                        onOpenBackup = onOpenBackup,
                        onOpenDraftBackup = { showDraftBackupDialog = true },
                        onOpenShares = { importedReturn = Section.CREATOR; section = Section.IMPORTED },
                        onOpenAccount = { showAccountDialog = true },
                        onOpenSync = if (author != null) ({ showSyncDialog = true }) else null,
                        todoBannerText = todoText,
                        onOpenTodo = openTodo,
                        modifier = Modifier.weight(1f),
                    )

                    if (showAccountDialog || login) {
                        AlertDialog(
                            onDismissRequest = { showAccountDialog = false; login = false },
                            title = { Text("作者账号") },
                            text = {
                                Column(Modifier.verticalScroll(rememberScrollState())) {
                                    AuthorAccountSection(container, login) { login = false }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { showAccountDialog = false; login = false }) { Text("完成") }
                            },
                        )
                    }
                    if (showSyncDialog && author != null) {
                        AlertDialog(
                            onDismissRequest = { showSyncDialog = false },
                            title = { Text("同步本机商家改动") },
                            text = {
                                Column(Modifier.verticalScroll(rememberScrollState())) {
                                    PendingRuleSyncSection(
                                        account = container.authorAccount,
                                        syncService = container.campusRuleSyncService,
                                        refreshSignal = syncRefresh,
                                        onDraftsChanged = { draftRefresh++ },
                                        onWorksChanged = { publicationRefresh++ },
                                        onMessage = onMessage,
                                    )
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { showSyncDialog = false }) { Text("关闭") }
                            },
                        )
                    }
                }
            }
        }
    }
}
