package com.campuseats.ui.capture

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import com.campuseats.capture.CaptureKind
import com.campuseats.capture.CaptureRedirect
import com.campuseats.capture.bannerMessage
import com.campuseats.capture.displayName
import com.campuseats.capture.visibleFor
import com.campuseats.storage.MealPlanningScene

/**
 * 顶栏全局「+」智能捕获入口面板：选图 / 拍照 / 粘贴群文本，不再强制 4 选 1 前置弹窗。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartCaptureSheet(
    onPickImage: () -> Unit,
    onCaptureCamera: () -> Unit,
    onPasteText: () -> Unit,
    onDismiss: () -> Unit,
    scenes: Set<MealPlanningScene>,
    selected: CaptureKind? = null,
    pantry: Boolean = false,
    onPurpose: (CaptureKind?, Boolean) -> Unit = { _, _ -> },
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = BottomSheetDefaults.ContainerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "智能捕获",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CaptureKind.entries.filter { it != CaptureKind.FAVORITES && it.visibleFor(scenes) }.forEach { kind ->
                    FilterChip(
                        selected = !pantry && selected == kind,
                        onClick = { onPurpose(kind, false) },
                        label = { Text(if (kind == CaptureKind.MEAL) "记一餐" else kind.displayName()) },
                        modifier = Modifier.testTag("purpose_${kind.name.lowercase()}"),
                    )
                }
                if (MealPlanningScene.PANTRY in scenes) FilterChip(pantry, { onPurpose(null, true) }, { Text("囤货入库") }, Modifier.testTag("purpose_pantry"))
                FilterChip(!pantry && selected == null, { onPurpose(null, false) }, { Text("智能判断") }, Modifier.testTag("purpose_auto"))
            }
            SheetAction(
                tag = "smart_capture_pick",
                icon = Icons.Default.Image,
                label = "从相册选择截图",
                onClick = onPickImage,
            )
            SheetAction(
                tag = "smart_capture_camera",
                icon = Icons.Default.PhotoCamera,
                label = "拍照识别",
                onClick = onCaptureCamera,
            )
            if (!pantry && CaptureKind.entries.any { it.visibleFor(scenes) }) SheetAction(
                tag = "smart_capture_paste",
                icon = Icons.Default.ContentPaste,
                label = if (MealPlanningScene.GROUP_BUYS in scenes) "粘贴群文本" else "粘贴文本",
                onClick = onPasteText,
            )
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("purpose_cancel")) { Text("取消") }
        }
    }
}

@Composable
private fun SheetAction(
    tag: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(label, modifier = Modifier.padding(start = 12.dp))
    }
}

/**
 * 跨类型自动纠偏轻提示条：点击一键切回先验类型；关闭则保留当前草稿。
 */
@Composable
fun CaptureRedirectBanner(
    redirect: CaptureRedirect,
    onSwitchBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("capture_redirect_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = redirect.bannerMessage(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSwitchBack, modifier = Modifier.testTag("capture_redirect_switch")) {
                Text("切回")
            }
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("capture_redirect_dismiss")) {
                Text("忽略")
            }
        }
    }
}

/** 仅在需要用户决定时展示，不改变下面的导航栈。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CapturePurposeSheet(
    onPick: (CaptureKind) -> Unit,
    onCancel: () -> Unit,
    scenes: Set<MealPlanningScene>,
    onPantry: (() -> Unit)? = null,
    reason: String? = null,
    canRecognize: Boolean = true,
    onManual: (CaptureKind) -> Unit,
    onManualPantry: (() -> Unit)? = null,
) {
    var manual by remember(canRecognize) { mutableStateOf(!canRecognize) }
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp).testTag("capture_kind_picker"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("选择用途", style = MaterialTheme.typography.titleLarge)
            if (reason != null) Text(reason)
            if (canRecognize) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!manual, { manual = false }, { Text("用原内容识别") })
                    FilterChip(manual, { manual = true }, { Text("手动填写") }, Modifier.testTag("capture_manual"))
                }
            } else {
                Text("可以选择用途，手动填写。")
            }
            val kinds = CaptureKind.entries.filter { it.visibleFor(scenes) }
            if (kinds.isEmpty() && onPantry == null) Text("没有可用的用途，请先在选餐习惯中开启相关场景。")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kinds.forEach { kind ->
                    TextButton(
                        onClick = { if (manual) onManual(kind) else onPick(kind) },
                        modifier = Modifier.testTag("capture_kind_${kind.name.lowercase()}"),
                    ) {
                        Text(if (manual && kind == CaptureKind.FAVORITES) "新增商家" else kind.displayName())
                    }
                }
                val pantry = if (manual) onManualPantry else onPantry
                if (pantry != null) TextButton(onClick = pantry, modifier = Modifier.testTag("capture_kind_pantry")) {
                    Text("囤货入库")
                }
            }
            TextButton(onClick = onCancel, modifier = Modifier.testTag("capture_kind_cancel")) { Text("取消") }
        }
    }
}

@Composable
internal fun CaptureProgress(task: CaptureTask, manualMeal: () -> Unit) {
    val status = task.status ?: return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.statusBarsPadding().padding(horizontal = 16.dp).testTag("capture_progress")) {
            if (task.minimized) {
                TextButton(onClick = task::resume, modifier = Modifier.testTag("capture_resume")) {
                    Text(if (task.ready) "$status · 查看" else "$status · 展开")
                }
            } else {
                Text(status, style = MaterialTheme.typography.titleSmall)
                if (!task.failed) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                FlowRow {
                    if (task.failed) {
                        TextButton(onClick = task::retry, modifier = Modifier.testTag("capture_task_retry")) { Text("重试") }
                        TextButton(onClick = task::changePurpose) { Text("改选用途") }
                        if (task.canEnterMeal) TextButton(onClick = { task.cancel(); manualMeal() }) {
                            Text("手动记餐")
                        }
                    } else {
                        TextButton(onClick = task::minimize, modifier = Modifier.testTag("capture_minimize")) {
                            Text("后台处理")
                        }
                    }
                    TextButton(onClick = task::cancel, modifier = Modifier.testTag("capture_task_cancel")) { Text("取消") }
                }
            }
        }
    }
}
