package com.campuseats.notify

import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.parser.ParseMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BoundSourceMatch
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSourceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** 捕获成功后按当前绑定和授权尝试一次收起。收起失败不重试捕获。 */
internal class NotificationCollapseCoordinator(
    private val preferences: UserPreferencesRepository?,
    private val watchSources: WatchSourceRepository?,
    private val dismissPort: NotificationDismissPort,
) {
    suspend fun maybeCollapse(
        sourceKey: String,
        outcome: GroupBuyCaptureOutcome?,
        request: NotificationDismissRequest,
        isFolded: Boolean,
        isGroupSummary: Boolean,
    ): Pair<DismissAttempt?, String?> {
        if (request.packageName != NotificationChannelPolicy.WECHAT_PACKAGE || isFolded || isGroupSummary ||
            outcome == null || outcome == GroupBuyCaptureOutcome.Ignored ||
            outcome == GroupBuyCaptureOutcome.FulfillmentIgnored
        ) return null to null

        val result = try {
            val prefs = preferences?.observePreferences()?.first() ?: return null to null
            val hosting = prefs.toNotificationPolicy().hosting
            if (!hosting.enabled || hosting.paused ||
                hosting.modeFor(sourceKey) != NotificationGroupMode.AUTO_COLLAPSE
            ) return null to null

            val bound = watchSources?.resolveBound(sourceKey) as? BoundSourceMatch.Bound ?: return null to null
            val source = bound.source
            if (!source.enabled || source.sourceType != WatchSourceType.GROUP_CHAT) return null to null
            if (source.parseMode.usesAi) {
                if (!prefs.aiGroupMessageEnabled) return null to null
                if (source.parseMode == ParseMode.AI_HOSTED && !prefs.aiHostingEnabled) return null to null
            }

            dismissPort.dismissTracked(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            DismissAttempt(DismissOutcome.UNAVAILABLE)
        }
        return result to when (result.outcome) {
            DismissOutcome.REQUESTED -> null
            DismissOutcome.DISMISSED -> "已收起同一条通知"
            DismissOutcome.NOT_PRESENT -> "通知已替换或不存在，保留原通知"
            DismissOutcome.UNAVAILABLE -> "收起端口不可用，保留原通知"
        }
    }
}
