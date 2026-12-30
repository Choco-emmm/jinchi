package com.campuseats.ui.settings

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.campuseats.parser.ParseMode
import com.campuseats.storage.UserPreferences

@Composable
internal fun sourceSaveAction(
    name: String,
    mode: ParseMode,
    preferences: UserPreferences,
    save: () -> Unit,
): () -> Unit {
    var confirming by remember(name, mode) { mutableStateOf(false) }
    if (confirming) {
        SourceConsentDialog(name, mode, preferences, { confirming = false }) {
            confirming = false
            save()
        }
    }
    return { if (mode.usesAi) confirming = true else save() }
}

@Composable
internal fun SourceConsentDialog(
    name: String,
    mode: ParseMode,
    preferences: UserPreferences,
    dismiss: () -> Unit,
    save: () -> Unit,
) {
    val service = runCatching { java.net.URI(preferences.l2BaseUrl).host }.getOrNull()
        ?: "模型设置中指定的服务（当前未配置有效地址）"
    val privacy = if (preferences.aiRedactBeforeSend) "已开启脱敏" else "已关闭脱敏，将发送原文"
    val scope = if (mode == ParseMode.AI_HOSTED) {
        "无需触发词，全部消息发给 AI 判断，费用可能更高。"
    } else {
        "先本机筛选再交给 AI，用量低于托管（可能收费）。"
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("为“$name”开启${mode.displayName}？") },
        text = {
            Text(
                "$scope\n\n今吃将通知正文及关联上下文（近期消息、商家规律、取餐点和活动摘要）发送至 $service。$privacy。" +
                    "忽略来源、屏蔽词和发送人限制仍生效。\n\n在群消息管理中将此来源改回本地识别即可停止外发。",
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton(onClick = save) { Text("同意并保存") } },
        dismissButton = { TextButton(onClick = dismiss, modifier = Modifier.testTag("source_consent_cancel")) { Text("取消") } },
    )
}
