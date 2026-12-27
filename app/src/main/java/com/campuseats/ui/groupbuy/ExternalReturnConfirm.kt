package com.campuseats.ui.groupbuy

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.campuseats.core.Clock
import com.campuseats.storage.CampusJoinUndoSnapshot
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.toCampusJoinUndoSnapshot
import kotlinx.coroutines.launch

/** 从某场开团活动成功外跳后，等待回到前台展示的一次性轻量确认上下文。 */
data class PendingExternalReturn(
    val activityId: String,
    val merchantName: String,
    val mealSlotLabel: String,
    val launchedAtEpochMillis: Long,
    val sequence: Long,
)

/**
 * 微信或其他外部下单 App 返回时的轻量确认状态机：
 * - 仅在活动外跳真正成功后调用 [arm] 登记；
 * - 必须经历一次后台切换 [onBackground] 后，首次回前台 [onForeground] 才消费并弹出轻量条；
 * - 连续两场活动先后外跳时，后一次覆盖前一次，避免串单；
 * - 忽略或重复回前台回调均不会重复询问；
 * - 已跟团的活动既不登记也不询问。
 */
class ExternalReturnConfirmCoordinator(
    private val clock: Clock,
) {
    private var armedLaunch: PendingExternalReturn? = null
    private var sawBackground: Boolean = false
    private var nextSequence: Long = 0L

    var prompt by mutableStateOf<PendingExternalReturn?>(null)
        private set

    fun arm(
        activityId: String,
        merchantName: String,
        mealSlotLabel: String,
        alreadyJoined: Boolean,
    ) {
        if (alreadyJoined) {
            armedLaunch = null
            sawBackground = false
            return
        }
        nextSequence += 1L
        prompt = null
        sawBackground = false
        armedLaunch = PendingExternalReturn(
            activityId = activityId,
            merchantName = merchantName.ifBlank { "本次商家" },
            mealSlotLabel = mealSlotLabel.ifBlank { "本次开团" },
            launchedAtEpochMillis = clock.nowEpochMillis(),
            sequence = nextSequence,
        )
    }

    fun onBackground() {
        if (armedLaunch != null) {
            sawBackground = true
        }
    }

    fun onForeground(isAlreadyJoined: (String) -> Boolean = { false }) {
        val pending = armedLaunch ?: return
        if (!sawBackground) return
        armedLaunch = null
        sawBackground = false
        if (isAlreadyJoined(pending.activityId)) {
            prompt = null
            return
        }
        prompt = pending
    }

    fun dismiss() {
        prompt = null
    }

    fun consumeForConfirm(): PendingExternalReturn? {
        val current = prompt ?: return null
        prompt = null
        return current
    }
}

val LocalExternalReturnConfirm = staticCompositionLocalOf<ExternalReturnConfirmCoordinator?> { null }

@Composable
internal fun rememberExternalReturnConfirmCoordinator(clock: Clock): ExternalReturnConfirmCoordinator =
    remember(clock) { ExternalReturnConfirmCoordinator(clock) }

internal fun GroupBuyActivity.mealSlotLabel(): String = when (mealSlot) {
    CampusMealSlot.BREAKFAST -> "早餐"
    CampusMealSlot.LUNCH -> "午餐"
    CampusMealSlot.DINNER -> "晚餐"
    null -> "本次开团"
}

/**
 * 底部非阻塞轻量确认条：显示刚外跳活动的商家与餐次，支持确认、只是看看或直接忽略。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExternalReturnConfirmBar(
    pending: PendingExternalReturn,
    onConfirm: () -> Unit,
    onJustLooking: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("external_return_confirm_bar"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "${pending.merchantName} · ${pending.mealSlotLabel}，下单了吗？",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("external_return_confirm_title"),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("external_return_dismiss"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "忽略",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Button(
                    onClick = onConfirm,
                    modifier = Modifier.testTag("external_return_confirm"),
                ) {
                    Text("已下单，记到今日", maxLines = 1)
                }
                TextButton(
                    onClick = onJustLooking,
                    modifier = Modifier.testTag("external_return_just_looking"),
                ) {
                    Text("只是看看", maxLines = 1)
                }
            }
        }
    }
}

/**
 * 宿主组件：绑定生命周期观察，挂载轻量确认条，并复用单点一键记录与多点取餐选择面板。
 */
