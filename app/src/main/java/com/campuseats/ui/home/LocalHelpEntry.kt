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
            description = "离线查看常见问题、功能入口和识别排查，或接入 AI 模型。",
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
                Text("① 在「商家」手动添加常吃的店，或右上角菜单截图导入美团 / 淘宝收藏；② 回「今日」翻牌选餐，长按商家卡片可多选批量删除；③ 需要自动追微信群团餐时再去「群消息识别」开启通知监听。")
                Text("不配 AI 能做什么？", style = MaterialTheme.typography.titleSmall)
                Text("离线也能添加商家、翻牌选餐、手动记餐和管理现货。以后想试 AI，去「我的 → AI 模型设置」。")
                Text("在哪里找功能？", style = MaterialTheme.typography.titleSmall)
                Text("在「商家」添加常吃的店，在「今日」翻牌。去「开团·囤货」查看活动或入库。找不到入口时，在「我的 → 功能模块、选餐习惯与首页展示」检查是否已开启。")
                Text("截图没识别出来怎么办？", style = MaterialTheme.typography.titleSmall)
                Text("重新选择文字清晰的原图，确认用途。断网时在 AI 模型设置把解析偏好切到「仅本地」，核对识别结果或手动补填。文本能用但图片失败时，单独点「测试识图」。")
                Text("群里的开团没出现？", style = MaterialTheme.typography.titleSmall)
                Text("检查通知是否显示正文、发团来源是否绑定，再到「遇到问题？」查看排查建议。")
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
