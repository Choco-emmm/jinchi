package com.campuseats.ui.settings

import com.campuseats.campus.takedownLabel

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*
import com.campuseats.campus.formatCampusValidationError
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.displayTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun validationFailureMessage(
    error: CampusServiceError?,
    merchants: List<com.campuseats.storage.backup.RulePackMerchant> = emptyList(),
    recommendations: List<com.campuseats.storage.backup.ListRecommendation> = emptyList(),
): String = formatCampusValidationError(
    error = error,
    merchants = merchants,
    recommendations = recommendations,
)

@Composable
internal fun PublicationSection(
    account: AuthorAccount,
    drafts: List<CampusListDraft>,
    onEdit: (CampusListDraft) -> Unit,
    onLogin: () -> Unit,
    refreshSignal: Int = 0,
    onWorksLoaded: suspend (String, List<AuthorWork>) -> Unit = { _, _ -> },
    onWorkSubmitted: suspend (String, CampusListDraft, AuthorWork) -> Unit = { _, _, _ -> },
    onFirstSubmission: ((CampusListDraft) -> Unit)? = null,
    onAdoptFeedback: suspend (String, AuthorWork, FeedbackItem) -> Unit = { _, _, _ -> },
) {
    val author by account.author.collectAsState()
    val active = author
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf<CampusListDraft?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    Text("投稿与审核", style = MaterialTheme.typography.titleMedium)
    drafts.filter { it.owner == null || it.owner == active?.id }.forEach { draft ->
        OutlinedButton(onClick = {
            if (onFirstSubmission != null && (draft.baseVersion == 0 || draft.restoredFromVersion != null)) {
                onFirstSubmission(draft)
            } else {
                chosen = draft
                if (active == null) onLogin()
            }
        }) {
            val action = when {
                draft.restoredFromVersion != null -> "核对恢复稿"
                draft.baseVersion > 0 -> "提交修订"
                draft.workId == null -> "投稿"
                else -> "重新投稿"
            }
            Text("$action · ${draft.displayTitle()}")
        }
    }
    if (active == null) return
    val owner = active.id
    var works by remember(owner) { mutableStateOf(emptyList<AuthorWork>()) }
    var message by remember(owner) { mutableStateOf("") }
    var restrictions by remember(owner) { mutableStateOf(emptyList<ContactRestriction>()) }
    var emailNotifications by remember(owner) { mutableStateOf(true) }
    var notificationsBusy by remember(owner) { mutableStateOf(false) }
    var restrictionsMessage by remember(owner) { mutableStateOf("") }
    var appealTarget by remember(owner) { mutableStateOf<ContactRestriction?>(null) }
    var feedbackItems by remember(owner) { mutableStateOf(emptyList<FeedbackItem>()) }
    var feedbackMessage by remember(owner) { mutableStateOf("") }
    var feedbackLoadFailed by remember(owner) { mutableStateOf(false) }
    var handlingFeedbackId by remember(owner) { mutableStateOf<String?>(null) }
    LaunchedEffect(owner, refresh, refreshSignal) {
        message = "正在读取投稿…"
        try {
            works = account.works(owner)
            onWorksLoaded(owner, works)
            message = if (works.isEmpty()) "暂无投稿" else ""
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "无法读取投稿，请重试。"
        }
    }
    LaunchedEffect(owner, refresh, refreshSignal) {
        try {
            val info = account.contactRestrictions(owner)
            restrictions = info.restrictions
            emailNotifications = info.emailNotifications
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            restrictions = emptyList()
        }
    }
    LaunchedEffect(owner, refresh, refreshSignal) {
        try {
            feedbackItems = account.feedback(owner)
            feedbackLoadFailed = false
            if (feedbackMessage.startsWith("无法读取")) feedbackMessage = ""
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            feedbackLoadFailed = true
            feedbackMessage = "无法读取食单反馈，请重试。"
        }
    }
    TextButton(onClick = { refresh++ }) { Text("刷新审核进度") }
    if (message.isNotBlank()) Text(message)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(
            checked = emailNotifications,
            enabled = !notificationsBusy,
            onCheckedChange = { next ->
                if (!notificationsBusy) {
                    notificationsBusy = true
                    restrictionsMessage = ""
                    scope.launch {
                        try {
                            emailNotifications = account.setEmailNotifications(owner, next)
                            restrictionsMessage = if (emailNotifications) "已开启邮件通知；食单反馈会发到你的登录邮箱。" else "已关闭邮件通知；停用与复核结果、食单反馈仍会保留在本页。"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            restrictionsMessage = "保存邮件通知偏好失败，请稍后重试。"
                        } finally {
                            notificationsBusy = false
                        }
                    }
                }
            },
            modifier = Modifier.testTag("author_email_notifications"),
        )
        Text("接收审核、停用、复核与食单反馈邮件通知")
    }
    if (restrictionsMessage.isNotBlank()) Text(restrictionsMessage)
    if (restrictions.isNotEmpty()) {
        Text("已停用的联系方式与复核", style = MaterialTheme.typography.titleSmall)
        Text(
            "仅停止列出的单项联系方式字段在线分发，同一商家的其他联系方式和规则继续保留。管理员不会向作者透露举报人信息。",
            style = MaterialTheme.typography.bodySmall,
        )
        restrictions.forEach { restriction ->
            key(owner, restriction.workId, restriction.entryId, restriction.field, restriction.ref) {
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("author_contact_restrictions"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "《${restriction.workName}》· ${restriction.merchantName} · " +
                            "${contactFieldLabel(restriction.field)} ${restriction.maskedValue}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val versions = if (restriction.versions.isEmpty()) "历史版本"
                    else "第 ${restriction.versions.joinToString("、")} 版"
                    Text("影响版本：$versions", style = MaterialTheme.typography.bodySmall)
                    Text("停用理由：${restriction.reason}", style = MaterialTheme.typography.bodySmall)
                    Text("后续建议：${restriction.nextStep}", style = MaterialTheme.typography.bodySmall)
                    val appeal = restriction.appeal
                    if (appeal != null) {
                        Text(
                            "最近复核：${appealStatusLabel(appeal.status)}" +
                                if (appeal.resolution.isNotBlank()) " · ${appeal.resolution}" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (appeal?.status != "pending" && appeal?.status != "approved") {
                        OutlinedButton(onClick = { appealTarget = restriction }) { Text("申请复核") }
                    }
                    val work = works.firstOrNull { it.id == restriction.workId }
                    if (work != null && (work.status == "published" || work.status == "returned")) {
                        OutlinedButton(onClick = { onEdit(work.correction(owner)) }) { Text("修订食单联系方式") }
                    }
                }
            }
        }
    }
    AuthorFeedbackSection(
        items = feedbackItems,
        handlingId = handlingFeedbackId,
        message = feedbackMessage,
        loadFailed = feedbackLoadFailed,
        onAdopt = { item ->
            if (handlingFeedbackId == null) {
                handlingFeedbackId = item.id
                feedbackMessage = ""
                scope.launch {
                    try {
                        val work = works.firstOrNull { it.id == item.workId }
                        if (work == null) {
                            feedbackMessage = "找不到对应食单，无法采纳到草稿。"
                        } else {
                            onAdoptFeedback(owner, work, item)
                            val updated = account.handleFeedback(owner, item.id, "adopt")
                            feedbackItems = feedbackItems.map { if (it.id == item.id) updated else it }
                            feedbackMessage = "已采纳到草稿；请在草稿中核对后按审核规则提交。"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        feedbackMessage = when ((e as? CampusServiceError)?.status) {
                            409 -> "这条反馈已处理，请刷新审核进度。"
                            404 -> "找不到该反馈或食单，请刷新后重试。"
                            else -> "采纳反馈失败，请重试。"
                        }
                    } finally {
                        handlingFeedbackId = null
                    }
                }
            }
        },
        onIgnore = { item ->
            if (handlingFeedbackId == null) {
                handlingFeedbackId = item.id
                feedbackMessage = ""
                scope.launch {
                    try {
                        val updated = account.handleFeedback(owner, item.id, "ignore")
                        feedbackItems = feedbackItems.map { if (it.id == item.id) updated else it }
                        feedbackMessage = "已忽略这条反馈。"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        feedbackMessage = when ((e as? CampusServiceError)?.status) {
                            409 -> "这条反馈已处理，请刷新审核进度。"
                            404 -> "找不到该反馈，请刷新后重试。"
                            else -> "忽略反馈失败，请重试。"
                        }
                    } finally {
                        handlingFeedbackId = null
                    }
                }
            }
        },
    )
    works.forEach { work ->
        key(owner, work.id, work.contentVersion, work.status) {
            var expanded by remember { mutableStateOf(false) }
            val label = when (work.status) {
                "pending" -> "待审核"
                "published" -> "已发布 · 第 ${work.contentVersion} 版"
                "returned" -> "已退回"
                "removed" -> work.takedownLabel ?: "已下架"
                else -> "未知状态"
            }
            OutlinedButton(onClick = { expanded = !expanded }) { Text("${work.content.name} · $label") }
            if (work.reason.isNotBlank()) Text(work.reason)
            if (expanded) {
                with(work.content) {
                    derivedFrom?.let { Text("派生自《${it.name}》· ${it.author} · 第${it.version}版") }
                    Text("$school · $campus · $author")
                    if (themes.isNotEmpty()) Text("主题：${themes.joinToString("、")}")
                    Text(note)
                    merchants.forEach { PublicMerchantCard(it) }
                }
                if (work.contentVersion > 0) {
                    if (work.status == "published") {
                        Button(onClick = { onEdit(work.correction(owner)) }) { Text("修订食单") }
                    } else if (work.removedBy != null) {
                        Text(work.nextStep)
                    } else if (work.status != "removed") {
                        Text("当前仍公开第 ${work.contentVersion} 版")
                    }
                    WorkHistory(account, owner, work)
                }
                if (work.status == "returned") {
                    Button(onClick = { onEdit(work.correction(owner)) }) { Text("修改退回稿") }
                }
            }
        }
    }
    chosen?.let { draft ->
        if (draft.owner == null || draft.owner == owner) {
            key(owner, draft.id) {
                SubmissionDialog(
                    initial = draft.forReview(active.nickname),
                    availableContacts = draft.merchants.values.map { it.contacts.distinct() },
                    draft = draft,
                    work = works.firstOrNull { it.id == draft.workId },
                    onDismiss = { chosen = null },
                ) {
                    val submitted = account.submit(owner, draft, it)
                    onWorkSubmitted(owner, draft, submitted)
                    chosen = null
                    refresh++
                }
            }
        }
    }
    appealTarget?.let { target ->
        key(owner, target.workId, target.entryId, target.field, target.ref) {
            ContactAppealDialog(
                restriction = target,
                onDismiss = { appealTarget = null },
            ) { note ->
                account.submitContactAppeal(owner, target, note)
                appealTarget = null
                restrictionsMessage = "已提交复核申请，等待管理员处理。"
                refresh++
            }
        }
    }
}

private fun contactFieldLabel(field: String): String = when (field) {
    "wechatId" -> "微信号"
    "phone" -> "电话"
    "joinInstructions" -> "文字说明"
    "qrBase64" -> "二维码（已停用）"
    else -> field
}

private fun appealStatusLabel(status: String): String = when (status) {
    "pending" -> "待管理员处理"
    "approved" -> "已批准恢复"
    "rejected" -> "已驳回"
    else -> status
}

@Composable
private fun ContactAppealDialog(
    restriction: ContactRestriction,
    onDismiss: () -> Unit,
    submit: suspend (String) -> Unit,
) {
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("申请复核联系方式") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("《${restriction.workName}》· ${restriction.merchantName}")
                Text("${contactFieldLabel(restriction.field)} ${restriction.maskedValue}")
                Text("停用理由：${restriction.reason}")
                Text("请说明复核理由或补充授权依据。管理员复核期间该联系方式继续保持停用；处理结果会通知你。")
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("复核说明（必填）") },
                    enabled = !busy,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().testTag("appeal_message"),
                )
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
        confirmButton = {
            Button(
                enabled = !busy && note.isNotBlank(),
                onClick = {
                    if (busy) return@Button
                    busy = true
                    error = ""
                    scope.launch {
                        try {
                            submit(note.trim())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = when ((e as? CampusServiceError)?.status) {
                                409 -> "已有待处理的复核申请，请刷新审核进度。"
                                400 -> "请填写 1–500 字的复核说明。"
                                else -> "提交复核申请失败，请稍后重试。"
                            }
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(if (busy) "提交中…" else "提交复核申请") }
        },
    )
}

@Composable
private fun SubmissionDialog(
    initial: Submission,
    availableContacts: List<List<RulePackContact>>,
    draft: CampusListDraft,
    work: AuthorWork?,
    onDismiss: () -> Unit,
    submit: suspend (Submission) -> Unit,
) {
    var content by remember { mutableStateOf(initial) }
    var selectedContacts by remember {
        mutableStateOf(availableContacts.mapIndexed { index, contacts -> index to contacts.toSet() }.toMap())
    }
    var extraContacts by remember { mutableStateOf<Map<Int, Set<RulePackContact>>>(emptyMap()) }
    var expandedIndexes by remember { mutableStateOf(emptySet<Int>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val baseVersion = draft.baseVersion
    val snapshot = content.copy(
        school = content.school.trim(),
        campus = content.campus.trim(),
        merchants = content.merchants.mapIndexed { index, merchant ->
            val chosen = selectedContacts[index].orEmpty() + extraContacts[index].orEmpty()
            val available = availableContacts.getOrElse(index) { emptyList() } +
                extraContacts[index].orEmpty()
            merchant.copy(contacts = available.filter { it in chosen })
        },
    )
    val review = work?.let { draft.revisionReview(it, snapshot) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("核对公开内容") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draft.restoredFromVersion != null || work?.removedBy != null) {
                    Text("本次修订需要重新投稿审核，审核通过后才会公开。")
                } else if (baseVersion > 0) {
                    Text("基于第 $baseVersion 版。确认后普通规则立即发布，新增或修改联系方式、涉及 10 家及以上或修改食单基本信息需审核。")
                } else {
                    Text("审核通过后公开。")
                }
                if (review != null) {
                    Text(review.changeSummary)
                    Text(review.changedFieldLabels.joinToString("、"))
                    review.blockedReason?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                Text("已去除渠道和实际群名。联系方式已默认勾选，可逐项取消；仅上传本次勾选的联系方式供复审；请检查文字中没有夹带联系方式或私人资料。")
                Text("制作版本 ${content.senderAppVersion.name}")
                content.derivedFrom?.let {
                    Text("派生自《${it.name}》· ${it.author} · 第${it.version}版。保留出处后由你独立署名和发布。")
                }
                OutlinedTextField(content.school, { content = content.copy(school = it) },
                    Modifier.testTag("school"), label = { Text("学校全称") }, singleLine = true)
                OutlinedTextField(content.campus, { content = content.copy(campus = it) },
                    Modifier.testTag("campus"), label = { Text("校区") }, singleLine = true)
                OutlinedTextField(content.name, { content = content.copy(name = it) }, label = { Text("标题") })
                OutlinedTextField(content.author, { content = content.copy(author = it) }, label = { Text("署名") })
                OutlinedTextField(content.note, { content = content.copy(note = it) }, label = { Text("简介") })
                if (content.themes.isNotEmpty()) Text("主题：${content.themes.joinToString("、")}")
                content.merchants.forEachIndexed { index, merchant ->
                    val expanded = index in expandedIndexes
                    val selected = selectedContacts[index].orEmpty() + extraContacts[index].orEmpty()
                    Row(
                        Modifier.testTag("pack_dialog_summary_$index")
                            .toggleable(expanded, role = Role.Button) {
                                expandedIndexes = if (expanded) expandedIndexes - index else expandedIndexes + index
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(merchant.name)
                        if (merchant.isPlaceEntry) Text("场所收录")
                        else Text("联系方式 ${selected.size} · 取餐点 ${merchant.pickupPoints.size}")
                        Text(
                            if (expanded) "收起" else "详情",
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (expanded) {
                        PublicMerchantCard(merchant)
                        if (!merchant.isPlaceEntry) {
                        PackContactPicker(
                            available = availableContacts.getOrElse(index) { emptyList() } +
                                extraContacts[index].orEmpty(),
                            selected = selected,
                        ) { next ->
                            val available = availableContacts.getOrElse(index) { emptyList() }
                            val chosenAvailable = next.filter { it in available }
                            val extras = next.filter { it !in available }
                            selectedContacts = selectedContacts + (index to chosenAvailable.toSet())
                            extraContacts = extraContacts + (index to extras.toSet())
                        }
                            QuickContactAdder(tagPrefix = "$index") { contact ->
                                val existing = selectedContacts[index].orEmpty() + extraContacts[index].orEmpty()
                                if (contact !in existing) {
                                    extraContacts = extraContacts +
                                        (index to extraContacts[index].orEmpty() + contact)
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
        confirmButton = {
            Column {
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                Button(
                    enabled = !busy && review?.canSubmitNow != false &&
                        listOf(content.school, content.campus, content.name, content.author).all { it.isNotBlank() },
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                submit(snapshot)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                val serviceError = e as? CampusServiceError
                                error = when (serviceError?.status) {
                                    400 -> validationFailureMessage(
                                        serviceError,
                                        merchants = content.merchants,
                                        recommendations = content.recommendations,
                                    )
                                    409 -> "状态已变化，请刷新审核进度。"
                                    else -> "未确认投稿结果，请先刷新审核进度。"
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(if (busy) "提交中…" else if (baseVersion > 0) "确认提交修订" else "确认投稿") }
            }
        },
    )
}


@Composable
private fun WorkHistory(account: AuthorAccount, owner: String, work: AuthorWork) {
    var selected by remember { mutableIntStateOf(0) }
    TextButton(onClick = { selected = if (selected == 0) work.contentVersion else 0 }) {
        Text(if (selected == 0) "历史版本" else "收起历史版本")
    }
    if (selected == 0) return
    Row {
        TextButton(enabled = selected > 1, onClick = { selected-- }) { Text("上一版") }
        TextButton(enabled = selected < work.contentVersion, onClick = { selected++ }) { Text("下一版") }
    }
    var snapshot by remember(selected) { mutableStateOf<AuthorWork?>(null) }
    var error by remember(selected) { mutableStateOf(false) }
    LaunchedEffect(selected) {
        try {
            snapshot = account.version(owner, work.id, selected)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        }
    }
    Text("第 $selected 版")
    if (error) Text("读取失败，请收起历史版本后重试。")
    snapshot?.content?.let {
        Text("${it.school} · ${it.campus} · ${it.name} · ${it.author}")
        Text("今吃 ${it.senderAppVersion.name} · 格式 ${it.schemaVersion}")
        Text(it.note)
        it.merchants.forEach { merchant -> PublicMerchantCard(merchant) }
    }
}
