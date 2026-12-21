package com.campuseats.ui.capture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.capture.CaptureKind
import com.campuseats.capture.CaptureRedirect
import com.campuseats.capture.PendingCaptureInput
import com.campuseats.capture.bannerMessage
import com.campuseats.capture.purposeLabel
import com.campuseats.capture.visibleFor
import com.campuseats.storage.MealPlanningScene
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 顶栏全局「+」智能捕获入口面板：微信缺少直达转交入口时，可先选用途再选图、拍照或粘贴文本。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartCaptureSheet(
    onPickImage: () -> Unit,
    onCaptureCamera: () -> Unit,
    onPasteText: () -> Unit,
    onDismiss: () -> Unit,
    scenes: Set<MealPlanningScene>,
    selected: SmartCaptureChoice = SmartCaptureChoice.AUTO,
    onPurpose: (SmartCaptureChoice) -> Unit = {},
) {
    val anyTextKind = CaptureKind.entries.any { it.visibleFor(scenes) }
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
                if (CaptureKind.FAVORITES.visibleFor(scenes)) {
                    FilterChip(
                        selected = selected == SmartCaptureChoice.FAVORITES,
                        onClick = { onPurpose(SmartCaptureChoice.FAVORITES) },
                        label = { Text(CaptureKind.FAVORITES.purposeLabel()) },
                        modifier = Modifier.testTag("purpose_favorites"),
                    )
                }
                if (MealPlanningScene.GROUP_BUYS in scenes) {
                    FilterChip(
                        selected = selected == SmartCaptureChoice.GROUP_LIST,
                        onClick = { onPurpose(SmartCaptureChoice.GROUP_LIST) },
                        label = { Text("绑定发团来源") },
                        modifier = Modifier.testTag("purpose_group_list"),
                    )
                }
                if (CaptureKind.GROUP_BUY.visibleFor(scenes)) {
                    FilterChip(
                        selected = selected == SmartCaptureChoice.GROUP_BUY,
                        onClick = { onPurpose(SmartCaptureChoice.GROUP_BUY) },
                        label = { Text(CaptureKind.GROUP_BUY.purposeLabel()) },
                        modifier = Modifier.testTag("purpose_group_buy"),
                    )
                }
                if (CaptureKind.ORDER.visibleFor(scenes)) {
                    FilterChip(
                        selected = selected == SmartCaptureChoice.ORDER,
                        onClick = { onPurpose(SmartCaptureChoice.ORDER) },
                        label = { Text(CaptureKind.ORDER.purposeLabel()) },
                        modifier = Modifier.testTag("purpose_order"),
                    )
                }
                if (MealPlanningScene.PANTRY in scenes) {
                    FilterChip(
                        selected = selected == SmartCaptureChoice.PANTRY,
                        onClick = { onPurpose(SmartCaptureChoice.PANTRY) },
                        label = { Text("囤货入库") },
                        modifier = Modifier.testTag("purpose_pantry"),
                    )
                }
                if (CaptureKind.MEAL.visibleFor(scenes)) {
                    FilterChip(
                        selected = selected == SmartCaptureChoice.MEAL,
                        onClick = { onPurpose(SmartCaptureChoice.MEAL) },
                        label = { Text(CaptureKind.MEAL.purposeLabel()) },
                        modifier = Modifier.testTag("purpose_meal"),
                    )
                }
                if (anyTextKind) {
                    FilterChip(
                        selected = selected == SmartCaptureChoice.AUTO,
                        onClick = { onPurpose(SmartCaptureChoice.AUTO) },
                        label = { Text("智能判断") },
                        modifier = Modifier.testTag("purpose_auto"),
                    )
                }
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
            if (!selected.imageOnly && anyTextKind) SheetAction(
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

/** 收到分享图文或改选用途时展示内容预览与适用用途，不改变下面的导航栈。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CapturePurposeSheet(
    onPick: (CaptureKind) -> Unit,
    onCancel: () -> Unit,
    scenes: Set<MealPlanningScene>,
    input: PendingCaptureInput? = null,
    onAutoClassify: (() -> Unit)? = null,
    onGroupList: (() -> Unit)? = null,
    onPantry: (() -> Unit)? = null,
    reason: String? = null,
    canRecognize: Boolean = true,
    onManual: (CaptureKind) -> Unit,
    onManualGroupList: (() -> Unit)? = null,
    onManualPantry: (() -> Unit)? = null,
) {
    var manual by remember(canRecognize) { mutableStateOf(!canRecognize) }
    val isImage = input?.isImage != false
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
            if (input != null) {
                CaptureInputPreview(input = input)
            }
            if (reason != null) {
                Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (canRecognize) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!manual, { manual = false }, { Text(if (isImage) "识别图片" else "识别文本") })
                    FilterChip(manual, { manual = true }, { Text("手动填写") }, Modifier.testTag("capture_manual"))
                }
            } else {
                Text("可以选择用途，手动填写。")
            }
            val orderedKinds = listOf(
                CaptureKind.FAVORITES,
                CaptureKind.GROUP_BUY,
                CaptureKind.ORDER,
                CaptureKind.MEAL,
            ).filter { it.visibleFor(scenes) }
            val groupList = if (manual) onManualGroupList else onGroupList
            val pantry = if (manual) onManualPantry else onPantry
            if (orderedKinds.isEmpty() && groupList == null && pantry == null) {
                Text("没有可用的用途，请先在选餐习惯中开启相关场景。")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (CaptureKind.FAVORITES in orderedKinds) {
                    TextButton(
                        onClick = { if (manual) onManual(CaptureKind.FAVORITES) else onPick(CaptureKind.FAVORITES) },
                        modifier = Modifier.testTag("capture_kind_favorites"),
                    ) {
                        Text(if (manual) "新增商家" else CaptureKind.FAVORITES.purposeLabel())
                    }
                }
                if (groupList != null) {
                    TextButton(
                        onClick = groupList,
                        modifier = Modifier.testTag("capture_kind_group_list"),
                    ) {
                        Text("绑定发团来源")
                    }
                }
                if (CaptureKind.GROUP_BUY in orderedKinds) {
                    TextButton(
                        onClick = { if (manual) onManual(CaptureKind.GROUP_BUY) else onPick(CaptureKind.GROUP_BUY) },
                        modifier = Modifier.testTag("capture_kind_group_buy"),
                    ) {
                        Text(if (manual) "新建开团活动" else CaptureKind.GROUP_BUY.purposeLabel())
                    }
                }
                if (CaptureKind.ORDER in orderedKinds) {
                    TextButton(
                        onClick = { if (manual) onManual(CaptureKind.ORDER) else onPick(CaptureKind.ORDER) },
                        modifier = Modifier.testTag("capture_kind_order"),
                    ) {
                        Text(CaptureKind.ORDER.purposeLabel())
                    }
                }
                if (pantry != null) {
                    TextButton(
                        onClick = pantry,
                        modifier = Modifier.testTag("capture_kind_pantry"),
                    ) {
                        Text("囤货入库")
                    }
                }
                if (CaptureKind.MEAL in orderedKinds) {
                    TextButton(
                        onClick = { if (manual) onManual(CaptureKind.MEAL) else onPick(CaptureKind.MEAL) },
                        modifier = Modifier.testTag("capture_kind_meal"),
                    ) {
                        Text(CaptureKind.MEAL.purposeLabel())
                    }
                }
                if (!manual && canRecognize && onAutoClassify != null && orderedKinds.isNotEmpty()) {
                    TextButton(
                        onClick = onAutoClassify,
                        modifier = Modifier.testTag("capture_kind_auto"),
                    ) {
                        Text("智能判断")
                    }
                }
            }
            TextButton(onClick = onCancel, modifier = Modifier.testTag("capture_kind_cancel")) { Text("取消") }
        }
    }
}

@Composable
private fun CaptureInputPreview(input: PendingCaptureInput) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("capture_preview"),
    ) {
        if (input.isImage) {
            val uris = input.imageUris.ifEmpty { listOfNotNull(input.imageUri) }
            val count = uris.size
            val previewBitmap = rememberPreviewBitmap(uris.firstOrNull())
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.size(56.dp),
                ) {
                    if (previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap.asImageBitmap(),
                            contentDescription = "待处理图片预览",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(MaterialTheme.shapes.small),
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (count > 1) "已收到 $count 张图片" else "已收到 1 张图片",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.testTag("capture_preview_image"),
                    )
                    Text(
                        text = if (count > 1) {
                            "选择添加或更新商家可一次导入全部图片，其余用途使用首张图片。"
                        } else {
                            "先确认用途，再按所选流程预填内容。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            val snippet = input.text.orEmpty().trim()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "已收到文本",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = snippet.take(240),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("capture_preview_text"),
                )
            }
        }
    }
}

@Composable
private fun rememberPreviewBitmap(uriString: String?): Bitmap? {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, uriString) {
        value = if (uriString.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                decodePreviewThumbnail(context, uriString)
            }
        }
    }
    return bitmap
}

private fun decodePreviewThumbnail(context: android.content.Context, uriString: String): Bitmap? = runCatching {
    val uri = Uri.parse(uriString)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    var sampleSize = 1
    while (longest > 0 && longest / sampleSize > 256) {
        sampleSize *= 2
    }
    val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOptions) }
}.getOrNull()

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
                        TextButton(
                            onClick = task::changePurpose,
                            modifier = Modifier.testTag("capture_task_change_purpose"),
                        ) { Text("改选用途") }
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
