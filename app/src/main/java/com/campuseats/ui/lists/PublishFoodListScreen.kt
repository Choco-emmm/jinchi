package com.campuseats.ui.lists

import com.campuseats.campus.authorTakedown

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.campus.AuthorAccount
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.CampusScopeTarget
import com.campuseats.campus.CampusServiceError
import com.campuseats.campus.formatCampusValidationError
import com.campuseats.campus.ContactRestriction
import com.campuseats.campus.FeedbackItem
import com.campuseats.campus.GuangzhouUniversityTown
import com.campuseats.campus.REGION_GZ_UNIVERSITY_TOWN
import com.campuseats.campus.SCOPE_ANYWHERE
import com.campuseats.campus.SCOPE_MULTI_CAMPUS
import com.campuseats.campus.SCOPE_REGION
import com.campuseats.campus.SCOPE_SINGLE_CAMPUS
import com.campuseats.campus.UNIVERSITY_TOWN_CAMPUS
import com.campuseats.campus.contactRestrictions
import com.campuseats.campus.feedback
import com.campuseats.campus.adoptFeedback
import com.campuseats.campus.handleFeedback
import com.campuseats.ui.settings.AuthorFeedbackSection
import com.campuseats.campus.submit
import com.campuseats.campus.works
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.ui.components.JinchiCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 分享、备份与首次公开投稿页（C05 · #647）：
 * - 明确区分「私下分享」「备份导出」「公开投稿」，仅公开投稿需要邮箱登录。
 * - 支持全部 4 种适用范围（单校区 / 多校区 / 地域 / 不限地点）。
 * - 公开摘要与派生出处预览，严格剥离私人群聊、私有字段与联系人二维码。
 * - 投稿前检查清单（无数字评分，常规缺失不阻断，绝不绕过停用联系方式限制）。
 * - 清晰说明首次投稿需审核的原因，支持查看审核进度、打开已发布作品、退回后回原草稿修改重提。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PublishFoodListScreen(
    initialDraft: CampusListDraft,
    account: AuthorAccount,
    initialWork: AuthorWork? = null,
    localPendingSyncCount: Int = 0,
    onBack: () -> Unit,
    onUpdateDraft: suspend (CampusListDraft) -> Unit,
    onPrivateShare: (CampusListDraft) -> Unit,
    onBackupExport: (CampusListDraft) -> Unit,
    onResumeEdit: (CampusListDraft) -> Unit,
    onJumpToFix: (targetId: String, draft: CampusListDraft) -> Unit = { _, d -> onResumeEdit(d) },
    onWorkSubmitted: suspend (owner: String, draft: CampusListDraft, submitted: AuthorWork) -> Unit = { _, _, _ -> },
    onWorkStatusLoaded: suspend (owner: String, work: AuthorWork) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val author by account.author.collectAsState()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var draft by remember(initialDraft.id) { mutableStateOf(initialDraft) }
    var activeWork by remember(initialDraft.id, initialWork?.id) { mutableStateOf(initialWork) }
    var selectedContacts by remember(initialDraft.id) {
        mutableStateOf(defaultSelectedContacts(initialDraft, initialWork))
    }
    var restrictions by remember(initialDraft.id) { mutableStateOf<List<ContactRestriction>>(emptyList()) }
    var feedbackItems by remember(initialDraft.id) { mutableStateOf<List<FeedbackItem>>(emptyList()) }
    var refreshSignal by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }
    var showLoginDialog by remember { mutableStateOf(false) }
    val saveLock = remember(initialDraft.id) { Mutex() }
    suspend fun save(snapshot: CampusListDraft) = saveLock.withLock { onUpdateDraft(snapshot) }
    var showFeedback by remember { mutableStateOf(false) }
    var handlingFeedback by remember { mutableStateOf<String?>(null) }
    var feedbackMessage by remember { mutableStateOf("") }
    var showPublishedViewer by remember { mutableStateOf(false) }

    // 状态卡位于顶部，公开投稿按钮位于底部。结果出现时切回状态卡。
    LaunchedEffect(statusMessage, errorMessage) {
        if (statusMessage.isNotBlank() || errorMessage.isNotBlank()) listState.scrollToItem(1)
    }

    // 同步当前作者对应的云端状态、停用联系方式与待处理反馈
    LaunchedEffect(author?.id, draft.workId, activeWork?.id, refreshSignal) {
        val currentAuthor = author ?: return@LaunchedEffect
        if (draft.owner != null && draft.owner != currentAuthor.id) return@LaunchedEffect
        val targetWorkId = draft.workId ?: activeWork?.id
        if (targetWorkId != null) runCatching {
            val mine = account.works(currentAuthor.id)
            mine.firstOrNull { it.id == targetWorkId }?.let { matched ->
                activeWork = matched
                if (matched.status != "pending") statusMessage = ""
                // 首次审核通过后，许可在第一版上发起修订；保留审核期间的本机编辑和条目标识。
                if (matched.status == "published" && draft.baseVersion == 0 && matched.contentVersion == 1) {
                    draft = draft.copy(baseVersion = 1, hasRevisionDetails = true)
                    save(draft)
                }
                onWorkStatusLoaded(currentAuthor.id, matched)
            }
        }.onFailure {
            if (it is CancellationException) throw it
            errorMessage = "暂时无法刷新审核进度，请稍后重试。"
        }
        runCatching {
            restrictions = account.contactRestrictions(currentAuthor.id).restrictions
        }.onFailure { if (it is CancellationException) throw it }
        if (targetWorkId != null) {
            runCatching { feedbackItems = account.feedback(currentAuthor.id) }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    val authorNickname = author?.nickname.orEmpty()
    val preview = remember(draft, authorNickname, selectedContacts) {
        buildPublicSubmissionPreview(
            draft = draft,
            authorNickname = authorNickname,
            selectedContactsByMerchantKey = selectedContacts,
        )
    }
    val checklist = remember(
        draft,
        selectedContacts,
        activeWork,
        feedbackItems,
        restrictions,
        localPendingSyncCount,
        authorNickname,
    ) {
        evaluatePublishChecklist(
            draft = draft,
            selectedContactsByMerchantKey = selectedContacts,
            existingWork = activeWork,
            pendingFeedback = feedbackItems,
            contactRestrictions = restrictions,
            localPendingSyncCount = localPendingSyncCount,
            authorNickname = authorNickname,
        )
    }
    val statusSummary = remember(draft, activeWork) {
        mapWorkToPublishStatus(draft, activeWork)
    }

    val reviewLocked = activeWork?.status == "pending" ||
        (activeWork?.status == "removed" && activeWork?.authorTakedown != true)
    val ownerMismatch = author != null && draft.owner != null && author?.id != draft.owner
    val canSubmit = !busy && !reviewLocked && !ownerMismatch &&
        (checklist.canSubmit || (author == null && checklist.blockers.all { it.id == "req_author" }))

    fun afterSave(snapshot: CampusListDraft, action: () -> Unit = {}) {
        scope.launch {
            try {
                save(snapshot)
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                errorMessage = "草稿保存失败，请检查存储空间后重试。"
            }
        }
    }

    val returnToEditor: () -> Unit = {
        if (!busy) {
            if (draft == initialDraft && !saveLock.isLocked) onBack() else afterSave(draft, onBack)
        }
    }
    BackHandler(onBack = returnToEditor)

    fun persistDraft(updated: CampusListDraft) {
        draft = updated
        afterSave(updated)
    }

    fun performPublicSubmit() {
        if (!canSubmit || busy) return
        val currentAuthor = author
        if (currentAuthor == null) {
            // 仅公开投稿需要登录；先本地落盘草稿，取消登录或离线均不丢失。
            afterSave(draft) { showLoginDialog = true }
            return
        }
        busy = true
        errorMessage = ""
        statusMessage = ""
        scope.launch {
            try {
                // 提交前确保最新编辑落盘
                save(draft)
                // 登录和预览异步加载可能尚未结束，提交前重新核验当前账号的停用项。
                val currentRestrictions = account.contactRestrictions(currentAuthor.id).restrictions
                restrictions = currentRestrictions
                if (!evaluatePublishChecklist(
                        draft, selectedContacts, contactRestrictions = currentRestrictions,
                        authorNickname = currentAuthor.nickname,
                    ).canSubmit
                ) {
                    errorMessage = "请先处理投稿前检查中标出的项目。"
                    return@launch
                }
                val submitDraft = if (activeWork != null && draft.workId == null) {
                    draft.copy(workId = activeWork!!.id, owner = currentAuthor.id)
                } else {
                    draft.copy(owner = currentAuthor.id)
                }
                val submitted = account.submit(currentAuthor.id, submitDraft, preview.submission)
                val linkedDraft = attachReturnedWorkToDraft(submitDraft, submitted, currentAuthor.id).copy(
                    entryIds = submitDraft.merchants.keys.zip(submitted.entryIds).toMap(),
                    hasRevisionDetails = true,
                )
                draft = linkedDraft
                activeWork = submitted
                save(linkedDraft)
                onWorkSubmitted(currentAuthor.id, linkedDraft, submitted)
                statusMessage = when (submitted.status) {
                    "published" -> "已发布第 ${submitted.contentVersion} 版，本机草稿已保留。"
                    else -> "已提交公开投稿，当前审核中；本机草稿已完整保留。"
                }
                refreshSignal++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val serviceError = failure as? CampusServiceError
                errorMessage = when (serviceError?.status) {
                    400 -> formatCampusValidationError(
                        error = serviceError,
                        merchants = preview.submission.merchants,
                        recommendations = preview.submission.recommendations,
                        suffix = "，草稿已保留",
                    )
                    401 -> {
                        showLoginDialog = true
                        "登录已失效，请重新登录；草稿已保留。"
                    }
                    409 -> "当前状态已变化，请先刷新审核进度；草稿已保留。"
                    else -> "当前网络不可用或提交未确认，本机草稿已完整保留，请稍后重试。"
                }
            } finally {
                busy = false
            }
        }
    }

    if (showFeedback) {
        fun resolve(item: FeedbackItem, action: String) {
            val owner = author?.id ?: return
            handlingFeedback = item.id
            scope.launch {
                try {
                    if (action == "adopt") {
                        val updated = draft.adoptFeedback(item)
                        save(updated)
                        draft = updated
                    }
                    val handled = account.handleFeedback(owner, item.id, action)
                    feedbackItems = feedbackItems.map { if (it.id == item.id) handled else it }
                    feedbackMessage = if (action == "adopt") "已采纳到草稿，请核对后再投稿。" else "已忽略。"
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    feedbackMessage = "暂时无法确认处理结果，请刷新后重试。"
                } finally {
                    handlingFeedback = null
                }
            }
        }
        AlertDialog(
            onDismissRequest = { if (handlingFeedback == null) showFeedback = false },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AuthorFeedbackSection(
                        items = feedbackItems.filter { it.workId == draft.workId },
                        handlingId = handlingFeedback,
                        message = feedbackMessage,
                        onAdopt = { resolve(it, "adopt") },
                        onIgnore = { resolve(it, "ignore") },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showFeedback = false }, enabled = handlingFeedback == null) {
                    Text("返回核对")
                }
            },
        )
    }

    if (showLoginDialog) {
        PublishEmailLoginDialog(
            account = account,
            onDismissCancel = {
                showLoginDialog = false
                statusMessage = "已取消登录，本机草稿已完整保留，可继续私下分享或备份导出。"
            },
            onLoginSuccess = {
                showLoginDialog = false
                refreshSignal++
                errorMessage = ""
                statusMessage = "已登录，请核对公开内容后确认投稿。"
            },
        )
    }

    val publishedWork = activeWork
    if (showPublishedViewer && publishedWork != null && publishedWork.status == "published") {
        PublishedWorkViewerDialog(
            work = publishedWork,
            onDismiss = { showPublishedViewer = false },
        )
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("publish_food_list_screen"),
        topBar = {
            TopAppBar(
                title = { Text("分享与发布") },
                navigationIcon = {
                    IconButton(
                        onClick = returnToEditor,
                        enabled = !busy,
                        modifier = Modifier.testTag("publish_screen_back"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("publish_food_list_scroll"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. 明确区分三类去向：私下分享 / 备份导出 / 公开投稿
            item(key = "channel_separation") {
                JinchiCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("publish_channel_separation"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "选择分享或发布方式",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "私下分享和备份导出无需登录，也不会公开上架；只有「公开投稿」需要邮箱登录并经过审核。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { afterSave(draft) { onPrivateShare(draft) } },
                                enabled = !busy,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("publish_private_share_btn"),
                            ) {
                                Text("私下分享")
                            }
                            OutlinedButton(
                                onClick = { afterSave(draft) { onBackupExport(draft) } },
                                enabled = !busy,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("publish_backup_export_btn"),
                            ) {
                                Text("备份导出")
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "公开投稿前请核对下方信息。取消登录或离线时，草稿仍在本机。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }

            // 2. 当前审核/发布进度卡片
            if (activeWork != null || statusMessage.isNotBlank() || errorMessage.isNotBlank()) {
                item(key = "status_card") {
                    JinchiCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("publish_status_card"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = statusSummary.headline,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = when (statusSummary.stage) {
                                        PublishWorkStage.PUBLISHED -> MaterialTheme.colorScheme.primaryContainer
                                        PublishWorkStage.RETURNED, PublishWorkStage.REMOVED -> MaterialTheme.colorScheme.errorContainer
                                        else -> MaterialTheme.colorScheme.secondaryContainer
                                    },
                                    modifier = Modifier.testTag("publish_status_pill"),
                                ) {
                                    Text(
                                        text = statusSummary.stage.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Text(
                                text = statusSummary.explanation,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            statusSummary.returnReason?.let { reason ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("publish_return_reason"),
                                ) {
                                    Text(
                                        text = "退回原因：$reason",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            }
                            if (statusMessage.isNotBlank()) {
                                Text(
                                    text = statusMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.testTag("publish_status_message"),
                                )
                            }
                            if (errorMessage.isNotBlank()) {
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag("publish_submit_error"),
                                )
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (author != null && activeWork != null) {
                                    TextButton(
                                        onClick = {
                                            errorMessage = ""
                                            refreshSignal++
                                        },
                                        enabled = !busy,
                                        modifier = Modifier.testTag("publish_refresh_status_btn"),
                                    ) {
                                        Text("刷新审核进度")
                                    }
                                }
                                if (statusSummary.canOpenPublished) {
                                    Button(
                                        onClick = { showPublishedViewer = true },
                                        enabled = !busy,
                                        modifier = Modifier.testTag("publish_view_published_btn"),
                                    ) {
                                        Text("查看已发布作品")
                                    }
                                }
                                if (statusSummary.canResumeReturnEdit && activeWork != null) {
                                    Button(
                                        onClick = {
                                            val resumed = attachReturnedWorkToDraft(draft, activeWork!!, author?.id)
                                            afterSave(resumed) { onResumeEdit(resumed) }
                                        },
                                        enabled = !busy,
                                        modifier = Modifier.testTag("publish_resume_return_edit_btn"),
                                    ) {
                                        Text("返回原草稿修改")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. 首次投稿审核原因说明
            if (activeWork == null || activeWork?.contentVersion == 0) {
                item(key = "first_review_notice") {
                    JinchiCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("publish_first_review_notice"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "为什么首次公开投稿需要审核？",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = FIRST_SUBMISSION_REVIEW_EXPLANATION,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 4. 适用范围选择（4 种范围）
            item(key = "scope_section") {
                PublishScopeSection(
                    draft = draft,
                    busy = busy,
                    onDraftChange = { persistDraft(it) },
                )
            }

            // 5. 公开基础信息
            item(key = "meta_section") {
                JinchiCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("publish_meta_section"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "公开信息",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedTextField(
                            value = draft.name,
                            onValueChange = { persistDraft(draft.copy(name = it, titleCustomized = true)) },
                            label = { Text("食单标题") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("publish_input_title"),
                        )
                        OutlinedTextField(
                            value = draft.author,
                            onValueChange = { persistDraft(draft.copy(author = it)) },
                            label = { Text("公开署名") },
                            placeholder = { Text(authorNickname.ifBlank { "例如，大学城干饭人" }) },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("publish_input_author"),
                        )
                        OutlinedTextField(
                            value = draft.note,
                            onValueChange = { persistDraft(draft.copy(note = it)) },
                            label = { Text("食单简介（可选）") },
                            minLines = 2,
                            maxLines = 4,
                            enabled = !busy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("publish_input_note"),
                        )
                    }
                }
            }

            // 6. 公开摘要、派生出处与隐私脱敏预览（含联系方式逐项勾选）
            item(key = "preview_section") {
                PublicSummaryPreviewCard(
                    draft = draft,
                    preview = preview,
                    selectedContacts = selectedContacts,
                    busy = busy,
                    onToggleContact = { localKey, contact, checked ->
                        val current = selectedContacts[localKey].orEmpty()
                        val next = if (checked) current + contact else current - contact
                        selectedContacts = selectedContacts + (localKey to next)
                    },
                )
            }

            // 7. 投稿前检查清单（无数字评分）
            item(key = "checklist_section") {
                PublishChecklistCard(
                    report = checklist,
                    busy = busy,
                    onJumpToFix = { targetId ->
                        scope.launch {
                            val start = 1 +
                                (if (activeWork != null || statusMessage.isNotBlank() || errorMessage.isNotBlank()) 1 else 0) +
                                (if (activeWork == null || activeWork?.contentVersion == 0) 1 else 0)
                            when {
                                targetId.startsWith("feedback:") -> showFeedback = true
                                targetId == "scope" -> listState.animateScrollToItem(start)
                                targetId == "meta" -> listState.animateScrollToItem(start + 1)
                                targetId.startsWith("contact:") -> listState.animateScrollToItem(start + 2)
                                else -> afterSave(draft) { onJumpToFix(targetId, draft) }
                            }
                        }
                    },
                )
            }

            // 8. 公开投稿提交操作
            item(key = "submit_section") {
                JinchiCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("publish_submit_section"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val accountHint = if (author != null) {
                            "当前已登录作者：${author!!.nickname}（公开投稿将使用此账号追踪审核进度）"
                        } else {
                            "当前未登录：点击公开投稿后将弹出邮箱验证码登录，取消或离线不会丢失草稿。"
                        }
                        Text(
                            text = accountHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val submitLabel = when {
                            busy -> "提交中…"
                            ownerMismatch -> "请使用原作者账号"
                            activeWork?.status == "pending" -> "审核中，请勿重复提交"
                            activeWork?.authorTakedown == true -> "重新投稿审核"
                            activeWork?.status == "removed" -> "已下架，暂不可提交"
                            draft.restoredFromVersion != null -> "确认提交恢复稿审核"
                            author == null -> "邮箱登录后核对投稿"
                            activeWork?.status == "returned" -> "重新提交审核"
                            draft.baseVersion > 0 -> "提交公开修订"
                            else -> "公开投稿"
                        }
                        Button(
                            onClick = { performPublicSubmit() },
                            enabled = canSubmit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("publish_submit_btn"),
                        ) {
                            Text(submitLabel)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PublishScopeSection(
    draft: CampusListDraft,
    busy: Boolean,
    onDraftChange: (CampusListDraft) -> Unit,
) {
    var multiSchoolInput by remember { mutableStateOf("") }
    var multiCampusInput by remember { mutableStateOf("") }

    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("publish_scope_section"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "适用范围",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val options = listOf(
                    SCOPE_SINGLE_CAMPUS to "单校区",
                    SCOPE_MULTI_CAMPUS to "多校区",
                    SCOPE_REGION to "地域",
                    SCOPE_ANYWHERE to "不限地点",
                )
                options.forEach { (kind, label) ->
                    FilterChip(
                        selected = draft.scopeKind == kind,
                        onClick = {
                            if (!busy) {
                                val next = when (kind) {
                                    SCOPE_REGION -> draft.copy(
                                        scopeKind = kind,
                                        region = draft.region.ifBlank { REGION_GZ_UNIVERSITY_TOWN },
                                    )
                                    else -> draft.copy(scopeKind = kind)
                                }
                                onDraftChange(next)
                            }
                        },
                        label = { Text(label) },
                        modifier = Modifier.testTag("publish_scope_$kind"),
                    )
                }
            }

            when (draft.scopeKind) {
                SCOPE_SINGLE_CAMPUS -> {
                    OutlinedTextField(
                        value = draft.school,
                        onValueChange = { onDraftChange(draft.copy(school = it)) },
                        label = { Text("学校全称") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("publish_scope_school"),
                    )
                    OutlinedTextField(
                        value = draft.campus,
                        onValueChange = { onDraftChange(draft.copy(campus = it)) },
                        label = { Text("校区") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("publish_scope_campus"),
                    )
                }
                SCOPE_MULTI_CAMPUS -> {
                    Text(
                        text = "多校区至少选择 2 个校区（已选 ${draft.scopeTargets.distinct().size} 个）：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (draft.scopeTargets.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            draft.scopeTargets.distinct().forEach { target ->
                                FilterChip(
                                    selected = true,
                                    onClick = {
                                        if (!busy) {
                                            onDraftChange(draft.copy(scopeTargets = draft.scopeTargets - target))
                                        }
                                    },
                                    label = { Text("${target.school}·${target.campus} ×") },
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = multiSchoolInput,
                            onValueChange = { multiSchoolInput = it },
                            label = { Text("学校") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("publish_multi_school"),
                        )
                        OutlinedTextField(
                            value = multiCampusInput,
                            onValueChange = { multiCampusInput = it },
                            label = { Text("校区") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("publish_multi_campus"),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val s = multiSchoolInput.trim()
                                val c = multiCampusInput.trim()
                                if (s.isNotEmpty() && c.isNotEmpty()) {
                                    val nextTarget = CampusScopeTarget(s, c)
                                    onDraftChange(draft.copy(scopeTargets = (draft.scopeTargets + nextTarget).distinct()))
                                    multiSchoolInput = ""
                                    multiCampusInput = ""
                                }
                            },
                            enabled = !busy && multiSchoolInput.isNotBlank() && multiCampusInput.isNotBlank(),
                            modifier = Modifier.testTag("publish_multi_add"),
                        ) {
                            Text("添加校区")
                        }
                        TextButton(
                            onClick = {
                                val quick = listOf(
                                    CampusScopeTarget(GuangzhouUniversityTown.schools[0], UNIVERSITY_TOWN_CAMPUS),
                                    CampusScopeTarget(GuangzhouUniversityTown.schools[1], UNIVERSITY_TOWN_CAMPUS),
                                )
                                onDraftChange(draft.copy(scopeTargets = (draft.scopeTargets + quick).distinct()))
                            },
                            enabled = !busy,
                            modifier = Modifier.testTag("publish_multi_quick_ut"),
                        ) {
                            Text(GuangzhouUniversityTown.schools.take(2).joinToString("、") + "（大学城）")
                        }
                    }
                }
                SCOPE_REGION -> {
                    FilterChip(
                        selected = draft.region == REGION_GZ_UNIVERSITY_TOWN,
                        onClick = {
                            if (!busy) {
                                onDraftChange(draft.copy(region = REGION_GZ_UNIVERSITY_TOWN))
                            }
                        },
                        label = { Text("广州大学城") },
                        modifier = Modifier.testTag("publish_region_gz_ut"),
                    )
                    Text(
                        text = "地域范围仅用于同区域发现，不承诺所有商家都能跨校区配送。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SCOPE_ANYWHERE -> {
                    Text(
                        text = "不限地点：无需绑定学校或校区，适合零食品牌、通用外卖或全国连锁推荐。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PublicSummaryPreviewCard(
    draft: CampusListDraft,
    preview: PublicSubmissionPreview,
    selectedContacts: Map<String, Set<RulePackContact>>,
    busy: Boolean,
    onToggleContact: (String, RulePackContact, Boolean) -> Unit,
) {
    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("publish_preview_section"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "将要公开的内容",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "适用范围：${preview.scopeSummary}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "公开条目：${preview.merchantCount} 家商家 · ${preview.recommendationCount} 条推荐 · 已勾选 ${preview.selectedContactCount} 条文字联系方式",
                style = MaterialTheme.typography.bodySmall,
            )
            preview.sourceOriginText?.let { origin ->
                Text(
                    text = origin,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("publish_source_origin"),
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("publish_privacy_strip_summary"),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "以下内容不会上传",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "• 私人群聊和渠道记录（${preview.strippedChannelCount} 项）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "• 联系人二维码（${preview.strippedQrCount} 项）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "• 本机菜单和场所关联编号（${preview.strippedPrivateLinkCount} 项）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            preview.submission.merchants.forEach { merchant ->
                Text(listOf(merchant.name, merchant.publicIntro.orEmpty(), merchant.location.orEmpty(),
                    merchant.pickupPoints.joinToString("、"), merchant.ruleNote.orEmpty())
                    .filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            }
            preview.submission.recommendations.forEach { rec ->
                Text(listOf(rec.name, rec.merchantName, rec.placeName, rec.priceText, rec.reason)
                    .filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
            if (draft.merchants.values.any { m -> m.contacts.any { it.hasPublicTextField() } }) {
                HorizontalDivider()
                Text(
                    text = "只勾选已获授权公开的文字联系方式",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                )
                draft.merchants.forEach { (localKey, merchant) ->
                    val available = merchant.contacts.distinct().filter { it.hasPublicTextField() }
                    if (available.isNotEmpty()) {
                        Text(
                            text = merchant.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        val chosen = selectedContacts[localKey].orEmpty()
                        available.forEachIndexed { idx, contact ->
                            val isChecked = contact in chosen
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    enabled = !busy,
                                    onCheckedChange = { onToggleContact(localKey, contact, it) },
                                    modifier = Modifier.testTag("publish_contact_${localKey}_$idx"),
                                )
                                val desc = buildList {
                                    if (contact.wechatId.isNotBlank()) add("微信号 ${contact.wechatId}")
                                    if (contact.phone.isNotBlank()) add("电话 ${contact.phone}")
                                    if (contact.joinInstructions.isNotBlank()) add("说明 ${contact.joinInstructions}")
                                }.joinToString(" · ")
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PublishChecklistCard(
    report: PublishChecklistReport,
    busy: Boolean,
    onJumpToFix: (String) -> Unit,
) {
    JinchiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("publish_checklist_section"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "投稿前检查清单",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "常规缺失项仅作提醒，不会阻止投稿；但已停用的联系方式和必要基础字段需先处理。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (report.items.isEmpty()) {
                Text(
                    text = "各项检查均无提醒，可以直接提交公开投稿。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("publish_checklist_clean"),
                )
            } else {
                report.items.forEach { item ->
                    val isBlocker = item.severity == PublishCheckSeverity.BLOCKER
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isBlocker) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("publish_check_item_${item.id}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = (if (isBlocker) "【需处理】" else "【提醒】") + item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isBlocker) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                Text(
                                    text = item.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isBlocker) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            TextButton(
                                onClick = { onJumpToFix(item.jumpTargetId) },
                                enabled = !busy,
                                modifier = Modifier.testTag("publish_check_jump_${item.id}"),
                            ) {
                                Text(item.actionLabel)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PublishEmailLoginDialog(
    account: AuthorAccount,
    onDismissCancel: () -> Unit,
    onLoginSuccess: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("publish_login_dialog"),
        onDismissRequest = { if (!busy) onDismissCancel() },
        title = { Text("公开投稿前请邮箱登录") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "仅公开投稿需要邮箱登录以追踪审核进度；取消登录或网络失败不会丢失你的本机草稿。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        code = ""
                    },
                    label = { Text("邮箱") },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("publish_login_email"),
                )
                TextButton(
                    onClick = {
                        busy = true
                        message = ""
                        scope.launch {
                            try {
                                account.sendCode(email)
                                message = "验证码已发送，10 分钟内有效。"
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                message = when ((failure as? CampusServiceError)?.reason) {
                                    "invalid_email" -> "请检查邮箱格式。"
                                    "wait" -> "请 1 分钟后再重新发送。"
                                    else -> "暂时无法发送验证码，草稿已保留。"
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy && email.isNotBlank(),
                    modifier = Modifier.testTag("publish_login_send_code"),
                ) {
                    Text("发送验证码")
                }
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit).take(6) },
                    label = { Text("6 位验证码") },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("publish_login_code"),
                )
                if (message.isNotBlank()) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("publish_login_message"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    busy = true
                    message = ""
                    scope.launch {
                        try {
                            account.login(email, code)
                            onLoginSuccess()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            message = when ((failure as? CampusServiceError)?.reason) {
                                "invalid_code" -> "验证码错误或已过期，请重试；草稿已保留。"
                                "invalid_email" -> "请检查邮箱格式。"
                                else -> "登录失败，请检查网络后重试；草稿已保留。"
                            }
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && email.isNotBlank() && code.length == 6,
                modifier = Modifier.testTag("publish_login_confirm"),
            ) {
                Text(if (busy) "登录中…" else "登录并核对")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissCancel,
                enabled = !busy,
                modifier = Modifier.testTag("publish_login_cancel"),
            ) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun PublishedWorkViewerDialog(
    work: AuthorWork,
    onDismiss: () -> Unit,
) {
    val content = work.content
    val scopeSummary = formatPublishScopeSummary(
        com.campuseats.campus.ListScope(
            kind = content.scopeKind ?: SCOPE_SINGLE_CAMPUS,
            school = content.school,
            campus = content.campus,
            targets = content.scopeTargets.orEmpty(),
            region = content.region.orEmpty(),
        ),
    )
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("publish_published_viewer"),
        onDismissRequest = onDismiss,
        title = { Text("已发布作品 · 第 ${work.contentVersion} 版") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = content.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "作者：${content.author} · $scopeSummary",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                content.derivedFrom?.let { origin ->
                    Text(
                        text = "派生自《${origin.name}》· ${origin.author} · 第${origin.version}版",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (content.note.isNotBlank()) {
                    Text(content.note, style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider()
                content.merchants.forEach { merchant ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(merchant.name, style = MaterialTheme.typography.titleSmall)
                        if (merchant.pickupPoints.isNotEmpty()) {
                            Text(
                                text = "取餐点：${merchant.pickupPoints.joinToString("、")}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        merchant.ruleNote?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                content.recommendations.forEach { rec ->
                    Text(
                        text = if (rec.priceText.isNotBlank()) "${rec.name} · ${rec.priceText}" else rec.name,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("publish_published_viewer_close"),
            ) {
                Text("关闭")
            }
        },
    )
}
