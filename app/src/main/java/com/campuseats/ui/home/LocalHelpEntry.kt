package com.campuseats.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun LocalHelpEntry(
    onOpenModel: () -> Unit,
    onOpenNotify: () -> Unit,
    onSkip: (() -> Unit)? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (onSkip != null) {
        TextButton(onClick = { open = true }, modifier = Modifier.testTag("onboarding_help")) {
            Text("今吃帮助 · AI 可选")
        }
    } else {
        ProfileEntryCard(
            title = "今吃帮助",
            description = "快速上手与常见问题",
            tag = "profile_help",
            onClick = { open = true },
        )
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("今吃帮助 · 常见问题") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("三步快速上手", style = MaterialTheme.typography.titleSmall)
                Text("① 在「商家」加店或截屏导入收藏；② 回「今日」翻牌（长按商家可多选删除）；③ 追团再开「群消息识别」。")
                Text("不配 AI 能做什么？", style = MaterialTheme.typography.titleSmall)
                Text("加店、翻牌、记餐、管囤货全部离线可用。需要 AI 时去「我的 → AI 模型设置」。")
                Text("在哪里找功能？", style = MaterialTheme.typography.titleSmall)
                Text("「商家」管店、「今日」翻牌、「开团·囤货」追团和入库；缺少入口可在「我的 → 首页模块和显示顺序」开启。")
                Text("截图没识别出来怎么办？", style = MaterialTheme.typography.titleSmall)
                Text("换清晰原图重试；离线可把解析偏好切到「仅本地」手补；图文不稳可单独点「测试识图」。")
                Text("群里的开团没出现？", style = MaterialTheme.typography.titleSmall)
                Text("确认通知显示正文且已绑定来源，详情见「群消息识别 → 遇到问题？」。")
                TextButton(onClick = { open = false; onOpenNotify() }) { Text("查看群消息识别设置") }
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false; onOpenModel() }) { Text("配置 AI 模型") }
        },
        dismissButton = {
            TextButton(onClick = { open = false; onSkip?.invoke() }) {
                Text(if (onSkip == null) "关闭" else "跳过，先逛逛")
            }
        },
    )
}
