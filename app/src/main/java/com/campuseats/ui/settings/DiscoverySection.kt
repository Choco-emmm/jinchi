package com.campuseats.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.campuseats.ui.theme.PosterPalette
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.foodart.FoodArtInput
import com.campuseats.storage.UserPreferences
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.lists.FoodListCoverCard
import com.campuseats.ui.lists.FoodListCoverTheme
import com.campuseats.ui.lists.rememberCoverDrawables
import com.campuseats.ui.lists.resolveCoverThemeCode
import com.campuseats.storage.backup.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val STALE = "原版次已失效或下架，请刷新目录后重新选择。"

/**
 * 目录加载三态：[Loading] 请求进行中；[Loaded] 请求成功（works 可能为空，空目录走空态，
 * 不能把空列表推断成网络失败）；[Failed] 请求失败或超时，才显示连接失败与重试。
 */
internal enum class CatalogStatus { Loading, Loaded, Failed }

/** 食单更新核对状态：本地先展示，再异步联网核对；失败保留本机结果。 */
private enum class FollowCheckStatus { Idle, Loading, Checked, Reused, Failed, Skipped }

/** 待处理分享的预览状态：在线目录交付与保留的本地规则包文件共用差异预览与确认入口。 */
private sealed interface PendingReview {
    val preview: TemplateImportPreview

    /** 在线目录交付：确认后需按已预览的作品版次与商家范围单独换取联系方式。 */
    data class Catalog(
        val delivery: CatalogDelivery,
        override val preview: TemplateImportPreview,
        val contactsDelivery: CatalogDelivery? = null,
        val followScope: FollowScope = FollowScope(),
    ) : PendingReview

    class Private(val code: String, val source: PrivatePreview, override val preview: TemplateImportPreview,
                  val checked: Boolean = false) : PendingReview

    data class Template(val entry: PendingListImports.Entry, override val preview: TemplateImportPreview) : PendingReview
}

