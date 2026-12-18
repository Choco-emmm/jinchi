package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.campuseats.storage.WatchSource
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.displayTitle
import com.campuseats.storage.resolveChannelEntry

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

    Column {
        if (activity.customEntry != null) {
            Text("${activity.customEntry.platform.displayName}名称：${activity.customEntry.rawTarget}")
        } else if (selectedGroup == null && groupSources.size > 1) {
            Text("请选择要搜索的群")
            groupSources.forEach { source ->
                TextButton(onClick = { selectedGroup = source.sourceName }) {
                    Text(source.sourceName)
                }
            }
        } else if (selectedGroup != null) {
            val sourceGroup = selectedGroup!!
            Text("本场发团群：$sourceGroup")
            Text("在微信顶部搜索框粘贴群名，进群查找本场接龙。", style = MaterialTheme.typography.bodySmall)
            FilledTonalButton(onClick = { onLaunch(activity.groupSearch(sourceGroup)) }) {
                Text("复制群名并打开微信")
            }
        } else if (entry != null) {
            FilledTonalButton(onClick = { onLaunch(entry) }, modifier = Modifier.testTag("activity_detail_channel")) {
                Text(entry.displayTitle())
            }
        }
        FilledTonalButton(onClick = onOpenMerchantDetail, modifier = Modifier.testTag("activity_open_merchant")) {
            Text("查看商家详情")
        }
        onCopyMerchantName?.let { copy ->
            FilledTonalButton(onClick = copy, modifier = Modifier.testTag("activity_copy_merchant")) {
                Text("复制店名")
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
