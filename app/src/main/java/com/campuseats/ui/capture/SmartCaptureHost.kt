package com.campuseats.ui.capture

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.campuseats.capture.CaptureKind
import com.campuseats.capture.CaptureRedirect
import com.campuseats.capture.ContextHint
import com.campuseats.capture.FavoritesImportAnalysis
import com.campuseats.capture.GroupBuyActiveOutcome
import com.campuseats.capture.MealCaptureResult
import com.campuseats.capture.PendingCaptureInput
import com.campuseats.capture.SmartCaptureResult
import com.campuseats.capture.SmartCaptureRouter
import com.campuseats.capture.asHint
import com.campuseats.capture.isPersonalBackupText
import com.campuseats.capture.visibleFor
import com.campuseats.core.AppContainer
import com.campuseats.order.OrderRecognition
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.backup.PERSONAL_BACKUP_MESSAGE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.util.UUID

/** 顶栏「+」面板里预选的捕获用途；[imageOnly] 仅适用于截图，隐藏粘贴文本入口。 */
enum class SmartCaptureChoice(val imageOnly: Boolean = false) {
    AUTO,
    FAVORITES,
    GROUP_LIST(imageOnly = true),
    GROUP_BUY,
    ORDER,
    PANTRY(imageOnly = true),
    MEAL,
}

internal fun SmartCaptureChoice.asKind(): CaptureKind? = when (this) {
    SmartCaptureChoice.FAVORITES -> CaptureKind.FAVORITES
    SmartCaptureChoice.GROUP_BUY -> CaptureKind.GROUP_BUY
    SmartCaptureChoice.ORDER -> CaptureKind.ORDER
    SmartCaptureChoice.MEAL -> CaptureKind.MEAL
    SmartCaptureChoice.AUTO, SmartCaptureChoice.GROUP_LIST, SmartCaptureChoice.PANTRY -> null
}

/**
 * 智能捕获协调宿主（ADR-0017 §3）：持有路由结果分桶、待处理输入、纠偏条 / 用途面板 /
 * 顶表面板与相机 URI 状态，承接路由编排（图片 / 多图 / 文本 → 智能捕获路由器 → 分桶预填）。
 *
 * 装配层只通过回调接入：[onNavigate] 按目标类型与输入切路由，[onShowMessage] 提示失败；
 * 宿主不持有导航控制器与具体路由串。
 */
