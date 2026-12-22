package com.campuseats.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Store
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.capture.CaptureKind
import com.campuseats.capture.visibleFor
import com.campuseats.storage.MealPlanningScene
import com.campuseats.ui.theme.ToastOrange

/** 全局顶栏「+」快捷添加条目：每条复用既有业务或识图流程，不新增平行识别入口。 */
enum class QuickAddEntryId {
    ADD_MERCHANT,
    RECORD_MEAL,
    CAPTURE_MEAL,
    RECORD_GROUP,
    CAPTURE_GROUP,
    RECORD_ORDER,
    IMPORT_FAVORITES,
    IMPORT_GROUP_LIST,
    IMPORT_PANTRY,
    ADD_PANTRY,
    OPEN_LISTS,
}

data class QuickAddEntry(
    val id: QuickAddEntryId,
    val label: String,
    val icon: ImageVector,
    val description: String,
    val onClick: () -> Unit,
)

/** 各快捷条目的装配回调；为空表示当前页不提供该入口。 */
data class QuickAddActions(
    val onAddMerchant: (() -> Unit)? = null,
    val onRecordMeal: (() -> Unit)? = null,
    val onCaptureMeal: (() -> Unit)? = null,
    val onRecordGroup: (() -> Unit)? = null,
    val onCaptureGroup: (() -> Unit)? = null,
    val onRecordOrder: (() -> Unit)? = null,
    val onImportFavorites: (() -> Unit)? = null,
    val onImportGroupList: (() -> Unit)? = null,
    val onImportPantry: (() -> Unit)? = null,
    val onAddPantry: (() -> Unit)? = null,
    val onOpenLists: (() -> Unit)? = null,
)

private fun quickAddOrder(tab: HomeTab): List<QuickAddEntryId> = when (tab) {
    HomeTab.TODAY -> listOf(
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.CAPTURE_MEAL,
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.CAPTURE_GROUP,
        QuickAddEntryId.RECORD_ORDER,
        QuickAddEntryId.ADD_PANTRY,
        QuickAddEntryId.IMPORT_PANTRY,
        QuickAddEntryId.IMPORT_FAVORITES,
        QuickAddEntryId.IMPORT_GROUP_LIST,
        QuickAddEntryId.OPEN_LISTS,
    )
    HomeTab.GROUP_BUYS -> listOf(
        QuickAddEntryId.CAPTURE_GROUP,
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.RECORD_ORDER,
        QuickAddEntryId.IMPORT_GROUP_LIST,
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.IMPORT_FAVORITES,
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.CAPTURE_MEAL,
        QuickAddEntryId.ADD_PANTRY,
        QuickAddEntryId.IMPORT_PANTRY,
        QuickAddEntryId.OPEN_LISTS,
    )
    HomeTab.PANTRY -> listOf(
        QuickAddEntryId.ADD_PANTRY,
        QuickAddEntryId.IMPORT_PANTRY,
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.CAPTURE_MEAL,
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.CAPTURE_GROUP,
        QuickAddEntryId.RECORD_ORDER,
        QuickAddEntryId.IMPORT_FAVORITES,
        QuickAddEntryId.IMPORT_GROUP_LIST,
        QuickAddEntryId.OPEN_LISTS,
    )
    HomeTab.MERCHANTS -> listOf(
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.IMPORT_FAVORITES,
        QuickAddEntryId.IMPORT_GROUP_LIST,
        QuickAddEntryId.OPEN_LISTS,
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.CAPTURE_MEAL,
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.CAPTURE_GROUP,
        QuickAddEntryId.RECORD_ORDER,
        QuickAddEntryId.ADD_PANTRY,
        QuickAddEntryId.IMPORT_PANTRY,
    )
    HomeTab.PROFILE -> listOf(
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.CAPTURE_MEAL,
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.CAPTURE_GROUP,
        QuickAddEntryId.RECORD_ORDER,
        QuickAddEntryId.ADD_PANTRY,
        QuickAddEntryId.IMPORT_PANTRY,
        QuickAddEntryId.IMPORT_FAVORITES,
        QuickAddEntryId.IMPORT_GROUP_LIST,
        QuickAddEntryId.OPEN_LISTS,
    )
}

/**
 * 按当前页与已启用场景装配快捷条目：关闭的模块不出现无效入口，顺序遵循当前页优先级。
 */
