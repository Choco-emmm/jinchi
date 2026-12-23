package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.MerchantMessageAdviceSource
import com.campuseats.storage.backup.MessageAccessAdviceOptions

/** 商家详情中的作者经验参考；不提供任何一键改微信/系统设置或来源绑定的操作。 */
@Composable
internal fun MerchantMessageAdviceSection(sources: List<MerchantMessageAdviceSource>) {
    if (sources.isEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth().testTag("merchant_message_advice"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("消息获取建议（作者经验，仅供参考）", style = MaterialTheme.typography.titleSmall)
            Text(
                "由清单作者分享；今吃不会自动修改你的微信或系统通知设置、发团来源绑定或 AI 托管状态。",
                style = MaterialTheme.typography.bodySmall,
            )
            sources.forEach { source ->
                Text(
                    "来自《${source.workName}》· ${source.author}",
                    style = MaterialTheme.typography.labelMedium,
                )
                MessageAccessAdviceOptions.displayRows(source.advice.options).forEach { row ->
                    Text("· ${row.label}", style = MaterialTheme.typography.bodyMedium)
                }
                if (source.advice.note.isNotBlank()) {
                    Text("补充：${source.advice.note}", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}