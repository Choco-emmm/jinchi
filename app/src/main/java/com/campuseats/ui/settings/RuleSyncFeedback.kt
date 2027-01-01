package com.campuseats.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.campuseats.campus.LinkedListSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class RuleSyncFeedback(
    private val service: LinkedListSync,
    private val scope: CoroutineScope,
    private val showMessage: (String) -> Unit,
) {
    fun onLocalSaved(fallbackMessage: String? = null) {
        if (!fallbackMessage.isNullOrBlank()) showMessage(fallbackMessage)
        scope.launch {
            try {
                service.onMerchantSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showMessage("商家已保存，打开我的食单时会重试同步")
            }
        }
    }
}

@Composable
internal fun rememberRuleSyncFeedback(
    service: LinkedListSync,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
): RuleSyncFeedback {
    val latest = rememberUpdatedState(showMessage)
    return remember(service, scope) { RuleSyncFeedback(service, scope) { latest.value(it) } }
}
