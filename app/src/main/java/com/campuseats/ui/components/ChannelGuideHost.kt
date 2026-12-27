package com.campuseats.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.campuseats.core.ChannelLaunchOutcome
import com.campuseats.core.ChannelLaunchStatus
import com.campuseats.core.ChannelLauncher
import com.campuseats.core.LaunchGuide
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.UserPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 渠道跳转引导协调器：持有待确认引导弹窗的状态与多步回调（复制 → 弹窗 → 确认跳转 →
 * 「下次不再提示」写入偏好）。根壳层只保留槽位回调与弹窗挂载，不再内联引导状态。
 */
class ChannelGuideCoordinator internal constructor(
    private val launcher: ChannelLauncher,
    private val preferences: UserPreferencesRepository,
    private val scope: CoroutineScope,
    private val onMessage: (String) -> Unit,
) {
    var pendingGuide by mutableStateOf<LaunchGuide?>(null)
        private set
    var pendingGuideNeverAsk by mutableStateOf(false)
        private set
    private var taobaoShareHintShown = false
    private var pendingOnLaunched: (() -> Unit)? = null

    fun launchPreferred(profile: MerchantProfile, skipGuide: Boolean) {
        pendingOnLaunched = null
        present(launcher.launchPreferred(profile, skipGuide = skipGuide), onLaunched = null)
    }

    fun launchChannel(
        entry: ChannelEntry,
        merchantName: String?,
        skipGuide: Boolean,
        onLaunched: (() -> Unit)? = null,
    ) {
        pendingOnLaunched = null
        present(launcher.launch(entry, merchantName = merchantName, skipGuide = skipGuide), onLaunched = onLaunched)
    }

    /** 链式比价等外部流程交回的结果：待确认项进入引导，其余结果交界面汇总。 */
    fun presentOutcome(outcome: ChannelLaunchOutcome) {
        pendingOnLaunched = null
        present(outcome, onLaunched = null)
    }

    private fun present(outcome: ChannelLaunchOutcome, onLaunched: (() -> Unit)?) {
        if (outcome.status == ChannelLaunchStatus.AWAITING_CONFIRMATION) {
            pendingGuideNeverAsk = false
            pendingGuide = outcome.guide
            pendingOnLaunched = onLaunched
        } else {
            pendingOnLaunched = null
            if (outcome.status.isExternalAppLaunched()) {
                onLaunched?.invoke()
            }
            if (outcome.taobaoShareHint) {
                if (taobaoShareHintShown) return
                taobaoShareHintShown = true
            }
            onMessage(outcome.message)
        }
    }

    fun confirm() {
        val guide = pendingGuide ?: return
        val onLaunched = pendingOnLaunched
        pendingOnLaunched = null
        if (pendingGuideNeverAsk) {
            scope.launch { preferences.setCopyGuideDirectJump(true) }
        }
        val outcome = launcher.launchConfirmed(guide)
        pendingGuide = null
        pendingGuideNeverAsk = false
        if (outcome.status.isExternalAppLaunched()) {
            onLaunched?.invoke()
        }
        onMessage(outcome.message)
    }

    fun dismiss() {
        pendingGuide = null
        pendingGuideNeverAsk = false
        pendingOnLaunched = null
    }

    /** 引导弹窗槽位：根壳层挂载此 Composable 即可。 */
    @Composable
    fun Dialog() {
        val guide = pendingGuide ?: return
        LaunchGuideDialog(
            guide = guide,
            neverAsk = pendingGuideNeverAsk,
            onNeverAskChange = { pendingGuideNeverAsk = it },
            onConfirm = { confirm() },
            onDismiss = { dismiss() },
        )
    }
}

@Composable
fun rememberChannelGuideCoordinator(
    launcher: ChannelLauncher,
    preferences: UserPreferencesRepository,
    scope: CoroutineScope,
    onMessage: (String) -> Unit,
): ChannelGuideCoordinator {
    val latestMessage by rememberUpdatedState(onMessage)
    return remember(launcher, preferences, scope) {
        ChannelGuideCoordinator(launcher, preferences, scope) { latestMessage(it) }
    }
}

private fun ChannelLaunchStatus.isExternalAppLaunched(): Boolean =
    this == ChannelLaunchStatus.OPENED_DIRECT_LINK ||
        this == ChannelLaunchStatus.COPIED_AND_LAUNCHED_APP
