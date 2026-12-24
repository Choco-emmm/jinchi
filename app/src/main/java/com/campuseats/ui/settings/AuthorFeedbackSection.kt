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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.FeedbackItem

@Composable
internal fun AuthorFeedbackSection(
    items: List<FeedbackItem>,
    handlingId: String?,
    message: String,
    onAdopt: (FeedbackItem) -> Unit,
    onIgnore: (FeedbackItem) -> Unit,
    loadFailed: Boolean = false,
) {
    Text("清单反馈", style = MaterialTheme.typography.titleMedium)
    Text(
        "读者对具体清单商家的纠错或补充只发给你，不会公开展示或变成管理员举报。采纳只写入本机草稿，不自动提交或发布。",
        style = MaterialTheme.typography.bodySmall,
    )
    if (message.isNotBlank()) Text(message)
    if (items.isEmpty() && !loadFailed) {
        Text("暂无清单反馈", style = MaterialTheme.typography.bodySmall)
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
                Text(item.message, style = MaterialTheme.typography.bodyMedium)
                Text(
                    when (item.status) {
                        "adopted" -> "已采纳到草稿"
                        "ignored" -> "已忽略"
                        else -> "待处理"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (item.status == "open") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onAdopt(item) },
                            enabled = handlingId == null,
                            modifier = Modifier.testTag("feedback_adopt_${item.id}"),
                        ) { Text(if (handlingId == item.id) "处理中…" else "采纳到草稿") }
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