package com.campuseats.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.campuseats.core.VisionEntryDisabledReason

/**
 * 识图入口不可用时的统一引导（Spec 2）：说明原因，提供「去配置」、「暂时不用」、
 * 「不再显示」三项；「不再显示」写入全局偏好，可在「我的 → AI 设置」恢复。
 */
@Composable
fun VisionEntryGuidanceDialog(
    reason: VisionEntryDisabledReason,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    onDontShowAgain: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("使用识图需要先完成 AI 配置") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = reason.disabledMessage,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "识图会把图片发给用户配置的视觉模型；未配置或关闭时仍可手动填写、粘贴文字本地解析与使用本地通知规则。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onDontShowAgain != null) {
                    TextButton(
                        onClick = {
                            onDontShowAgain()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("vision_guide_dont_show"),
                    ) { Text("不再显示") }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onOpenSettings()
                    onDismiss()
                },
                modifier = Modifier.testTag("vision_guide_open_settings"),
            ) { Text("去配置") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("vision_guide_later"),
            ) { Text("暂时不用") }
        },
    )
}