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
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                com.campuseats.ui.settings.ShareClipboardSetting()
                Text("本机保存", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("商家、记录、图片与线索默认存于本机。生成分享码时，确认的内容会上传到食单服务。个人备份 ZIP 由你自行保存，不含 API Key。")
                Text("持码人可转发。撤销后无法再在线获取，已发出的图片、文字和已导入的副本无法收回。卸载可能丢失本机管理凭据。")
                Text("导入商家后，食单服务用随机安装标识去重，只向分享者展示设备数。核对停用状态只发送服务签发的凭据，不上传本机联系方式。")
                Text("群通知", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("授权后仅读取系统送达的通知，屏蔽词与发送人限制始终生效。收件箱最多留 48 小时（已绑定来源 7 天），捕获日志和通知健康卡均留 7 天，可随时清空。")
                Text("AI 外发", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("仅在你配置并启用 AI 功能时请求所选模型（可能收费）。API Key 经 Android Keystore 加密存本机；默认本地脱敏，外发审计留 7 天可清空。未配置时不外发业务数据。")
                TextButton(onClick = onOpenByokSettings, modifier = Modifier.testTag("privacy_open_model_settings")) {
                    Text("打开 AI 模型设置")
                }
                Text("备份与分享", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("个人备份含全部记录与图片；食单规则包只含勾选的商家规则，不含用餐记录和群消息。")
                Text("食单作者账号", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("登录时，食单服务验证并保存邮箱，公开署名只使用昵称。登录凭证在本机加密保存，不随备份或食单分享。访客仍能浏览、导入、关注、制作和私发食单。")
                Text("可选权限", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("通知使用权（自动追团）、通知/日历（提醒）、大致定位（选省份）、安装未知应用（应用内更新）均为可选，拒绝不影响手动使用。")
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
