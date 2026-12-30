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
    data class EntryResult(val collapse: Pair<Boolean, String?>, val repeated: Boolean = false)

    private data class MutedInstance(val sourceId: String, val request: NotificationDismissRequest)

    private val muted = linkedMapOf<MutedInstance, EntryResult>()

    suspend fun maybeCollapseMutedEntry(
        sourceKey: String,
        request: NotificationDismissRequest,
        isFolded: Boolean,
        isGroupSummary: Boolean,
    ): EntryResult? {
        if (request.packageName != NotificationChannelPolicy.WECHAT_PACKAGE || isFolded || isGroupSummary ||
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
            when (prefs.groupMuteOverrideFor(source.id)) {
                GroupNotificationMuteOverride.FOLLOW_DEFAULT -> return null
                GroupNotificationMuteOverride.KEEP -> return EntryResult(false to null)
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
            return EntryResult(false to null)
        }
    }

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

        return try {
            val prefs = preferences?.observePreferences()?.first() ?: return false to null
            val hosting = prefs.toNotificationPolicy().hosting
            if (!hosting.enabled || hosting.paused ||
                hosting.modeFor(sourceKey) != NotificationGroupMode.AUTO_COLLAPSE
            ) return false to null

            val bound = watchSources?.resolveBound(sourceKey) as? BoundSourceMatch.Bound ?: return false to null
            val source = bound.source
            if (!source.enabled || source.sourceType != WatchSourceType.GROUP_CHAT) return false to null
            if (prefs.groupMuteOverrideFor(source.id) != GroupNotificationMuteOverride.FOLLOW_DEFAULT) {
                return false to null
            }
            if (source.parseMode.usesAi) {
                if (!prefs.aiGroupMessageEnabled) return false to null
                if (source.parseMode == ParseMode.AI_HOSTED && !prefs.aiHostingEnabled) return false to null
            }

            dismiss(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false to "收起端口不可用，保留原通知"
        }
    }

    private fun dismiss(request: NotificationDismissRequest): Pair<Boolean, String?> {
        val result = try {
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
