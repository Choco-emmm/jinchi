package com.campuseats.campus

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private const val HOME_CAMPUS = "CAMPUS"
private const val HOME_REGION = "REGION"
private const val HOME_ANYWHERE = "ANYWHERE"

/** 广场默认地点描述发现范围，不代表用户身份。 */
sealed class SavedHomeLocation(val code: String) {
    object Unset : SavedHomeLocation("UNSET")
    object Anywhere : SavedHomeLocation(HOME_ANYWHERE)
    data class Campus(val selection: SelectedCampus) : SavedHomeLocation(HOME_CAMPUS) {
        init {
            require(selection.school.isNotBlank())
        }
    }
    data class Region(val region: String) : SavedHomeLocation(HOME_REGION) {
        init {
            require(region.isNotBlank())
        }
    }
}

/** 兼容原有调用的地点快照，浏览和搜索共用同一筛选条件。 */
data class TemporaryBrowseLocation(val location: SavedHomeLocation) {
    fun matches(work: CatalogWork): Boolean = work.matchesBrowseLocation(location)
}

// 与 UserPreferencesRepository 共用原有选校字段，兼容尚无地点代码的偏好。
private val schoolKey = stringPreferencesKey("preferred_school")
private val campusKey = stringPreferencesKey("preferred_campus")
private val kindKey = stringPreferencesKey("home_location_kind")
private val regionKey = stringPreferencesKey("home_location_region")

private fun Preferences.savedHomeLocation(): SavedHomeLocation {
    val school = this[schoolKey]?.trim().orEmpty()
    val campus = this[campusKey]?.trim()?.takeIf { it.isNotEmpty() }
    val region = this[regionKey]?.trim().orEmpty()
    val code = this[kindKey]
    return when {
        (code == null || code == HOME_CAMPUS) && school.isNotEmpty() ->
            SavedHomeLocation.Campus(SelectedCampus(school, campus))
        code == HOME_REGION && region.isNotEmpty() -> SavedHomeLocation.Region(region)
        code == HOME_ANYWHERE -> SavedHomeLocation.Anywhere
        else -> SavedHomeLocation.Unset
    }
}

private fun MutablePreferences.writeHomeLocation(home: SavedHomeLocation) {
    this[kindKey] = home.code
    remove(schoolKey)
    remove(campusKey)
    remove(regionKey)
    when (home) {
        is SavedHomeLocation.Campus -> {
            this[schoolKey] = home.selection.school.trim()
            home.selection.campus?.trim()?.takeIf { it.isNotEmpty() }?.let { this[campusKey] = it }
        }
        is SavedHomeLocation.Region -> this[regionKey] = home.region.trim()
        SavedHomeLocation.Unset, SavedHomeLocation.Anywhere -> Unit
    }
}

/** 注入现有用户偏好 DataStore。广场与新建草稿共用同一默认地点。 */
class BrowseLocationStore(private val preferences: DataStore<Preferences>) {
    val location = preferences.data.map { it.savedHomeLocation() }.distinctUntilChanged()

    suspend fun open(): TemporaryBrowseLocation =
        TemporaryBrowseLocation(location.first())

    suspend fun updateHomeLocation(home: SavedHomeLocation) {
        preferences.edit { it.writeHomeLocation(home) }
    }
}
