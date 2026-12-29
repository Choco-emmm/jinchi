package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.FeedbackItem
import com.campuseats.campus.AuthorAccount
import com.campuseats.campus.AuthorWork
import com.campuseats.campus.feedback
import com.campuseats.campus.handleFeedback
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.ui.lists.FoodListSections
import androidx.compose.runtime.*
import kotlinx.coroutines.launch

@Composable
internal fun AuthorFeedbackSection(
    items: List<FeedbackItem>,
    handlingId: String?,
    message: String,
    onAdopt: (FeedbackItem) -> Unit,
    onIgnore: (FeedbackItem) -> Unit,
    loadFailed: Boolean = false,
    onLocate: ((FeedbackItem) -> Unit)? = null,
    messageItemId: String? = null,
) {
    Text("食单反馈", style = MaterialTheme.typography.titleMedium)
    Text(
        if (onLocate != null) "反馈仅你可见。去修改只定位原条目，不会自动采纳。" else "读者对具体食单商家的纠错或补充只发给你，不会公开展示或变成管理员举报。采纳只写入本机草稿，不自动提交或发布。",
        style = MaterialTheme.typography.bodySmall,
    )
    if (messageItemId == null && message.isNotBlank()) Text(message)
    if (items.isEmpty() && !loadFailed) {
        Text("暂无食单反馈", style = MaterialTheme.typography.bodySmall)
        return
    }
    items.forEach { item ->
        OutlinedCard(
            modifier = Modifier.fillMaxWidth().testTag("author_feedback_${item.id}"),
        ) {
            Column(
                Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "《${item.workName}》· ${item.merchantName} · 第${item.workVersion}版",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (item.school.isNotBlank() || item.campus.isNotBlank()) {
                    Text("来源：${item.school} ${item.campus}".trim(), style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    if (item.kind == "supplement") "补充资料" else "资料有误",
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    java.text.DateFormat.getDateTimeInstance().format(
                        java.util.Date(if (item.created < 10_000_000_000L) item.created * 1000 else item.created),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(item.message, style = MaterialTheme.typography.bodyMedium)
                Text(
                    when (item.status) {
                        "adopted" -> "已采纳到草稿"
                        "ignored" -> "已忽略"
                        else -> "待处理"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (messageItemId == item.id && message.isNotBlank()) {
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
                if (item.status == "open") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { (onLocate ?: onAdopt)(item) },
                            enabled = handlingId == null,
                            modifier = Modifier.testTag(if (onLocate == null) "feedback_adopt_${item.id}" else "feedback_locate_${item.id}"),
                        ) { Text(if (handlingId == item.id) "处理中…" else if (onLocate != null) "去修改" else "采纳到草稿") }
                        TextButton(
                            onClick = { onIgnore(item) },
                            enabled = handlingId == null,
                            modifier = Modifier.testTag("feedback_ignore_${item.id}"),
                        ) { Text("忽略") }
                    }
                }
            }
        }
    }
}

internal fun feedbackEntryKey(owner: String, work: AuthorWork, draft: CampusListDraft, item: FeedbackItem): String? {
    if (work.id != item.workId || draft.workId != work.id || draft.owner != owner ||
        item.entryId.isBlank() || item.entryId !in work.entryIds || work.removedBy != null
    ) return null
    val local = draft.entryIds.entries.singleOrNull { it.value == item.entryId }?.key ?: return null
    return if (local in draft.merchants) FoodListSections.merchantEntryKey(local) else null
}

@Composable
internal fun WorkFeedback(
    account: AuthorAccount,
    owner: String,
    workId: String,
    onLocate: suspend (FeedbackItem) -> Boolean,
): Unit = key(owner, workId) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<FeedbackItem>?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var handling by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var messageItemId by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        message = ""
        try {
            items = account.feedback(owner).filter { it.workId == workId }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            message = "反馈加载失败，点击重试"
        }
    }
    val loaded = items
    if (loaded == null) {
        TextButton(enabled = message.isNotEmpty(), onClick = { attempt++ }) {
            Text(message.ifEmpty { "正在加载反馈…" })
        }
    } else {
        TextButton(onClick = { expanded = !expanded }) {
            Text("管理反馈（${loaded.count { it.status == "open" }} 条待处理）")
        }
        fun handle(item: FeedbackItem, ignore: Boolean) {
            if (handling != null) return
            handling = item.id
            messageItemId = item.id
            message = ""
            scope.launch {
                try {
                    if (ignore) {
                        val updated = account.handleFeedback(owner, item.id, "ignore")
                        items = loaded.map { if (it.id == item.id) updated else it }
                    } else if (!onLocate(item)) {
                        message = "原条目已移除，无法定位"
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    message = "操作失败，请重试"
                } finally {
                    handling = null
                }
            }
        }
        if (expanded) AuthorFeedbackSection(
            loaded, handling, message, onAdopt = {},
            onIgnore = { handle(it, true) },
            onLocate = { handle(it, false) },
            messageItemId = messageItemId,
        )
    }
}
