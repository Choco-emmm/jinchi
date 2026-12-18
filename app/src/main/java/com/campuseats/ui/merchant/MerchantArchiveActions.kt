package com.campuseats.ui.merchant

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.storage.MerchantProfile
import kotlin.math.abs

/**
 * 归档二次确认：归档只让商家退出列表 / 推荐 / 采购候选，
 * 开团活动、跟团订单、用餐记录、囤货条目与发团来源仍按原商家保留。
 */
@Composable
fun MerchantArchiveConfirmDialog(
    merchantName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("merchant_archive_confirm_dialog"),
        title = { Text("归档商家") },
        text = {
            Text(
                "归档后「$merchantName」会从商家列表、推荐与采购候选中移出，" +
                    "已有的开团活动、跟团订单、用餐记录与囤货条目仍按原商家保留，" +
                    "之后可在「含已归档」筛选里恢复。",
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.testTag("merchant_archive_confirm_button"),
            ) {
                Text("归档")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("merchant_archive_cancel_button"),
            ) {
                Text("取消")
            }
        },
    )
}


/** 全局操作提示：支持横向划掉，并由根 Scaffold 的宿主放在状态栏安全区。 */
@Composable
fun SwipeDismissSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val dismissThreshold = with(LocalDensity.current) { 80.dp.toPx() }
    SnackbarHost(
        hostState = hostState,
        modifier = modifier,
    ) { data ->
        val dragDistance = remember(data) { mutableFloatStateOf(0f) }
        Snackbar(
            snackbarData = data,
            modifier = Modifier.testTag("global_operation_snackbar").pointerInput(data, dismissThreshold) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, delta ->
                        change.consume()
                        dragDistance.floatValue += delta
                    },
                    onDragEnd = {
                        if (abs(dragDistance.floatValue) >= dismissThreshold) data.dismiss()
                        dragDistance.floatValue = 0f
                    },
                    onDragCancel = { dragDistance.floatValue = 0f },
                )
            },
        )
    }
}

/** 把撤销归档结果交回提示层；归档失败时调用方仍可继续当前表单流程。 */
internal suspend fun performQuickCreateRetraction(
    archiveMerchant: suspend () -> Unit,
    onSuccess: () -> Unit,
    onFailure: (Throwable) -> Unit,
) {
    runCatching { archiveMerchant() }
        .onSuccess { onSuccess() }
        .onFailure { onFailure(it) }
}

/** 面板内快捷新建成功后的短提示；不处理时商家保持正常可用。 */
fun quickCreateRetractionMessage(merchantName: String): String =
    "已添加『$merchantName』"

/**
 * 面板内快捷新建后的撤销入口：只挂一条带「撤销」动作的 Snackbar，不打断创建流程
 * （派发方在协程里调用，不等用户选择，快建弹窗照常关闭、新商家照常自动选中）。
 * 用户点「撤销」时由调用方把该商家归档：不物理删除，历史与后续恢复都不受影响。
 */
suspend fun SnackbarHostState.showQuickCreateRetraction(
    profile: MerchantProfile,
    onRetract: (merchantId: String) -> Unit,
): SnackbarResult {
    val result = showSnackbar(
        message = quickCreateRetractionMessage(profile.merchant.name),
        actionLabel = "撤销",
        withDismissAction = true,
        duration = SnackbarDuration.Short,
    )
    if (result == SnackbarResult.ActionPerformed) {
        onRetract(profile.merchant.id)
    }
    return result
}