fun buildQuickAddEntries(
    tab: HomeTab,
    scenes: Set<MealPlanningScene>,
    actions: QuickAddActions,
): List<QuickAddEntry> {
    val daily = MealPlanningScene.DELIVERY in scenes
    val groups = MealPlanningScene.GROUP_BUYS in scenes
    val pantry = MealPlanningScene.PANTRY in scenes
    val candidates = buildList {
        actions.onAddMerchant?.let {
            add(QuickAddEntry(QuickAddEntryId.ADD_MERCHANT, "添加商家", Icons.Default.Store, "手动新建一家外卖或团餐店", it))
        }
        if (daily) {
            actions.onRecordMeal?.let {
                add(QuickAddEntry(QuickAddEntryId.RECORD_MEAL, "记一餐", Icons.Default.Restaurant, "记录今天吃了什么", it))
            }
            actions.onCaptureMeal?.let {
                add(QuickAddEntry(QuickAddEntryId.CAPTURE_MEAL, "识图记餐", Icons.Default.AddPhotoAlternate, "选订单截图离线识别店名与价格", it))
            }
        }
        if (groups) {
            actions.onRecordGroup?.let {
                add(QuickAddEntry(QuickAddEntryId.RECORD_GROUP, "记录开团", Icons.AutoMirrored.Filled.EventNote, "手动新建一场开团活动", it))
            }
            actions.onCaptureGroup?.let {
                add(QuickAddEntry(QuickAddEntryId.CAPTURE_GROUP, "识图记开团", Icons.Default.AddPhotoAlternate, "选群消息或活动截图识别场次", it))
            }
            actions.onRecordOrder?.let {
                add(QuickAddEntry(QuickAddEntryId.RECORD_ORDER, "记订单", Icons.AutoMirrored.Filled.ReceiptLong, "记录跟团订单与商品", it))
            }
            actions.onImportGroupList?.let {
                add(QuickAddEntry(QuickAddEntryId.IMPORT_GROUP_LIST, "群列表导入", Icons.AutoMirrored.Filled.List, "从微信群列表截图绑定发团来源", it))
            }
        }
        if (pantry) {
            actions.onAddPantry?.let {
                add(QuickAddEntry(QuickAddEntryId.ADD_PANTRY, "手动入库", Icons.Default.Kitchen, "手填商品数量与到期信息", it))
            }
            actions.onImportPantry?.let {
                add(QuickAddEntry(QuickAddEntryId.IMPORT_PANTRY, "截图入库", Icons.Default.AddPhotoAlternate, "选订单截图识别商品后入库", it))
            }
        }
        if (CaptureKind.FAVORITES.visibleFor(scenes)) {
            actions.onImportFavorites?.let {
                add(QuickAddEntry(QuickAddEntryId.IMPORT_FAVORITES, "导入收藏商家", Icons.Default.Favorite, "从收藏截图批量识别商家", it))
            }
        }
        actions.onOpenLists?.let {
            add(QuickAddEntry(QuickAddEntryId.OPEN_LISTS, "同校清单", Icons.AutoMirrored.Filled.List, "发现同学推荐的商家清单", it))
        }
    }
    val order = quickAddOrder(tab)
    return candidates.sortedBy { order.indexOf(it.id) }
}

/**
 * 顶栏「+」快捷添加面板：页内优先条目在上，既有识图/导入入口在下；条目触控区不小于 48dp。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    entries: List<QuickAddEntry>,
    onPickImage: () -> Unit,
    onCaptureCamera: () -> Unit,
    onPasteText: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        QuickAddSheetContent(
            entries = entries,
            onPickImage = onPickImage,
            onCaptureCamera = onCaptureCamera,
            onPasteText = onPasteText,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun QuickAddSheetContent(
    entries: List<QuickAddEntry>,
    onPickImage: () -> Unit,
    onCaptureCamera: () -> Unit,
    onPasteText: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
            Text(
                text = "快捷添加",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            entries.forEach { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("quick_add_${entry.id.name.lowercase()}")
                        .clickable {
                            entry.onClick()
                            onDismiss()
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        entry.icon,
                        contentDescription = null,
                        tint = ToastOrange,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.label, style = MaterialTheme.typography.titleMedium)
                        Text(
                            entry.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            TextButton(
                onClick = { onDismiss(); onPickImage() },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("quick_add_pick_image"),
            ) {
                Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                Text(" 从相册选择截图")
            }
            TextButton(
                onClick = { onDismiss(); onCaptureCamera() },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("quick_add_camera"),
            ) {
                Icon(Icons.Default.PhotoCamera, contentDescription = null)
                Text(" 拍照识别")
            }
            TextButton(
                onClick = { onDismiss(); onPasteText() },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("quick_add_paste"),
            ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null)
                Text(" 粘贴文本")
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("quick_add_cancel"),
            ) { Text("取消") }
    }
}
