package com.campuseats.notify

import com.campuseats.testutil.TestFixtures
import com.campuseats.parser.GroupBuyKeywords
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.storage.UserPreferencesRepository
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

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationPreferencesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildRepository(): Pair<UserPreferencesRepository, TestScope> {
        val prefsDir = tempFolder.newFolder("prefs")
        val scope = TestScope(UnconfinedTestDispatcher())
        val dataStore = TestFixtures.newTestDataStore(prefsDir, scope)
        return UserPreferencesRepository(dataStore) to scope
    }

    @Test
    fun storedLegacyModesRemainIndependentOfWholeGroupMute() = runTest {
        val (repository, scope) = buildRepository()
        try {
            NotificationGroupMode.entries.forEach { mode ->
                repository.setNotifyGlobalGroupMode(mode.name)
                val prefs = repository.observePreferences().first()
                assertThat(LegacyMuteMigrationPolicy.shouldPrompt(prefs)).isTrue()
                assertThat(prefs.toNotificationPolicy().hosting.globalMode).isEqualTo(mode)
                assertThat(prefs.groupMuteBySourceId).isEmpty()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun ignoredSources_addRemoveAndPersist() = runTest {
        val (repository, scope) = buildRepository()

        repository.addIgnoredSource("  甜品团 ")
        repository.addIgnoredSource("面包客服")
        repository.addIgnoredSource("   ")

        assertThat(repository.observePreferences().first().ignoredSources)
            .containsExactly("甜品团", "面包客服")

        repository.removeIgnoredSource("甜品团")
        assertThat(repository.observePreferences().first().ignoredSources)
            .containsExactly("面包客服")

        scope.cancel()
    }

    @Test
    fun ignoredSources_feedNotificationPolicy() = runTest {
        val (repository, scope) = buildRepository()

        repository.setIgnoredSources(listOf(" 甜品团 ", "面包客服"))

        val policy = repository.observePreferences().first().toNotificationPolicy()
        assertThat(policy.ignoredSources).containsExactly("甜品团", "面包客服")

        scope.cancel()
    }

    @Test
    fun globalKeywords_carryThreeCategoriesOfCustomization() = runTest {
        val (repository, scope) = buildRepository()

        repository.addGlobalKeyword(LocalKeywordCategory.OPEN, "出炉")
        repository.addGlobalKeyword(LocalKeywordCategory.STOP, "关团")
        repository.addGlobalKeyword(LocalKeywordCategory.BLOCK, "广告")
        repository.removeGlobalKeyword(LocalKeywordCategory.OPEN, "开团")
        repository.removeGlobalKeyword(LocalKeywordCategory.STOP, "截单")
        repository.removeGlobalKeyword(LocalKeywordCategory.BLOCK, "[转账]")

        val global = repository.observePreferences().first().globalKeywords

        assertThat(global.open).isEqualTo(
            (GroupBuyKeywords.builtInOpenActions - "开团") + "出炉"
        )
        assertThat(global.stop).isEqualTo(
            (GroupBuyKeywords.builtInStopActions - "截单") + "关团"
        )
        assertThat(global.block).isEqualTo(
            (GroupBuyKeywords.builtInNoiseActions - "[转账]") + "广告"
        )

        // 从全局词表删除的种子词不进生效表。
        assertThat(global.open).doesNotContain("开团")
        assertThat(global.stop).doesNotContain("截单")
        assertThat(global.block).doesNotContain("[转账]")

        scope.cancel()
    }
}
