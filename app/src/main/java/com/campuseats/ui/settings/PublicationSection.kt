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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PublicationSection(
    account: AuthorAccount,
    drafts: List<CampusListDraft>,
    onEdit: (CampusListDraft) -> Unit,
    onLogin: () -> Unit,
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
            val action = if (draft.workId == null) "投稿" else "重新投稿"
            Text("$action · ${draft.name.ifBlank { draft.merchants.values.first().name }}")
        }
    }
    if (active == null) return
    val owner = active.id
    var works by remember(owner) { mutableStateOf(emptyList<AuthorWork>()) }
    var message by remember(owner) { mutableStateOf("") }
    LaunchedEffect(owner, refresh) {
        message = "正在读取投稿…"
        try {
            works = account.works(owner)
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
        key(work.id) {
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
                    Text("$school · $campus · $author")
                    Text(note)
                    merchants.forEach { PublicMerchantCard(it) }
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
                SubmissionDialog(draft.forReview(active.nickname), onDismiss = { chosen = null }) {
                    account.submit(owner, draft.workId, it)
                    chosen = null
                    refresh++
                }
            }
        }
    }
}

@Composable
private fun SubmissionDialog(initial: Submission, onDismiss: () -> Unit, submit: suspend (Submission) -> Unit) {
    var content by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("核对公开内容") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("审核通过后公开。已去除联系方式、渠道和实际群名，请检查文字中没有联系方式或私人资料。")
                Text("制作版本 ${content.senderAppVersion.name}")
                OutlinedTextField(content.school, { content = content.copy(school = it) },
                    Modifier.testTag("school"), label = { Text("学校全称") }, singleLine = true)
                OutlinedTextField(content.campus, { content = content.copy(campus = it) },
                    Modifier.testTag("campus"), label = { Text("校区") }, singleLine = true)
                OutlinedTextField(content.name, { content = content.copy(name = it) }, label = { Text("标题") })
                OutlinedTextField(content.author, { content = content.copy(author = it) }, label = { Text("署名") })
                OutlinedTextField(content.note, { content = content.copy(note = it) }, label = { Text("简介") })
                content.merchants.forEach { PublicMerchantCard(it) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
        confirmButton = {
            Column {
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                Button(
                    enabled = !busy && listOf(content.school, content.campus, content.name, content.author).all { it.isNotBlank() },
                    onClick = {
                        val snapshot = content.copy(school = content.school.trim(), campus = content.campus.trim())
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
                ) { Text(if (busy) "提交中…" else "确认投稿") }
            }
        },
    )
}

