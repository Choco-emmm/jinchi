package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.RulePackContact
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PublicationSection(
    account: AuthorAccount,
    drafts: List<CampusListDraft>,
    onEdit: (CampusListDraft) -> Unit,
    onLogin: () -> Unit,
    refreshSignal: Int = 0,
    onWorksLoaded: suspend (String, List<AuthorWork>) -> Unit = { _, _ -> },
    onWorkSubmitted: suspend (String, CampusListDraft, AuthorWork) -> Unit = { _, _, _ -> },
) {
    val author by account.author.collectAsState()
    val active = author
    var chosen by remember { mutableStateOf<CampusListDraft?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    Text("投稿与审核", style = MaterialTheme.typography.titleMedium)
    drafts.filter { it.owner == null || it.owner == active?.id }.forEach { draft ->
        OutlinedButton(onClick = {
            chosen = draft
            if (active == null) onLogin()
        }) {
            val action = when {
                draft.baseVersion > 0 -> "提交修订"
                draft.workId == null -> "投稿"
                else -> "重新投稿"
            }
            Text("$action · ${draft.name.ifBlank { draft.merchants.values.first().name }}")
        }
    }
    if (active == null) return
    val owner = active.id
    var works by remember(owner) { mutableStateOf(emptyList<AuthorWork>()) }
    var message by remember(owner) { mutableStateOf("") }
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
    TextButton(onClick = { refresh++ }) { Text("刷新审核进度") }
    if (message.isNotBlank()) Text(message)
    works.forEach { work ->
        key(owner, work.id, work.contentVersion, work.status) {
            var expanded by remember { mutableStateOf(false) }
            val label = when (work.status) {
                "pending" -> "待审核"
                "published" -> "已发布 · 第 ${work.contentVersion} 版"
                "returned" -> "已退回"
                "removed" -> "已下架"
                else -> "未知状态"
            }
            OutlinedButton(onClick = { expanded = !expanded }) { Text("${work.content.name} · $label") }
            if (work.reason.isNotBlank()) Text(work.reason)
            if (expanded) {
                with(work.content) {
                    derivedFrom?.let { Text("派生自《${it.name}》· ${it.author} · 第${it.version}版") }
                    Text("$school · $campus · $author")
                    Text(note)
                    merchants.forEach { PublicMerchantCard(it) }
                }
                if (work.contentVersion > 0) {
                    if (work.status == "published") {
                        Button(onClick = { onEdit(work.correction(owner)) }) { Text("修订清单") }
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
                    baseVersion = draft.baseVersion,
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
}

@Composable
private fun SubmissionDialog(
    initial: Submission,
    availableContacts: List<List<RulePackContact>>,
    baseVersion: Int,
    onDismiss: () -> Unit,
    submit: suspend (Submission) -> Unit,
) {
    var content by remember { mutableStateOf(initial) }
    var selectedContacts by remember { mutableStateOf<Map<Int, Set<RulePackContact>>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("核对公开内容") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (baseVersion > 0) {
                    Text("基于第 $baseVersion 版。确认后普通规则立即发布，新增或修改联系方式、涉及 10 家及以上或修改清单基本信息需审核。")
                } else {
                    Text("审核通过后公开。")
                }
                Text("已去除渠道和实际群名。联系方式默认不勾选，仅上传本次勾选的联系方式供复审；请检查文字中没有夹带联系方式或私人资料。")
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
                content.merchants.forEachIndexed { index, merchant ->
                    PublicMerchantCard(merchant)
                    PackContactPicker(
                        available = availableContacts.getOrElse(index) { emptyList() },
                        selected = selectedContacts[index].orEmpty(),
                    ) { next ->
                        selectedContacts = selectedContacts + (index to next)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
        confirmButton = {
            Column {
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                Button(
                    enabled = !busy && listOf(content.school, content.campus, content.name, content.author).all { it.isNotBlank() },
                    onClick = {
                        val snapshot = content.copy(
                            school = content.school.trim(),
                            campus = content.campus.trim(),
                            merchants = content.merchants.mapIndexed { index, merchant ->
                                val chosen = selectedContacts[index].orEmpty()
                                merchant.copy(
                                    contacts = availableContacts.getOrElse(index) { emptyList() }.filter { it in chosen },
                                )
                            },
                        )
                        busy = true
                        scope.launch {
                            try {
                                submit(snapshot)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = when ((e as? CampusServiceError)?.status) {
                                    400 -> "请检查联系方式、文字长度和规则格式。"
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
