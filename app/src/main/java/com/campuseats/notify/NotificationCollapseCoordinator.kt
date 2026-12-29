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
    ): Pair<Boolean, String?> {
        if (request.packageName != NotificationChannelPolicy.WECHAT_PACKAGE || isFolded || isGroupSummary ||
            outcome == null || outcome == GroupBuyCaptureOutcome.Ignored ||
            outcome == GroupBuyCaptureOutcome.FulfillmentIgnored
        ) return false to null

        val result = try {
            val prefs = preferences?.observePreferences()?.first() ?: return false to null
            val hosting = prefs.toNotificationPolicy().hosting
            if (!hosting.enabled || hosting.paused ||
                hosting.modeFor(sourceKey) != NotificationGroupMode.AUTO_COLLAPSE
            ) return false to null

            val bound = watchSources?.resolveBound(sourceKey) as? BoundSourceMatch.Bound ?: return false to null
            val source = bound.source
            if (!source.enabled || source.sourceType != WatchSourceType.GROUP_CHAT) return false to null
            if (source.parseMode.usesAi) {
                if (!prefs.aiGroupMessageEnabled) return false to null
                if (source.parseMode == ParseMode.AI_HOSTED && !prefs.aiHostingEnabled) return false to null
            }

            dismissPort.dismiss(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            DismissOutcome.UNAVAILABLE
        }
        return when (result) {
            DismissOutcome.DISMISSED -> true to "已收起同一条通知"
            DismissOutcome.NOT_PRESENT -> false to "通知已替换或不存在，保留原通知"
            DismissOutcome.UNAVAILABLE -> false to "收起端口不可用，保留原通知"
        }
    }
}
