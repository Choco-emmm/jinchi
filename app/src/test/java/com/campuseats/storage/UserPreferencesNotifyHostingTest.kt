package com.campuseats.storage

import com.campuseats.testutil.TestFixtures
<<<<<<< HEAD
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.campuseats.parser.WatchSourceType
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
=======
>>>>>>> codex/s627-n05
import com.campuseats.notify.NotificationGroupMode
import com.campuseats.notify.NotificationReminderScope
import com.campuseats.notify.toNotificationHostingPolicy
import com.campuseats.storage.backup.NotifyHostingDto
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * B28 群消息托管偏好：默认关闭、持久化往返、旧数据 / 非法枚举回落、备份 DTO 往返。
 */
class UserPreferencesNotifyHostingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var prefsScope: CoroutineScope
    private lateinit var preferences: UserPreferencesRepository
    private val group = WatchSource("g", "m", "群", WatchSourceType.GROUP_CHAT, true, createdAtEpochMillis = 1L)

    @Before
    fun setUp() {
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = tempFolder.newFolder("notify_hosting_prefs")
        val dataStore = TestFixtures.newTestDataStore(prefsDir, prefsScope)
        preferences = UserPreferencesRepository(dataStore)
    }

    @After
    fun tearDown() {
        prefsScope.cancel()
    }

    @Test
    fun confirmationPreservesLegacyChoicesAndCannotReplayAfterRestart() = runTest {
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyHostingPaused(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        preferences.setNotifyPerGroupModes(mapOf("群" to "KEEP"))
        preferences.setNotifyReminderScope("MINIMAL")
        preferences.setGroupBuyRemindersMasterEnabled(false)
        preferences.setAiHostingEnabled(false)
        preferences.setGroupMuteOverride("other", GroupNotificationMuteOverride.KEEP)
        val before = preferences.observePreferences().first()
        preferences.confirmLegacyMuteScopeMigration(setOf("g", "missing"), listOf(group))
        assertThat(preferences.observePreferences().first()).isEqualTo(
            before.copy(
                notifyMuteScopeConfirmed = true,
                notifyMuteMigrationPrompted = true,
                groupMuteBySourceId = mapOf("g" to "MUTE", "other" to "KEEP"),
            ),
        )
        preferences.setGroupMuteOverride("g", GroupNotificationMuteOverride.FOLLOW_DEFAULT)
        prefsScope.coroutineContext[Job]!!.cancelAndJoin()
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        preferences = UserPreferencesRepository(
            TestFixtures.newTestDataStore(tempFolder.root.resolve("notify_hosting_prefs"), prefsScope),
        )
        preferences.confirmLegacyMuteScopeMigration(setOf("g"), listOf(group))
        assertThat(preferences.observePreferences().first()).isEqualTo(
            before.copy(notifyMuteScopeConfirmed = true, notifyMuteMigrationPrompted = true),
        )
    }

    @Test
    fun missingOrCorruptLegacyFieldsDoNotGrantMuteAndKeepIsFinal() = runTest {
        val store = TestFixtures.newTestDataStore(tempFolder.newFolder("invalid"), prefsScope)
        val repo = UserPreferencesRepository(store)
        repo.confirmLegacyMuteScopeMigration(setOf("g"), listOf(group))
        assertThat(repo.observePreferences().first().groupMuteBySourceId).isEmpty()
        store.edit {
            it[stringPreferencesKey("notify_global_group_mode")] = "UNKNOWN"
            it[stringPreferencesKey("notify_per_group_modes_json")] = "{"
        }
        val before = repo.observePreferences().first()
        assertThat(before.notifyPerGroupModes).isEmpty()
        assertThat(before.groupMuteBySourceId).isEmpty()
        assertThat(before.notifyMuteScopeConfirmed).isFalse()
        repo.keepLegacyMuteScope()
        repo.confirmLegacyMuteScopeMigration(setOf("g"), listOf(group))
        assertThat(repo.observePreferences().first()).isEqualTo(before.copy(notifyMuteMigrationPrompted = true))
    }

    @Test
    fun globalMuteOnlyChangesFollowingGroups() = runTest {
        suspend fun read() = preferences.observePreferences().first()
        assertThat(read().globalGroupNotificationMuteDefault).isFalse()
        preferences.setGroupMuteOverride("a", GroupNotificationMuteOverride.MUTE)
        preferences.setGroupMuteOverride("b", GroupNotificationMuteOverride.KEEP)
        for (enabled in listOf(true, false, true)) {
            preferences.setGlobalGroupNotificationMuteDefault(enabled)
            val prefs = read()
            assertThat(prefs.effectiveGroupMute("a")).isTrue()
            assertThat(prefs.effectiveGroupMute("b")).isFalse()
            assertThat(prefs.effectiveGroupMute("c")).isEqualTo(enabled)
        }
        preferences.setGroupMuteOverride("b", GroupNotificationMuteOverride.FOLLOW_DEFAULT)
        assertThat(read().groupMuteBySourceId).containsExactly("a", "MUTE")
        assertThat(read().effectiveGroupMute("b")).isTrue()
    }

    @Test
    fun freshDataStore_hostingDefaultsOffAndKeepCurated() = runTest {
        val hosting = preferences.observePreferences().first().toNotificationHostingPolicy()

        assertThat(hosting.enabled).isFalse()
        assertThat(hosting.paused).isFalse()
        assertThat(hosting.globalMode).isEqualTo(NotificationGroupMode.KEEP)
        assertThat(hosting.reminderScope).isEqualTo(NotificationReminderScope.CURATED)
        assertThat(hosting.perGroupModes).isEmpty()
        assertThat(hosting.customReminderChannels).isEmpty()
    }

    @Test
    fun hostingSettings_persistAcrossReads() = runTest {
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyHostingPaused(true)
        preferences.setNotifyGlobalGroupMode("SILENT")
        preferences.setNotifyReminderScope("MINIMAL")
        preferences.setNotifyPerGroupModes(mapOf(" 甜品福利群 " to "AUTO_COLLAPSE"))
        preferences.setNotifyCustomReminderChannels(setOf("followed", "cutoff"))

        val hosting = preferences.observePreferences().first().toNotificationHostingPolicy()
        assertThat(hosting.enabled).isTrue()
        assertThat(hosting.paused).isTrue()
        assertThat(hosting.globalMode).isEqualTo(NotificationGroupMode.SILENT)
        assertThat(hosting.reminderScope).isEqualTo(NotificationReminderScope.MINIMAL)
        assertThat(hosting.perGroupModes)
            .containsExactly("甜品福利群", NotificationGroupMode.AUTO_COLLAPSE)
        assertThat(hosting.customReminderChannels).containsExactly("followed", "cutoff")
    }

    @Test
    fun perGroupOverride_usesNormalizedKeyAndFallsBackToGlobal() {
        val prefs = UserPreferences(
            notifyPerGroupModes = mapOf("甜品福利群" to "KEEP"),
        )
        val hosting = prefs.toNotificationHostingPolicy()

        assertThat(hosting.modeFor(" 甜品 福利群 ")).isEqualTo(NotificationGroupMode.KEEP)
        assertThat(hosting.modeFor("陌生群")).isEqualTo(NotificationGroupMode.KEEP)
    }

    @Test
    fun legacyOrInvalidEnum_fallsBackToDefaults() {
        val prefs = UserPreferences(
            notifyGlobalGroupMode = "BOGUS",
            notifyReminderScope = "???",
            notifyPerGroupModes = mapOf("群" to "WRONG"),
        )
        val hosting = prefs.toNotificationHostingPolicy()

        assertThat(hosting.globalMode).isEqualTo(NotificationGroupMode.KEEP)
        assertThat(hosting.reminderScope).isEqualTo(NotificationReminderScope.CURATED)
        assertThat(hosting.perGroupModes).isEmpty()
    }

    @Test
    fun backupDto_roundTripsThroughRepository() = runTest {
        preferences.setNotifyHostingEnabled(true)
        preferences.setNotifyGlobalGroupMode("AUTO_COLLAPSE")
        preferences.setNotifyReminderScope("FULL")
        preferences.setNotifyPerGroupModes(mapOf("甜品福利群" to "SILENT"))
        preferences.setNotifyCustomReminderChannels(setOf("delivery"))

        val dto = preferences.readNotifyHosting()
        assertThat(dto.enabled).isTrue()
        assertThat(dto.globalMode).isEqualTo("AUTO_COLLAPSE")
        assertThat(dto.reminderScope).isEqualTo("FULL")
        assertThat(dto.perGroupModes).containsExactly("甜品福利群", "SILENT")
        assertThat(dto.customReminderChannels).containsExactly("delivery")

        preferences.writeNotifyHosting(NotifyHostingDto())
        val cleared = preferences.readNotifyHosting()
        assertThat(cleared.isDefault).isTrue()

        preferences.writeNotifyHosting(dto)
        assertThat(preferences.readNotifyHosting()).isEqualTo(dto)
    }
}
