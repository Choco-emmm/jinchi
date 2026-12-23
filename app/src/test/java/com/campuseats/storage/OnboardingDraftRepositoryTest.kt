package com.campuseats.storage

import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingDraftRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun draftIsNullOnFreshStore() = runTest {
        val (repository, scope) = buildRepository()
        assertThat(repository.observeOnboardingDraft().first()).isNull()
        scope.cancel()
    }

    @Test
    fun draftPersistsAllFieldsAndRestoresOnResume() = runTest {
        val (repository, scope) = buildRepository()
        val draft = OnboardingDraft(
            scenes = setOf(MealPlanningScene.GROUP_BUYS, MealPlanningScene.PANTRY),
            usualMealSlots = setOf(MealSlot.LUNCH, MealSlot.DINNER),
            likes = listOf("米饭", "辣"),
            hardTaboos = listOf("香菜"),
            budgetCents = 1500,
            autoFollow = true,
            activeStep = OnboardingStep.LISTS.name,
            importedMerchantCount = 3,
            importedRuleCount = 2,
        )

        repository.saveOnboardingDraft(draft)

        val restored = repository.observeOnboardingDraft().first()
        assertThat(restored).isEqualTo(draft)
        assertThat(restored?.scenes).containsExactly(MealPlanningScene.GROUP_BUYS, MealPlanningScene.PANTRY)
        assertThat(restored?.usualMealSlots).containsExactly(MealSlot.LUNCH, MealSlot.DINNER)
        assertThat(restored?.likes).containsExactly("米饭", "辣")
        assertThat(restored?.hardTaboos).containsExactly("香菜")
        assertThat(restored?.budgetCents).isEqualTo(1500)
        assertThat(restored?.autoFollow).isTrue()
        assertThat(restored?.activeStep).isEqualTo(OnboardingStep.LISTS.name)
        assertThat(restored?.importedMerchantCount).isEqualTo(3)
        assertThat(restored?.importedRuleCount).isEqualTo(2)
        scope.cancel()
    }

    @Test
    fun contactableMerchantsRoundtripAndLegacyJsonDefaultsEmpty() = runTest {
        val (repository, scope) = buildRepository()
        repository.saveOnboardingDraft(
            OnboardingDraft(
                importedMerchantCount = 2,
                importedRuleCount = 1,
                contactableMerchants = listOf("煲仔饭", "糖水铺"),
            ),
        )

        val restored = repository.observeOnboardingDraft().first()
        assertThat(restored?.contactableMerchants).containsExactly("煲仔饭", "糖水铺")
        assertThat(restored?.importedMerchantCount).isEqualTo(2)
        assertThat(restored?.importedRuleCount).isEqualTo(1)

        val dataStore = repository.dataStoreForTest()
        dataStore.edit { it[stringPreferencesKey("onboarding_draft_json")] = """{"importedMerchantCount":1}""" }
        assertThat(repository.observeOnboardingDraft().first()?.contactableMerchants).isEmpty()
        scope.cancel()
    }

    @Test
    fun clearingDraftRemovesItAndResumeStartsFromWelcome() = runTest {
        val (repository, scope) = buildRepository()
        repository.saveOnboardingDraft(
            OnboardingDraft(scenes = setOf(MealPlanningScene.PANTRY), activeStep = OnboardingStep.READY.name),
        )
        assertThat(repository.observeOnboardingDraft().first()).isNotNull()

        repository.saveOnboardingDraft(null)
        assertThat(repository.observeOnboardingDraft().first()).isNull()
        scope.cancel()
    }

    @Test
    fun corruptedDraftJsonFallsBackToNullWithoutThrowing() = runTest {
        val (repository, scope) = buildRepository()
        val dataStore = repository.dataStoreForTest()
        dataStore.edit { it[stringPreferencesKey("onboarding_draft_json")] = "{not-json" }

        assertThat(repository.observeOnboardingDraft().first()).isNull()
        scope.cancel()
    }

    private fun buildRepository(): Pair<UserPreferencesRepository, TestScope> {
        val prefsDir = tempFolder.newFolder("onboarding_draft_prefs")
        val dataStoreScope = TestScope(UnconfinedTestDispatcher())
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "campus_eats.preferences_pb").toOkioPath() },
            ),
            scope = dataStoreScope,
        )
        return UserPreferencesRepository(dataStore) to dataStoreScope
    }
}
