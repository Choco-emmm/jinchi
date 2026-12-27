package com.campuseats.storage

import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class FirstCapturedGroupBuyPreferencesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newRepository(): UserPreferencesRepository {
        val prefsDir = tempFolder.newFolder("prefs")
        val dataStoreScope = TestScope(UnconfinedTestDispatcher())
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "campus_eats.preferences_pb").toOkioPath() },
            ),
            scope = dataStoreScope,
        )
        return UserPreferencesRepository(dataStore, FakeClock())
    }

    @Test
    fun recordsOnlyFirstValidActivityAndNeverRepeatsAfterShown() = runTest {
        val repository = newRepository()

        assertThat(repository.observeFirstCapturedGroupBuy().first())
            .isEqualTo(FirstCapturedGroupBuyState(activityId = null, feedbackShown = false))

        assertThat(repository.recordFirstCapturedGroupBuyActivity("   ")).isFalse()
        assertThat(repository.observeFirstCapturedGroupBuy().first().activityId).isNull()

        assertThat(repository.recordFirstCapturedGroupBuyActivity("activity-1")).isTrue()
        assertThat(repository.observeFirstCapturedGroupBuy().first())
            .isEqualTo(FirstCapturedGroupBuyState(activityId = "activity-1", feedbackShown = false))

        assertThat(repository.recordFirstCapturedGroupBuyActivity("activity-2")).isFalse()
        assertThat(repository.observeFirstCapturedGroupBuy().first().activityId)
            .isEqualTo("activity-1")

        repository.markFirstCapturedGroupBuyFeedbackShown()
        assertThat(repository.observeFirstCapturedGroupBuy().first())
            .isEqualTo(FirstCapturedGroupBuyState(activityId = "activity-1", feedbackShown = true))

        assertThat(repository.recordFirstCapturedGroupBuyActivity("activity-3")).isFalse()
        assertThat(repository.observeFirstCapturedGroupBuy().first())
            .isEqualTo(FirstCapturedGroupBuyState(activityId = "activity-1", feedbackShown = true))
    }

    @Test
    fun clearUserDataResetsFirstCapturedFeedbackState() = runTest {
        val repository = newRepository()
        repository.recordFirstCapturedGroupBuyActivity("activity-1")
        repository.markFirstCapturedGroupBuyFeedbackShown()

        repository.clearUserData()

        assertThat(repository.observeFirstCapturedGroupBuy().first())
            .isEqualTo(FirstCapturedGroupBuyState(activityId = null, feedbackShown = false))
    }
}
