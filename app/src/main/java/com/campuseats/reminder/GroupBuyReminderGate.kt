package com.campuseats.reminder

import com.campuseats.capture.GroupBuyCaptureOutcome
import com.campuseats.storage.MerchantReminderScope
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.UserPreferences

object GroupBuyReminderGate {
    fun canNotify(prefs: UserPreferences): Boolean = prefs.groupBuyRemindersMasterEnabled

    fun shouldNotifyOpen(prefs: UserPreferences, merchantId: String) = canNotify(prefs) &&
        matches(prefs.newGroupBuyReminderScope, prefs.newGroupBuyReminderMerchantIds, merchantId)

    fun shouldNotifyCutoff(prefs: UserPreferences, merchantId: String) = canNotify(prefs) &&
        matches(prefs.cutoffSoonReminderScope, prefs.cutoffSoonReminderMerchantIds, merchantId)

    private fun matches(scope: String, ids: Set<String>, merchantId: String) = when (scope) {
        MerchantReminderScope.ALL_MERCHANTS.name -> true
        MerchantReminderScope.SELECTED_MERCHANTS.name -> merchantId in ids
        else -> false
    }

    internal suspend fun notifyCreated(
        outcome: GroupBuyCaptureOutcome.AutoPromoted,
        preferences: UserPreferencesRepository,
        port: GroupBuyReminderPort,
        inboxId: String? = null,
        nowMillis: Long,
    ) {
        if (outcome.createdCount <= 0) return
        for (activity in outcome.activities.distinctBy { it.id }) {
            if (activity.id !in outcome.createdActivityIds || !activity.acceptsReminders) continue
            val opensAt = activity.openAtEpochMillis
            if (opensAt != null && opensAt > nowMillis) continue
            val key = GroupBuyReminderPlanner.alarmId(activity.id, GroupBuyReminderSlot.OPEN)
            val claimed = preferences.claimReminders(inboxId = inboxId) { latest ->
                if (shouldNotifyOpen(latest, activity.merchantId)) setOf(key) else emptySet()
            }
            if (claimed.isEmpty()) continue
            val message = GroupBuyReminderMessage(
                id = key,
                title = "新开团提醒",
                body = activity.summary.ifBlank { "点击查看新开团活动" },
                activityIds = listOf(activity.id),
            )
            // 通知权限被收回时，已落库的活动仍应完成消费。
            try {
                port.notifyNow(message)
            } catch (_: SecurityException) {
                return
            }
        }
    }
}
