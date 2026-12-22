package com.campuseats.ui.taste

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.campuseats.storage.TasteProfileRepository
import com.campuseats.taste.TasteProfileService
import com.campuseats.ui.components.JinchiCard
import com.campuseats.ui.theme.ToastOrange

/**
 * 「我的」页饮食偏好快捷入口：与复盘、取餐点同排，居中展示。
 * 长期忌口 / 偏好数量作为副标题；空状态保留引导文案。
 */
@Composable
fun TasteProfileEntryCard(
    repository: TasteProfileRepository,
    onClick: () -> Unit,
    service: TasteProfileService? = null,
) {
    val profile by repository.observeProfile().collectAsState(initial = null)
    val dashboardState = service?.let { it.observeDashboard().collectAsState(initial = null) }
    val dashboard = dashboardState?.value
    val locked = profile?.userLocked
    val activeStatuses = profile?.let { repository.activeStatuses(it) }.orEmpty()
    val updateEligible = dashboard?.gate?.eligible == true

    val hasContent = !locked?.hardTaboos.isNullOrEmpty() ||
        !locked?.lockedLikes.isNullOrEmpty() ||
        activeStatuses.isNotEmpty()
    val subtitle = if (hasContent) {
        "忌口 ${locked?.hardTaboos.orEmpty().size} 项 · 偏好 ${locked?.lockedLikes.orEmpty().size} 项"
    } else {
        "还没设置长期偏好"
    }

    JinchiCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .testTag("taste_profile_entry"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Icon(
                imageVector = Icons.Default.FavoriteBorder,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = ToastOrange,
            )
            Text(
                "饮食偏好",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (updateEligible) {
                Text(
                    "有新用餐记录，可更新 AI 推测",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("taste_entry_update_hint"),
                )
            }
        }
    }
}
