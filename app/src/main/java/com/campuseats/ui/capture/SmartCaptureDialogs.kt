package com.campuseats.ui.capture

import androidx.compose.runtime.Composable
import com.campuseats.capture.CaptureKind
import com.campuseats.capture.ContextHint
import com.campuseats.storage.MealPlanningScene
import com.campuseats.ui.AppRoutes

@Composable
internal fun SmartCaptureDialogs(
    scenes: Set<MealPlanningScene>,
    captureHost: SmartCaptureHostState,
    quickImportHint: ContextHint?,
    onHintChange: (ContextHint?) -> Unit,
    onCreateManually: () -> Unit,
    onPickImage: () -> Unit,
    onNavigateCapture: (String) -> Unit,
) {
    if (quickImportHint != null) {
        QuickImportDialog(
            onDismiss = { onHintChange(null) },
            onParse = { text ->
                onHintChange(null)
                // 粘贴文本先验由入口决定（今日快捷入库 = 店铺收藏；全局 + = 无先验）。
                if (quickImportHint == ContextHint.NONE) captureHost.acceptPastedText(text)
                else captureHost.runCaptureText(text, quickImportHint)
            },
            onCreateManually = {
                onHintChange(null)
                onCreateManually()
            },
        )
    }

    // 顶栏全局「+」面板：选图 / 拍照 / 粘贴群文本。
    if (captureHost.smartCaptureSheetOpen) {
        SmartCaptureSheet(
            scenes = scenes,
            selected = captureHost.choice,
            onPurpose = captureHost::choosePurpose,
            onPickImage = {
                captureHost.closeSheet()
                onPickImage()
            },
            onCaptureCamera = {
                captureHost.closeSheet()
                captureHost.launchCameraCapture()
            },
            onPasteText = {
                captureHost.closeSheet()
                onHintChange(ContextHint.NONE)
            },
            onDismiss = captureHost::closeSheet,
        )
    }

    captureHost.selection?.let { selection ->
        val isImage = captureHost.selectingImage
        val pantry = MealPlanningScene.PANTRY in scenes && isImage
        val groupList = MealPlanningScene.GROUP_BUYS in scenes && isImage
        CapturePurposeSheet(
            input = captureHost.selectionInput,
            reason = selection.reason,
            canRecognize = selection.canRecognize,
            scenes = scenes,
            onPick = { captureHost.recaptureAs(it) },
            onAutoClassify = captureHost::autoClassifyPending,
            onGroupList = if (groupList) captureHost::importPendingGroupList else null,
            onPantry = if (pantry) captureHost::importPendingPantry else null,
            onCancel = captureHost::dismissPicker,
            onManual = { kind ->
                captureHost.chooseManual()
                onNavigateCapture(
                    when (kind) {
                        CaptureKind.MEAL -> AppRoutes.newUnboundMealRecord()
                        CaptureKind.ORDER -> AppRoutes.SHARE_ORDER
                        CaptureKind.GROUP_BUY -> AppRoutes.newGroupActivity()
                        CaptureKind.FAVORITES -> AppRoutes.newMerchant()
                    },
                )
            },
            onManualGroupList = if (groupList) ({
                captureHost.chooseManual()
                onNavigateCapture(AppRoutes.groupListImport(""))
            }) else null,
            onManualPantry = if (pantry) ({
                captureHost.chooseManual()
                onNavigateCapture(AppRoutes.pantryImport(""))
            }) else null,
        )
    }
}