@Composable
internal fun ExternalReturnConfirmHost(
    coordinator: ExternalReturnConfirmCoordinator,
    activities: List<GroupBuyActivity>,
    pickupPoints: List<PickupPoint>,
    supportedPointsFor: (GroupBuyActivity) -> List<PickupPoint>,
    rememberedPointIdFor: (GroupBuyActivity) -> String?,
    onJoinCampus: suspend (activity: GroupBuyActivity, pointId: String?, note: String?) -> Result<Unit>,
    onUndoCampusJoin: suspend (snapshot: CampusJoinUndoSnapshot) -> Result<Unit>,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var sheetActivity by remember { mutableStateOf<GroupBuyActivity?>(null) }
    var quickFeedback by remember { mutableStateOf<QuickFollowFeedback?>(null) }
    var feedbackSeq by remember { mutableStateOf(0L) }

    DisposableEffect(lifecycleOwner, coordinator, activities) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> coordinator.onBackground()
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> coordinator.onForeground { id ->
                    activities.firstOrNull { it.id == id }?.disposition == GroupBuyDisposition.JOINED
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pending = coordinator.prompt
    val activeActivity = pending?.let { p -> activities.firstOrNull { it.id == p.activityId } }
    if (pending != null && activeActivity != null && !activeActivity.isClosed && activeActivity.disposition != GroupBuyDisposition.JOINED) {
        ExternalReturnConfirmBar(
            pending = pending,
            onConfirm = {
                val target = activities.firstOrNull { it.id == pending.activityId }
                coordinator.consumeForConfirm()
                if (target == null || target.isClosed || target.disposition == GroupBuyDisposition.JOINED) {
                    return@ExternalReturnConfirmBar
                }
                val supported = supportedPointsFor(target).ifEmpty { pickupPoints }
                val singlePoint = singleConfirmedPickupPoint(target, supported)
                if (singlePoint != null) {
                    val snapshot = target.toCampusJoinUndoSnapshot()
                    scope.launch {
                        onJoinCampus(target, singlePoint.id, null)
                            .onSuccess {
                                feedbackSeq += 1L
                                quickFeedback = QuickFollowFeedback(
                                    snapshot = snapshot,
                                    pointName = singlePoint.name,
                                    merchantName = pending.merchantName,
                                    sequence = feedbackSeq,
                                )
                            }
                            .onFailure { onShowMessage(it.message ?: "保存跟团信息失败") }
                    }
                } else {
                    sheetActivity = target
                }
            },
            onJustLooking = coordinator::dismiss,
            onDismiss = coordinator::dismiss,
            modifier = modifier,
        )
    } else if (quickFeedback != null) {
        val feedback = quickFeedback!!
        QuickFollowSnackbarBar(
            feedback = feedback,
            onEdit = {
                quickFeedback = null
                sheetActivity = activities.firstOrNull { it.id == feedback.snapshot.activityId }
            },
            onUndo = {
                quickFeedback = null
                scope.launch {
                    onUndoCampusJoin(feedback.snapshot)
                        .onSuccess { onShowMessage("已撤销本地跟团记录，微信订单不受影响") }
                        .onFailure { onShowMessage(it.message ?: "撤销失败") }
                }
            },
            onDismiss = {
                if (quickFeedback?.sequence == feedback.sequence) {
                    quickFeedback = null
                }
            },
            modifier = modifier
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }

    sheetActivity?.let { target ->
        val supported = supportedPointsFor(target).ifEmpty { pickupPoints }
        CampusJoinPickupSheet(
            activity = target,
            points = supported,
            rememberedPointId = rememberedPointIdFor(target),
            onDismiss = { sheetActivity = null },
            onConfirm = { pointId, note ->
                sheetActivity = null
                scope.launch {
                    onJoinCampus(target, pointId, note)
                        .onSuccess {
                            onShowMessage(
                                if (target.disposition == GroupBuyDisposition.JOINED) "已更新取餐信息" else "已记到今日",
                            )
                        }
                        .onFailure { onShowMessage(it.message ?: "保存跟团信息失败") }
                }
            },
        )
    }
}