@Composable
internal fun DiscoverLists(
    container: AppContainer,
    onUpdate: () -> Unit,
    onMessage: (String) -> Unit,
    onOpenDraft: (CampusListDraft) -> Unit = {},
    onEditWork: (String, AuthorWork) -> Unit = { _, _ -> },
    onImported: () -> Unit,
    onImportSuccess: (CatalogImportSuccessState) -> Unit = { onImported() },
    pendingResume: PendingListImports.Entry? = null,
    onResumeConsumed: () -> Unit = {},
    receiveFromInbox: Boolean = false,
    onOpenMyLists: () -> Unit = {},
    savedToOpen: String? = null,
    onSavedConsumed: () -> Unit = {},
    readerScroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
    detailModifier: Modifier = Modifier,
    onCreateList: () -> Unit = {},
    onLocateFeedback: (suspend (String, FeedbackItem) -> Boolean)? = null,
    onReportWork: suspend (String, WorkReportReason, String) -> Unit = { id, reason, note ->
        container.campusListService.submitWorkReport(id, reason, note, container.privateShopStore.reportInstallation())
    },
) {
    val locations = container.preferencesRepository.browseLocations
    val browsing by locations.location.collectAsState(initial = SavedHomeLocation.Unset)
    val prefs by container.preferencesRepository.observePreferences().collectAsState(initial = UserPreferences())
    val author by container.authorAccount.author.collectAsState()
    var myWorks by remember { mutableStateOf(emptyList<AuthorWork>()) }
    var myWorksOwner by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(author?.id) {
        val active = author
        if (active == null) {
            myWorks = emptyList()
            myWorksOwner = null
        } else {
            try {
                myWorks = container.authorAccount.works(active.id)
                myWorksOwner = active.id
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                myWorks = emptyList()
                myWorksOwner = active.id
            }
        }
    }
    var works by remember { mutableStateOf(emptyList<CatalogWork>()) }
    var catalogStatus by remember { mutableStateOf(CatalogStatus.Loading) }
    val favorites = container.workFavoriteStore
    var savedWorks by remember(favorites) { mutableStateOf(emptyList<SavedPublicWork>()) }
    var current by remember { mutableStateOf<CatalogWork?>(null) }
    var profile by remember { mutableStateOf<CatalogWork?>(null) }
    var fromProfile by remember { mutableStateOf(false) }
    var readerTarget by remember { mutableStateOf<String?>(null) }
    var listPosition by remember { mutableStateOf(0) }
    var mode by remember { mutableStateOf(DiscoveryMode.LISTS) }
    var topic by remember { mutableStateOf<String?>(null) }
    var opinionEntryCode by remember { mutableStateOf<String?>(null) }
    var opinions by remember { mutableStateOf<Pair<OpinionPreview, List<CurrentOpinion>>?>(null) }
    var activityShare by remember { mutableStateOf<Pair<String, ActivityPreview>?>(null) }
    var food by remember { mutableStateOf<Pair<String, com.campuseats.campus.FoodPreview>?>(null) }
    var batch by remember { mutableStateOf<PendingReview.Private?>(null) }
    var shared by remember { mutableStateOf<PublicShop?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var pending by remember { mutableStateOf(emptyList<PendingListImports.Entry>()) }
    var active by remember { mutableStateOf<PendingListImports.Entry?>(null) }
    var upgrade by remember { mutableStateOf<RulePackUpgradeRequired?>(null) }
    var review by remember { mutableStateOf<PendingReview?>(null) }
    var followUpdates by remember { mutableStateOf(true) }
    var follows by remember { mutableStateOf(emptyList<FollowedList>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var bulkMode by remember { mutableStateOf(false) }
    var bulkWorks by remember { mutableStateOf(emptySet<String>()) }
    var multiSource by remember { mutableStateOf<List<CatalogWork>?>(null) }
    val scope = rememberCoroutineScope()
    val imports = container.pendingListImports

    suspend fun reloadPending() {
        // 在线版次、保留的本地文件与无法解析的失效项都在「我的食单」承接；失效项可单独清理。
        pending = imports.entries()
    }

    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = when {
                    e is CampusServiceError && e.status == 410 -> shareFailure(e)
                    e is CampusServiceError && e.status == 404 -> STALE
                    e is CampusServiceError && e.reason.startsWith("confirmation_") ->
                        "导入确认已失效，请重新预览后再确认导入。"
                    e is RulePackFileError -> e.message
                    else -> "无法完成操作，请检查网络或存储空间后重试。可先返回，稍后从商家页继续。"
                }
                if (review != null) {
                    review = null
                    active = null
                }
            } finally {
                busy = false
            }
        }
    }

    fun followDish(rec: CatalogRecommendation, source: CatalogWork? = null) {
        runAction {
            val work = source ?: works.firstOrNull { it.id == rec.workId } ?: return@runAction
            val dishName = rec.dish?.name ?: return@runAction
            val existing = container.campusFollowStore.get(rec.workId)
            if (existing != null) {
                if (existing.scope.covers(rec.entryId, dishName)) {
                    onMessage("当前关注范围已包含这道菜")
                    return@runAction
                }
                val dishes = existing.scope.dishes + FollowedDish(rec.entryId, dishName)
                val updated = existing.scope.copy(
                    dishes = dishes,
                    dishBaselines = existing.scope.dishBaselines + (rec.entryId to checkNotNull(rec.dish)),
                )
                container.campusFollowStore.update(rec.workId, scope = updated)
            } else {
                val delivery = container.campusListService.select(work, listOf(rec.entryId))
                container.campusFollowStore.follow(
                    work, delivery, container.clock.nowEpochMillis(),
                    FollowMode.FOLLOW_ONLY,
                    FollowScope(
                        kind = FollowScopeKind.SELECTED_DISHES,
                        dishes = listOf(FollowedDish(rec.entryId, dishName)),
                    ),
                )
            }
            follows = container.campusFollowStore.list()
            onMessage("已关注单品《$dishName》")
        }
    }

    fun refreshCatalog() {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                savedWorks = favorites.list()
                reloadPending()
                follows = container.campusFollowStore.list()
                works = container.campusListService.catalog()
                follows = follows.mapNotNull { followed ->
                    works.firstOrNull { it.id == followed.workId }?.let { work ->
                        runCatching { container.campusFollowStore.refreshMetadata(work) }.getOrNull()
                    } ?: followed
                }
                catalogStatus = CatalogStatus.Loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                catalogStatus = CatalogStatus.Failed
                error = when {
                    e is CampusServiceError && e.status == 404 -> STALE
                    e is CampusServiceError && e.reason.startsWith("confirmation_") ->
                        "导入确认已失效，请重新预览后再确认导入。"
                    e is RulePackFileError -> e.message
                    else -> "无法完成操作，请检查网络或存储空间后重试。可先返回，稍后从商家页继续。"
                }
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(container) { refreshCatalog() }

    suspend fun previewCatalog(delivery: CatalogDelivery, entry: PendingListImports.Entry? = null, followScope: FollowScope = FollowScope()) {
        try {
            followUpdates = prefs.catalogDefaultFollowOnImport
            val scope = if (entry?.info?.catalog?.followSelectedOnly == true) {
                FollowScope(kind = FollowScopeKind.SELECTED_ENTRIES, entryIds = delivery.entryIds)
            } else followScope
            review = PendingReview.Catalog(delivery, container.previewCatalog(delivery), followScope = scope)
            active = entry
        } catch (e: RulePackUpgradeRequired) {
            if (entry == null) {
                val revision = CatalogRevision(
                    delivery.id, delivery.contentVersion, delivery.entryIds,
                    followSelectedOnly = followScope.kind == FollowScopeKind.SELECTED_ENTRIES,
                )
                imports.retain(
                    PendingListImport(delivery.content.name, e.sender, revision, reason = PENDING_REASON_UPGRADE),
                )
                reloadPending()
            }
            upgrade = e
        }
    }

    /** 续接保留的本地规则包文件：重新读取并校验兼容性，进入差异预览，不自动提交。 */
    suspend fun resumeTemplate(entry: PendingListImports.Entry) {
        try {
            val bytes = imports.read(entry)
            val initial = container.backupService.previewTemplate(bytes)
            val selected = container.backupService.reviewTemplate(initial, initial.selectableIds)
            review = PendingReview.Template(entry, selected)
            active = entry
        } catch (e: RulePackUpgradeRequired) {
            upgrade = e
        }
    }

    /** 离线或瞬时服务错误：保留所选在线版次与商家范围，稍后重新校验；格式类错误不保留。 */
    suspend fun retainOfflineRevision(work: CatalogWork) {
        runCatching {
            imports.retain(
                PendingListImport(
                    work.name, work.senderAppVersion,
                    CatalogRevision(work.id, work.contentVersion, selected.toList()),
                    reason = PENDING_REASON_OFFLINE,
                ),
            )
        }
    }

    // 从「我的食单」待处理分组续接：进入既有差异预览，不自动提交。
    LaunchedEffect(pendingResume) {
        val target = pendingResume ?: return@LaunchedEffect
        scope.launch {
            try {
                if (target.info?.isOnlineRevision == true) {
                    previewCatalog(container.campusListService.resumeCatalog(imports, target), target)
                } else {
                    resumeTemplate(target)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 续接失败保留本机待处理条目，下次从手动入口重新校验。
                onMessage("无法继续导入，已保留待处理条目，请检查网络或升级后重试")
            }
        }
        onResumeConsumed()
    }

    upgrade?.let {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { upgrade = null },
            title = { Text("导入食单需要升级") },
            text = { Text("${it.message}已在本机保留所选版次和商家，升级后可从发现页继续。") },
            confirmButton = { TextButton(onClick = { upgrade = null; onUpdate() }) { Text("前往更新") } },
            dismissButton = { TextButton(onClick = { upgrade = null }) { Text("暂不更新") } },
        )
    }
    review?.let { current ->
        val diff = current.preview
        val ids = checkNotNull(diff.reviewedIds)
        Dialog(onDismissRequest = { if (!busy) { review = null; active = null } }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            RulePackImportPreviewScreen(
                preview = diff, selectedIds = ids, onToggle = {}, confirming = busy,
                contactsChecked = (current is PendingReview.Catalog && current.contactsDelivery != null) ||
                    (current is PendingReview.Private && current.checked),
                reportAction = {
                    if (current is PendingReview.Private) ReportShare(container, current.code, onMessage)
                },
                privateNotice = (current as? PendingReview.Private)?.source?.let {
                    val until = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.expires * 1000))
                    "私人分享 · 有效至 $until。" + if (it.items.any { item -> item.hasContacts && item.index.toString() in ids }) "确认后获取允许分享的联系方式。" else "不含联系方式。"
                },
                onCancel = { review = null; active = null },
                followUpdates = followUpdates,
                onFollowUpdatesChange = if (current is PendingReview.Private) null else { value -> followUpdates = value },
                onDecide = { id, decision ->
                    runAction {
                        val latest = review ?: return@runAction
                        val updated = container.backupService.reviewTemplate(
                            diff, ids, diff.decisions + (id to decision),
                        )
                        review = when (latest) {
                            is PendingReview.Catalog -> latest.copy(preview = updated)
                            is PendingReview.Private -> PendingReview.Private(latest.code, latest.source, updated, latest.checked)
                            is PendingReview.Template -> latest.copy(preview = updated)
                        }
                    }
                },
                onConfirm = {
                    runAction {
                        val latest = review ?: return@runAction
                        when (latest) {
                            is PendingReview.Private -> {
                                var receipts = emptyMap<String, List<String>>()
                                var receipt = ""
                                val contacts = container.campusListService.deliverPrivate(
                                    latest.code, latest.source, ids, receipt = { receipt = it }, checks = { receipts = it },
                                )
                                val checked = container.backupService.reviewTemplate(
                                    latest.preview, ids, latest.preview.decisions, contacts,
                                )
                                review = PendingReview.Private(latest.code, latest.source, checked, true)
                                if (checked.needsDecision) return@runAction
                                val summary = container.commitPrivateShare(latest.source, checked, ids)
                                if (summary.wroteMerchant) container.recordShareWrite(receipt)
                                try { container.contactChecks.save(receipts, summary.localMerchantIds) }
                                catch (_: java.io.IOException) { onMessage("已导入，但无法保存联系方式核对凭据。") }
                                review = null
                                val privateSuccess = buildCatalogImportSuccessState(
                                    listName = "私人分享",
                                    subtitle = "${latest.source.items.size} 家店",
                                    preview = checked,
                                    summary = summary,
                                    selectedIds = ids,
                                )
                                if (privateSuccess.newlyAddedCount > 0) {
                                    onImportSuccess(privateSuccess)
                                } else {
                                    onMessage(zeroNewImportMessage(privateSuccess))
                                }
                            }
                            is PendingReview.Template -> {
                                val summary = container.backupService.confirmTemplate(
                                    latest.preview, checkNotNull(latest.preview.reviewedIds),
                                )
                                imports.discard(latest.entry)
                                active = null
                                reloadPending()
                                review = null
                                val templateSuccess = buildCatalogImportSuccessState(
                                    listName = latest.entry.name,
                                    subtitle = "",
                                    preview = latest.preview,
                                    summary = summary,
                                    selectedIds = checkNotNull(latest.preview.reviewedIds),
                                )
                                if (templateSuccess.newlyAddedCount > 0) {
                                    onImportSuccess(templateSuccess)
                                } else {
                                    onMessage(zeroNewImportMessage(templateSuccess))
                                }
                            }
                            is PendingReview.Catalog -> {
                                var delivered = latest.contactsDelivery
                                var checked = latest.preview
                                if (delivered == null || latest.delivery.shareCode != null) {
                                    // 联系方式只在用户确认导入后按已预览的作品版次与商家范围单独获取。
                                    delivered = container.campusListService.deliverContacts(latest.delivery)
                                    checked = container.recheckCatalogDelivery(checked, delivered)
                                    review = latest.copy(preview = checked, contactsDelivery = delivered)
                                    if (checked.needsDecision) {
                                        // 联系方式命中多个本机候选商家：等待用户于本对话框选择合并或保留独立商家。
                                        return@runAction
                                    }
                                }
                                val result = container.commitCatalog(delivered, checked)
                                val outcome = buildCatalogImportOutcome(checked, result.summary)
                                if (result.rows.isNotEmpty()) {
                                    try {
                                        if (latest.delivery.shareCode != null) {
                                            if (result.summary.wroteMerchant) container.recordShareWrite(delivered.importReceipt)
                                        } else if (result.summary.wroteMerchant) {
                                            container.campusListService.recordCatalogImport(delivered.id, container.catalogDeviceId)
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        // 统计失败不影响本机已完成的导入；只影响官网与作者看到的导入次数。
                                    }
                                    // 真实新增计数回写到未完成的引导草稿；无草稿（已完成或已放弃）时不重复计数。
                                    container.preferencesRepository.recordCatalogImportOutcome(
                                        outcome.merchantCount,
                                        outcome.ruleCount,
                                        outcome.contactableMerchants,
                                    )
                                }
                                if (followUpdates && result.rows.isNotEmpty()) {
                                    // 单店分享只追更所选店铺；不勾选则仅导入、不产生更新提示。
                                    // 关注记录独立于导入事务，落盘失败不回滚已导入资料，也不阻塞结果提示。
                                    runCatching {
                                        val store = container.campusFollowStore
                                        val previous = store.get(delivered.id)
                                        if (previous != null && latest.followScope.kind == FollowScopeKind.SELECTED_ENTRIES) {
                                            store.update(delivered.id, FollowMode.FOLLOW_AND_IMPORT,
                                                previous.scope.includingShops(latest.followScope))
                                        } else {
                                            store.followFromDelivery(null, delivered, container.clock.nowEpochMillis(),
                                                FollowMode.FOLLOW_AND_IMPORT, latest.followScope)
                                        }
                                        follows = store.list()
                                    }
                                }
                                active?.let { imports.discard(it) }
                                active = null
                                reloadPending()
                                review = null
                                if (result.rows.isEmpty()) {
                                    onMessage("已跳过全部商家")
                                } else {
                                    val catalogSuccess = buildCatalogImportSuccessState(
                                        listName = delivered.content.name,
                                        subtitle = listOfNotNull(
                                            delivered.content.school.trim().takeIf { it.isNotEmpty() },
                                            delivered.content.campus.trim().takeIf { it.isNotEmpty() },
                                        ).joinToString(" · "),
                                        preview = checked,
                                        summary = result.summary,
                                        selectedIds = checkNotNull(checked.reviewedIds),
                                    )
                                    if (catalogSuccess.newlyAddedCount > 0) {
                                        onImportSuccess(catalogSuccess)
                                    } else {
                                        onMessage(zeroNewImportMessage(catalogSuccess))
                                        onImported()
                                    }
                                }
                            }
                        }
                    }
                },
            )
        }
    }

    multiSource?.let { chosen ->
        MultiSourceImportDialog(
            container = container,
            works = chosen,
            onCancel = { multiSource = null; bulkMode = false },
            onMessage = onMessage,
            onImported = { onImported() },
            onImportSuccess = onImportSuccess,
        )
    }

    if (catalogStatus != CatalogStatus.Failed) {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    if (current == null && pending.isNotEmpty()) {
        Text("待处理的食单分享", style = MaterialTheme.typography.titleMedium)
        pending.forEach { entry ->
            PendingImportRow(
                entry = entry,
                store = imports,
                busy = busy,
                resumeLabel = { row ->
                    if (row.info!!.isOnlineRevision) {
                        "继续导入 ${row.name} · 第${checkNotNull(row.info!!.catalog).contentVersion}版"
                    } else {
                        "继续导入 ${row.name}"
                    }
                },
                onResume = {
                    runAction {
                        if (entry.info?.isOnlineRevision == true) {
                            previewCatalog(container.campusListService.resumeCatalog(imports, entry), entry)
                        } else {
                            resumeTemplate(entry)
                        }
                    }
                },
                onDiscard = { runAction { imports.discard(entry); reloadPending() } },
            )
        }
    }

    opinions?.let { (preview, sources) ->
        opinionEntryCode?.let { ReportShare(container, it, onMessage) }
        androidx.activity.compose.BackHandler(enabled = !busy) { opinions = null }
        Text(preview.name, style = MaterialTheme.typography.headlineSmall)
        Text("${preview.school} · ${preview.campus} · ${sources.map { it.recommendation.author }.distinct().size} 位同学推荐")
        sources.forEachIndexed { index, item ->
            val rec = item.recommendation
            val work = item.work
            val entry = work.merchants.single { it.id == rec.entryId }
            val original = PublicShop(work, listOf(entry), code = opinionEntryCode)
            val prior = follows.firstOrNull { it.workId == work.id }
            val rules = FollowScope(FollowScopeKind.SELECTED_ENTRIES, listOf(entry.id))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    if (preview.focused && index == 0) Text("分享者指定的作者", color = MaterialTheme.colorScheme.primary)
                    else if (item.original) Text("分享时已有的推荐", style = MaterialTheme.typography.labelMedium)
                    Text(entry.name, style = MaterialTheme.typography.titleMedium)
                    RecommendationLine(rec, dishLine = preview.dish)
                    if (preview.dish && rec.dish != null && prior?.scope?.covers(entry.id, rec.dish.name) != true) {
                        TextButton(enabled = !busy, onClick = { followDish(rec, work) }) { Text("关注这道菜") }
                    }
                    if (prior?.scope?.covers(entry.id, null) != true) {
                        TextButton(enabled = !busy, onClick = {
                            runAction {
                                val delivered = container.campusListService.select(work, listOf(entry.id), opinionEntryCode)
                                val store = container.campusFollowStore
                                val saved = store.get(work.id)
                                if (saved == null) store.follow(work, delivered, container.clock.nowEpochMillis(),
                                    FollowMode.FOLLOW_ONLY, rules)
                                else store.update(work.id, scope = saved.scope.includingShops(rules))
                                follows = store.list()
                                onMessage("已关注这家店的规则")
                            }
                        }) { Text("关注商家规则") }
                    }
                    TextButton(enabled = !busy, onClick = { opinions = null; shared = original }) { Text("查看来源和导入选项") }
                }
            }
        }
        TextButton(enabled = !busy, onClick = { opinions = null }) { Text("返回目录") }
        return
    }
    activityShare?.let { (code, preview) ->
        ReportShare(container, code, onMessage)
        ActivityPreviewPanel(container, code, preview, { activityShare = null }, onMessage)
        return
    }
    food?.let { (code, preview) ->
        ReportShare(container, code, onMessage)
        FoodPreviewPanel(container, code, preview, { food = null }, onMessage)
        return
    }
    batch?.let { incoming ->
        androidx.activity.compose.BackHandler(enabled = !busy) { batch = null }
        ReportShare(container, incoming.code, onMessage)
        val safe = incoming.preview.merchants.filter {
            it.status == com.campuseats.storage.backup.TemplateDiffStatus.ADD
        }.map { it.sourceId }.toSet()
        var picks by remember(incoming) { mutableStateOf(safe) }
        Text("私人分享 · ${incoming.source.items.size} 家店", style = MaterialTheme.typography.titleLarge)
        Text("默认只选可以直接新增的商家。核对差异后再确认导入。")
        Row {
            TextButton(onClick = { picks = incoming.preview.merchants.map { it.sourceId }.toSet() }) { Text("全选") }
            TextButton(onClick = { picks = safe }) { Text("只选未导入") }
        }
        incoming.source.items.forEach { entry ->
            val id = entry.index.toString()
            val checked = id in picks
            Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                picks = if (checked) picks - id else picks + id
            }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked, null)
                Column {
                    Text(entry.merchant.name)
                    val ref = entry.origin
                    Text(if (ref == null) "个人配置" else "${ref.author} · ${ref.name} · 第 ${ref.version} 版",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Button(enabled = picks.isNotEmpty() && !busy, onClick = {
            val chosen = picks
            runAction {
                val checked = container.backupService.reviewTemplate(incoming.preview, chosen)
                review = PendingReview.Private(incoming.code, incoming.source, checked)
                batch = null
            }
        }) { Text("预览所选 ${picks.size} 家的差异") }
        TextButton(enabled = !busy, onClick = { batch = null }) { Text("取消") }
        return
    }

    shared?.let { shop ->
        shop.code?.let { ReportShare(container, it, onMessage) }
        androidx.activity.compose.BackHandler(enabled = review == null) { if (!busy) shared = null }
        val single = !shop.whole && shop.entries.size == 1
        val imported by remember(container) { container.database.catalogImportDao().observe() }.collectAsState(emptyList())
        val known = imported.filter { it.workId == shop.work.id }.map { it.entryId }.toSet()
        var picked by remember(shop) { mutableStateOf<Set<String>?>(null) }
        val chosen = picked ?: if (single) shop.ids.toSet() else shop.ids.toSet() - known
        val scope = if (shop.whole && chosen.size == shop.entries.size) FollowScope()
            else FollowScope(FollowScopeKind.SELECTED_ENTRIES, chosen.toList())
        Text(if (single) shop.entries.single().name else "分享了 ${shop.entries.size} 家店",
            style = MaterialTheme.typography.headlineSmall)
        Text("${shop.work.school} · ${shop.work.campus}")
        Text("${shop.work.author} · ${shop.work.name} · 第 ${shop.work.contentVersion} 版")
        Text("确认导入后才可获取可用的联系方式。")
        if (!single) {
            Row {
                TextButton(onClick = { picked = shop.ids.toSet() }, enabled = !busy) { Text("全选") }
                TextButton(onClick = { picked = shop.ids.toSet() - known }, enabled = !busy) { Text("只选未导入") }
            }
            shop.entries.forEach { item ->
                val checked = item.id in chosen
                Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                    picked = if (checked) chosen - item.id else chosen + item.id
                }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked, null)
                    Text(item.name + if (item.id in known) " · 已导入" else "")
                }
            }
        }
        TextButton(
            enabled = !busy,
            modifier = Modifier.testTag("shared_shop_original"),
            onClick = { selected = chosen; current = shop.work; shared = null; error = null },
        ) { Text("查看完整食单") }
        Button(
            enabled = !busy && chosen.isNotEmpty(),
            modifier = Modifier.testTag("shared_shop_preview"),
            onClick = {
                runAction {
                    val delivery = container.campusListService.select(shop.work, chosen.toList(), shop.code)
                    previewCatalog(delivery, followScope = scope)
                }
            },
        ) { Text(if (single) "预览这家店的导入差异" else "预览所选 ${chosen.size} 家的差异") }
        if (chosen.isNotEmpty() && follows.none { f -> f.workId == shop.work.id && chosen.all { f.scope.covers(it, null) } }) {
            OutlinedButton(enabled = !busy, onClick = {
                runAction {
                    val delivery = container.campusListService.select(shop.work, chosen.toList(), shop.code)
                    val store = container.campusFollowStore
                    val previous = store.get(shop.work.id)
                    if (previous == null) {
                        store.follow(shop.work, delivery, container.clock.nowEpochMillis(), FollowMode.FOLLOW_ONLY, scope)
                    } else {
                        store.update(shop.work.id, scope = previous.scope.includingShops(scope))
                    }
                    follows = container.campusFollowStore.list()
                    onMessage("已关注，未导入商家")
                }
            }) { Text(if (single) "只关注这家店" else if (shop.whole && chosen.size == shop.entries.size) "只关注整份食单" else "只关注所选商家") }
        }
        TextButton(enabled = !busy, onClick = { shared = null; error = null }) { Text("返回目录") }
        return
    }

    fun read(work: CatalogWork, key: String? = null) {
        listPosition = readerScroll.value
        readerTarget = key
        selected = emptySet()
        current = work
        scope.launch { readerScroll.scrollTo(0) }
    }
    fun leaveReader() {
        error = null
        readerTarget = null
        if (fromProfile) {
            fromProfile = false
            current = profile
        } else {
            current = null
            scope.launch { androidx.compose.runtime.withFrameNanos { }; readerScroll.scrollTo(listPosition) }
        }
    }
    if (!fromProfile) profile?.let { source ->
        PublicAuthorPage(container.campusListService, source, onOpenWork = {
            fromProfile = true
            selected = emptySet()
            current = it
            scope.launch { readerScroll.scrollTo(0) }
        }, onBack = { profile = null })
        return
    }
    current?.let { work ->
        androidx.activity.compose.BackHandler(enabled = !busy) { leaveReader() }
        val activeAuthor = author
        val ownWork = if (activeAuthor != null && myWorksOwner == activeAuthor.id) {
            myWorks.firstOrNull {
                it.id == work.id && (it.status == "published" || it.status == "returned")
            }
        } else null
        GuideDetailPane(
            modifier = detailModifier,
            container = container,
            work = work,
            follows = follows,
            selected = selected,
            busy = busy,
            saved = savedWorks.firstOrNull { it.workId == work.id },
            onSaveWork = { remove ->
                runAction {
                    if (remove) {
                        check(favorites.remove(work.id))
                    } else {
                        favorites.save(work, container.clock.nowEpochMillis())
                    }
                    savedWorks = favorites.list()
                }
            },
            onBack = ::leaveReader,
            targetKey = readerTarget,
            location = browsing,
            onAuthor = {
                readerTarget = null
                profile = work
                fromProfile = false
                scope.launch { readerScroll.scrollTo(0) }
            },
            onMessage = onMessage,
            onToggleMerchant = { id ->
                selected = if (id in selected) selected - id else selected + id
            },
            onFollow = { scope ->
                runAction {
                    val entryIds = when (scope.kind) {
                        FollowScopeKind.WHOLE_WORK -> work.merchants.map { it.id }
                        else -> scope.entryIds
                    }
                    val delivery = container.campusListService.select(work, entryIds)
                    container.campusFollowStore.follow(
                        work, delivery, container.clock.nowEpochMillis(),
                        FollowMode.FOLLOW_ONLY, scope,
                    )
                    follows = container.campusFollowStore.list()
                    onMessage("已关注《${work.name}》")
                }
            },
            onUnfollow = {
                runAction {
                    container.campusFollowStore.unfollow(work.id)
                    follows = container.campusFollowStore.list()
                    onMessage("已取消关注《${work.name}》")
                }
            },
            onCopyDraft = {
                runAction {
                    val delivery = container.campusListService.select(work, work.merchants.map { it.id })
                    val draft = copyPublicWorkToPrivateDraft(
                        delivery, container.campusListDraftStore, container.clock.nowEpochMillis(), activeAuthor?.id,
                    )
                    onMessage("已复制为你的草稿，保留了原作者和出处")
                    onOpenDraft(draft)
                }
            },
            onPreview = { entryIds ->
                selected = entryIds.toSet()
                runAction {
                    try {
                        val delivery = container.campusListService.select(work, entryIds)
                        val scope = if (entryIds.toSet() == work.merchants.map { it.id }.toSet()) FollowScope()
                            else FollowScope(FollowScopeKind.SELECTED_ENTRIES, entryIds)
                        previewCatalog(delivery, followScope = scope)
                    } catch (e: RulePackUpgradeRequired) {
                        throw e
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: RulePackFileError) {
                        // 格式损坏或版本不受支持：属于不可继续项，不进入待处理分享。
                        throw e
                    } catch (e: CampusServiceError) {
                        if (e.status == 404 || e.reason.startsWith("confirmation_")) throw e
                        retainOfflineRevision(work)
                        reloadPending()
                        throw e
                    } catch (e: Exception) {
                        // 暂时离线或在线暂不可用：保留所选版次与范围，稍后从「我的食单」重新校验，不重复写入。
                        retainOfflineRevision(work)
                        reloadPending()
                        throw e
                    }
                }
            },
            feedbackOwner = activeAuthor?.id?.takeIf { ownWork != null },
            onLocateFeedback = onLocateFeedback,
            onReportWork = onReportWork,
            onEditOwnWork = if (activeAuthor != null && ownWork != null) {
                { onEditWork(activeAuthor.id, ownWork) }
            } else null,
        )
        return
    }

    fun openSaved(id: String) {
            runAction {
                val published = refreshSavedPublicWork(id, favorites, container.campusListService)
                savedWorks = favorites.list()
                if (published == null) {
                    if (savedWorks.any { it.workId == id && it.statusCode == SavedPublicWork.TAKEN_DOWN }) {
                        works = works.filterNot { it.id == id }
                        onMessage("这份食单已下架")
                    } else {
                        onMessage("暂时无法查看最新版本，已保留收藏")
                    }
                } else {
                    works = works.map { if (it.id == id) published else it }
                    read(published)
                }
            }
    }
    LaunchedEffect(savedToOpen, busy) {
        if (savedToOpen != null && !busy) {
            openSaved(savedToOpen)
            onSavedConsumed()
        }
    }
    val ranked = remember(works, browsing) {
        rankDiscovery(works, browsing, container.clock.nowEpochMillis())
    }
    val campusWorks = ranked
    val hits = remember(campusWorks, query) { campusWorks.flatMap { it.searchEntries(query) } }
    val matches = remember(campusWorks, hits, query) {
        val ids = hits.map { it.work.id }.toSet()
        campusWorks.filter { query.isBlank() || it.id in ids || it.matchesTitle(query) }
    }
    val aggregation = remember(campusWorks) { aggregateCatalog(campusWorks) }
    val openSource: (CatalogRecommendation) -> Unit = { rec ->
        campusWorks.find { it.id == rec.workId }?.let { read(it, "shop:" + rec.entryId) }
    }

    val choices = remember(works) { browseChoices(works) }
    val schools = choices.filterIsInstance<SavedHomeLocation.Campus>().map { it.selection }
    val selectedCampus = (browsing as? SavedHomeLocation.Campus)?.selection
    fun browse(destination: SavedHomeLocation) {
        scope.launch {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    locations.updateHomeLocation(destination)
                }
            } catch (_: java.io.IOException) {
                onMessage("无法保存广场默认地点，请重试")
            }
        }
        topic = null
        bulkWorks = emptySet()
    }
    FoodListPrototypeHome(
        container = container,
        works = works,
        campusWorks = campusWorks,
        matches = matches,
        school = selectedCampus?.school,
        campus = selectedCampus?.campus,
        query = query,
        onQueryChange = { query = it; topic = null; bulkWorks = emptySet() },
        mode = mode,
        onModeChange = { mode = it; topic = null; bulkMode = false; bulkWorks = emptySet() },
        schoolOptions = schools.map { it.school }.distinct(),
        onPickLocation = { school, campus ->
            browse(if (school == null) SavedHomeLocation.Anywhere else SavedHomeLocation.Campus(SelectedCampus(school, campus)))
        },
        currentLocation = browsing,
        regions = choices.filterIsInstance<SavedHomeLocation.Region>(),
        onBrowse = ::browse,
        openSource = openSource,
        searchResults = {
            if (query.isNotBlank()) {
                val visible = hits.filter { hit ->
                    when (mode) {
                        DiscoveryMode.LISTS -> true
                        DiscoveryMode.MERCHANTS -> hit.kind == HitKind.SHOP
                        DiscoveryMode.PLACES -> hit.kind == HitKind.PLACE
                        DiscoveryMode.DISHES -> hit.kind == HitKind.DISH
                    }
                }
                visible.groupBy { it.kind }.forEach { (kind, rows) ->
                    Text("${kind.label} · ${rows.size}", style = MaterialTheme.typography.titleMedium)
                    rows.forEach { hit ->
                        TextButton(onClick = { read(hit.work, hit.key) }) {
                            Text(listOf(hit.title, hit.detail, "《${hit.work.name}》").filter { it.isNotBlank() }.joinToString(" · "))
                        }
                    }
                }
                if (visible.isEmpty() && (matches.isEmpty() || mode != DiscoveryMode.LISTS)) {
                    val outside = works.filterNot { it.matchesBrowseLocation(browsing) }.filter { it.matchesTitle(query) || it.searchEntries(query).isNotEmpty() }
                    if (mode != DiscoveryMode.LISTS) Text("没有匹配到${mode.label.removePrefix("找")}，换个关键词试试。")
                    val candidates = browseChoices(outside)
                    if (candidates.isNotEmpty()) {
                        var expand by remember(query) { mutableStateOf(false) }
                        TextButton(onClick = { expand = !expand }) { Text("其他地点有 ${outside.size} 份相关食单") }
                        if (expand) candidates.forEach { destination ->
                            TextButton(onClick = { browse(destination); expand = false }) {
                                Text(when (destination) {
                                    is SavedHomeLocation.Campus -> destination.selection.displayName
                                    is SavedHomeLocation.Region -> if (destination.region == REGION_GZ_UNIVERSITY_TOWN) "广州大学城" else destination.region
                                    else -> "不限地点"
                                })
                            }
                        }
                    }
                }
            }
        },
        selectedCategory = topic,
        onCategoryChange = { topic = it; bulkWorks = emptySet() },
        follows = follows,
        prefs = prefs,
        catalogStatus = catalogStatus,
        busy = busy,
        error = error,
        bulkMode = bulkMode && mode == DiscoveryMode.LISTS,
        bulkWorks = bulkWorks,
        onBulkModeChange = { enabled ->
            bulkMode = enabled
            if (enabled) { mode = DiscoveryMode.LISTS; topic = null }
            bulkWorks = emptySet()
        },
        onBulkWorksChange = { bulkWorks = it },
        aggregation = aggregation,
        onOpenWork = { work ->
            read(work)
        },
        onOpenMyLists = onOpenMyLists,
        onOpenDraft = onCreateList,
        onRetry = { refreshCatalog() },
        onOpenBulkPreview = { multiSource = it },
        onMessage = onMessage,
        onFollowDish = { rec -> followDish(rec) },
        shareCodeEntry = {
            OpenShopCode(container.campusListService, container.pendingShareCodes, container.clock,
                incoming = if (receiveFromInbox && !busy && catalogStatus != CatalogStatus.Loading) container.shareInbox.opening else null,
                consume = { code -> container.shareInbox.dismiss(code); container.shareInbox.opening = null },
                onActivity = { code, item -> activityShare = code to item },
                onOpinions = { code, item -> opinionEntryCode = code; opinions = item },
                onFood = { code, item -> food = code to item },
                onPrivate = { code, item ->
                    val initial = container.backupService.previewTemplate(item.pack().encode().encodeToByteArray())
                    if (item.entries.isNotEmpty()) {
                        batch = PendingReview.Private(code, item, initial)
                    } else {
                        val ids = setOf(initial.merchants.single().sourceId)
                        review = PendingReview.Private(code, item, container.backupService.reviewTemplate(initial, ids))
                    }
                }) { shop ->
                error = null
                shared = shop
            }
        },
    )
}

