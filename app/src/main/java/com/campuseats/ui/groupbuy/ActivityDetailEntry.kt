package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.WatchSource
import com.campuseats.storage.displayTitle
import com.campuseats.storage.resolveChannelEntry
import com.campuseats.ui.components.InfoHintIcon

@Composable
internal fun ActivityDetailEntry(
    activity: GroupBuyActivity,
    channels: List<ChannelEntry>,
    watchSources: List<WatchSource>,
    captureTitle: String?,
    onLaunch: (ChannelEntry) -> Unit,
    onOpenMerchantDetail: () -> Unit,
    onCopyMerchantName: (() -> Unit)?,
) {
    val entry = activity.resolveChannelEntry(channels)
    val groupSources = watchSources.filter {
        it.merchantId == activity.merchantId && it.sourceType == WatchSourceType.GROUP_CHAT && it.enabled
    }
    val auditedGroup = groupSources.firstOrNull { it.sourceName == captureTitle }?.sourceName
    val initialGroup = auditedGroup ?: groupSources.singleOrNull()?.sourceName
    var selectedGroup by remember(activity.id) { mutableStateOf(initialGroup) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (activity.customEntry != null) {
            Text("${activity.customEntry.platform.displayName}名称：${activity.customEntry.rawTarget}")
        } else if (selectedGroup == null && groupSources.size > 1) {
            Text("请选择要搜索的群", style = MaterialTheme.typography.titleSmall)
            groupSources.forEach { source ->
                TextButton(onClick = { selectedGroup = source.sourceName }) {
                    Text(source.sourceName)
                }
            }
        } else if (selectedGroup != null) {
            val sourceGroup = selectedGroup!!
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "本场发团群：$sourceGroup",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                InfoHintIcon(
                    title = "群内找团",
                    text = "点下方按钮会自动复制群名并打开微信，在微信顶部搜索框粘贴即可进群找接龙。",
                    tag = "activity_group_search_info",
                )
            }
            Button(
                onClick = { onLaunch(activity.groupSearch(sourceGroup)) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("复制群名并打开微信")
            }
        } else if (entry != null) {
            Button(
                onClick = { onLaunch(entry) },
                modifier = Modifier.fillMaxWidth().testTag("activity_detail_channel"),
            ) {
                Text(entry.displayTitle())
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onOpenMerchantDetail,
                modifier = Modifier.weight(1f).testTag("activity_open_merchant"),
            ) {
                Text("查看商家详情")
            }
            onCopyMerchantName?.let { copy ->
                OutlinedButton(
                    onClick = copy,
                    modifier = Modifier.weight(1f).testTag("activity_copy_merchant"),
                ) {
                    Text("复制店名")
                }
            }
        }
    }
}

private fun GroupBuyActivity.groupSearch(name: String) = ChannelEntry(
    id = "group-$id",
    merchantId = merchantId,
    platform = ChannelPlatform.WECHAT_GROUP,
    label = "发团群",
    rawTarget = name,
    isPreferred = false,
    createdAtEpochMillis = 0L,
)
