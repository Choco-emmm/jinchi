package com.campuseats.storage

import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.campuseats.core.Clock
import com.campuseats.core.SystemClock
import com.campuseats.core.VisionSupport
import com.campuseats.parser.GroupBuyKeywords
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.StoredKeywordList
import com.campuseats.storage.CampusPickupWindow
import com.campuseats.storage.RecommendationPoolPolicy
import com.campuseats.storage.backup.LocalKeywordDto
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences

@OptIn(ExperimentalCoroutinesApi::class)
class UserPreferencesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun groupBuyMasterPersistsAndPreservesReminderChoices() = runTest {
        val store = com.campuseats.testutil.TestFixtures.newTestDataStore(tempFolder.newFolder(), backgroundScope)
        val repository = UserPreferencesRepository(store)
        assertThat(repository.observePreferences().first().groupBuyRemindersMasterEnabled).isTrue()
        repository.updateDefaultReminderLeadMinutes(25)
        repository.setCalendarSyncEnabled(true)
        repository.setNotifyReminderScope("MINIMAL")
        val before = repository.observePreferences().first()

        repository.setGroupBuyRemindersMasterEnabled(false)
        val reopened = UserPreferencesRepository(store)
        assertThat(reopened.observePreferences().first()).isEqualTo(before.copy(groupBuyRemindersMasterEnabled = false))
        reopened.setGroupBuyRemindersMasterEnabled(true)
        assertThat(repository.observePreferences().first()).isEqualTo(before)
    }

    @Test
    fun preferences_provideSafeDefaultsAndPersistUpdates() = runTest {
        val prefsDir = tempFolder.newFolder("prefs")
        val dataStoreScope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "campus_eats.preferences_pb").toOkioPath() },
            ),
            scope = dataStoreScope,
        )
        val repository = UserPreferencesRepository(dataStore)

        val defaults = repository.observePreferences().first()
        assertThat(defaults.defaultReminderLeadMinutes).isEqualTo(10)
        assertThat(defaults.calendarSyncEnabled).isFalse()
        assertThat(defaults.dndEnabled).isFalse()
        assertThat(defaults.copyGuideDirectJump).isFalse()
        assertThat(defaults.l2BaseUrl).isEmpty()
        assertThat(defaults.l2ModelName).isEmpty()

        repository.updateDefaultReminderLeadMinutes(15)
        repository.setCalendarSyncEnabled(true)
        repository.setDndEnabled(true)
        repository.setCopyGuideDirectJump(true)
        repository.updateL2Config(baseUrl = "https://api.example.com/v1", modelName = "demo-model")

        val updated = repository.observePreferences().first()
        assertThat(updated.defaultReminderLeadMinutes).isEqualTo(15)
        assertThat(updated.calendarSyncEnabled).isTrue()
        assertThat(updated.dndEnabled).isTrue()
        assertThat(updated.copyGuideDirectJump).isTrue()
        assertThat(updated.l2BaseUrl).isEqualTo("https://api.example.com/v1")
        assertThat(updated.l2ModelName).isEqualTo("demo-model")

        dataStoreScope.cancel()
    }

    @Test
    fun poolPolicy_providesDefaultsPersistsAllFieldsAndToleratesUnknownWindow() = runTest {
        val (repository, scope) = buildRepository()

        val defaults = repository.observePoolPolicy().first()
        assertThat(defaults.includeDelivery).isTrue()
        assertThat(defaults.includeActiveCampusGroupMeal).isTrue()
        assertThat(defaults.includePermanentCampusGroupMealWithoutActivity).isFalse()
        assertThat(defaults.includePantryStock).isFalse()
        assertThat(defaults.includeOnSiteDining).isTrue()
        assertThat(defaults.campusPickupWindow).isEqualTo(CampusPickupWindow.TODAY_AND_TOMORROW)
        assertThat(defaults.tomorrowBreakfast).isTrue()
        assertThat(defaults.tomorrowLunch).isTrue()
        assertThat(defaults.tomorrowDinner).isTrue()

        val updated = RecommendationPoolPolicy(
            includeDelivery = false,
            includeActiveCampusGroupMeal = false,
            includePermanentCampusGroupMealWithoutActivity = true,
            includePantryStock = true,
            includeOnSiteDining = false,
            campusPickupWindow = CampusPickupWindow.TODAY_ONLY,
            tomorrowBreakfast = false,
            tomorrowLunch = false,
            tomorrowDinner = true,
        )
        repository.updatePoolPolicy(updated)

        val persisted = repository.observePoolPolicy().first()
        assertThat(persisted).isEqualTo(updated)

        // 旧库 / 非法窗口编码回落默认档，不抛错。
        assertThat(CampusPickupWindow.fromCode(null)).isEqualTo(CampusPickupWindow.TODAY_AND_TOMORROW)
        assertThat(CampusPickupWindow.fromCode("NO_SUCH_WINDOW"))
            .isEqualTo(CampusPickupWindow.TODAY_AND_TOMORROW)

        scope.cancel()
    }

    @Test
    fun freshInstallAfterLegacyKeywordMigrationStillNeedsOnboarding() = runTest {
        val (repository, scope) = buildRepository()
        try {
            repository.migrateLegacyDeliveryBlockKeywords()
            assertThat(repository.observePreferences().first().mealPlanning.onboardingCompleted).isFalse()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun mealPlanningPreferences_defaultSafelyAndPersistWithoutChangingPoolPolicy() = runTest {
        val (repository, scope) = buildRepository()
        val defaults = repository.observePreferences().first()
        assertThat(defaults.mealPlanning.usualMealSlots)
            .containsExactly(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER)
        assertThat(defaults.mealPlanning.onboardingCompleted).isFalse()

        val updated = MealPlanningPreferences(
            enabledScenes = setOf(MealPlanningScene.GROUP_BUYS),
            homeSections = setOf(MealHomeSection.GROUP_OVERVIEW),
            homeSectionOrder = listOf(MealHomeSection.GROUP_OVERVIEW, MealHomeSection.FLIP_CARDS),
            homeSectionUsage = mapOf(MealHomeSection.FLIP_CARDS to 8, MealHomeSection.GROUP_OVERVIEW to 2),
            smartHomeOrder = false,
            flipCardsPinned = true,
            usualMealSlots = setOf(MealSlot.LUNCH, MealSlot.DINNER),
            decisionTimes = mapOf(MealSlot.LUNCH to "08:30", MealSlot.DINNER to "17:00"),
            preferredSources = setOf(MealPlanningSource.CAMPUS_GROUP_MEAL, MealPlanningSource.PANTRY),
            onboardingCompleted = false,
        )
        repository.updateMealPlanningPreferences(updated)

        val persisted = repository.observePreferences().first()
        assertThat(persisted.mealPlanning).isEqualTo(updated)
        assertThat(persisted.poolPolicy).isEqualTo(defaults.poolPolicy)

        repository.recordHomeSectionUse(MealHomeSection.GROUP_OVERVIEW)
        assertThat(repository.observePreferences().first().mealPlanning.homeSectionUsage)
            .isEqualTo(mapOf(MealHomeSection.FLIP_CARDS to 8, MealHomeSection.GROUP_OVERVIEW to 3))

        val emptyChoices = updated.copy(enabledScenes = emptySet(), homeSections = emptySet())
        repository.updateMealPlanningPreferences(emptyChoices)
        assertThat(repository.observePreferences().first().mealPlanning).isEqualTo(emptyChoices)
        scope.cancel()
    }

    @Test
    fun mealTargetDefaultsToNullWhenNoStoredTarget() = runTest {
        val (repository, scope) = buildRepository()

        assertThat(repository.observeMealTarget().first()).isNull()
        scope.cancel()
    }

    @Test
    fun setMealTargetPersistsDayAndSlotSeparately() = runTest {
        val (repository, scope) = buildRepository()
        val day = 19_002L

        repository.setMealTarget(day, MealSlot.LATE_NIGHT)

        assertThat(repository.observeMealTarget().first())
            .isEqualTo(StoredMealTarget(day, MealSlot.LATE_NIGHT))
        scope.cancel()
    }

    @Test
    fun setMealTargetNullClearsBothKeys() = runTest {
        val (repository, scope) = buildRepository()

        repository.setMealTarget(19_001L, MealSlot.DINNER)
        repository.setMealTarget(null, null)

        assertThat(repository.observeMealTarget().first()).isNull()
        scope.cancel()
    }

    @Test
    fun mealTargetInvalidSlotNameFallsBackToNull() = runTest {
        val prefsDir = tempFolder.newFolder("corrupt_target_prefs")
        val dataStoreScope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "campus_eats.preferences_pb").toOkioPath() },
            ),
            scope = dataStoreScope,
        )
        dataStore.edit {
            it[longPreferencesKey("meal_target_epoch_day")] = 19_001L
            it[stringPreferencesKey("meal_target_slot")] = "NO_SUCH_SLOT"
        }
        val repository = UserPreferencesRepository(dataStore)

        val target = repository.observeMealTarget().first()
        assertThat(target?.epochDay).isEqualTo(19_001L)
        assertThat(target?.slot).isNull()
        dataStoreScope.cancel()
    }

    @Test
    fun nextStepOnlyForNewUsersAndDismissalSurvivesPreferenceChanges() = runTest {
        val (repository, scope) = buildRepository()
        assertThat(repository.observeStartupPending().first()).isFalse()
        repository.beginStartup()
        repository.updateMealPlanningPreferences(MealPlanningPreferences())
        assertThat(repository.observeStartupPending().first()).isTrue()
        repository.finishStartup()
        repository.beginStartup()
        assertThat(repository.observeStartupPending().first()).isFalse()
        scope.cancel()
    }

    @Test
    fun existingPreferencesSilentlySkipMealPlanningOnboarding() = runTest {
        val prefsDir = tempFolder.newFolder("legacy_meal_prefs")
        val dataStoreScope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "campus_eats.preferences_pb").toOkioPath() },
            ),
            scope = dataStoreScope,
        )
        dataStore.edit { it[booleanPreferencesKey("calendar_sync_enabled")] = true }
        val repository = UserPreferencesRepository(dataStore)

        assertThat(repository.observePreferences().first().mealPlanning.onboardingCompleted).isTrue()
        dataStoreScope.cancel()
    }

    @Test
    fun mealPlanningPreferences_rejectInvalidDecisionTime() = runTest {
        val (repository, scope) = buildRepository()
        val invalid = MealPlanningPreferences(decisionTimes = mapOf(MealSlot.LUNCH to "8:30"))
        assertThat(runCatching { repository.updateMealPlanningPreferences(invalid) }.isFailure).isTrue()
        scope.cancel()
    }

    @Test
    fun merchantSort_persistsNameAndDefaultsEmpty() = runTest {
        val (repository, scope) = buildRepository()

        assertThat(repository.observeMerchantSortName().first()).isEmpty()

        repository.setMerchantSortName("RECENT")
        assertThat(repository.observeMerchantSortName().first()).isEqualTo("RECENT")

        repository.setMerchantSortName("")
        assertThat(repository.observeMerchantSortName().first()).isEmpty()

        scope.cancel()
    }

    private fun buildRepository(clock: Clock = SystemClock()): Pair<UserPreferencesRepository, TestScope> {
        val prefsDir = tempFolder.newFolder("keyword_prefs")
        val dataStoreScope = TestScope(UnconfinedTestDispatcher())
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "campus_eats.preferences_pb").toOkioPath() },
            ),
            scope = dataStoreScope,
        )
        return UserPreferencesRepository(dataStore, clock) to dataStoreScope
    }

    @Test
    fun builtInBlockSeed_excludesDeliveryAndLogisticsRoutingWords() {
        val seedBlock = GroupBuyKeywords.builtInNoiseActions
        assertThat(seedBlock).contains("[转账]")
        assertThat(seedBlock).containsNoneOf(
            "到了", "取餐了", "已送达", "送达了",
            "付款成功", "派送中", "已签收", "已发货", "物流",
        )
    }

    @Test
    fun legacyDeliveryBlockWords_migrateOutWhileCustomAndModifiedWordsSurvive() = runTest {
        val prefsDir = tempFolder.newFolder("legacy_keywords")
        val dataStoreScope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore: DataStore<Preferences> = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "campus_eats.preferences_pb").toOkioPath() },
            ),
            scope = dataStoreScope,
        )
        val legacy = StoredKeywordList(
            open = listOf("开团"),
            stop = listOf("截单"),
            block = listOf(
                "[转账]", "到了", "取餐了", "已送达", "送达了",
                "付款成功", "派送中", "已签收", "已发货", "物流",
                "广告", "到了取餐",
            ),
        )
        dataStore.edit {
            it[stringPreferencesKey("global_keywords_json")] = Json.encodeToString(legacy)
        }
        val repository = UserPreferencesRepository(dataStore, FakeClock(1_760_000_000_000L))

        // 迁移前读取即按新语义隐藏旧配送词；用户自定义与改过的词保留。
        assertThat(repository.observePreferences().first().globalKeywords.block)
            .containsExactly("[转账]", "广告", "到了取餐")

        repository.migrateLegacyDeliveryBlockKeywords()
        assertThat(repository.readKeywords().block).containsExactly("[转账]", "广告", "到了取餐")

        // 迁移完成后用户仍可主动把某个配送词重新加回自己的自定义屏蔽词。
        repository.addGlobalKeyword(LocalKeywordCategory.BLOCK, "到了")
        assertThat(repository.observeGlobalKeywords().first().block).contains("到了")
        dataStoreScope.cancel()
    }

    @Test
    fun smartConfigReminderSnoozesForSevenDaysThenReturns() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val (repository, scope) = buildRepository(clock)
        try {
            repository.dismissSmartConfig("m-1")
            assertThat(repository.observeSmartConfigDismissed("m-1").first()).isTrue()
            clock.advanceByMillis(UserPreferencesRepository.SMART_CONFIG_REMINDER_SNOOZE_MILLIS - 1)
            assertThat(repository.observeSmartConfigDismissed("m-1").first()).isTrue()
            clock.advanceByMillis(1)
            assertThat(repository.observeSmartConfigDismissed("m-1").first()).isFalse()

            repository.dismissSmartConfigAll(listOf("m-1", "m-2"))
            assertThat(repository.observeSmartConfigDismissed("m-1").first()).isTrue()
            assertThat(repository.observeSmartConfigDismissed("m-2").first()).isTrue()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sourceUpgradeHintSnoozesForSevenDaysThenReturns() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val (repository, scope) = buildRepository(clock)
        try {
            repository.snoozeSourceUpgradeHint("ws-1")
            assertThat(repository.observeSnoozedSourceUpgradeHints().first()).containsExactly("ws-1")
            clock.advanceByMillis(UserPreferencesRepository.SOURCE_UPGRADE_HINT_SNOOZE_MILLIS - 1)
            assertThat(repository.observeSnoozedSourceUpgradeHints().first()).containsExactly("ws-1")
            clock.advanceByMillis(1)
            assertThat(repository.observeSnoozedSourceUpgradeHints().first()).isEmpty()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun suppressedAutoCaptureSession_isRecordedAndConsumedOnce() = runTest {
        val (repository, scope) = buildRepository()

        assertThat(repository.consumeAutoCaptureSession("m-1|123|LUNCH|")).isFalse()
        repository.suppressAutoCaptureSession("m-1|123|LUNCH|")
        assertThat(repository.consumeAutoCaptureSession("m-1|123|LUNCH|")).isTrue()
        assertThat(repository.consumeAutoCaptureSession("m-1|123|LUNCH|")).isFalse()

        scope.cancel()
    }

    @Test
    fun newSourceDefaultIsOffUntilChosenAndSurvivesReopeningPreferences() = runTest {
        val (repository, scope) = buildRepository()
        try {
            assertThat(repository.observePreferences().first().newSourceAtAll).isFalse()
            repository.setNewSourceAtAll(true)
            assertThat(repository.observePreferences().first().newSourceAtAll).isTrue()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun globalKeywords_tracksAddRemoveAndDedup() = runTest {
        val (repository, scope) = buildRepository()

        repository.addGlobalKeyword(LocalKeywordCategory.OPEN, " 出炉 ")
        repository.addGlobalKeyword(LocalKeywordCategory.STOP, "关团")
        repository.addGlobalKeyword(LocalKeywordCategory.BLOCK, "广告")

        val prefs = repository.observePreferences().first()
        assertThat(prefs.globalKeywords.open).containsExactly(
            *com.campuseats.parser.GroupBuyKeywords.builtInOpenActions.toTypedArray(), "出炉"
        )
        assertThat(prefs.globalKeywords.stop).containsExactly(
            *com.campuseats.parser.GroupBuyKeywords.builtInStopActions.toTypedArray(), "关团"
        )
        assertThat(prefs.globalKeywords.block).containsExactly(
            *com.campuseats.parser.GroupBuyKeywords.builtInNoiseActions.toTypedArray(), "广告"
        )

        // 空白词与重复词不落库
        repository.addGlobalKeyword(LocalKeywordCategory.OPEN, "   ")
        repository.addGlobalKeyword(LocalKeywordCategory.OPEN, "出炉")
        assertThat(repository.observePreferences().first().globalKeywords.open).containsExactly(
            *com.campuseats.parser.GroupBuyKeywords.builtInOpenActions.toTypedArray(), "出炉"
        )

        repository.removeGlobalKeyword(LocalKeywordCategory.OPEN, "出炉")
        val restoredOne = repository.observePreferences().first()
        assertThat(restoredOne.globalKeywords.open).isEqualTo(
            com.campuseats.parser.GroupBuyKeywords.builtInOpenActions
        )
        assertThat(restoredOne.globalKeywords.stop).containsExactly(
            *com.campuseats.parser.GroupBuyKeywords.builtInStopActions.toTypedArray(), "关团"
        )

        scope.cancel()
    }

    @Test
    fun restoreDefaultGlobalKeywords_resetsToSeed() = runTest {
        val (repository, scope) = buildRepository()

        repository.addGlobalKeyword(LocalKeywordCategory.OPEN, "出炉")
        repository.addGlobalKeyword(LocalKeywordCategory.STOP, "关团")
        repository.addGlobalKeyword(LocalKeywordCategory.BLOCK, "广告")
        repository.removeGlobalKeyword(LocalKeywordCategory.OPEN, "开团")

        repository.restoreDefaultGlobalKeywords()

        val prefs = repository.observePreferences().first()
        assertThat(prefs.globalKeywords.open).isEqualTo(com.campuseats.parser.GroupBuyKeywords.builtInOpenActions)
        assertThat(prefs.globalKeywords.stop).isEqualTo(com.campuseats.parser.GroupBuyKeywords.builtInStopActions)
        assertThat(prefs.globalKeywords.block).isEqualTo(com.campuseats.parser.GroupBuyKeywords.builtInNoiseActions)

        scope.cancel()
    }

    @Test
    fun keywordLexiconBackupPort_roundTripsThroughDataStore() = runTest {
        val (repository, scope) = buildRepository()

        repository.writeKeywords(
            LocalKeywordDto(
                open = listOf("出炉", "补货"),
                stop = listOf("关团"),
                block = listOf("广告"),
            )
        )

        val prefs = repository.observePreferences().first()
        assertThat(prefs.globalKeywords.open).containsExactly("出炉", "补货")
        assertThat(prefs.globalKeywords.block).containsExactly("广告")

        assertThat(repository.readKeywords()).isEqualTo(
            LocalKeywordDto(
                open = listOf("出炉", "补货"),
                stop = listOf("关团"),
                block = listOf("广告"),
            )
        )

        scope.cancel()
    }

    @Test
    fun newDefaultKeywordHint_showsOnceAndNeverWritesSeedWords() = runTest {
        val (repository, scope) = buildRepository()

        // 全新安装未记录指纹：需要提示一次。
        assertThat(repository.shouldShowNewDefaultKeywordHint()).isTrue()

        repository.markNewDefaultKeywordHintShown()
        assertThat(repository.shouldShowNewDefaultKeywordHint()).isFalse()

        // 提示标记不回写任何种子词；全局词表保持种子初始值。
        val prefs = repository.observePreferences().first()
        assertThat(prefs.globalKeywords.open).isEqualTo(com.campuseats.parser.GroupBuyKeywords.builtInOpenActions)

        scope.cancel()
    }

    @Test
    fun visionProbeCache_persistsEntriesByConfigKey() = runTest {
        val (repository, scope) = buildRepository()

        repository.writeVisionProbeCacheEntry("https://api.a.com/v1|model-a", VisionSupport.SUPPORTED)
        repository.writeVisionProbeCacheEntry("https://api.b.com/v1|model-b", VisionSupport.NOT_SUPPORTED)

        val cached = repository.readVisionProbeCache()
        assertThat(cached["https://api.a.com/v1|model-a"]).isEqualTo(VisionSupport.SUPPORTED)
        assertThat(cached["https://api.b.com/v1|model-b"]).isEqualTo(VisionSupport.NOT_SUPPORTED)

        scope.cancel()
    }

    @Test
    fun visionOverride_persistsManualMarker_andClearFallsBack() = runTest {
        val (repository, scope) = buildRepository()

        repository.writeVisionOverrideEntry("https://api.a.com/v1|model-a", VisionSupport.SUPPORTED)
        assertThat(repository.readVisionOverrides()["https://api.a.com/v1|model-a"]).isEqualTo(VisionSupport.SUPPORTED)

        // 清除标记后该键不落库，结论回落到实测缓存。
        repository.writeVisionOverrideEntry("https://api.a.com/v1|model-a", null)
        assertThat(repository.readVisionOverrides()).isEmpty()

        scope.cancel()
    }

    @Test
    fun pantryStartsOnShelfAndRemembersExplicitListChoice() = runTest {
        val (repository, scope) = buildRepository()
        try {
            assertThat(repository.observePantryGrid().first()).isTrue()
            repository.setPantryGrid(false)
            assertThat(repository.observePantryGrid().first()).isFalse()
            repository.setPantryGrid(true)
            assertThat(repository.observePantryGrid().first()).isTrue()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun backgroundUpdateCheckKeys_doNotMarkOnboardingCompleted() = runTest {
        val (repository, scope) = buildRepository()
        assertThat(repository.observePreferences().first().mealPlanning.onboardingCompleted).isFalse()

        // 模拟冷启动自动检查更新、首页点击计数、囤货视图等写入：不应把新装用户误判为老用户。
        repository.setCachedUpdateManifestJson("""{"latest":{"versionCode":4}}""")
        repository.setLastUpdateCheckEpochMillis(1_760_000_000_000L)
        repository.recordHomeSectionUse(MealHomeSection.FLIP_CARDS)
        repository.setPantryGrid(true)

        assertThat(repository.observePreferences().first().mealPlanning.onboardingCompleted).isFalse()
        scope.cancel()
    }

    @Test
    fun preferredCampusDefaultsNullWithoutGuessing() = runTest {
        val (repository, scope) = buildRepository()

        assertThat(repository.observePreferredCampus().first()).isNull()
        val prefs = repository.observePreferences().first()
        assertThat(prefs.preferredSchool).isNull()
        assertThat(prefs.preferredCampus).isNull()
        scope.cancel()
    }

    @Test
    fun preferredCampusPersistsSchoolAndCampusAndClearsOnBlank() = runTest {
        val (repository, scope) = buildRepository()

        repository.setPreferredCampus("广东工业大学", "大学城")
        val saved = repository.observePreferredCampus().first()
        assertThat(saved?.school).isEqualTo("广东工业大学")
        assertThat(saved?.campus).isEqualTo("大学城")

        repository.setPreferredCampus("广东工业大学", null)
        val schoolOnly = repository.observePreferredCampus().first()
        assertThat(schoolOnly?.school).isEqualTo("广东工业大学")
        assertThat(schoolOnly?.campus).isNull()

        repository.setPreferredCampus(null, null)
        assertThat(repository.observePreferredCampus().first()).isNull()
        scope.cancel()
    }

    @Test
    fun preferredCampusKeysDoNotMarkLegacyInstall() = runTest {
        val (repository, scope) = buildRepository()
        assertThat(repository.observePreferences().first().mealPlanning.onboardingCompleted).isFalse()

        repository.setPreferredCampus("广东工业大学", "龙洞")
        assertThat(repository.observePreferences().first().mealPlanning.onboardingCompleted).isFalse()
        repository.browseLocations.updateHomeLocation(com.campuseats.campus.SavedHomeLocation.Region("广州大学城"))

        assertThat(repository.observePreferences().first().mealPlanning.onboardingCompleted).isFalse()
        scope.cancel()
    }

    @Test
    fun clearUserData_resetsOnboardingAndRespectsClearAiConfig() = runTest {
        val (repository, scope) = buildRepository()
        repository.completeMealPlanningOnboarding()
        repository.updateL2Config("https://api.example.com/v1", "glm-4.5")
        repository.setDefaultProvince("上海")
        repository.setLastUpdateCheckEpochMillis(1_760_000_000_000L)

        // 默认清空保留 AI 配置，同时显式重置新手引导为未完成。
        repository.clearUserData(clearAiConfig = false)
        val keptAi = repository.observePreferences().first()
        assertThat(keptAi.mealPlanning.onboardingCompleted).isFalse()
        assertThat(keptAi.defaultProvince).isNull()
        assertThat(keptAi.preferredSchool).isNull()
        assertThat(keptAi.preferredCampus).isNull()
        assertThat(keptAi.l2BaseUrl).isEqualTo("https://api.example.com/v1")
        assertThat(keptAi.l2ModelName).isEqualTo("glm-4.5")
        assertThat(keptAi.lastUpdateCheckEpochMillis).isEqualTo(1_760_000_000_000L)

        // 勾选一并清除 AI 配置后，Base URL 与模型名清空。
        repository.clearUserData(clearAiConfig = true)
        val wipedAi = repository.observePreferences().first()
        assertThat(wipedAi.mealPlanning.onboardingCompleted).isFalse()
        assertThat(wipedAi.l2BaseUrl).isEmpty()
        assertThat(wipedAi.l2ModelName).isEmpty()
        scope.cancel()
    }

    @Test
    fun dishAlternatives_dedupeAndDoNotTouchOtherPreferences() = runTest {
        val (repository, scope) = buildRepository()
        val before = repository.observePreferences().first()
        assertThat(repository.readDishAlternatives()).isEmpty()

        val tomorrowDinner = DishAlternative(
            day = 200L,
            slot = MealSlot.DINNER,
            dishName = "泰式打抛饭",
            merchantName = "泰岛蛋",
            canteen = "三饭",
            stall = "泰岛蛋",
            referencePriceCents = 1800,
            sourceLabel = "同学推荐",
            createdAtEpochMillis = 1,
        )
        repository.addDishAlternative(tomorrowDinner)
        // 同身份（同日同餐次同菜名同来源）重复添加：只更新快照，不重复。
        repository.addDishAlternative(tomorrowDinner.copy(dishName = " 泰式打抛饭 ", referencePriceCents = 1900))
        // 另一餐次是独立的一条备选。
        repository.addDishAlternative(tomorrowDinner.copy(slot = MealSlot.LUNCH))

        val saved = repository.readDishAlternatives()
        assertThat(saved).hasSize(2)
        assertThat(saved.single { it.slot == MealSlot.DINNER }.referencePriceCents).isEqualTo(1900L)

        repository.removeDishAlternative(tomorrowDinner)
        assertThat(repository.readDishAlternatives()).hasSize(1)

        // 备选只写自己的键：不改偏好、不改本餐备选与暂定餐、不改翻牌目标。
        assertThat(repository.observePreferences().first()).isEqualTo(before)
        assertThat(repository.readMealAlternatives()).isEmpty()
        assertThat(repository.readTentativeMeals()).isEmpty()
        assertThat(repository.readMealTarget()).isNull()
        scope.cancel()
    }

    @Test
    fun dishAlternatives_writeDedupesAndDefaultsEmptyForOldData() = runTest {
        val (repository, scope) = buildRepository()
        assertThat(repository.observeDishAlternatives().first()).isEmpty()

        val a = DishAlternative(day = 1L, slot = MealSlot.LUNCH, dishName = "A")
        repository.writeDishAlternatives(listOf(a, a.copy(dishName = " a "), a.copy(slot = MealSlot.DINNER)))
        assertThat(repository.readDishAlternatives()).hasSize(2)
        scope.cancel()
    }
}
