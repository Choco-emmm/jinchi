package com.campuseats.ui.meal

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.campuseats.campus.FavoriteMenuItem
import com.campuseats.core.AppContainer
import com.campuseats.storage.MealRecordDraft
import com.campuseats.ui.settings.FavoriteTargets
import com.campuseats.ui.settings.localFavorite
import kotlinx.coroutines.launch

internal fun MealRecordDraft.listEntry(names: Map<String, String>): FavoriteMenuItem? {
    val line = items.singleOrNull()
    val shop = merchantId
    return when {
        gifted -> null
        line?.menuItemId != null -> localFavorite("item", line.menuItemId, line.name, names[line.merchantId ?: shop].orEmpty())
        shop != null && shop in names -> localFavorite("merchant", shop, names.getValue(shop), names.getValue(shop))
        else -> null
    }
}

@Composable
internal fun rememberMealListAction(
    container: AppContainer,
    snackbar: SnackbarHostState,
    showMessage: (String) -> Unit,
): (MealRecordDraft, Map<String, String>) -> Unit {
    val target = remember { mutableStateOf<FavoriteMenuItem?>(null) }
    val scope = rememberCoroutineScope()
    target.value?.let {
        FavoriteTargets(container, it, container.authorAccount.author.value?.id, showMessage, onDismiss = { target.value = null })
    }
    return { draft, names ->
        val entry = draft.listEntry(names)
        if (entry == null) showMessage("已记录这一餐") else scope.launch {
            val result = snackbar.showSnackbar("已记录这一餐", actionLabel = "加入食单", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) target.value = entry
        }
    }
}
