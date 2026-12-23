package com.campuseats.storage

import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.campuseats.testutil.FakeClock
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
class ProfilePreferencesTest {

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
    fun profileAndHideAmountsDefaultEmptyAndPersist() = runTest {
        val repository = newRepository()

        assertThat(repository.observeLocalProfile().first()).isNull()
        assertThat(repository.observeHideAmounts().first()).isFalse()
        assertThat(repository.observePreferences().first().localProfile).isNull()
        assertThat(repository.observePreferences().first().hideAmounts).isFalse()

        repository.setLocalProfile(
            LocalProfile(nickname = "小饱", school = "广东工业大学", campus = "龙洞", greetingNote = "多吃蔬菜"),
        )
        repository.setHideAmounts(true)

        val stored = repository.observePreferences().first()
        assertThat(stored.localProfile?.nickname).isEqualTo("小饱")
        assertThat(stored.localProfile?.school).isEqualTo("广东工业大学")
        assertThat(stored.hideAmounts).isTrue()

        // 备份接缝往返
        assertThat(repository.readLocalProfile()?.nickname).isEqualTo("小饱")
        assertThat(repository.readHideAmounts()).isTrue()
    }

    @Test
    fun emptyProfileClearsPersistedDataWithoutResidualFields() = runTest {
        val repository = newRepository()
        repository.setLocalProfile(LocalProfile(nickname = "小饱", school = "工大"))
        repository.setHideAmounts(true)

        repository.setLocalProfile(null)
        repository.setHideAmounts(false)

        assertThat(repository.observeLocalProfile().first()).isNull()
        assertThat(repository.observeHideAmounts().first()).isFalse()
        assertThat(repository.readLocalProfile()).isNull()
    }

    @Test
    fun backupStoreKeepsProfileAndHideAmounts() = runTest {
        val store = com.campuseats.storage.backup.InMemoryPersonalPreferencesBackupStore()
        assertThat(store.readLocalProfile()).isNull()
        assertThat(store.readHideAmounts()).isFalse()

        store.writeLocalProfile(LocalProfile(nickname = "阿饱"))
        store.writeHideAmounts(true)

        assertThat(store.readLocalProfile()?.nickname).isEqualTo("阿饱")
        assertThat(store.readHideAmounts()).isTrue()
    }
}
