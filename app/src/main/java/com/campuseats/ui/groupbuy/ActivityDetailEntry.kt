package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.campuseats.storage.WatchSource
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
    val sourceGroup = watchSources.firstOrNull { it.merchantId == activity.merchantId }?.sourceName
    Column {
        if (sourceGroup != null && activity.customEntry == null) {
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
        if (!captureTitle.isNullOrBlank()) Text("来源：$captureTitle", style = MaterialTheme.typography.bodySmall)
        FilledTonalButton(onClick = onOpenMerchantDetail, modifier = Modifier.testTag("activity_open_merchant")) {
            Text("查看商家")
        }
        onCopyMerchantName?.let { copy ->
            FilledTonalButton(onClick = copy, modifier = Modifier.testTag("activity_copy_merchant")) {
                Text("复制商家名")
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