/** 发现页三种浏览方式（spec 94）：食单、商家、美食。 */
internal enum class DiscoveryMode(val label: String) {
    LISTS("发现食单"),
    MERCHANTS("找商家"),
    PLACES("找场所"),
    DISHES("找美食"),
}

@Composable
internal fun AggregatedPlaceCard(place: AggregatedPlace, container: AppContainer, openSource: (CatalogRecommendation) -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth().testTag("campus_place_card_${place.key}"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(place.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "${place.authorCount} 位同学推荐",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ShareOpinionsButton(container, place.name, place.recommenders, dish = false)
            }
            place.recommenders.forEach { recommendation ->
                Column(Modifier.fillMaxWidth().clickable { openSource(recommendation) }) { RecommendationLine(recommendation) }
            }
            place.dishGroups.forEach { dish ->
                Text(
                    "· ${dish.name} · ${dish.recommenders.size} 位推荐",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun AggregatedDishCard(dish: AggregatedDish, container: AppContainer, openSource: (CatalogRecommendation) -> Unit, onFollowDish: (CatalogRecommendation) -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth().testTag("campus_dish_card_${dish.key}"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(dish.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                ShareOpinionsButton(container, dish.name, dish.recommenders, dish = true)
            }
            Text(
                "${dish.parentName} · ${dish.authorCount} 位同学推荐",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            dish.recommenders.forEach { recommendation ->
                Column(Modifier.fillMaxWidth().clickable { openSource(recommendation) }) { RecommendationLine(recommendation, dishLine = true, onFollowDish = onFollowDish) }
            }
        }
    }
}

@Composable
private fun RecommendationLine(
    recommendation: CatalogRecommendation,
    dishLine: Boolean = false,
    onFollowDish: ((CatalogRecommendation) -> Unit)? = null,
) {
    val reason = if (dishLine) recommendation.dishReason else recommendation.storeReason
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            buildString {
                append(recommendation.author)
                listOf(recommendation.school, recommendation.campus).filter { it.isNotBlank() }.forEach { append(" · $it") }
                append(" · 《${recommendation.workName}》")
                append(" · 第 ${recommendation.contentVersion} 版")
                if (reason.isNotBlank()) append(" · $reason")
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            recommendation.updated.let { epochSeconds ->
                java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                    .format(java.util.Date(epochSeconds * 1000))
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (recommendation.dish != null && onFollowDish != null) {
            TextButton(onClick = { onFollowDish(recommendation) }) { Text("关注单品") }
        }
    }
}

@Composable
internal fun GuideCard(work: CatalogWork, badge: String?, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth().then(
            Modifier.combinedClickable(onClick = onClick),
        ).testTag("campus_guide_card_${work.id}"),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GuideCover(work)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    work.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${work.author} · 第 ${work.contentVersion} 版 · ${work.merchants.size} 家",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (work.note.isNotBlank()) {
                    Text(
                        work.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (badge != null) {
                    com.campuseats.ui.components.StatusPill(
                        text = badge,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
internal fun GuideCover(work: CatalogWork) {
    Box(
        Modifier.size(width = 76.dp, height = 72.dp)
            .clip(RoundedCornerShape(15.dp))
            .then(Modifier.background(MaterialTheme.colorScheme.secondaryContainer)),
    ) {
        if (work.merchants.isEmpty()) {
            FoodArtImage(input = FoodArtInput(item = work.recommendations.firstOrNull()?.name ?: work.name),
                modifier = Modifier.size(64.dp))
        }
        work.merchants.take(2).forEachIndexed { index, merchant ->
            FoodArtImage(
                input = FoodArtInput(item = merchant.name, merchantId = merchant.id),
                modifier = Modifier
                    .size(44.dp)
                    .align(if (index == 0) Alignment.TopStart else Alignment.BottomEnd),
            )
        }
    }
}

@Composable
private fun WorkReportMenu(
    workId: String,
    submit: suspend (String, WorkReportReason, String) -> Unit,
    onMessage: (String) -> Unit,
    actions: @Composable (() -> Unit) -> Unit,
) {
    var expanded by remember(workId) { mutableStateOf(false) }
    var open by remember(workId) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.testTag("work_report_menu")) {
            Text("···")
        }
        // Dispose the popup before attaching a second focusable window.
        if (!open) DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            actions { expanded = false }
            DropdownMenuItem(text = { Text("举报违规食单") }, onClick = {
                expanded = false
                open = true
            })
        }
    }
    if (!open) return
    val scope = rememberCoroutineScope()
    var reason by remember { mutableStateOf<WorkReportReason?>(null) }
    var note by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!sending) open = false },
        title = { Text("举报违规食单") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                WorkReportReason.values().forEach { option ->
                    val label = when (option) {
                        WorkReportReason.SPAM -> "垃圾广告"
                        WorkReportReason.IRRELEVANT -> "内容无关"
                        WorkReportReason.INAPPROPRIATE_MEDIA -> "违规图文"
                        WorkReportReason.OTHER -> "其他"
                    }
                    Row(
                        Modifier.fillMaxWidth().selectable(reason == option, !sending, Role.RadioButton) { reason = option },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = reason == option, onClick = null, enabled = !sending)
                        Text(label, Modifier.padding(12.dp))
                    }
                }
                OutlinedTextField(
                    value = note, onValueChange = { note = it.take(200) },
                    label = { Text("补充说明（选填，${note.length}/200）") },
                    enabled = !sending, maxLines = 4,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 160.dp).testTag("work_report_note"),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !sending && reason != null, onClick = {
                val selected = reason ?: return@Button
                sending = true
                error = null
                scope.launch {
                    try {
                        submit(workId, selected, note)
                        open = false
                        onMessage("已收到举报，管理员会尽快核实")
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        error = if (failure is CampusServiceError && failure.status == 429 && failure.reason == "rate_limited") {
                            failure.detail?.takeIf { it.isNotBlank() } ?: "举报过于频繁，请稍后再试"
                        } else "举报未成功，请稍后重试"
                    } finally {
                        sending = false
                    }
                }
            }) { Text(if (sending) "举报中…" else "提交举报") }
        },
        dismissButton = { TextButton(enabled = !sending, onClick = { open = false }) { Text("取消") } },
    )
}

@Composable
private fun GuideDetailPane(
    modifier: Modifier,
    saved: SavedPublicWork?,
    onSaveWork: (Boolean) -> Unit,
    container: AppContainer,
    work: CatalogWork,
    follows: List<FollowedList>,
    selected: Set<String>,
    busy: Boolean,
    onBack: () -> Unit,
    targetKey: String?,
    location: SavedHomeLocation,
    onAuthor: () -> Unit,
    onMessage: (String) -> Unit,
    onToggleMerchant: (String) -> Unit,
    onFollow: (FollowScope) -> Unit,
    onUnfollow: () -> Unit,
    onCopyDraft: () -> Unit,
    onPreview: (List<String>) -> Unit,
    feedbackOwner: String?,
    onLocateFeedback: (suspend (String, FeedbackItem) -> Boolean)?,
    onReportWork: suspend (String, WorkReportReason, String) -> Unit,
    onEditOwnWork: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val sections = remember(work) {
        buildMap<String, String> {
            work.recommendations.forEach { rec -> rec.section?.takeIf { it.isNotBlank() }?.let { put("rec:" + rec.id, it) } }
            work.items.forEach { item -> item.section?.takeIf { it.isNotBlank() }?.let { put("shop:" + item.id, it) } }
        }
    }
    val anchors = remember(work) {
        (work.recommendations.map { "rec:" + it.id } + work.merchants.map { "shop:" + it.id })
            .associateWith { BringIntoViewRequester() }
    }
    val directory = remember(work) { BringIntoViewRequester() }
    var directoryVisible by remember(work) { mutableStateOf(false) }
    var chapter by remember(work) { mutableStateOf<String?>(null) }
    LaunchedEffect(work, targetKey) {
        if (targetKey != null) {
            androidx.compose.runtime.withFrameNanos { }
            anchors[targetKey]?.bringIntoView()
        }
    }
    var flipOpen by remember(work.id) { mutableStateOf(false) }
    val taste by remember(container) { container.tasteProfileRepository.observeProfile() }.collectAsState(null)
    val shops by remember(container) { container.merchantRepository.observeAllMerchants() }.collectAsState(null)
    val tracked by remember(container) { container.trackedItemRepository.observeAll() }.collectAsState(null)
    val target by remember(container) { container.preferencesRepository.observeMealTarget() }.collectAsState(null)
    val flipDeck = remember(work, taste, shops, tracked, target) {
        val rules = taste?.userLocked ?: return@remember emptyList<FlipCandidate>()
        val local = shops ?: return@remember emptyList<FlipCandidate>()
        val excluded = tracked?.filter { it.tag == com.campuseats.storage.TrackedItemTag.AVOID }
            ?: return@remember emptyList<FlipCandidate>()
        val limit = rules.budget.effectiveFor(target?.slot)
        flipCandidates(work).filter { card ->
            val rec = work.recommendations.find { it.id == card.recommendationId }
            val name = rec?.merchantName ?: card.title
            val matching = local.filter { it.merchant.name == name }
            val price = rec?.priceText?.let { raw ->
                Regex("[0-9]+(?:[.][0-9]{1,2})?").find(raw)?.value
            }?.let { com.campuseats.core.Money.parseYuanToCents(it) }
            (price == null || limit == null || price <= limit) &&
                rules.hardTaboos.none { it.isNotBlank() && (card.title + card.subtitle + card.reason).contains(it, true) } &&
                matching.none { shop ->
                    shop.merchant.stance == com.campuseats.storage.MerchantStance.AVOID ||
                        excluded.any { it.merchantId == shop.merchant.id && it.itemName == card.title }
                }
        }
    }
    val followed = follows.firstOrNull { it.workId == work.id }
    val coverDraft = remember(work) { work.toCoverDraft() }
    val coverTheme = remember(coverDraft) { resolveCoverThemeCode(coverDraft) }
    val coverDrawables = rememberCoverDrawables(coverDraft, coverTheme)
    val ink = MaterialTheme.colorScheme.onSurface
    val orange = PosterPalette.listAction
    val group = work.merchants.isNotEmpty() && work.isGroupList()
    val canFlip = !busy && taste != null && shops != null && tracked != null
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("campus_detail_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回目录")
            }
            Text(
                if (onEditOwnWork != null) "我的食单" else "食单详情",
                modifier = Modifier.weight(1f),
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            IconButton(
                enabled = !busy,
                onClick = { onSaveWork(saved != null) },
                modifier = Modifier.testTag(if (saved == null) "save_work" else "unsave_work"),
            ) {
                Icon(
                    imageVector = if (saved == null) Icons.Default.StarBorder else Icons.Default.Star,
                    contentDescription = if (saved == null) "收藏整份食单" else "移出整份收藏",
                    tint = if (saved == null) MaterialTheme.colorScheme.onSurface else PosterPalette.favorite,
                )
            }
            if (work.merchants.isNotEmpty()) ShareSelectionButton(container, work, selected, onMessage)
            WorkReportMenu(work.id, onReportWork, onMessage) { dismiss ->
                DropdownMenuItem(
                    text = { Text("复制为我的食单") }, enabled = !busy,
                    onClick = { dismiss(); onCopyDraft() },
                )
                if (followed == null) {
                    DropdownMenuItem(
                        text = { Text("整份更新提醒") }, enabled = !busy,
                        modifier = Modifier.testTag("campus_follow_whole"),
                        onClick = { dismiss(); onFollow(FollowScope()) },
                    )
                    if (selected.isNotEmpty()) DropdownMenuItem(
                        text = { Text("仅提醒已选商家") }, enabled = !busy,
                        modifier = Modifier.testTag("campus_follow_selected"),
                        onClick = { dismiss(); onFollow(FollowScope(FollowScopeKind.SELECTED_ENTRIES, selected.toList())) },
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text("关闭更新提醒") }, enabled = !busy,
                        onClick = { dismiss(); onUnfollow() },
                    )
                }
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FoodListCoverCard(
                title = work.name,
                authorLabel = work.author,
                itemCountLabel = listOfNotNull(
                    "${work.merchants.size} 家".takeIf { work.merchants.isNotEmpty() },
                    "${work.recommendations.size} 条推荐".takeIf { work.recommendations.isNotEmpty() },
                ).joinToString(" · "),
                themeCode = coverTheme,
                drawables = coverDrawables,
                showTicket = false,
            )
            TextButton(onClick = onAuthor, modifier = Modifier.testTag("reader_author")) {
                Text(work.author.ifBlank { "同学" }, fontWeight = FontWeight.Bold)
            }
            Text(
                buildString {
                    append("第 ${work.contentVersion} 版")
                    when (work.effectiveScopeKind()) {
                        SCOPE_MULTI_CAMPUS -> append(" · " + work.scopeTargets.orEmpty().joinToString("、") { "${it.school} ${it.campus}" })
                        SCOPE_REGION -> append(" · " + if (work.region == REGION_GZ_UNIVERSITY_TOWN) "广州大学城" else work.region.orEmpty())
                        SCOPE_ANYWHERE -> append(" · 不限地点")
                    }
                    if (work.effectiveScopeKind() !in setOf(SCOPE_MULTI_CAMPUS, SCOPE_REGION, SCOPE_ANYWHERE) && work.school.isNotBlank()) {
                        append(" · ")
                        append(work.school)
                        if (work.campus.isNotBlank()) append(" ${work.campus}")
                    }
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (work.note.isNotBlank()) {
                Text(work.note, fontSize = 15.sp, lineHeight = 22.sp, color = ink)
            }
            work.derivedFrom?.let {
                Text(
                    "派生自《${it.name}》· ${it.author} · 第${it.version}版",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (onEditOwnWork != null) {
                if (feedbackOwner != null && onLocateFeedback != null) {
                    WorkFeedback(container.authorAccount, feedbackOwner, work.id) { item ->
                        onLocateFeedback(feedbackOwner, item)
                    }
                }
            }
            if (group || sections.isNotEmpty() || onEditOwnWork != null) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    if (sections.isNotEmpty()) {
                        TextButton(modifier = Modifier.bringIntoViewRequester(directory), onClick = { directoryVisible = !directoryVisible }) {
                            Text(if (directoryVisible) "收起目录" else "章节目录")
                        }
                    }
                    if (group || onEditOwnWork != null) TextButton(
                        enabled = canFlip, onClick = { flipOpen = true },
                        modifier = Modifier.testTag("campus_rec_flip_open"),
                    ) { Text("食单内翻牌") }
                }
                if (directoryVisible) (work.sections + sections.values).distinct().forEach { name ->
                    val first = sections.entries.firstOrNull { it.value == name && it.key in anchors }
                    if (first != null) TextButton(modifier = Modifier.testTag("reader_chapter_$name"), onClick = {
                        chapter = name
                        scope.launch { anchors[first.key]?.bringIntoView() }
                    }) { Text(name) }
                }
            }
            if (work.recommendations.isNotEmpty()) {
                Text("单品与场所", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            work.recommendations.forEach { raw ->
                val rec = raw.normalized() ?: return@forEach
                val sourceIds = remember(work, rec) { sourceEntryIdsFor(work, rec) }
                val key = "rec:" + rec.id
                SectionHeading(key, sections, chapter) { scope.launch { directory.bringIntoView() } }
                Card(Modifier.fillMaxWidth().bringIntoViewRequester(anchors.getValue(key)).testTag("campus_rec_${rec.id}")) {
                    Column(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            buildString {
                                append(if (rec.kind == ListRecommendation.KIND_PLACE) "场所 · " else "单品 · ")
                                append(rec.name)
                                if (rec.merchantName.isNotBlank()) append(" · 来源：${rec.merchantName}")
                                if (rec.placeName.isNotBlank()) append(" · ${rec.placeName}")
                                if (rec.priceText.isNotBlank()) append(" · ${rec.priceText}")
                            },
                            style = MaterialTheme.typography.titleSmall,
                        )
                        if (rec.reason.isNotBlank()) Text("推荐理由：${rec.reason}")
                        FavoriteActions(container, favoriteMenuItemFrom(work, rec, container.clock.nowEpochMillis()), onMessage)
                        if (sourceIds.isNotEmpty()) {
                            OutlinedButton(
                                enabled = !busy && sourceIds.isNotEmpty(),
                                onClick = { onPreview(sourceIds) },
                                modifier = Modifier.testTag("campus_rec_import_source_${rec.id}"),
                            ) { Text("仅导入该来源") }
                        }
                    }
                }
            }
            work.merchants.forEachIndexed { index, merchant ->
                val key = "shop:" + merchant.id
                SectionHeading(key, sections, chapter) { scope.launch { directory.bringIntoView() } }
                val checked = merchant.id in selected
                val item = work.items.firstOrNull { it.id == merchant.id }
                val dish = item?.recommendedDish
                val place = listOfNotNull(item?.canteen, item?.floor, item?.stall, dish?.location)
                    .map(String::trim).filter(String::isNotBlank).distinct()
                val subtitle = (listOfNotNull(dish?.name, dish?.price).filter(String::isNotBlank) +
                    place.filterNot { part -> place.any { it != part && it.contains(part) } })
                    .joinToString(" · ")
                Column(Modifier.fillMaxWidth().bringIntoViewRequester(anchors.getValue(key))) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(checked, !busy, Role.Checkbox) { onToggleMerchant(merchant.id) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "%02d".format(index + 1),
                            color = orange,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(PosterPalette.artBackground),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodArtImage(
                                input = FoodArtInput(
                                    dish = item?.recommendedDish?.name.orEmpty(),
                                    item = item?.recommendedDish?.name.orEmpty(),
                                    merchant = merchant.name,
                                    merchantId = merchant.id,
                                    merchantView = item?.recommendedDish?.name.isNullOrBlank(),
                                ),
                                modifier = Modifier.size(40.dp),
                            )
                        }
                        Column(
                            Modifier.weight(1f).padding(start = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(merchant.name, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = ink)
                            if (subtitle.isNotBlank()) Text(
                                subtitle,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ShareShopButton(container, work, merchant, onMessage)
                        Checkbox(checked, null)
                    }
                }
                val notes = listOfNotNull(item?.recommendedDish?.reason, item?.publicIntro, item?.ruleNote)
                    .map { it.trim() }.filter(String::isNotBlank).distinct()
                notes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = ink) }
                val rules = item?.readingRules(location).orEmpty().filterNot { it in notes }
                var showRules by remember(work.id, merchant.id) { mutableStateOf(false) }
                if (rules.isNotEmpty() || item?.supplyMode == "CAMPUS_GROUP_MEAL") {
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                            .then(if (rules.isEmpty()) Modifier else Modifier.clickable { showRules = !showRules })
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (item?.supplyMode == "CAMPUS_GROUP_MEAL") Text(
                            "今日开团情况未知", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (rules.isNotEmpty()) Text(
                            if (showRules) "收起规则" else "预订与取餐 ›",
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (showRules) rules.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    FavoriteActions(container, catalogFavorite(work, merchant), onMessage)
                    TextButton(enabled = !busy, onClick = { onPreview(listOf(merchant.id)) }) { Text("仅导入这家") }
                    if (onEditOwnWork == null) {
                        com.campuseats.ui.lists.ReaderFeedbackMenu(
                            container.campusListService, work.id, work.name, merchant.id, merchant.name, onMessage,
                        )
                    }
                }
                androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected.isNotEmpty()) {
                Button(
                    enabled = !busy, onClick = { onPreview(selected.toList()) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("预览差异（${selected.size} 家）") }
            } else {
                if (work.merchants.isNotEmpty()) OutlinedButton(
                    enabled = !busy,
                    onClick = { scope.launch { anchors["shop:" + work.merchants.first().id]?.bringIntoView() } },
                    modifier = Modifier.weight(1f),
                ) { Text("挑选商家") }
                when {
                    onEditOwnWork != null -> Button(
                        enabled = !busy, onClick = onEditOwnWork,
                        modifier = Modifier.weight(1.4f).testTag("campus_detail_edit_own_work"),
                    ) { Text("编辑我的食单") }
                    group -> Button(
                        enabled = !busy, onClick = { onPreview(work.merchants.map { it.id }) },
                        colors = ButtonDefaults.buttonColors(containerColor = orange, contentColor = PosterPalette.onAction),
                        modifier = Modifier.weight(1.4f).testTag("reader_import_all"),
                    ) { Text("全部导入（${work.merchants.size} 家）") }
                    else -> Button(
                        enabled = canFlip, onClick = { flipOpen = true },
                        modifier = Modifier.weight(1.4f).testTag("campus_rec_flip_open"),
                    ) { Text("食单内翻牌") }
                }
            }
        }
    }
    if (flipOpen) {
        var session by remember(flipDeck) {
            fun key(card: FlipCandidate) = card.recommendationId?.let { "rec:$it" }
                ?: "shop:${card.sourceEntryIds.single()}"
            mutableStateOf(FoodListTemporaryFlip.start(flipDeck, flipDeck.map(::key).toSet(), keyOf = ::key))
        }
        Dialog(onDismissRequest = { flipOpen = false }) {
            Surface(shape = RoundedCornerShape(16.dp)) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val card = session.current
                    if (card == null) {
                        Text("当前食单范围内没有可翻的条目")
                    } else {
                        Text(card.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (card.subtitle.isNotBlank()) Text(card.subtitle)
                        if (card.reason.isNotBlank()) Text(card.reason)
                        Text("来自《${work.name}》", style = MaterialTheme.typography.bodySmall)
                        if (work.items.none { it.id in card.sourceEntryIds && it.supplyMode == "ON_SITE" }) {
                            Text("今日开团情况未知", style = MaterialTheme.typography.bodySmall)
                        }
                        FavoriteActions(container, flipFavorite(work, card), onMessage)
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    val prefs = container.preferencesRepository
                                    val meal = com.campuseats.storage.MealTargetWindow.resolve(
                                        prefs.observeMealTarget().first(), prefs.observePreferences().first().mealPlanning.usualMealSlots,
                                        container.clock.today().toEpochDay(),
                                    )
                                    prefs.addDishAlternative(com.campuseats.storage.DishAlternative(
                                        day = meal.epochDay, slot = meal.slot, dishName = card.title, sourceLabel = work.name,
                                        sourceKey = work.id + ":" + (card.recommendationId ?: card.sourceEntryIds.joinToString()),
                                        createdAtEpochMillis = container.clock.nowEpochMillis(),
                                    ))
                                    flipOpen = false
                                    onMessage("已加入本餐备选")
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { onMessage("加入失败，请重试") }
                            }
                        }, modifier = Modifier.testTag("reader_add_alternative")) { Text("加入本餐备选") }
                        if (session.tentativePick == null) {
                            Button(
                                onClick = { session = session.choose() },
                                modifier = Modifier.fillMaxWidth().testTag("campus_rec_flip_choose"),
                            ) { Text("就吃这个") }
                        } else {
                            Text("已暂选 · ${card.title}")
                        }
                        if (session.canFlip) {
                            OutlinedButton(
                                onClick = { session = session.flip() },
                                modifier = Modifier.fillMaxWidth().testTag("campus_rec_flip_next"),
                            ) { Text("再翻一张") }
                        }
                    }
                    TextButton(
                        onClick = { flipOpen = false },
                        modifier = Modifier.fillMaxWidth().testTag("campus_rec_flip_close"),
                    ) { Text("返回食单") }
                }
            }
        }
    }
}

