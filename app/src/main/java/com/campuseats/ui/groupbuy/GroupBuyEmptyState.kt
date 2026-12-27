package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterAltOff
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 开团列表的七种确定性空状态原因。
 */
internal enum class GroupBuyEmptyReason {
    FILTER_NO_RESULTS,
    ALL_CUTOFF,
    NO_MERCHANTS,
    NO_WATCH_SOURCES,
    MISSING_NOTIFICATION_PERMISSION,
    WAITING_FIRST_NOTIFICATION,
    RECEIVED_NO_GROUP_BUY,
}

internal data class GroupBuyEmptyStateSpec(
    val title: String,
    val message: String,
    val primaryActionLabel: String,
    val icon: ImageVector,
    val showSimulationAction: Boolean,
)

/**
 * 按固定优先级解析开团列表空状态：
 * 已有活动被筛选隐藏时优先恢复筛选；其次是活动均已截单；
 * 仅在没有活动时按收店、关联群、通知权限、等首条通知、已接收未开团的顺序提示。
 */
internal fun resolveGroupBuyEmptyState(
    hasMerchants: Boolean,
    hasEnabledWatchSource: Boolean,
    hasNotificationPermission: Boolean,
    hasReceivedNotification: Boolean,
    hasAnyActivities: Boolean,
    hasFilteredOutActivities: Boolean,
    hasCutoffActivities: Boolean,
    hasCampusActivities: Boolean,
    isBookableOrEmptyList: Boolean,
): GroupBuyEmptyReason {
    if (hasFilteredOutActivities) {
        return GroupBuyEmptyReason.FILTER_NO_RESULTS
    }
    if (hasAnyActivities && hasCutoffActivities && isBookableOrEmptyList) {
        return GroupBuyEmptyReason.ALL_CUTOFF
    }
    if (!hasMerchants) {
        return GroupBuyEmptyReason.NO_MERCHANTS
    }
    if (!hasEnabledWatchSource) {
        return GroupBuyEmptyReason.NO_WATCH_SOURCES
    }
    if (!hasNotificationPermission) {
        return GroupBuyEmptyReason.MISSING_NOTIFICATION_PERMISSION
    }
    if (!hasReceivedNotification) {
        return GroupBuyEmptyReason.WAITING_FIRST_NOTIFICATION
    }
    return GroupBuyEmptyReason.RECEIVED_NO_GROUP_BUY
}

internal fun emptyStateSpec(
    reason: GroupBuyEmptyReason,
    hasCampusActivities: Boolean = true,
): GroupBuyEmptyStateSpec = when (reason) {
    GroupBuyEmptyReason.FILTER_NO_RESULTS -> GroupBuyEmptyStateSpec(
        title = "筛选无结果",
        message = "当前筛选条件下没有开团活动。",
        primaryActionLabel = "清除筛选",
        icon = Icons.Default.FilterAltOff,
        showSimulationAction = false,
    )
    GroupBuyEmptyReason.ALL_CUTOFF -> GroupBuyEmptyStateSpec(
        title = "活动均已截单",
        message = "今天的活动均已截单，可以切换其他日期或查看历史记录。",
        primaryActionLabel = if (hasCampusActivities) "切换日期" else "查看历史",
        icon = Icons.Default.Schedule,
        showSimulationAction = false,
    )
    GroupBuyEmptyReason.NO_MERCHANTS -> GroupBuyEmptyStateSpec(
        title = "还没有添加商家",
        message = "先去导入食单或添加想跟的团餐商家。",
        primaryActionLabel = "添加商家",
        icon = Icons.Default.Storefront,
        showSimulationAction = true,
    )
    GroupBuyEmptyReason.NO_WATCH_SOURCES -> GroupBuyEmptyStateSpec(
        title = "还没有关联群聊",
        message = "已添加商家，关联对应微信群后就能自动整理开团。",
        primaryActionLabel = "关联群聊",
        icon = Icons.Default.Forum,
        showSimulationAction = true,
    )
    GroupBuyEmptyReason.MISSING_NOTIFICATION_PERMISSION -> GroupBuyEmptyStateSpec(
        title = "缺少通知权限",
        message = "尚未开启通知访问权限，暂时无法接收微信群里的开团消息。",
        primaryActionLabel = "开启通知权限",
        icon = Icons.Default.NotificationsOff,
        showSimulationAction = true,
    )
    GroupBuyEmptyReason.WAITING_FIRST_NOTIFICATION -> GroupBuyEmptyStateSpec(
        title = "正在等首条通知",
        message = "一切已就绪，等群里发来新消息就会整理出来，暂时没消息也不用担心。",
        primaryActionLabel = "排查接收",
        icon = Icons.Default.WatchLater,
        showSimulationAction = true,
    )
    GroupBuyEmptyReason.RECEIVED_NO_GROUP_BUY -> GroupBuyEmptyStateSpec(
        title = "暂未发现新开团",
        message = "已收到群通知，暂时还没有识别到新的开团消息。",
        primaryActionLabel = "浏览商家",
        icon = Icons.Default.Inbox,
        showSimulationAction = true,
    )
}

@Composable
internal fun GroupBuyEmptyStateCard(
    reason: GroupBuyEmptyReason,
    hasCampusActivities: Boolean,
    onPrimaryAction: () -> Unit,
    onTrySimulation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spec = emptyStateSpec(reason, hasCampusActivities)
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier
            .fillMaxWidth()
            .testTag("group_buy_empty_${reason.name}"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = spec.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = spec.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.heightIn(min = 2.dp))
            Button(
                onClick = onPrimaryAction,
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .testTag("group_buy_empty_primary"),
            ) {
                Text(spec.primaryActionLabel)
            }
            if (spec.showSimulationAction) {
                TextButton(
                    onClick = onTrySimulation,
                    modifier = Modifier.testTag("group_buy_try_simulation"),
                ) {
                    Text("体验示例开团")
                }
            }
        }
    }
}
