package com.campuseats.ui.merchant

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import com.campuseats.core.AppContainer
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.eat.DailyRecommendationHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class MerchantActions(
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val snackbarHostState: SnackbarHostState,
    private val dailyHost: DailyRecommendationHost,
    private val showMessage: (String) -> Unit,
) {
    // 统一「面板内极简新建商家」：创建成功返回新 id，供选择器自动选中回填。
    // 误建的撤回不阻塞表单流程：只挂一条带「撤回」动作的 Snackbar，点动作即归档该商家。
    val quickCreateMerchant: suspend (String, SupplyMode) -> String? = { name, mode ->
        runCatching { container.merchantRepository.createQuickMerchant(name, mode) }
            .onSuccess { created ->
                snackbarHostState.currentSnackbarData?.dismiss()
                scope.launch {
                    snackbarHostState.showQuickCreateRetraction(created) { merchantId ->
                        scope.launch {
                            performQuickCreateRetraction(
                                archiveMerchant = {
                                    container.merchantRepository.setArchived(merchantId, true)
                                },
                                onSuccess = {
                                    dailyHost.markDirty()
                                    showMessage("已撤销新建商家")
                                },
                                onFailure = { showMessage(it.message ?: "撤销新建商家失败") },
                            )
                        }
                    }
                }
            }
            .onFailure { showMessage(it.message ?: "新建商家失败") }
            .getOrNull()?.merchant?.id
    }

    // 归档 / 恢复只改可见性标记：历史开团活动、跟团订单、用餐记录与囤货条目保持原商家归属。
    val archiveMerchant: (String, Boolean) -> Unit = { merchantId, archived ->
        scope.launch {
            runCatching { container.merchantRepository.setArchived(merchantId, archived) }
                .onSuccess {
                    dailyHost.markDirty()
                    showMessage(if (archived) "已归档该商家" else "已恢复该商家")
                }
                .onFailure { showMessage(it.message ?: "更新商家归档状态失败") }
        }
    }
    val restoreArchivedMerchant: (String) -> Unit = { merchantId -> archiveMerchant(merchantId, false) }

    // 批量软删除商家：标记删除并通知每日推荐脏状态，弹出可撤销 Snackbar；点「撤销」整批恢复。
    val batchDeleteMerchants: (List<String>) -> Unit = { merchantIds ->
        scope.launch {
            runCatching { container.merchantRepository.softDeleteMerchants(merchantIds) }
                .onSuccess { deleted ->
                    if (deleted.isEmpty()) return@onSuccess
                    dailyHost.markDirty()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = snackbarHostState.showSnackbar(
                        message = "已删除 ${deleted.size} 家商家",
                        actionLabel = "撤销",
                        withDismissAction = true,
                        duration = SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        runCatching { container.merchantRepository.restoreMerchants(deleted) }
                            .onSuccess {
                                dailyHost.markDirty()
                                showMessage("已撤销删除 ${deleted.size} 家商家")
                            }
                            .onFailure { showMessage(it.message ?: "撤销删除失败") }
                    }
                }
                .onFailure { showMessage(it.message ?: "批量删除商家失败") }
        }
    }
}
