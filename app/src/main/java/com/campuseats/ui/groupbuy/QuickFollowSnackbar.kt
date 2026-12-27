package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.CampusJoinUndoSnapshot
import kotlinx.coroutines.delay

/** 校园团餐一键跟团后的底部短提示状态，始终绑定到单场活动快照。 */
data class QuickFollowFeedback(
    val snapshot: CampusJoinUndoSnapshot,
    val pointName: String,
    val merchantName: String? = null,
    val sequence: Long = 0L,
)

/** 宿主用于将列表页底部反馈条固定在视口底部，避免随 LazyColumn 滚动。 */
class QuickFollowBarSlot {
    var feedback by mutableStateOf<QuickFollowFeedback?>(null)
    var onEdit: () -> Unit = {}
    var onUndo: () -> Unit = {}
    var onDismiss: () -> Unit = {}
}

private const val QUICK_FOLLOW_AUTO_DISMISS_MS = 6_000L

/**
 * 底部轻量反馈条：单取餐点一键记录后展示，支持「修改」与「撤销」两个本地操作。
 * 不使用硬编码颜色，兼容深浅色、320dp 窄屏与 1.4 倍字号。
 */
@Composable
internal fun QuickFollowSnackbarBar(
    feedback: QuickFollowFeedback,
    onEdit: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(feedback.sequence) {
        delay(QUICK_FOLLOW_AUTO_DISMISS_MS)
        onDismiss()
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("quick_follow_snackbar"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = buildString {
                    append("已记到今日 · ")
                    if (!feedback.merchantName.isNullOrBlank()) {
                        append(feedback.merchantName)
                        append(" · ")
                    }
                    append(feedback.pointName)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("quick_follow_snackbar_text"),
            )
            TextButton(
                onClick = onEdit,
                modifier = Modifier.testTag("quick_follow_edit"),
            ) {
                Text(
                    text = "修改",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.inversePrimary,
                    maxLines = 1,
                )
            }
            TextButton(
                onClick = onUndo,
                modifier = Modifier.testTag("quick_follow_undo"),
            ) {
                Text(
                    text = "撤销",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.inversePrimary,
                    maxLines = 1,
                )
            }
        }
    }
}