@Composable
internal fun ImportedLists(
    container: AppContainer,
    onMerchant: (String) -> Unit,
    onMessage: (String) -> Unit = {},
    onResumeCode: (String) -> Unit = {},
    onResumePending: (PendingListImports.Entry) -> Unit = {},
) {
    val imports by remember { container.database.catalogImportDao().observe() }.collectAsState(emptyList())
    val names by remember { container.merchantRepository.observeMerchantNameIndex() }.collectAsState(emptyMap())
    var follows by remember { mutableStateOf(emptyList<FollowedList>()) }
    var works by remember { mutableStateOf(emptyList<CatalogWork>()) }
    var preview by remember { mutableStateOf<CatalogUpdatePreview?>(null) }
    var selection by remember { mutableStateOf(CatalogUpdateSelection()) }
    var notices by remember { mutableStateOf(emptyList<CatalogContactNotice>()) }
    var catalogNotices by remember { mutableStateOf(emptyList<CatalogFollowNotice>()) }
    var checkStatus by remember { mutableStateOf(FollowCheckStatus.Idle) }
    var checkError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val codes = container.pendingShareCodes
    var pendingCodes by remember { mutableStateOf(emptyList<String>()) }
    val pendingStore = container.pendingListImports
    var pending by remember { mutableStateOf(emptyList<PendingListImports.Entry>()) }
    val prefs by container.preferencesRepository.observePreferences().collectAsState(initial = UserPreferences())
    val scope = rememberCoroutineScope()

    suspend fun reloadPending() {
        pendingCodes = codes.entries()
        pending = pendingStore.entries()
    }

    var privateNotices by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    suspend fun loadPrivateNotices() {
        try { privateNotices = container.contactChecks.notices(container.campusListService) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "暂时无法核对私人分享的联系方式。" }
    }

    suspend fun loadNotice() {
        val items = imports.map { it.workId to it.entryId }.distinct()
        notices = if (items.isEmpty()) emptyList() else try {
            container.campusListService.contactNotices(items)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notices
        }
    }

    var catalogAvailable by remember { mutableStateOf<Boolean?>(null) }

    suspend fun load() {
        follows = container.campusFollowStore.list()
        reloadPending()
        try {
            works = container.campusListService.catalog()
            catalogAvailable = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            catalogAvailable = false
        }
        loadPrivateNotices()
        follows = follows.mapNotNull { followed ->
            works.firstOrNull { it.id == followed.workId }?.let { work ->
                runCatching { container.campusFollowStore.refreshMetadata(work) }.getOrNull() ?: followed
            } ?: followed
        }
        loadNotice()
    }

    LaunchedEffect(container) {
        try {
            load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "无法完成操作，请检查网络或存储空间后重试。"
        }
    }

    LaunchedEffect(container, imports.map { it.workId to it.entryId }) {
        try {
            loadNotice()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 网络失败时保留上次联网检查得到的提醒，不影响本机已导入资料查看。
        }
    }

    fun runCheck(force: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (force) load()
                val outcome = container.catalogFollowCheckService.check(force)
                when (outcome) {
                    is CatalogCheckOutcome.Checked -> {
                        catalogNotices = outcome.notices
                        checkStatus = FollowCheckStatus.Checked
                        checkError = null
                    }
                    is CatalogCheckOutcome.Reused -> {
                        catalogNotices = outcome.notices
                        checkStatus = FollowCheckStatus.Reused
                    }
                    is CatalogCheckOutcome.Failed -> {
                        catalogNotices = outcome.notices
                        checkStatus = FollowCheckStatus.Failed
                        checkError = outcome.reason
                    }
                    is CatalogCheckOutcome.Skipped -> checkStatus = FollowCheckStatus.Skipped
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                checkStatus = FollowCheckStatus.Failed
                checkError = "检查失败，已保留本机资料。"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(container) { runCheck(false) }

    val activeFollows = follows.filter { it.followsUpdates }
    val pendingWorks = activeFollows.filter { follow ->
        val work = works.firstOrNull { it.id == follow.workId } ?: return@filter false
        follow.hasUpdate(work.contentVersion) && (
            follow.pendingChanges && follow.adoptedVersion == work.contentVersion ||
                catalogNotices.any { it.workId == work.id && it.latestVersion == work.contentVersion }
            )
    }

    fun checkStatusLabel(): String = when (checkStatus) {
        FollowCheckStatus.Idle, FollowCheckStatus.Loading -> "正在核对…"
        FollowCheckStatus.Checked ->
            if (pendingWorks.isEmpty()) "已核对，暂无更新" else "发现 ${pendingWorks.size} 份更新"
        FollowCheckStatus.Reused -> "沿用近期核对结果"
        FollowCheckStatus.Failed -> checkError?.ifBlank { "检查失败，已保留本机资料" } ?: "检查失败，已保留本机资料"
        FollowCheckStatus.Skipped -> "自动检查已停用，可手动检查"
    }

    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = when {
                    e is CampusServiceError && e.status == 404 -> STALE
                    e is RulePackFileError -> e.message
                    else -> "无法完成操作，请检查网络或存储空间后重试。"
                }
            } finally {
                busy = false
            }
        }
    }

    fun openPreview(follow: FollowedList, work: CatalogWork) {
        runAction {
            val delivery = container.campusListService.select(work, work.merchants.map { it.id })
            preview = container.campusCatalogUpdateService.preview(follow, work, delivery)
            selection = CatalogUpdateSelection()
        }
    }

    preview?.let { p ->
        CatalogUpdateDialog(
            preview = p,
            selection = selection,
            busy = busy,
            error = error,
            onSelectionChange = { selection = it },
            onApply = {
                runAction {
                    val current = preview ?: return@runAction
                    val outcome = container.campusCatalogUpdateService.apply(current.work, current.latest, selection, container.campusListService)
                    if (outcome.result.alreadyApplied) {
                        onMessage("已采纳《${current.work.name}》第${current.latest.contentVersion}版，无需重复应用")
                    } else {
                        val r = outcome.result
                        val skip = if (r.skippedConflicts.isNotEmpty()) "；保留本机 ${r.skippedConflicts.size} 项" else ""
                        onMessage("已采纳《${current.work.name}》第${outcome.followed.adoptedVersion}版更新：新增 ${r.added.size} 家，修改 ${r.updated.size} 家$skip")
                    }
                    preview = null
                    selection = CatalogUpdateSelection()
                    load()
                }
            },
            onSkip = {
                runAction {
                    container.campusCatalogUpdateService.skip(p.work.id, p.latest.contentVersion)
                    catalogNotices = catalogNotices.filterNot { it.workId == p.work.id && it.latestVersion == p.latest.contentVersion }
                    preview = null
                    selection = CatalogUpdateSelection()
                    load()
                }
            },
            onCancel = { preview = null; selection = CatalogUpdateSelection() },
        )
    }

    MyShares(container, names, imports, onMessage)
    privateNotices.forEach { (id, label) ->
        names[id]?.let { name ->
            Text("《$name》曾分享的${label}已停用，请核对。本机资料已保留。")
            TextButton(onClick = { onMerchant(id) }) { Text("查看本机商家") }
        }
    }
    pendingCodes.takeIf { it.isNotEmpty() }?.let { savedCodes ->
        Text("待处理分享", style = MaterialTheme.typography.titleMedium)
        Text("继续时联网核对版本和有效期，确认后才会导入。", style = MaterialTheme.typography.bodySmall)
        savedCodes.forEach { code ->
            androidx.compose.foundation.layout.Row {
                TextButton(enabled = !busy, onClick = { onResumeCode(code) },
                    modifier = Modifier.testTag("resume_share")) { Text("继续查看 · …${code.takeLast(4)}") }
                TextButton(enabled = !busy, onClick = {
                    runAction { codes.discard(code); reloadPending() }
                }) { Text("移除") }
            }
        }
    }

    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let { if (preview == null) Text(it, color = MaterialTheme.colorScheme.error) }
    TextButton(enabled = !busy, onClick = { runAction { load() } }) { Text("刷新已导入与停用提醒") }

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("食单更新", style = MaterialTheme.typography.titleMedium)
            CatalogSettingToggle(
                label = "自动检查更新",
                checked = prefs.catalogAutoCheckEnabled,
                onChange = { scope.launch { container.preferencesRepository.setCatalogAutoCheckEnabled(it) } },
            )
            CatalogSettingToggle(
                label = "导入时默认关注后续版本",
                checked = prefs.catalogDefaultFollowOnImport,
                onChange = { scope.launch { container.preferencesRepository.setCatalogDefaultFollowOnImport(it) } },
            )
            CatalogSettingToggle(
                label = "应用内显示更新标记",
                checked = prefs.catalogInAppMarkersEnabled,
                onChange = { scope.launch { container.preferencesRepository.setCatalogInAppMarkersEnabled(it) } },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = { runCheck(true) }) { Text("手动检查全部食单更新") }
                Text(
                    checkStatusLabel(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (notices.isNotEmpty()) {
        Text("联系方式停用提醒", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        Text("以下提醒来自联网核对；今吃不会自动修改或删除本机已保存的联系方式、来源配置或实际群绑定，请自行查看处理。")
        notices.forEach { notice ->
            val row = imports.firstOrNull { it.workId == notice.workId && it.entryId == notice.entryId }
            val workName = imports.firstOrNull { it.workId == notice.workId }?.name ?: "原食单"
            val merchantName = row?.let { names[it.merchantId] } ?: "已导入商家"
            Text(
                "《$workName》· $merchantName · ${noticeFieldLabel(notice.field)}已停止在线分发，请自行核对本机资料；独立保存的联系方式和群绑定不会被自动修改。",
                style = MaterialTheme.typography.bodySmall,
            )
            if (row != null && names[row.merchantId] != null) {
                TextButton(onClick = { onMerchant(row.merchantId) }) { Text("查看本机商家") }
            }
        }
    }
    Text("待处理更新", style = MaterialTheme.typography.titleMedium)
    if (catalogAvailable == false) Text("目录暂时无法连接，已保留本机资料和采纳进度。")
    pendingWorks.forEach { follow ->
        val work = works.first { it.id == follow.workId }
        Text("《${work.name}》 · ${work.author} · 第${work.contentVersion}版 · ${followScopeLabel(follow.scope)}")
        TextButton(enabled = !busy, onClick = { openPreview(follow, work) }) {
            Text(if (follow.pendingChanges) "继续处理余项" else "查看变化")
        }
    }
    // 已导入本机的食单：条目已落地到商家库，可回到商家查看、预览更新或取消关注；
    // 失效条目（本机商家已被移除）可单独清理，无需作者登录。
    if (imports.isNotEmpty()) {
        Text("已导入食单", style = MaterialTheme.typography.titleMedium)
        imports.groupBy { it.workId }.values.forEach { entries ->
            val work = entries.first()
            val followed = activeFollows.firstOrNull { it.workId == work.workId }
            Text("${work.name} · ${work.author}", style = MaterialTheme.typography.titleMedium)
            Text("${work.school} ${work.campus}")
            if (followed == null) Text("仅导入 · 不提醒更新")
            if (catalogAvailable == true && works.none { it.id == work.workId }) {
                Text("原作已下架或不可见 · 本机已导入资料仍保留")
            }
            if (followed != null) {
                FollowedListInlineBlock(
                    followed = followed,
                    latest = works.firstOrNull { it.id == followed.workId },
                    busy = busy,
                    markersEnabled = prefs.catalogInAppMarkersEnabled && followed in pendingWorks,
                    onPreviewUpdate = {
                        runAction {
                            val latest = works.firstOrNull { it.id == followed.workId } ?: return@runAction
                            val delivery = container.campusListService.select(latest, latest.merchants.map { it.id })
                            preview = container.campusCatalogUpdateService.preview(followed, latest, delivery)
                            selection = CatalogUpdateSelection()
                        }
                    },
                    onUnfollow = {
                        runAction {
                            container.campusFollowStore.unfollow(followed.workId)
                            follows = container.campusFollowStore.list()
                            onMessage("已取消关注《${followed.name}》")
                        }
                    },
                )
            }
            entries.forEach { row ->
                val name = names[row.merchantId]
                if (name != null) {
                    TextButton(onClick = { onMerchant(row.merchantId) }) {
                        Text("$name · 第${row.contentVersion}版")
                    }
                } else {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            runAction {
                                container.database.catalogImportDao().delete(row.workId, row.entryId)
                                onMessage("已清理失效条目《${work.name}》")
                            }
                        },
                    ) { Text("清理失效条目 · 第${row.contentVersion}版") }
                }
            }
        }
    }
    // 仅关注、尚未导入本机的食单：接收后续版本提示，不落地本机条目；取消关注即可清理。
    val importedWorkIds = imports.map { it.workId }.toSet()
    val standaloneFollows = activeFollows.filter { it.workId !in importedWorkIds }
    if (standaloneFollows.isNotEmpty()) {
        Text("仅关注食单", style = MaterialTheme.typography.titleMedium)
        Text("只关注、未导入本机；可预览后续版本或取消关注，无需登录作者账号。", style = MaterialTheme.typography.bodySmall)
        standaloneFollows.forEach { followed ->
            val latest = works.firstOrNull { it.id == followed.workId }
            Text("${followed.name} · ${followed.author}", style = MaterialTheme.typography.titleMedium)
            Text("${followed.school} ${followed.campus}")
            FollowedListInlineBlock(
                followed = followed,
                latest = latest,
                busy = busy,
                markersEnabled = prefs.catalogInAppMarkersEnabled && followed in pendingWorks,
                onPreviewUpdate = {
                    runAction {
                        val latestWork = latest ?: return@runAction
                        val delivery = container.campusListService.select(latestWork, latestWork.merchants.map { it.id })
                        preview = container.campusCatalogUpdateService.preview(followed, latestWork, delivery)
                        selection = CatalogUpdateSelection()
                    }
                },
                onUnfollow = {
                    runAction {
                        container.campusFollowStore.unfollow(followed.workId)
                        follows = container.campusFollowStore.list()
                        onMessage("已取消关注《${followed.name}》")
                    }
                },
            )
        }
    }
    if (pending.isNotEmpty()) {
        Text("待处理", style = MaterialTheme.typography.titleMedium)
        Text(
            "中断导入或版本更高的分享保留在这里；可继续续接预览，失效项可单独清理，无需登录作者账号。",
            style = MaterialTheme.typography.bodySmall,
        )
        pending.forEach { entry ->
            PendingImportRow(
                entry = entry,
                store = pendingStore,
                busy = busy,
                resumeLabel = { row ->
                    if (row.info?.isOnlineRevision == true) {
                        "继续导入 ${row.name} · 第${checkNotNull(row.info?.catalog).contentVersion}版"
                    } else {
                        "继续导入 ${row.name}"
                    }
                },
                onResume = { onResumePending(entry) },
                onDiscard = {
                    runAction {
                        pendingStore.discard(entry)
                        reloadPending()
                    }
                },
            )
        }
    }
    if (imports.isEmpty() && standaloneFollows.isEmpty() && pending.isEmpty() && pendingCodes.isEmpty()) {
        Text("尚未从目录导入食单。")
    }
}

