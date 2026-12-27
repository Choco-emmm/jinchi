package com.campuseats.ui.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.storage.backup.CREATOR_DRAFT_BACKUP_PLAINTEXT_WARNING
import com.campuseats.storage.backup.CREATOR_DRAFT_BACKUP_SCOPE_NOTE

/**
 * 创作者草稿备份与恢复弹窗（C06）：
 * - 在导出前以醒目提示展示明文风险与“非公开/好友分享文件”边界；
 * - 提供「导出草稿备份」与「增量恢复草稿」双入口；
 * - 仅操作本机草稿，不触发投稿或修改线上作品。
 */
@Composable
fun DraftBackupDialog(
    draftCount: Int,
    busy: Boolean,
    onExport: () -> Unit,
    onRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("draft_backup_dialog"),
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Text(
                text = "创作者草稿备份与恢复",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (draftCount > 0) {
                        "当前本机共 $draftCount 份食单草稿。"
                    } else {
                        "当前本机暂无食单草稿，可直接从备份文件增量恢复。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("draft_backup_count_text"),
                )
                PlaintextWarningBanner()
                Text(
                    text = CREATOR_DRAFT_BACKUP_SCOPE_NOTE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onExport,
                        enabled = !busy && draftCount > 0,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("draft_backup_export_button"),
                    ) {
                        Text("导出草稿备份（JSON）")
                    }
                    OutlinedButton(
                        onClick = onRestore,
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("draft_backup_restore_button"),
                    ) {
                        Text("增量恢复草稿")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
                modifier = Modifier.testTag("draft_backup_close_button"),
            ) {
                Text("关闭")
            }
        },
    )
}

/**
 * 导出前明文提醒确认弹窗：供「个人备份与恢复」页直接点导出草稿备份时先确认再选保存位置。
 */
@Composable
fun DraftBackupExportWarningDialog(
    draftCount: Int,
    busy: Boolean,
    onConfirmExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("draft_backup_export_warning_dialog"),
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Text(
                text = "导出创作者草稿备份",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "即将导出当前本机的 $draftCount 份食单草稿。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                PlaintextWarningBanner()
                Text(
                    text = CREATOR_DRAFT_BACKUP_SCOPE_NOTE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmExport,
                enabled = !busy && draftCount > 0,
                modifier = Modifier.testTag("draft_backup_warning_confirm_button"),
            ) {
                Text("已知晓，继续导出")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !busy,
                modifier = Modifier.testTag("draft_backup_warning_cancel_button"),
            ) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun PlaintextWarningBanner() {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("draft_backup_plaintext_warning"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "明文备份提示",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = CREATOR_DRAFT_BACKUP_PLAINTEXT_WARNING,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
