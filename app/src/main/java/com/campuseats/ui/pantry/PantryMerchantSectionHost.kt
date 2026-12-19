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
    onLogMeal: (PantryItem) -> Unit,
    onSaveDraft: (PantryItemDraft) -> Unit,
    onQuickCreateMerchant: (suspend (String, SupplyMode) -> String?)? = null,
) {
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var notice by remember { mutableStateOf<PantryItem?>(null) }
    val scope = rememberCoroutineScope()

    PantryMerchantSection(
        items = items,
        todayEpochDay = todayEpochDay,
        onConsume = { item ->
            scope.launch {
                if (onConsume(item)) notice = item
            }
        },
        onAdd = { showEditor = true },
        onLogMeal = onLogMeal,
    )

    notice?.let { current ->
        PantryConsumeResultDialog(
            item = current,
            onUndo = {
                scope.launch {
                    if (onUndo(current.id)) notice = null
                }
            },
            onLogMeal = {
                onLogMeal(current)
                notice = null
            },
            onDismiss = { notice = null },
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