/** 追更记录的模式 / 范围 / 采纳版本 / 历史 / 更新提醒与取消关注操作块。 */
@Composable
private fun FollowedListInlineBlock(
    followed: FollowedList,
    latest: CatalogWork?,
    busy: Boolean,
    markersEnabled: Boolean,
    onPreviewUpdate: () -> Unit,
    onUnfollow: () -> Unit,
) {
    Text(
        "${followModeLabel(followed.mode)} · ${followScopeLabel(followed.scope)} · 已采用第${followed.adoptedVersion}版",
    )
    followed.history.lastOrNull()?.let { last ->
        val applied = (last.added + last.updated.map { "修改 $it" }).takeIf { it.isNotEmpty() }?.joinToString("、").orEmpty()
        Text("上次采纳：第${last.fromVersion}版 → 第${last.toVersion}版${if (applied.isNotBlank()) "，$applied" else ""}")
    }
    if (markersEnabled && latest != null && followed.hasUpdate(latest.contentVersion)) {
        Text(if (latest.contentVersion == followed.adoptedVersion) "本版还有未采纳的变化" else "发现更新 · 第${latest.contentVersion}版")
        Button(enabled = !busy, onClick = onPreviewUpdate) { Text("查看更新") }
    } else if (latest != null && latest.contentVersion > followed.adoptedVersion && !followed.isSkipped(latest.contentVersion)) {
        TextButton(enabled = !busy, onClick = onPreviewUpdate) { Text("手动核对差异") }
    } else if (latest != null && latest.contentVersion == followed.adoptedVersion &&
        followed.mode != FollowMode.FOLLOW_ONLY) {
        TextButton(enabled = !busy, onClick = onPreviewUpdate) { Text(if (followed.pendingChanges) "核对剩余变化" else "核对联系方式") }
    }
    TextButton(enabled = !busy, onClick = onUnfollow) { Text("取消关注") }
}

