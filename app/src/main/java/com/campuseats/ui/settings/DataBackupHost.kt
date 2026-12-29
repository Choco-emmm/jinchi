package com.campuseats.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.BackupMode
import com.campuseats.storage.backup.CREATOR_DRAFT_BACKUP_DEFAULT_FILENAME
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CreatorDraftBackup
import com.campuseats.storage.backup.ExportSummary
import com.campuseats.storage.backup.FullImportMode
import com.campuseats.storage.backup.ImportSummary
import com.campuseats.storage.backup.PendingListImport
import com.campuseats.storage.backup.PendingListImports.Entry
import com.campuseats.storage.backup.ReceivedShare
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackFileError
import com.campuseats.storage.backup.RulePackUpgradeRequired
import com.campuseats.storage.backup.TemplateImportPreview
import com.campuseats.storage.backup.classifyReceivedShare
import com.campuseats.ui.lists.DraftBackupExportWarningDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private class ReceivedDocument(val name: String, val bytes: ByteArray)

private sealed interface PendingImport {
    data object Personal : PendingImport
    data object Template : PendingImport
    data class Full(val mode: FullImportMode) : PendingImport
    data object CreatorDrafts : PendingImport
}

/**
 * 数据备份与食单页面协调器：承载 SAF 文档选择器（`.zip` 与 `.json` 独立启动器）、
 * 格式自动识别、回滚快照刷新与结果提示。
 */
