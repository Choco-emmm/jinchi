package com.campuseats.notify

import com.campuseats.parser.WatchSignals
import com.campuseats.parser.WatchSourceType
import com.campuseats.reminder.GroupBuyReminderGate
import com.campuseats.reminder.GroupBuyReminderMessage
import com.campuseats.reminder.GroupBuyReminderPort
import com.campuseats.reminder.NoOpGroupBuyReminderPort
import com.campuseats.storage.BoundSourceMatch
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.WatchSourceRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

internal object PersonalMentionReminderPolicy {
    fun canNotify(prefs: UserPreferences, merchantId: String): Boolean =
        GroupBuyReminderGate.canNotify(prefs) && when (prefs.personalMentionMerchantOverrides[merchantId]) {
            "ON" -> true
            "OFF" -> false
            else -> prefs.personalMentionReminderEnabled
        }
}

internal class PersonalMentionNotifier(
    private val preferences: UserPreferencesRepository?,
    private val sources: WatchSourceRepository?,
    private val port: GroupBuyReminderPort,
) {
    suspend fun onMessage(sourceKey: String, text: String, folded: Boolean, key: String, postedAt: Long) {
        if (preferences == null || sources == null || port === NoOpGroupBuyReminderPort ||
            !WatchSignals.isDirectPersonalMention(text, folded)
        ) return
        try {
            val source = (sources.resolveBound(sourceKey) as? BoundSourceMatch.Bound)?.source ?: return
            if (!source.enabled || source.sourceType != WatchSourceType.GROUP_CHAT) return
            val prefs = preferences.observePreferences().first()
            if (!PersonalMentionReminderPolicy.canNotify(prefs, source.merchantId)) return
            val identity = if (folded) {
                val summary = text.trim().replace(Regex("\\s+"), " ")
                "$key:$sourceKey:folded:$summary"
            } else {
                "$key:$postedAt"
            }
            val id = "mention-" + UUID.nameUUIDFromBytes(identity.toByteArray())
            // 折叠摘要更新会刷新发布时间，复用七天内按键去重的存储。
            val claimed = if (folded) {
                preferences.claimDeliveryReminder("folded-mention:$id")
            } else {
                preferences.claimPersonalMention(id, postedAt)
            }
            if (claimed) {
                port.notifyNow(GroupBuyReminderMessage(id, "群里有人@你", "请打开微信查看消息", emptyList()))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 系统拒绝通知或偏好读取失败时，继续原有采集与收起流程。
        }
    }
}
