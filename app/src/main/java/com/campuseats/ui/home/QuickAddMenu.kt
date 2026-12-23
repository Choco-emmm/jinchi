package com.campuseats.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Kitchen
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
import com.campuseats.storage.MealPlanningScene
import com.campuseats.ui.theme.ToastOrange

/**
 * 全局顶栏「＋」只保留 5 个业务入口（Spec 2）。识图/截图导入/收藏导入/群列表导入/同校清单
 * 均下沉到对应业务表单或商家页「批量添加」，不再提供全局识图、相册、拍照、粘贴文本按钮。
 */
enum class QuickAddEntryId {
    ADD_MERCHANT,
    RECORD_MEAL,
    RECORD_GROUP,
    RECORD_ORDER,
    ADD_PANTRY,
}

data class QuickAddEntry(
    val id: QuickAddEntryId,
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/** 五个业务入口的装配回调；为空表示当前页不提供该入口。 */
data class QuickAddActions(
    val onAddMerchant: (() -> Unit)? = null,
    val onRecordMeal: (() -> Unit)? = null,
    val onRecordGroup: (() -> Unit)? = null,
    val onRecordOrder: (() -> Unit)? = null,
    val onAddPantry: (() -> Unit)? = null,
)

private fun quickAddOrder(tab: HomeTab): List<QuickAddEntryId> = when (tab) {
    HomeTab.TODAY -> listOf(
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.RECORD_ORDER,
        QuickAddEntryId.ADD_PANTRY,
    )
    HomeTab.GROUP_BUYS -> listOf(
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.RECORD_ORDER,
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.ADD_PANTRY,
    )
    HomeTab.PANTRY -> listOf(
        QuickAddEntryId.ADD_PANTRY,
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.RECORD_ORDER,
    )
    HomeTab.MERCHANTS -> listOf(
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.RECORD_ORDER,
        QuickAddEntryId.ADD_PANTRY,
    )
    HomeTab.PROFILE -> listOf(
        QuickAddEntryId.RECORD_MEAL,
        QuickAddEntryId.ADD_MERCHANT,
        QuickAddEntryId.RECORD_GROUP,
        QuickAddEntryId.RECORD_ORDER,
        QuickAddEntryId.ADD_PANTRY,
    )
}

/**
 * 按当前页与已启用场景装配 5 个业务入口：关闭的模块不出现无效入口，顺序遵循当前页优先级。
 * 入口行只显示图标 + 短标题，正常字号下尽量半屏内，高度不小于 48dp 保留大字号/无障碍触控。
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
            add(QuickAddEntry(QuickAddEntryId.ADD_MERCHANT, "添加商家", Icons.Default.Store, it))
        }
        if (daily) {
            actions.onRecordMeal?.let {
                add(QuickAddEntry(QuickAddEntryId.RECORD_MEAL, "记一餐", Icons.Default.Restaurant, it))
            }
        }
        if (groups) {
            actions.onRecordGroup?.let {
                add(QuickAddEntry(QuickAddEntryId.RECORD_GROUP, "记录开团", Icons.AutoMirrored.Filled.EventNote, it))
            }
            actions.onRecordOrder?.let {
                add(QuickAddEntry(QuickAddEntryId.RECORD_ORDER, "记订单", Icons.AutoMirrored.Filled.ReceiptLong, it))
            }
        }
        if (pantry) {
            actions.onAddPantry?.let {
                add(QuickAddEntry(QuickAddEntryId.ADD_PANTRY, "入库", Icons.Default.Kitchen, it))
            }
        }
    }
    val order = quickAddOrder(tab)
    return candidates.sortedBy { order.indexOf(it.id) }
}

/** 顶栏「＋」快捷添加面板：只列业务入口，行简化，无全局识图/相册/拍照/粘贴按钮。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    entries: List<QuickAddEntry>,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        QuickAddSheetContent(entries = entries, onDismiss = onDismiss)
    }
}

@Composable
internal fun QuickAddSheetContent(
    entries: List<QuickAddEntry>,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        Text(
            text = "快捷添加",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(vertical = 6.dp),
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
                Text(
                    entry.label,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
            }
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