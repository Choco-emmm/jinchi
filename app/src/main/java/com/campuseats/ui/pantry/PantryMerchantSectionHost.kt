package com.campuseats.ui.pantry

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.SupplyMode
import kotlinx.coroutines.launch

/** 商家详情页库存区块宿主：内嵌当前库存列表，并托管快捷入库表单与消耗后弹窗。 */
@Composable
fun PantryMerchantSectionHost(
    merchantId: String,
    merchants: List<MerchantProfile>,
    items: List<PantryItem>,
    todayEpochDay: Int,
    onConsume: suspend (PantryItem) -> Boolean,
    onUndo: suspend (String) -> Boolean,
    onUndoConsumed: suspend (List<PantryItem>) -> Boolean = { onUndo(it.last().id) },
    onLogMeal: (PantryItem) -> Unit,
    onLogConsumed: (List<PantryItem>) -> Unit = { onLogMeal(it.last()) },
    onSaveDraft: (PantryItemDraft) -> Unit,
    onQuickCreateMerchant: (suspend (String, SupplyMode) -> String?)? = null,
) {
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var consumedItems by remember { mutableStateOf(emptyList<PantryItem>()) }
    val notice = consumedItems.lastOrNull()
    val scope = rememberCoroutineScope()

    PantryMerchantSection(
        items = items,
        todayEpochDay = todayEpochDay,
        onConsume = { item ->
            scope.launch {
                if (onConsume(item)) consumedItems = consumedItems + item
            }
        },
        onAdd = { showEditor = true },
        onLogMeal = onLogMeal,
    )

    androidx.compose.runtime.LaunchedEffect(consumedItems) {
        if (consumedItems.isNotEmpty()) {
            kotlinx.coroutines.delay(3500)
            consumedItems = emptyList()
        }
    }
    notice?.let { current ->
        PantryConsumeResultBar(
                    count = consumedItems.size,
            item = current,
            onUndo = {
                scope.launch {
                    if (onUndoConsumed(consumedItems)) consumedItems = emptyList()
                }
            },
            onLogMeal = {
                onLogConsumed(consumedItems)
                consumedItems = emptyList()
            },
            onDismiss = { consumedItems = emptyList() },
        )
    }

    if (showEditor) {
        PantryEditorDialog(
            existing = null,
            merchants = merchants,
            todayEpochDay = todayEpochDay,
            initialMerchantId = merchantId,
            onDismiss = { showEditor = false },
            onSave = { draft ->
                onSaveDraft(draft.copy(merchantId = merchantId))
                showEditor = false
            },
            onQuickCreateMerchant = onQuickCreateMerchant,
        )
    }
}