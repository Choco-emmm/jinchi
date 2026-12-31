package com.campuseats.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyTimes
import com.campuseats.ui.groupbuy.ActivityFoodArt
import java.time.ZoneId

@Composable
internal fun HomeOnlineGroupBuysSection(
    activities: List<GroupBuyActivity>,
    merchantNames: Map<String, String>,
    zoneId: ZoneId = ZoneId.systemDefault(),
    onOpenActivity: (GroupBuyActivity) -> Unit,
) {
    if (activities.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val previewCount = 2
    Column(Modifier.fillMaxWidth().testTag("home_online_group_buys")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("线上团购", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("${activities.size} 场", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        val rows = if (expanded) activities else activities.take(previewCount)
        rows.forEachIndexed { index, activity ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            key(activity.id) {
                OnlineGroupBuyRow(
                    activity, merchantNames[activity.merchantId] ?: "商家已删除", zoneId,
                    onClick = { onOpenActivity(activity) },
                )
            }
        }
        if (activities.size > previewCount) {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.align(Alignment.CenterHorizontally).testTag("home_online_group_buys_expand"),
            ) {
                Text(if (expanded) "收起场次" else "展开其余 ${activities.size - previewCount} 场")
            }
        }
    }
}

@Composable
private fun OnlineGroupBuyRow(
    activity: GroupBuyActivity,
    name: String,
    zoneId: ZoneId,
    onClick: () -> Unit,
) {
    val cutoff = activity.cutoffAtEpochMillis?.let { "截单 ${GroupBuyTimes.instantText(it, zoneId)}" }
        ?: GroupBuyTimes.cutoffMissingLabel(activity.bookingState)
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home_online_group_buy_${activity.id}")
            .clickable(role = Role.Button, onClickLabel = "查看团购详情", onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActivityFoodArt(activity)
        BoxWithConstraints(Modifier.weight(1f)) {
            val stacked = maxWidth < 245.dp * LocalDensity.current.fontScale
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (activity.summary.isNotBlank()) Text(
                        activity.summary, style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (stacked) OnlineCutoff(cutoff)
                }
                if (!stacked) OnlineCutoff(cutoff)
            }
        }
    }
}

@Composable
private fun OnlineCutoff(label: String) {
    Text(
        label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
    )
}
