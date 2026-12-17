package com.campuseats.ui.home

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun PrivacyDisclosureDialog(
    onDismiss: () -> Unit,
    onOpenNotifySettings: () -> Unit,
    onOpenByokSettings: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("隐私与权限说明", modifier = Modifier.testTag("privacy_dialog_title")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("本机保存", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("餐食、订单、来源配置、图片和待核实线索保存在本机。未处理的捕获线索会留到你处理或删除。备份 ZIP 由你主动导出并选择保存位置，可能包含应用备份范围内的个人记录和图片，不含模型 API Key。")
                Text("群通知", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("授予通知使用权后，Android 可把支持应用的通知交给今吃；屏蔽来源、屏蔽词和你主动设置的发送人限制始终生效。本地识别再按触发条件筛选；AI 托管会绕过开团触发词，由模型结合上下文判断。未绑定来源的通知正文在短期收件箱最多保留 48 小时，已绑定来源最多保留 7 天。通知健康卡只保留最近 20 条或 7 天的时间、来源应用和正文状态元数据，不保存正文、标题或群名，可清空。捕获记录保留 7 天，包含来源和标题及本机脱敏后的正文摘要，可在识别设置中清空。")
                Text("AI 外发", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("只有配置模型并启用相应 AI 功能时，内容才会发送到你选择的模型服务。AI 托管会处理已授权来源的通知和上下文，可能产生服务商费用。手动识图或文本识别需由你发起。商家备注是否用于推荐和采购可在模型设置中单独关闭，后台 AI 托管不发送商家备注。脱敏在本机完成，但不能保证识别所有敏感信息；关闭脱敏会发送原文。模型服务商可能按其规则处理请求。")
                Text("外发审计在本机保留 7 天，可在 AI 模型设置中查看并清空。API Key 使用 Android Keystore 加密保存，不进入个人备份。未配置模型时不向 AI 发送内容；启动时仍可能按 24 小时冷却检查版本清单，不附带本机餐食或群消息。")
                TextButton(onClick = onOpenByokSettings, modifier = Modifier.testTag("privacy_open_model_settings")) {
                    Text("打开 AI 模型设置")
                }
                Text("备份与分享", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("个人 ZIP 可能包含你的餐食、订单、来源配置、待办和图片，请自行保管。校园规则包只包含你勾选的商家规则、来源名称或目标、关键词、备注和取餐点，不包含个人餐食记录或群消息；分享前请检查群名、链接、备注等字段。")
                Text("可选权限", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("通知使用权用于读取群通知，关闭后停止自动捕获，手动录入仍可用。通知权限用于显示提醒，拒绝后仍可在应用内查看。日历权限只在你为订单开启同步时请求，拒绝后订单仍会保存。定位只在你主动点击定位省份时请求一次大致位置，也可手动选省份。导入和导出只访问你在系统文件选择器中选中的文件。安装未知应用权限只用于安装已下载并校验的更新包，拒绝后可继续使用旧版本。电池后台限制可能让提醒延迟或丢失，可在系统设置中调整或撤销。Android 定位和地理编码由系统服务处理，是否联网取决于设备服务设置。")
            }
        },
        confirmButton = {
            TextButton(onClick = onOpenNotifySettings, modifier = Modifier.testTag("privacy_open_notify_settings")) {
                Text("群消息识别设置")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
