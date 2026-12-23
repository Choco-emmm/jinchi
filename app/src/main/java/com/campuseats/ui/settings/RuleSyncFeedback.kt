package com.campuseats.ui.settings

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.campuseats.campus.CampusRuleSyncService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class RuleSyncFeedback(
    private val service: CampusRuleSyncService,
    private val snackbarHostState: SnackbarHostState,
    private val scope: CoroutineScope,
    private val showMessage: (String) -> Unit,
    private val onOpenCreatorCenter: () -> Unit,
) {
    /**
     * Checks whether the latest local save modified any shareable field on linked works.
     * Shows a single non-blocking snackbar replacing any previous toast so consecutive saves
     * never block or queue up behind modal dialogs.
     */
    fun onLocalSaved(fallbackMessage: String? = null) {
        scope.launch {
            val hint = try {
                service.evaluateLocalChanges()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (hint != null && hint.affectedWorkCount > 0) {
                snackbarHostState.currentSnackbarData?.dismiss()
                val result = snackbarHostState.showSnackbar(
                    message = "已保存，涉及 ${hint.affectedWorkCount} 份清单",
                    actionLabel = "查看",
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    onOpenCreatorCenter()
                }
            } else if (!fallbackMessage.isNullOrBlank()) {
                showMessage(fallbackMessage)
            }
        }
    }
}

@Composable
internal fun rememberRuleSyncFeedback(
    service: CampusRuleSyncService,
    snackbarHostState: SnackbarHostState,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    onOpenCreatorCenter: () -> Unit,
): RuleSyncFeedback {
    val latestShowMessage = rememberUpdatedState(showMessage)
    val latestOpenCreator = rememberUpdatedState(onOpenCreatorCenter)
    return remember(service, snackbarHostState, scope) {
        RuleSyncFeedback(
            service = service,
            snackbarHostState = snackbarHostState,
            scope = scope,
            showMessage = { latestShowMessage.value(it) },
            onOpenCreatorCenter = { latestOpenCreator.value() },
        )
    }
}
