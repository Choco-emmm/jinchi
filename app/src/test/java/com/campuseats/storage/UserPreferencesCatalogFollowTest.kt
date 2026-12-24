package com.campuseats.storage

import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B13 清单追更偏好：自动检查 / 导入默认关注 / 应用内标记三者独立，默认开启；
 * 开关与上次成功核对时间持久化，独立于通知、推荐候选池等其他偏好。
 */
class UserPreferencesCatalogFollowTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var prefsScope: CoroutineScope
    private lateinit var preferences: UserPreferencesRepository

    @Before
    fun setUp() {
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = tempFolder.newFolder("catalog_follow_prefs")
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
            scope = prefsScope,
        )
        preferences = UserPreferencesRepository(dataStore)
    }

    @After
    fun tearDown() {
        prefsScope.cancel()
    }

    @Test
    fun freshDataStore_catalogFollowDefaultsAreIndependentAndEnabled() = runTest {
        val defaults = preferences.observePreferences().first()
        assertThat(defaults.catalogAutoCheckEnabled).isTrue()
        assertThat(defaults.catalogDefaultFollowOnImport).isTrue()
        assertThat(defaults.catalogInAppMarkersEnabled).isTrue()
        assertThat(defaults.lastCatalogCheckEpochMillis).isNull()
    }

    @Test
    fun togglesPersistIndependently() = runTest {
        preferences.setCatalogAutoCheckEnabled(false)
        preferences.setCatalogDefaultFollowOnImport(false)

        val off = preferences.observePreferences().first()
        assertThat(off.catalogAutoCheckEnabled).isFalse()
        assertThat(off.catalogDefaultFollowOnImport).isFalse()
        // 关闭前两者不影响第三个独立开关。
        assertThat(off.catalogInAppMarkersEnabled).isTrue()

        preferences.setCatalogInAppMarkersEnabled(false)
        val allOff = preferences.observePreferences().first()
        assertThat(allOff.catalogInAppMarkersEnabled).isFalse()

        preferences.setCatalogAutoCheckEnabled(true)
        preferences.setCatalogDefaultFollowOnImport(true)
        val restored = preferences.observePreferences().first()
        assertThat(restored.catalogAutoCheckEnabled).isTrue()
        assertThat(restored.catalogDefaultFollowOnImport).isTrue()
        assertThat(restored.catalogInAppMarkersEnabled).isFalse()
    }
}