@Composable
private fun CatalogSettingToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange)
    }
}

private fun followModeLabel(mode: FollowMode): String = when (mode) {
    FollowMode.FOLLOW_ONLY -> "仅关注"
    FollowMode.FOLLOW_AND_IMPORT -> "导入并关注"
    FollowMode.IMPORT_ONLY -> "仅导入"
}

private fun followScopeLabel(scope: FollowScope): String = when (scope.kind) {
    FollowScopeKind.WHOLE_WORK -> "整份食单"
    FollowScopeKind.SELECTED_ENTRIES -> "所选 ${scope.entryIds.size} 家"
    FollowScopeKind.SELECTED_DISHES -> "所选 ${scope.dishes.size} 个单品"
}

/** 待处理分享条目行：失效项只提供清理；其余提供续接预览与放弃，续接由调用方路由到既有差异预览。 */
@Composable
private fun PendingImportRow(
    entry: PendingListImports.Entry,
    store: PendingListImports,
    busy: Boolean,
    resumeLabel: (PendingListImports.Entry) -> String,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                pendingReasonLabel(entry, store),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entry.isInvalid) {
            TextButton(enabled = !busy, onClick = onDiscard) { Text("清理失效项") }
        } else {
            TextButton(enabled = !busy, onClick = onResume) { Text(resumeLabel(entry)) }
            TextButton(enabled = !busy, onClick = onDiscard) { Text("放弃") }
        }
    }
}