@Composable
fun DataBackupHost(
    container: AppContainer,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    openedRulePackUri: String? = null,
    onRulePackUriConsumed: () -> Unit = {},
    onUpdate: () -> Unit = {},
    autoOpenTemplatePicker: Boolean = false,
) {
    val backupService = remember(container) {
        container.backupService.withListStores(
            com.campuseats.storage.backup.PersonalFoodListStores(
                container.campusListDraftStore, container.savedEntryFavoriteStore, container.workFavoriteStore,
            ),
        )
    }
    val scope = rememberCoroutineScope()
    var pendingRestore by remember { mutableStateOf<ByteArray?>(null) }
    var catalog by remember { mutableStateOf<RulePackCatalog?>(null) }
    var loadingCatalog by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<PendingImport?>(null) }
    var exportSummary by remember { mutableStateOf<ExportSummary?>(null) }
    var lastImportSummary by remember { mutableStateOf<ImportSummary?>(null) }
    var lastBackupEpochMillis by remember { mutableStateOf<Long?>(null) }
    var snapshots by remember { mutableStateOf<List<String>>(emptyList()) }
    var templatePreview by remember { mutableStateOf<TemplateImportPreview?>(null) }
    var selectedTemplateIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmingTemplate by remember { mutableStateOf(false) }
    var upgradeRequired by remember { mutableStateOf<RulePackUpgradeRequired?>(null) }
    var document by remember { mutableStateOf<ReceivedDocument?>(null) }
    var documentJob by remember { mutableStateOf<Job?>(null) }
    val imports = container.pendingListImports
    var retained by remember { mutableStateOf<List<Entry>>(emptyList()) }
    var resuming by remember { mutableStateOf<Entry?>(null) }
    var draftCount by remember { mutableStateOf(0) }
    var showDraftExportWarning by remember { mutableStateOf(false) }
    var draftBackupBusy by remember { mutableStateOf(false) }

    suspend fun refresh() {
        retained = imports.entries().filter { it.info?.catalog == null }
    }

    suspend fun discard(entry: Entry) {
        if (!imports.discard(entry)) onMessage("未能删除待导入文件，请重试")
        refresh()
    }

    LaunchedEffect(Unit) {
        snapshots = backupService.listSnapshots(container.backupFileStore)
        lastBackupEpochMillis = container.preferencesRepository.observePreferences().first().lastBackupEpochMillis
        draftCount = runCatching { container.campusListDraftStore.list().size }.getOrDefault(0)
    }

    fun receiveDocument(uri: String) {
        documentJob?.cancel()
        resuming = null
        document = null
        catalog = null
        templatePreview = null
        selectedTemplateIds = emptySet()
        upgradeRequired = null
        documentJob = scope.launch {
            try {
                val store = checkNotNull(container.backupDocumentStore)
                document = ReceivedDocument(store.documentName(uri), store.readBytes(uri))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onMessage("无法读取规则包，请重新选择文件或请对方重新分享")
            }
        }
    }

    suspend fun previewTemplate(file: ReceivedDocument) {
        try {
            val preview = backupService.previewTemplate(file.bytes)
            templatePreview = preview
            selectedTemplateIds = preview.selectableIds
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: RulePackUpgradeRequired) {
            try {
                if (resuming == null) {
                    imports.retain(PendingListImport(file.name.take(256), error.sender), file.bytes)
                }
                refresh()
                upgradeRequired = error
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                document = file
                onMessage("未能保留原食单，请检查存储空间后重试")
            }
        } catch (error: RulePackFileError) {
            onMessage(error.message.orEmpty())
        } catch (_: Exception) {
            onMessage("无法读取规则包，请重新选择文件或请对方重新分享")
        }
    }

    fun resume(entry: Entry) {
        documentJob?.cancel()
        documentJob = scope.launch {
            try {
                val bytes = imports.read(entry)
                resuming = entry
                previewTemplate(ReceivedDocument(entry.name, bytes))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onMessage("保留的食单已失效，请重试或放弃后重新选择原文件")
            }
        }
    }

    LaunchedEffect(Unit) {
        val auto = openedRulePackUri == null
        refresh()
        if (auto) {
            val ready = imports.readyFile()
            if (ready != null && documentJob == null) resume(ready)
        }
    }

    LaunchedEffect(openedRulePackUri) {
        receiveDocument(openedRulePackUri ?: return@LaunchedEffect)
        onRulePackUriConsumed()
    }

    fun markBackupSucceeded() {
        val now = container.clock.nowEpochMillis()
        lastBackupEpochMillis = now
        scope.launch { runCatching { container.preferencesRepository.recordBackup(now) } }
    }

    val createZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val result = backupService.exportFullArchive()
                val store = container.backupDocumentStore ?: error("文档存储未初始化")
                store.writeBytes(uri.toString(), result.bytes)
                result.summary
            }.onSuccess { summary ->
                exportSummary = summary
                markBackupSucceeded()
                onMessage(exportResultMessage(BackupMode.FULL, summary))
            }.onFailure { onMessage(it.message ?: "导出失败") }
        }
    }

    val createPersonal = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val file = backupService.exportPersonalBackup()
                checkNotNull(container.backupDocumentStore).writeText(uri.toString(), backupService.encode(file))
            }.onSuccess { onMessage("个人食单备份已导出，请妥善保管") }
                .onFailure { onMessage(it.message ?: "导出个人食单失败") }
        }
    }

    val createJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val file = backupService.exportFull()
                val text = backupService.encode(file)
                val store = container.backupDocumentStore ?: error("文档存储未初始化")
                store.writeText(uri.toString(), text)
                ExportSummary.from(file)
            }.onSuccess { summary ->
                exportSummary = summary
                markBackupSucceeded()
                onMessage(exportResultMessage(summary.mode, summary))
            }.onFailure { onMessage(it.message ?: "导出失败") }
        }
    }

    val createDraftBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        draftBackupBusy = true
        scope.launch {
            runCatching {
                val result = CreatorDraftBackup.export(
                    store = container.campusListDraftStore,
                    exportedAtEpochMillis = container.clock.nowEpochMillis(),
                )
                val store = container.backupDocumentStore ?: error("文档存储未初始化")
                store.writeText(uri.toString(), result.json)
                result
            }.onSuccess { result ->
                showDraftExportWarning = false
                draftCount = result.draftCount
                onMessage("已导出创作者草稿备份（共 ${result.draftCount} 份）")
            }.onFailure { onMessage(it.message ?: "导出草稿备份失败") }
            draftBackupBusy = false
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val pending = pendingImport
        pendingImport = null
        if (uri == null || pending == null) return@rememberLauncherForActivityResult
        when (pending) {
            PendingImport.Template -> {
                receiveDocument(uri.toString())
            }
            PendingImport.CreatorDrafts -> {
                draftBackupBusy = true
                scope.launch {
                    runCatching {
                        val store = container.backupDocumentStore ?: error("文档存储未初始化")
                        val text = store.readText(uri.toString())
                        val summary = CreatorDraftBackup.restoreIncremental(
                            store = container.campusListDraftStore,
                            text = text,
                        )
                        val count = container.campusListDraftStore.list().size
                        summary to count
                    }.onSuccess { (summary, count) ->
                        draftCount = count
                        onMessage(CreatorDraftBackup.formatRestoreSummary(summary))
                    }.onFailure { onMessage(it.message ?: "恢复草稿备份失败") }
                    draftBackupBusy = false
                }
            }
            PendingImport.Personal -> {
                scope.launch {
                    runCatching {
                        val bytes = checkNotNull(container.backupDocumentStore).readBytes(uri.toString())
                        backupService.importPersonalBackupIncremental(
                            backupService.decode(bytes.decodeToString(throwOnInvalidSequence = true)),
                        )
                    }.onSuccess {
                        draftCount = container.campusListDraftStore.list().size
                        onMessage("个人食单已增量合并，已保留本机编辑")
                    }.onFailure { onMessage(it.message ?: "合并个人食单失败") }
                }
            }
            is PendingImport.Full -> {
                scope.launch {
                    runCatching {
                        val store = container.backupDocumentStore ?: error("文档存储未初始化")
                        val bytes = store.readBytes(uri.toString())
                        if (pending.mode == FullImportMode.RESTORE) {
                            pendingRestore = bytes
                            return@launch
                        }
                        backupService.importFullArchive(bytes, pending.mode, container.backupFileStore)
                    }.onSuccess { summary ->
                        lastImportSummary = summary
                        snapshots = backupService.listSnapshots(container.backupFileStore)
                        onMessage(importResultMessage(pending, summary))
                    }.onFailure { onMessage(it.message ?: "导入失败") }
                }
            }
        }
    }

    LaunchedEffect(autoOpenTemplatePicker) {
        if (autoOpenTemplatePicker) {
            pendingImport = PendingImport.Template
            openDocumentLauncher.launch(IMPORT_MIME_TYPES)
        }
    }

    document?.let { file ->
        val share = remember(file.bytes) { classifyReceivedShare(file.bytes) }
        when (share) {
            is ReceivedShare.CampusList -> AlertDialog(
                onDismissRequest = { document = null },
                title = { Text("选择文件用途") },
                text = {
                    Column {
                        Text(file.name, maxLines = 2)
                        Text("${file.bytes.size} 字节")
                        Text("先预览商家变化，确认后仅新增商家或补缺。个人备份请从备份入口恢复。")
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        document = null
                        documentJob = scope.launch { previewTemplate(file) }
                    }) { Text("食单增量导入") }
                },
                dismissButton = { TextButton(onClick = { document = null }) { Text("取消") } },
            )
            ReceivedShare.PersonalBackup -> AlertDialog(
                onDismissRequest = { document = null },
                title = { Text("这是个人全量备份") },
                text = {
                    Column {
                        Text(file.name, maxLines = 2)
                        Text("个人备份包含商家、记录、联系方式与偏好，不能作为食单导入。请从备份入口选择增量合并或清空恢复。")
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        document = null
                        pendingImport = PendingImport.Full(FullImportMode.RESTORE)
                        openDocumentLauncher.launch(IMPORT_MIME_TYPES)
                    }) { Text("前往备份恢复") }
                },
                dismissButton = { TextButton(onClick = { document = null }) { Text("取消") } },
            )
            is ReceivedShare.Invalid -> AlertDialog(
                onDismissRequest = { document = null },
                title = { Text("无法识别这份文件") },
                text = { Column { Text(share.message) } },
                confirmButton = { TextButton(onClick = { document = null }) { Text("知道了") } },
                dismissButton = { TextButton(onClick = { document = null }) { Text("取消") } },
            )
        }
    }

    upgradeRequired?.let { error ->
        RulePackUpgradeDialog(
            error,
            onUpdate = {
                upgradeRequired = null
                onUpdate()
            },
            onDismiss = { upgradeRequired = null },
        )
    }

    catalog?.let {
        RulePackExportHost(it, container, onCancel = { catalog = null }, onMessage = onMessage)
        return
    }

    templatePreview?.let { preview ->
        RulePackImportPreviewScreen(
            preview = preview,
            selectedIds = selectedTemplateIds,
            onToggle = { id -> selectedTemplateIds = if (id in selectedTemplateIds) selectedTemplateIds - id else selectedTemplateIds + id },
            onCancel = {
                templatePreview = null
                selectedTemplateIds = emptySet()
                resuming = null
            },
            confirming = confirmingTemplate,
            onDecide = { id, choice ->
                if (!confirmingTemplate) {
                    confirmingTemplate = true
                    scope.launch {
                        try {
                            runCatching {
                                backupService.reviewTemplate(preview, selectedTemplateIds, preview.decisions + (id to choice))
                            }.onSuccess { if (templatePreview === preview) templatePreview = it }
                                .onFailure { onMessage(it.message ?: "核对失败，请重试") }
                        } finally {
                            confirmingTemplate = false
                        }
                    }
                }
            },
            onConfirm = {
                if (!confirmingTemplate) {
                    confirmingTemplate = true
                    val selection = selectedTemplateIds
                    val retainedFile = resuming
                    scope.launch {
                        try {
                            runCatching {
                                val reviewed = if (preview.reviewedIds != null) preview else {
                                    backupService.reviewTemplate(preview, selection)
                                }
                                if (reviewed.needsDecision || reviewed.merchants != preview.merchants) {
                                    if (templatePreview === preview) templatePreview = reviewed
                                    return@launch
                                }
                                backupService.confirmTemplate(reviewed, selection)
                            }
                                .onSuccess { summary ->
                                    retainedFile?.let { discard(it) }
                                    lastImportSummary = summary
                                    if (templatePreview === preview) templatePreview = null
                                    onMessage(summary.listImportResult())
                                }
                                .onFailure { onMessage(it.message ?: "导入失败，请重试") }
                        } finally {
                            confirmingTemplate = false
                        }
                    }
                }
            },
        )
        return
    }

    if (showDraftExportWarning) {
        DraftBackupExportWarningDialog(
            draftCount = draftCount,
            busy = draftBackupBusy,
            onConfirmExport = {
                runCatching {
                    createDraftBackupLauncher.launch(CREATOR_DRAFT_BACKUP_DEFAULT_FILENAME)
                }.onFailure {
                    onMessage("无法打开文件选择器，请重试")
                }
            },
            onDismiss = { showDraftExportWarning = false },
        )
    }

    pendingRestore?.let { bytes ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("确认清空恢复？") },
            text = {
                Text("将替换商家、地点、查价、订单、用餐、囤货、追更及备份中的偏好。含食单的备份还会替换私人食单、修订草稿、收藏和口味。先校验文件并保存回滚快照，失败时自动回滚。")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    scope.launch {
                        runCatching {
                            backupService.importFullArchive(bytes, FullImportMode.RESTORE, container.backupFileStore)
                        }.onSuccess { summary ->
                            lastImportSummary = summary
                            snapshots = backupService.listSnapshots(container.backupFileStore)
                            draftCount = container.campusListDraftStore.list().size
                            onMessage(importResultMessage(PendingImport.Full(FullImportMode.RESTORE), summary))
                        }.onFailure { onMessage(it.message ?: "清空恢复失败") }
                    }
                }) { Text("确认清空恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("取消") } },
        )
    }

    DataBackupScreen(
        onBack = onBack,
        pendingLists = {
            if (retained.isNotEmpty()) {
                val update by container.appUpdateService.state.collectAsState()
                retained.forEach { entry ->
                    val sender = entry.info?.sender
                    if (sender != null) {
                        Text("待导入食单 · 需要今吃 v${sender.name} 或以上版本")
                        if (update.latest != null && update.latest!!.versionCode < sender.code) {
                            Text("当前更新源还没有兼容版本，请稍后重试。")
                        }
                    }
                    TextButton(onClick = { resume(entry) }) { Text("继续导入 ${entry.name}") }
                    TextButton(onClick = {
                        documentJob?.cancel()
                        scope.launch { discard(entry) }
                    }) { Text("放弃导入") }
                }
            }
        },
        onExportTemplate = {
            if (!loadingCatalog) {
                loadingCatalog = true
                scope.launch {
                    runCatching { backupService.rulePackCatalog() }
                        .onSuccess { catalog = it }
                        .onFailure { onMessage("无法读取商家，请重试") }
                    loadingCatalog = false
                }
            }
        },
        onImportTemplate = {
            pendingImport = PendingImport.Template
            openDocumentLauncher.launch(IMPORT_MIME_TYPES)
        },
        onExportPersonal = { createPersonal.launch("jinchi-personal-lists.json") },
        onImportPersonal = {
            pendingImport = PendingImport.Personal
            openDocumentLauncher.launch(IMPORT_MIME_TYPES)
        },
        onExportFull = {
            createZipLauncher.launch("campus-eats-backup.zip")
        },
        onExportFullJson = {
            createJsonLauncher.launch("campus-eats-backup.json")
        },
        lastBackupEpochMillis = lastBackupEpochMillis,
        onImportFull = { mode ->
            pendingImport = PendingImport.Full(mode)
            openDocumentLauncher.launch(IMPORT_MIME_TYPES)
        },
        exportSummary = exportSummary,
        snapshots = snapshots,
        lastImportSummary = lastImportSummary,
        onRollback = { name ->
            scope.launch {
                runCatching {
                    backupService.restoreSnapshot(name, container.backupFileStore)
                }.onSuccess { summary ->
                    lastImportSummary = summary
                    snapshots = backupService.listSnapshots(container.backupFileStore)
                    onMessage("已回滚到快照：$name；退路快照：${summary.snapshotName ?: "未知"}")
                }.onFailure { onMessage(it.message ?: "回滚失败") }
            }
        },
        onClearAllData = { clearAiConfig ->
            scope.launch {
                runCatching {
                    val snapshotName = backupService.clearAllData(container.backupFileStore)
                    imports.entries().forEach { check(imports.discard(it)) }
                    refresh()
                    container.preferencesRepository.clearUserData(clearAiConfig = clearAiConfig)
                    if (clearAiConfig) {
                        container.l2SecretStore.clear()
                    }
                    snapshotName
                }.onSuccess { snapshotName ->
                    exportSummary = null
                    lastImportSummary = null
                    snapshots = backupService.listSnapshots(container.backupFileStore)
                    onMessage("已清空全部本地数据，可随时回滚快照：$snapshotName")
                }.onFailure { onMessage(it.message ?: "清空数据失败") }
            }
        },
        draftCount = draftCount,
        onExportDraftBackup = {
            if (draftCount <= 0) {
                onMessage("当前本机暂无可导出的食单草稿")
            } else {
                showDraftExportWarning = true
            }
        },
        onRestoreDraftBackup = {
            pendingImport = PendingImport.CreatorDrafts
            openDocumentLauncher.launch(IMPORT_MIME_TYPES)
        },
    )
}

