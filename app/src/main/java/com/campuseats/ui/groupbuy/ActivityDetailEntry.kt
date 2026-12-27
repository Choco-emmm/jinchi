package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.WatchSource
import com.campuseats.storage.resolveChannelEntry
import com.campuseats.ui.components.InfoHintIcon

/**
 * 按渠道真实能力映射下单主操作文案，避免把本地记录误写成外部下单。
 */
internal fun resolveOrderActionLabel(entry: ChannelEntry): String {
    return when (entry.platform) {
        ChannelPlatform.WECHAT_GROUP -> "复制群名并打开微信"
        ChannelPlatform.MINI_PROGRAM -> {
            if (entry.label.contains("接龙") || entry.rawTarget.contains("接龙")) "打开接龙" else "前往下单"
        }
        ChannelPlatform.OFFLINE_MARKET -> {
            if (entry.rawTarget.trim().startsWith("http", ignoreCase = true)) "前往下单" else "查看门店信息"
        }
        ChannelPlatform.WEIDIAN,
        ChannelPlatform.TAOBAO_TMALL,
        ChannelPlatform.TAOBAO_SHANGOU,
        ChannelPlatform.JD,
        ChannelPlatform.PDD,
        ChannelPlatform.MEITUAN,
        ChannelPlatform.CUSTOM_LINK,
        -> "前往下单"
    }
}

@Composable
internal fun ActivityDetailEntry(
    activity: GroupBuyActivity,
    channels: List<ChannelEntry>,
    watchSources: List<WatchSource>,
    captureTitle: String?,
    onLaunch: (ChannelEntry) -> Unit,
    onOpenMerchantDetail: () -> Unit,
    onCopyMerchantName: (() -> Unit)?,
    merchantContacts: List<MerchantContact> = emptyList(),
    onCopyText: ((label: String, text: String) -> Unit)? = null,
) {
    val entry = activity.resolveChannelEntry(channels)
    val groupSources = watchSources.filter {
        it.merchantId == activity.merchantId && it.sourceType == WatchSourceType.GROUP_CHAT && it.enabled
    }
    val auditedGroup = groupSources.firstOrNull { it.sourceName == captureTitle }?.sourceName
    val initialGroup = auditedGroup ?: groupSources.singleOrNull()?.sourceName
    var selectedGroup by remember(activity.id) { mutableStateOf(initialGroup) }
    var contactDialogOpen by remember(activity.id) { mutableStateOf(false) }

    val availableContacts = remember(merchantContacts) { merchantContacts.filter { !it.isEmpty() } }
    val hasCustomTitleOnly = activity.customEntry != null
    val needsGroupPick = !hasCustomTitleOnly && selectedGroup == null && groupSources.size > 1
    val hasGroupLaunch = !hasCustomTitleOnly && selectedGroup != null
    val hasDirectChannel = !hasCustomTitleOnly && !needsGroupPick && !hasGroupLaunch && entry != null
    val hasDirectLaunch = hasGroupLaunch || hasDirectChannel

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hasCustomTitleOnly) {
            Text("${activity.customEntry!!.platform.displayName}名称：${activity.customEntry.rawTarget}")
        } else if (needsGroupPick) {
            Text("请选择要搜索的群", style = MaterialTheme.typography.titleSmall)
            groupSources.forEach { source ->
                TextButton(
                    onClick = { selectedGroup = source.sourceName },
                    modifier = Modifier.testTag("activity_group_choice_${source.id}"),
                ) {
                    Text(source.sourceName)
                }
            }
        } else if (hasGroupLaunch) {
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
            Text(
                "打开微信后，在顶部搜索框粘贴群名，进群下单。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { onLaunch(activity.groupSearch(sourceGroup)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("activity_detail_group_launch"),
            ) {
                Text("复制群名并打开微信")
            }
        } else if (hasDirectChannel) {
            val direct = entry!!
            if (direct.platform == ChannelPlatform.WECHAT_GROUP) {
                Text(
                    "打开微信后，在顶部搜索框粘贴群名，进群下单。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = { onLaunch(direct) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("activity_detail_channel"),
            ) {
                Text(resolveOrderActionLabel(direct))
            }
        }

        if (availableContacts.isNotEmpty()) {
            if (!hasDirectLaunch) {
                Button(
                    onClick = { contactDialogOpen = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activity_detail_contact_boss"),
                ) {
                    Text("联系老板")
                }
            } else {
                OutlinedButton(
                    onClick = { contactDialogOpen = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("activity_detail_contact_boss"),
                ) {
                    Text("联系老板")
                }
            }
        }

        if (!hasDirectLaunch && !needsGroupPick && !hasCustomTitleOnly && availableContacts.isEmpty()) {
            Text(
                "暂未配置群名或下单链接，可先查看商家详情或复制店名手动查找。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("activity_detail_no_channel_hint"),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onOpenMerchantDetail,
                modifier = Modifier
                    .weight(1f)
                    .testTag("activity_open_merchant"),
            ) {
                Text("查看商家详情")
            }
            onCopyMerchantName?.let { copy ->
                OutlinedButton(
                    onClick = copy,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("activity_copy_merchant"),
                ) {
                    Text("复制店名")
                }
            }
        }
    }

    if (contactDialogOpen && availableContacts.isNotEmpty()) {
        MerchantContactSheetDialog(
            contacts = availableContacts,
            onCopyText = onCopyText,
            onDismiss = { contactDialogOpen = false },
        )
    }
}

@Composable
private fun MerchantContactSheetDialog(
    contacts: List<MerchantContact>,
    onCopyText: ((label: String, text: String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("联系老板") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                contacts.forEachIndexed { index, contact ->
                    if (index > 0) HorizontalDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (contact.wechatId.isNotBlank()) {
                            ContactCopyRow(
                                label = "微信号",
                                value = contact.wechatId,
                                copyTag = "contact_copy_wechat_$index",
                                onCopy = onCopyText,
                            )
                        }
                        if (contact.phone.isNotBlank()) {
                            ContactCopyRow(
                                label = "电话",
                                value = contact.phone,
                                copyTag = "contact_copy_phone_$index",
                                onCopy = onCopyText,
                            )
                        }
                        if (contact.joinInstructions.isNotBlank()) {
                            Text(
                                text = contact.joinInstructions,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
    )
}

@Composable
private fun ContactCopyRow(
    label: String,
    value: String,
    copyTag: String,
    onCopy: ((label: String, text: String) -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "$label：$value",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        if (onCopy != null) {
            TextButton(
                onClick = { onCopy(label, value) },
                modifier = Modifier.testTag(copyTag),
            ) {
                Text("复制")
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