private fun pendingReasonLabel(entry: PendingListImports.Entry, imports: PendingListImports): String = when {
    entry.isInvalid -> "文件已损坏或无法识别，可清理后请对方重新分享"
    imports.needsUpgrade(entry.info!!) -> "分享者版本更高，需要升级今吃后继续"
    entry.info!!.reason == PENDING_REASON_OFFLINE -> "暂时无法联网，恢复网络后从这里重新校验"
    else -> "待处理的食单分享"
}

private fun noticeFieldLabel(field: String): String = when (field) {
    "wechatId" -> "微信号"
    "phone" -> "电话"
    "joinInstructions" -> "文字说明"
    "qrBase64" -> "二维码（已停用）"
    else -> field
}

/**
 * 食单更新差异预览与逐项采纳对话框（spec 104–108、140）。
 *
 * 按作者、作品与新旧值集中展示新增、修改、冲突、移除；冲突字段本机已有改动，
 * 一律保留本机，不提供采纳勾选。本机商家、备注与群绑定在移除时始终保留。
 */
@Composable
internal fun CatalogUpdateDialog(
    preview: CatalogUpdatePreview,
    selection: CatalogUpdateSelection,
    busy: Boolean,
    error: String?,
    onSelectionChange: (CatalogUpdateSelection) -> Unit,
    onApply: () -> Unit,
    onSkip: (() -> Unit)? = null,
    onCancel: () -> Unit,
) {
    Dialog(onDismissRequest = { if (!busy) onCancel() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(12.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "《${preview.work.name}》· ${preview.work.author} · 第${preview.baselineVersion}版 → 第${preview.latest.contentVersion}版",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "新增 ${preview.summary.added} · 修改 ${preview.summary.updated} · 冲突 ${preview.summary.conflicts} · 移除 ${preview.summary.removed}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("原版次与本机记录逐一比对；只采纳勾选的条目或字段，未勾选的不改动本机，作者移除的商家不会删除本机资料。")

                if (preview.hasChanges) {
                    val safe = preview.safeSelection()
                    TextButton(enabled = !busy && !safe.isEmpty, onClick = {
                        onSelectionChange(safe)
                    }) { Text("采纳全部无冲突项（选中后确认）") }
                    Text("联系方式需单独勾选。确认移除只结束追更，本机资料、备注和绑定均保留。")
                }
                preview.added.forEach { (id, merchant) ->
                    if (id in preview.blockedAdditions) {
                        Text("新增 · ${merchant.name} 与本机资料重复或需核对，不自动关联", color = MaterialTheme.colorScheme.error)
                        return@forEach
                    }
                    val checked = id in selection.addedEntryIds
                    Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                        onSelectionChange(selection.copy(addedEntryIds = if (it) selection.addedEntryIds + id else selection.addedEntryIds - id))
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, null)
                        Text("新增 · ${merchant.name}")
                    }
                }

                preview.updated.forEach { entry ->
                    Text("修改 · ${entry.name}", style = MaterialTheme.typography.bodyLarge)
                    val safeFields = preview.safeSelection().updatedFields[entry.entryId].orEmpty()
                    if (safeFields.size > 1) {
                        TextButton(enabled = !busy, onClick = {
                            val fields = selection.updatedFields[entry.entryId].orEmpty() + safeFields
                            onSelectionChange(selection.copy(updatedFields = selection.updatedFields + (entry.entryId to fields)))
                        }) { Text("选中这家无冲突项") }
                    }
                    entry.cleanChanges.forEach field@{ change ->
                        if (change.field !in CampusCatalogUpdateService.SUPPORTED_UPDATE_FIELDS) {
                            Text("${change.field.label}：${change.oldValue} → ${change.newValue}（需手动核对）")
                            return@field
                        }
                        val fields = selection.updatedFields[entry.entryId].orEmpty()
                        val checked = change.field in fields
                        Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                            val next = if (it) fields + change.field else fields - change.field
                            onSelectionChange(selection.copy(updatedFields = selection.updatedFields + (entry.entryId to next)))
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, null)
                            Text("${change.field.label}：${change.oldValue} → ${change.newValue}")
                        }
                    }
                    entry.conflictFields.forEach { change ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = false, null, enabled = false)
                            Text(
                                "冲突 · ${change.field.label}：${change.oldValue} → ${change.newValue}（本机已修改，保留本机）" +
                                    change.localValue?.let { " 本机：$it" }.orEmpty() + "",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                preview.removed.forEach { entry ->
                    val checked = entry.entryId in selection.removedEntryIds
                    Row(Modifier.fillMaxWidth().toggleable(checked, !busy, Role.Checkbox) {
                        onSelectionChange(selection.copy(removedEntryIds = if (it) selection.removedEntryIds + entry.entryId else selection.removedEntryIds - entry.entryId))
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, null)
                        Text("原食单已移除 · ${entry.name}（本机商家与群绑定始终保留）")
                    }
                }

                val contacts = preview.updated.filter {
                    ShareableField.CONTACTS in selection.updatedFields[it.entryId].orEmpty()
                }
                if (contacts.isNotEmpty()) {
                    Text("仅重新获取《${preview.work.name}》第${preview.latest.contentVersion}版以下商家的联系方式：" +
                        contacts.joinToString("、") { "${it.name}（${it.entryId}）" })
                }
                if (!preview.hasChanges) Text("这一版与原版次内容一致。")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy && !selection.isEmpty, onClick = onApply) { Text(if (selection.updatedFields.values.any { ShareableField.CONTACTS in it })
                        "确认获取所选联系方式并采纳" else "采纳所选更新") }
                    TextButton(enabled = !busy, onClick = onCancel) { Text("稍后") }
                }
                if (onSkip != null && preview.hasChanges) {
                    TextButton(enabled = !busy, onClick = onSkip) { Text("跳过本版") }
                }
            }
        }
    }
}