internal fun ImportSummary.listImportResult() =
    "食单已导入，新增商家 $merchantsAdded、补充 $merchantsFilled、跳过 $skipped"

@Composable
internal fun RulePackUpgradeDialog(
    error: RulePackUpgradeRequired,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入食单需要升级") },
        text = {
            Column {
                Text(error.message.orEmpty())
                Text("原食单已保存在本机。升级后会重新预览，未完成升级也可在「数据备份与食单」中重试或放弃。")
            }
        },
        confirmButton = { TextButton(onClick = onUpdate) { Text("前往更新") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("暂不更新") } },
    )
}

@Composable
internal fun RulePackExportHost(
    catalog: RulePackCatalog,
    container: AppContainer,
    onCancel: () -> Unit,
    onMessage: (String) -> Unit,
    draft: CampusListDraft? = null,
    savingDraft: Boolean = false,
    onSaveDraft: ((CampusListDraft) -> Unit)? = null,
    initialSelectedIds: Set<String> = emptySet(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = container.backupDocumentStore
    val menuItems by container.menuItemRepository.observeAllMenuItems().collectAsState(initial = emptyList())
    val places by container.placeRepository.observePlaces().collectAsState(initial = emptyList())
    var pending by remember { mutableStateOf<RulePack?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val pack = pending
        if (uri == null || pack == null) {
            pending = null
        } else {
            scope.launch {
                runCatching { checkNotNull(store).writeRulePack(uri.toString(), pack) }
                    .onSuccess { onMessage("已保存规则包，共 ${pack.merchants.size} 家商家") }
                    .onFailure { onMessage("保存失败，请换一个文件夹重试") }
                pending = null
            }
        }
    }
    RulePackExportScreen(
        catalog = catalog,
        onCancel = onCancel,
        busy = pending != null || savingDraft,
        draft = draft,
        onSaveDraft = onSaveDraft,
        initialSelectedIds = initialSelectedIds,
        menuItems = menuItems,
        places = places,
        onSave = { pack ->
            pending = pack
            runCatching { save.launch("jinchi-rules.json") }.onFailure {
                pending = null
                onMessage("无法打开文件选择器，请使用系统分享")
            }
        },
        onShare = { pack ->
            pending = pack
            scope.launch {
                runCatching {
                    val intent = checkNotNull(store).rulePackShareIntent(pack)
                    ensureActive()
                    context.startActivity(Intent.createChooser(intent, "分享食单规则包"))
                }.onFailure { onMessage("无法分享，请先保存 JSON 文件") }
                pending = null
            }
        },
    )
}

private val IMPORT_MIME_TYPES = arrayOf(
    "application/zip",
    "application/octet-stream",
    "application/json",
    "text/plain",
    "*/*",
)

private fun exportResultMessage(kind: BackupMode, summary: ExportSummary): String {
    val base = if (kind == BackupMode.TEMPLATE) "食单模板已导出" else "个人全量备份已导出"
    val imageSuffix = if (kind == BackupMode.FULL) "、含 ${summary.images} 张回看图" else ""
    return "$base：商家 ${summary.merchants}、渠道 ${summary.channels}、分组 ${summary.groups}、" +
        "记录 ${summary.meals}、计划 ${summary.plans}、活动 ${summary.activities}、订单 ${summary.orders}、" +
        "取餐点 ${summary.pickupPoints}、来源 ${summary.watchSources}$imageSuffix"
}

private fun importResultMessage(pending: PendingImport, summary: ImportSummary): String = when (pending) {
    PendingImport.Template -> "规则包已合并：新增商家 ${summary.merchantsAdded}、入口 ${summary.channelsAdded}、" +
        "分组 ${summary.groupsAdded}；跳过 ${summary.skipped} 条"
    is PendingImport.Full -> if (pending.mode == FullImportMode.RESTORE) {
        "已清空恢复，回滚快照：${summary.snapshotName ?: "未知"}"
    } else {
        "已增量合并：商家 +${summary.merchantsAdded}，记录 +${summary.mealsAdded}，" +
            "计划 +${summary.plansAdded}，活动 +${summary.activitiesAdded}；" +
            "跳过 ${summary.skipped} 条，冲突 ${summary.conflicts} 条"
    }
    PendingImport.Personal -> "个人食单已增量合并"
    PendingImport.CreatorDrafts -> "创作者草稿已恢复"
}
