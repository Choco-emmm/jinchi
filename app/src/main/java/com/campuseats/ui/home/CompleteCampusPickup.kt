package com.campuseats.ui.home

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import com.campuseats.core.AppContainer

internal suspend fun completeCampusPickup(
    container: AppContainer,
    activityId: String,
    merchantNames: Map<String, String>,
    snackbarHostState: SnackbarHostState,
    showMessage: (String) -> Unit,
) {
    val repository = container.groupBuyRepository
    val scheduler = container.groupBuyReminderScheduler
    try {
        val undo = repository.completePendingCampusPickup(activityId) ?: return
        val merchant = merchantNames[undo.closed.merchantId]
        val notice = try {
            scheduler.onActivityDismissed(activityId)
            merchant?.let { "$it · 已取餐" } ?: "已取餐"
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            "已取餐，提醒未能同步"
        }
        val result = snackbarHostState.showSnackbar(
            message = notice,
            actionLabel = "撤销",
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            if (repository.undoCampusPickup(undo)) {
                scheduler.onActivitySaved(activityId)
            } else {
                showMessage("本场已有更新，请查看活动详情")
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        showMessage(e.message ?: "取餐状态更新失败，请查看活动详情")
    }
}
