package com.campuseats.notify

import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource

object LegacyMuteMigrationPolicy {
    fun shouldPrompt(prefs: UserPreferences): Boolean =
        !prefs.globalGroupNotificationMuteDefault &&
            !prefs.notifyMuteScopeConfirmed && !prefs.notifyMuteMigrationPrompted &&
            (prefs.hasStoredNotifyHostingSettings || prefs.notifyHostingEnabled ||
                prefs.notifyGlobalGroupMode != "KEEP" || prefs.notifyPerGroupModes.isNotEmpty())

    fun eligibleGroups(sources: List<WatchSource>): List<WatchSource> =
        sources.filter {
            it.sourceType == WatchSourceType.GROUP_CHAT && it.id.isNotBlank() &&
                it.merchantId.isNotBlank() && it.sourceName.isNotBlank()
        }

    fun confirmedIds(
        prefs: UserPreferences,
        sources: List<WatchSource>,
        selectedIds: Set<String>,
    ): Set<String> {
        if (!shouldPrompt(prefs)) return emptySet()
        return eligibleGroups(sources).map { it.id }.intersect(selectedIds)
    }
}
