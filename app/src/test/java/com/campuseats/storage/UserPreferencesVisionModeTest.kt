package com.campuseats.storage

import com.campuseats.core.VisionMode
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Spec 2 独立 AI 能力开关与旧三档迁移：
 * 仅旧 `vision_mode=AI_ONLY` 沿用图片外发授权；AUTO 最多沿用文字解析；
 * OFFLINE_ONLY 与全新安装一律关闭图片识别。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UserPreferencesVisionModeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun build(): Pair<UserPreferencesRepository, TestScope> {
        val scope = TestScope(UnconfinedTestDispatcher())
        val dataStore = TestFixtures.newTestDataStore(
            directory = tempFolder.newFolder("vision_prefs"),
            scope = scope,
        )
        return UserPreferencesRepository(dataStore) to scope
    }

    @Test
    fun freshInstall_defaultsImageOffTextOffGroupHostingOn() = runTest {
        val (repository, scope) = build()

        val prefs = repository.observePreferences().first()

        assertThat(prefs.aiVisionEnabled).isFalse()
        assertThat(prefs.aiTextParseEnabled).isFalse()
        assertThat(prefs.aiGroupMessageEnabled).isTrue()
        assertThat(prefs.aiHostingEnabled).isTrue()
        assertThat(prefs.aiVisionEntryDismissed).isFalse()
        assertThat(prefs.visionPrivacyAcknowledged).isFalse()
        scope.cancel()
    }

    @Test
    fun legacyAiOnly_migratesVisionAndTextOn() = runTest {
        val (repository, scope) = build()

        @Suppress("DEPRECATION")
        repository.setVisionMode(VisionMode.AI_ONLY)

        val prefs = repository.observePreferences().first()
        assertThat(prefs.aiVisionEnabled).isTrue()
        assertThat(prefs.aiTextParseEnabled).isTrue()
        scope.cancel()
    }

    @Test
    fun legacyAuto_migratesTextOnButVisionStaysOff() = runTest {
        val (repository, scope) = build()

        @Suppress("DEPRECATION")
        repository.setVisionMode(VisionMode.AUTO)

        val prefs = repository.observePreferences().first()
        // 自动档未明确授权图片外发，图片识别保持关闭；文字解析沿用开启。
        assertThat(prefs.aiVisionEnabled).isFalse()
        assertThat(prefs.aiTextParseEnabled).isTrue()
        scope.cancel()
    }

    @Test
    fun legacyOfflineOnly_doesNotGrantEgressAuthorization() = runTest {
        val (repository, scope) = build()

        @Suppress("DEPRECATION")
        repository.setVisionMode(VisionMode.OFFLINE_ONLY)

        val prefs = repository.observePreferences().first()
        assertThat(prefs.aiVisionEnabled).isFalse()
        assertThat(prefs.aiTextParseEnabled).isFalse()
        scope.cancel()
    }

    @Test
    fun legacyDirectTrue_mapsToAutoWithoutVisionGrant() = runTest {
        val (repository, scope) = build()

        repository.setOrderVisionDirect(enabled = true, acknowledged = false)

        val prefs = repository.observePreferences().first()
        assertThat(prefs.aiVisionEnabled).isFalse()
        assertThat(prefs.aiTextParseEnabled).isTrue()
        scope.cancel()
    }

    @Test
    fun legacyDirectFalse_mapsToOfflineOnly() = runTest {
        val (repository, scope) = build()

        repository.setOrderVisionDirect(enabled = false, acknowledged = false)

        val prefs = repository.observePreferences().first()
        assertThat(prefs.aiVisionEnabled).isFalse()
        assertThat(prefs.aiTextParseEnabled).isFalse()
        scope.cancel()
    }

    @Test
    fun newIndependentSetters_persistAndReadBack() = runTest {
        val (repository, scope) = build()

        repository.setAiVisionEnabled(true)
        repository.setAiTextParseEnabled(false)
        repository.setAiGroupMessageEnabled(false)
        repository.setAiHostingEnabled(false)
        repository.setAiVisionEntryDismissed(true)

        val prefs = repository.observePreferences().first()
        assertThat(prefs.aiVisionEnabled).isTrue()
        assertThat(prefs.aiTextParseEnabled).isFalse()
        assertThat(prefs.aiGroupMessageEnabled).isFalse()
        assertThat(prefs.aiHostingEnabled).isFalse()
        assertThat(prefs.aiVisionEntryDismissed).isTrue()

        // 入口可在 AI 设置恢复。
        repository.setAiVisionEntryDismissed(false)
        assertThat(repository.observePreferences().first().aiVisionEntryDismissed).isFalse()
        scope.cancel()
    }

    @Test
    fun markPrivacyAcknowledged_isOneTimeAndIdempotent() = runTest {
        val (repository, scope) = build()

        assertThat(repository.observePreferences().first().visionPrivacyAcknowledged).isFalse()
        repository.markVisionPrivacyAcknowledged()
        assertThat(repository.observePreferences().first().visionPrivacyAcknowledged).isTrue()

        // 再次标记不产生额外状态，确认后重进 / 再切档位都不再弹确认。
        repository.markVisionPrivacyAcknowledged()
        assertThat(repository.observePreferences().first().visionPrivacyAcknowledged).isTrue()
        scope.cancel()
    }

    @Test
    fun legacyAck_migratesToNewConsentFlag() = runTest {
        val (repository, scope) = build()

        repository.setOrderVisionDirect(enabled = true, acknowledged = true)

        assertThat(repository.observePreferences().first().visionPrivacyAcknowledged).isTrue()
        scope.cancel()
    }
}