class SmartCaptureHostState(
    private val router: SmartCaptureRouter,
    private val openPantry: (String) -> Unit,
    private val openGroupList: (String) -> Unit = {},
    private val scope: CoroutineScope,
    private val onNavigate: (CaptureKind, PendingCaptureInput) -> Unit,
    private val onShowMessage: (String) -> Unit,
) {
    // 按目标类型分桶的预填草稿 / 落库结果，供对应编辑页直接消费。
    var prefilledGroupBuy by mutableStateOf<GroupBuyActiveOutcome?>(null)
        private set
    var prefilledMeal by mutableStateOf<MealCaptureResult?>(null)
        private set
    var prefilledOrder by mutableStateOf<OrderRecognition?>(null)
        private set
    var prefilledFavorites by mutableStateOf<FavoritesImportAnalysis?>(null)
        private set

    var captureRedirect by mutableStateOf<CaptureRedirect?>(null)
        private set
    var pendingCaptureInput by mutableStateOf<PendingCaptureInput?>(null)
        private set
    internal var selection by mutableStateOf<SmartCaptureResult.NeedsKindSelection?>(null)
        private set
    internal var selectionInput by mutableStateOf<PendingCaptureInput?>(null)
        private set
    val captureKindPickerOpen get() = selection != null
    val selectingImage get() = selectionInput?.isImage == true
    var smartCaptureSheetOpen by mutableStateOf(false)
        private set

    private var cameraUri: Uri? = null
    private var cameraLauncher: ((Uri) -> Unit)? = null
    private var appContext: Context? = null

    fun bindCamera(context: Context, launcher: (Uri) -> Unit) {
        appContext = context
        cameraLauncher = launcher
    }

    var choice by mutableStateOf(SmartCaptureChoice.AUTO)
        private set

    fun choosePurpose(next: SmartCaptureChoice) {
        choice = next
    }

    fun openSheet(scenes: Set<MealPlanningScene> = MealPlanningScene.entries.toSet()) {
        choice = when {
            CaptureKind.entries.any { it.visibleFor(scenes) } -> SmartCaptureChoice.AUTO
            MealPlanningScene.PANTRY in scenes -> SmartCaptureChoice.PANTRY
            else -> SmartCaptureChoice.AUTO
        }
        smartCaptureSheetOpen = true
    }

    fun receiveSharedText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (isPersonalBackupText(trimmed)) {
            onShowMessage(PERSONAL_BACKUP_MESSAGE)
            return
        }
        if (task.status != null) {
            onShowMessage("请先处理上一份识别结果")
            return
        }
        captureRedirect = null
        selectionInput = PendingCaptureInput(text = trimmed)
        selection = SmartCaptureResult.NeedsKindSelection(ContextHint.NONE, null)
    }

    fun receiveSharedImages(uris: List<String>) {
        val clean = uris.filter { it.isNotBlank() }.distinct()
        val first = clean.firstOrNull() ?: return
        if (task.status != null) {
            onShowMessage("请先处理上一份识别结果")
            return
        }
        captureRedirect = null
        selectionInput = PendingCaptureInput(imageUri = first, imageUris = clean)
        selection = SmartCaptureResult.NeedsKindSelection(ContextHint.NONE, null)
    }

    fun autoClassifyPending() {
        val source = selectionInput ?: pendingCaptureInput ?: return
        submit(source, ContextHint.NONE, explicit = false)
    }

    fun acceptPickedImage(uri: String) {
        val input = PendingCaptureInput(imageUri = uri, imageUris = listOf(uri))
        when (choice) {
            SmartCaptureChoice.PANTRY -> {
                pendingCaptureInput = input
                captureRedirect = null
                openPantry(uri)
            }
            SmartCaptureChoice.GROUP_LIST -> {
                pendingCaptureInput = input
                captureRedirect = null
                openGroupList(uri)
            }
            SmartCaptureChoice.AUTO -> runCaptureImage(uri, ContextHint.NONE)
            else -> recaptureAs(requireNotNull(choice.asKind()), input)
        }
    }

    fun acceptPastedText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (isPersonalBackupText(trimmed)) {
            onShowMessage(PERSONAL_BACKUP_MESSAGE)
            return
        }
        val kind = choice.asKind()
        if (kind == null) runCaptureText(trimmed, ContextHint.NONE)
        else recaptureAs(kind, PendingCaptureInput(text = trimmed))
    }

    fun importPendingPantry() {
        val input = selectionInput ?: return
        val uri = input.imageUri ?: return
        pendingCaptureInput = input
        dismissPicker()
        captureRedirect = null
        openPantry(uri)
    }

    fun importPendingGroupList() {
        val input = selectionInput ?: return
        val uri = input.imageUri ?: return
        pendingCaptureInput = input
        dismissPicker()
        captureRedirect = null
        openGroupList(uri)
    }
    fun dismissPicker() {
        selection = null
        selectionInput = null
    }
    fun changePurpose() {
        selectionInput = pendingCaptureInput ?: return
        selection = SmartCaptureResult.NeedsKindSelection(ContextHint.NONE, null)
    }
    fun chooseManual() {
        dismissPicker()
        pendingCaptureInput = null
        captureRedirect = null
        clearPrefillOrder()
    }
    fun closeSheet() { smartCaptureSheetOpen = false }

    fun dismissRedirect() { captureRedirect = null }

    fun clearPrefillGroupBuy() { prefilledGroupBuy = null }
    fun clearPrefillMeal() { prefilledMeal = null }
    fun clearPrefillOrder() { prefilledOrder = null }
    fun clearPrefillFavorites() { prefilledFavorites = null }

    fun presentCapture(result: SmartCaptureResult, input: PendingCaptureInput) {
        when (result) {
            is SmartCaptureResult.Rejected -> {
                dismissPicker()
                captureRedirect = null
                onShowMessage(result.message)
            }
            is SmartCaptureResult.NeedsKindSelection -> {
                selectionInput = input
                selection = result
            }
            is SmartCaptureResult.Routed -> {
                pendingCaptureInput = input
                dismissPicker()
                if (result.payload == null) onShowMessage("识别未完成，请在所选表单中手动填写。")
                captureRedirect = if (result.redirected) {
                    CaptureRedirect(result.kind, result.originalHint)
                } else {
                    null
                }
                when (result.kind) {
                    CaptureKind.GROUP_BUY -> prefilledGroupBuy = result.payload?.groupBuy
                    CaptureKind.MEAL -> prefilledMeal = result.payload?.meal
                    CaptureKind.ORDER -> prefilledOrder = result.payload?.order
                    CaptureKind.FAVORITES -> prefilledFavorites = result.payload?.favorites
                }
                onNavigate(result.kind, input)
            }
        }
    }

    internal val task = CaptureTask(
        CoroutineScope(scope.coroutineContext + Dispatchers.Main.immediate),
        execute = { request, stage ->
            val input = request.input
            if (input.isImage) {
                router.routeImages(input.imageUris.ifEmpty { listOf(requireNotNull(input.imageUri)) },
                    request.hint, request.explicit, stage)
            } else router.routeText(requireNotNull(input.text), request.hint, request.explicit, stage)
        },
        deliver = ::presentCapture,
    )

    private fun submit(input: PendingCaptureInput, hint: ContextHint, explicit: Boolean = false) {
        if (task.status != null) {
            onShowMessage("请先处理上一份识别结果")
            return
        }
        dismissPicker()
        task.start(CaptureRequest(input, hint, explicit))
    }

    fun runCaptureImage(uri: String, hint: ContextHint) = submit(PendingCaptureInput(imageUri = uri), hint)

    fun runCaptureImages(uris: List<String>, hint: ContextHint) =
        submit(PendingCaptureInput(imageUri = uris.firstOrNull(), imageUris = uris), hint)

    fun runCaptureText(text: String, hint: ContextHint) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (isPersonalBackupText(trimmed)) {
            onShowMessage(PERSONAL_BACKUP_MESSAGE)
            return
        }
        submit(PendingCaptureInput(text = trimmed), hint)
    }

    fun recaptureAs(kind: CaptureKind, source: PendingCaptureInput? = selectionInput ?: pendingCaptureInput) {
        submit(source ?: return, kind.asHint(), explicit = true)
    }

    fun launchCameraCapture() {
        val context = appContext ?: return
        runCatching {
            val dir = File(context.filesDir, "camera").apply { mkdirs() }
            val file = File(dir, "capture-${UUID.randomUUID()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.camera", file)
            cameraUri = uri
            cameraLauncher?.invoke(uri)
        }.onFailure { onShowMessage("相机不可用，请改用相册选择") }
    }
}

/**
 * 装配侧宿主工厂：绑定相机拍照启动器，返回可被各路由页读取分桶预填的宿主状态。
 */
@Composable
fun rememberSmartCaptureHost(
    container: AppContainer,
    scope: CoroutineScope,
    onNavigate: (CaptureKind, PendingCaptureInput) -> Unit,
    onShowMessage: (String) -> Unit,
    openPantry: (String) -> Unit = {},
    openGroupList: (String) -> Unit = {},
): SmartCaptureHostState {
    val state = remember(container, scope) {
        SmartCaptureHostState(
            router = container.smartCaptureRouter,
            openPantry = openPantry,
            openGroupList = openGroupList,
            scope = scope,
            onNavigate = onNavigate,
            onShowMessage = onShowMessage,
        )
    }
    val context = LocalContext.current
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) cameraUri?.let { state.acceptPickedImage(it.toString()) }
    }
    state.bindCamera(context) { uri ->
        cameraUri = uri
        cameraLauncher.launch(uri)
    }
    return state
}
