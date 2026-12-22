package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.campuseats.notify.NotificationHealthStatus
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.DurableInboxEntry
import com.campuseats.storage.InboxStatus
import com.campuseats.ui.components.JinchiSectionCard

/** Evidence-led help for notification capture. It never infers what WeChat did not deliver. */
@Composable
internal fun RecognitionTroubleshootingCard(
    notificationHealth: NotificationHealthStatus,
    auditLogs: List<CaptureAuditLog>,
    inboxEntries: List<DurableInboxEntry>,
    onViewRecords: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val latestAudit = auditLogs.maxByOrNull(CaptureAuditLog::createdAtEpochMillis)
    val failedCount = inboxEntries.count { it.status == InboxStatus.FAILED }
    val processingCount = inboxEntries.count {
        it.status == InboxStatus.PENDING || it.status == InboxStatus.PROCESSING
    }

    JinchiSectionCard(title = "遇到问题？") {
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.testTag("recognition_troubleshooting_toggle"),
        ) {
            Text(if (expanded) "收起排查建议" else "查看排查建议")
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    failedCount > 0 -> Text("有通知解析失败（${failedCount} 条），可以查看记录并重试。")
                    processingCount > 0 -> Text("有通知正在等待处理（${processingCount} 条），可查看队列状态。")
                }

                val latest = notificationHealth.latestOrNull
                when {
                    latest == null && latestAudit == null && failedCount == 0 && processingCount == 0 -> {
                        Text("最近记录里没有可用于判断的通知样本。")
                        Text("无法据此判断微信是否发送过通知。")
                    }
                    notificationHealth.needsVisibilityHint -> {
                        Text("最近一条通知没有可见正文。")
                        Text("检查微信通知详情和锁屏通知内容设置。")
                    }
                    latestAudit != null -> Text(latestAudit.toTroubleshootingSummary())
                    latest != null -> {
                        Text("设备最近观察到通知标题和正文。")
                        Text("目前没有对应的识别结论，无法判断是规则过滤，还是内容未达到开团条件。")
                    }
                }

                Text(
                    "免打扰群聊仍可能按 @我、@所有人、群公告或关注群成员发送通知。请检查微信的关注成员、群公告和通知详情显示设置。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "今吃不会读取微信的关注群成员名单；这里仅根据本机保留的通知状态和识别结果排查。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = onViewRecords,
                    modifier = Modifier.testTag("troubleshooting_open_records"),
                ) { Text("查看通知健康和识别记录") }
            }
        }
    }
}

private fun CaptureAuditLog.toTroubleshootingSummary(): String = when {
    rejectReason?.contains("纯履约到货") == true || rejectReason?.contains("存柜通知") == true ->
        "识别记录显示，配送或取餐通知没有新建开团。"
    outcome.contains("LeadCreated", ignoreCase = true) ->
        "识别记录中有消息被标记为待核实线索。"
    outcome.contains("AutoPromoted", ignoreCase = true) ->
        "识别记录中有消息已识别为开团并生成活动。"
    outcome.contains("DeliveryUpdated", ignoreCase = true) ->
        "识别记录中有配送消息更新了已有活动。"
    outcome.contains("CutoffUpdated", ignoreCase = true) ->
        "识别记录中有截单消息更新了已有活动。"
    outcome.contains("ClosedExisting", ignoreCase = true) ->
        "识别记录中有停接消息更新了已有活动。"
    else -> "最近有识别处理记录，可在下方查看详情。"
}
