package com.campuseats.notify

import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.UserPreferences
import com.campuseats.storage.WatchSource
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LegacyMuteMigrationPolicyTest {
    private val group = WatchSource("g", "m", "群", WatchSourceType.GROUP_CHAT, true, createdAtEpochMillis = 1L)

    @Test
    fun requiresLegacySettingsAndAnUnresolvedDecision() {
        val prefs = UserPreferences(notifyPerGroupModes = mapOf("群" to "AUTO_COLLAPSE"))
        assertThat(LegacyMuteMigrationPolicy.shouldPrompt(UserPreferences())).isFalse()
        assertThat(LegacyMuteMigrationPolicy.shouldPrompt(prefs)).isTrue()
        assertThat(LegacyMuteMigrationPolicy.shouldPrompt(prefs.copy(notifyMuteScopeConfirmed = true))).isFalse()
        assertThat(LegacyMuteMigrationPolicy.shouldPrompt(prefs.copy(notifyMuteMigrationPrompted = true))).isFalse()
    }

    @Test
    fun globalMuteDefaultSuppressesPromptEvenWithLegacyHostingEnabled() {
        val prefs = UserPreferences(
            hasStoredNotifyHostingSettings = true,
            notifyHostingEnabled = true,
            globalGroupNotificationMuteDefault = true,
        )
        assertThat(LegacyMuteMigrationPolicy.shouldPrompt(prefs)).isFalse()
    }

    @Test
    fun requiresExplicitSelectionAndCurrentGroupBinding() {
        val sources = listOf(
            group, group.copy(id = "other"), group.copy(id = "orphan", merchantId = ""),
            group.copy(id = "dm", sourceType = WatchSourceType.MERCHANT_DM),
        )
        val prefs = UserPreferences(notifyHostingEnabled = true)
        val selected = setOf("g", "dm", "orphan", "missing")
        assertThat(LegacyMuteMigrationPolicy.confirmedIds(prefs, sources, selected)).containsExactly("g")
        assertThat(LegacyMuteMigrationPolicy.confirmedIds(prefs, sources, emptySet())).isEmpty()
    }
}
