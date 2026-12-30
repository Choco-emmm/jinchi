package com.campuseats.notify

import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.parser.ParseMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BoundSourceMatch
import com.campuseats.storage.BoundSourceMatcher
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSourceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** 整群屏蔽在入口执行，跟随默认的来源仍在捕获成功后按托管授权处理。 */
internal class NotificationCollapseCoordinator(
    private val preferences: UserPreferencesRepository?,
    private val watchSources: WatchSourceRepository?,
    private val dismissPort: NotificationDismissPort,
) {
    data class EntryResult(val collapse: Pair<DismissAttempt?, String?>, val repeated: Boolean = false)

    private data class MutedInstance(val sourceId: String, val request: NotificationDismissRequest)

    private val muted = linkedMapOf<MutedInstance, EntryResult>()

    suspend fun maybeCollapseMutedEntry(
        sourceKey: String,
        request: NotificationDismissRequest,
        isFolded: Boolean,
        isGroupSummary: Boolean,
    ): EntryResult? {
        if (request.packageName != NotificationChannelPolicy.WECHAT_PACKAGE || isGroupSummary ||
            sourceKey.isBlank() || request.postTimeMillis == null
        ) return null
        try {
            val prefs = preferences?.observePreferences()?.first() ?: return null
            if (prefs.groupMuteBySourceId.isEmpty()) return null
            // 停用的同名来源也会造成会话歧义，不能仅在启用列表中查重。
            val sources = watchSources?.observeAll()?.first() ?: return null
            val match = BoundSourceMatcher.resolve(sourceKey, sources) as? BoundSourceMatch.Bound ?: return null
            val source = match.source
            if (!source.enabled || source.sourceType != WatchSourceType.GROUP_CHAT) return null
            if (!WechatFoldedEvidenceEvaluator.allows(request.conversationEvidence, isFolded, source.sourceName)) {
                return null
            }
            when (prefs.groupMuteOverrideFor(source.id)) {
                GroupNotificationMuteOverride.FOLLOW_DEFAULT -> return null
                GroupNotificationMuteOverride.KEEP -> return EntryResult(null to null)
                GroupNotificationMuteOverride.MUTE -> return synchronized(muted) {
                    val instance = MutedInstance(source.id, request)
                    muted[instance]?.let { return@synchronized it.copy(repeated = true) }
                    if (muted.size >= 512) muted.remove(muted.keys.first())
                    EntryResult(dismiss(request)).also { muted[instance] = it }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return EntryResult(null to null)
        }
    }

    suspend fun maybeCollapse(
        sourceKey: String,
        outcome: GroupBuyCaptureOutcome?,
        request: NotificationDismissRequest,
        isFolded: Boolean,
        isGroupSummary: Boolean,
    ): Pair<DismissAttempt?, String?> {
        if (request.packageName != NotificationChannelPolicy.WECHAT_PACKAGE || isGroupSummary ||
            outcome == null || outcome == GroupBuyCaptureOutcome.Ignored ||
            outcome == GroupBuyCaptureOutcome.FulfillmentIgnored
        ) return null to null

        return try {
            val prefs = preferences?.observePreferences()?.first() ?: return null to null
            val hosting = prefs.toNotificationPolicy().hosting
            if (!hosting.enabled || hosting.paused ||
                hosting.modeFor(sourceKey) != NotificationGroupMode.AUTO_COLLAPSE
            ) return null to null

            val repository = watchSources ?: return null to null
            val match = if (isFolded) {
                BoundSourceMatcher.resolve(sourceKey, repository.observeAll().first())
            } else {
                repository.resolveBound(sourceKey)
            }
            val bound = match as? BoundSourceMatch.Bound ?: return null to null
            val source = bound.source
            if (!source.enabled || source.sourceType != WatchSourceType.GROUP_CHAT) return null to null
            if (!WechatFoldedEvidenceEvaluator.allows(request.conversationEvidence, isFolded, source.sourceName)) {
                return null to null
            }
            if (prefs.groupMuteOverrideFor(source.id) != GroupNotificationMuteOverride.FOLLOW_DEFAULT) {
                return null to null
            }
            if (source.parseMode.usesAi) {
                if (!prefs.aiGroupMessageEnabled) return null to null
                if (source.parseMode == ParseMode.AI_HOSTED && !prefs.aiHostingEnabled) return null to null
            }

            dismiss(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            DismissAttempt(DismissOutcome.UNAVAILABLE) to "收起端口不可用，保留原通知"
        }
    }

    private fun dismiss(request: NotificationDismissRequest): Pair<DismissAttempt?, String?> {
        val result = try {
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
