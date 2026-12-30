package com.campuseats.campus

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test

class BrowseLocationTest {
    private val town = SavedHomeLocation.Campus(SelectedCampus("中山大学", UNIVERSITY_TOWN_CAMPUS))
    private val south = SavedHomeLocation.Campus(SelectedCampus("中山大学", "南校园"))
    private val region = SavedHomeLocation.Region(REGION_GZ_UNIVERSITY_TOWN)
    private val legacy = CatalogWork(
        id = "legacy", school = "", campus = "", name = "清单", author = "", note = "",
        contentVersion = 1, updated = 1L, schemaVersion = 2, senderAppVersion = AppVersion(1, "1"),
        merchants = emptyList(),
    )
    private val works = listOf(
        legacy,
        legacy.copy(id = "any", scopeKind = SCOPE_ANYWHERE),
        legacy.copy(id = "south", school = "中山大学", campus = "南校园"),
        legacy.copy(id = "town", school = "中山大学", campus = UNIVERSITY_TOWN_CAMPUS),
        legacy.copy(id = "school", school = "中山大学"),
        legacy.copy(id = "other", school = "其他大学", campus = UNIVERSITY_TOWN_CAMPUS),
        legacy.copy(id = "region", scopeKind = SCOPE_REGION, region = REGION_GZ_UNIVERSITY_TOWN),
        legacy.copy(
            id = "multi", scopeKind = SCOPE_MULTI_CAMPUS,
            scopeTargets = listOf(
                CampusScopeTarget("中山大学", "南校园"),
                CampusScopeTarget("广州大学", UNIVERSITY_TOWN_CAMPUS),
            ),
        ),
    )

    private fun TemporaryBrowseLocation.ids() = works.filter { matches(it) }.map { it.id }

    @Test fun choicesIncludeAllTargetsWithoutDuplicates() {
        assertThat(browseChoices(emptyList())).isEmpty()
        assertThat(browseChoices(works + works)).containsExactly(
            south, town, SavedHomeLocation.Campus(SelectedCampus("中山大学", null)),
            SavedHomeLocation.Campus(SelectedCampus("其他大学", UNIVERSITY_TOWN_CAMPUS)),
            region, SavedHomeLocation.Campus(SelectedCampus("广州大学", UNIVERSITY_TOWN_CAMPUS)),
        ).inOrder()
    }

    @Test fun unsetAndAnywhereExcludeLegacyAndAllLocalWorks() {
        assertThat(TemporaryBrowseLocation(SavedHomeLocation.Unset).ids()).containsExactly("any")
        assertThat(TemporaryBrowseLocation(SavedHomeLocation.Anywhere).ids()).containsExactly("any")
    }

    @Test fun campusRequiresAnExactPairEvenForMultiCampusWorks() {
        assertThat(TemporaryBrowseLocation(town).ids()).containsExactly("any", "town", "region")
        assertThat(TemporaryBrowseLocation(south).ids()).containsExactly("any", "south", "multi")
        val school = SavedHomeLocation.Campus(SelectedCampus("中山大学", null))
        assertThat(TemporaryBrowseLocation(school).ids()).containsExactly("any", "school")
    }

    @Test fun regionIncludesOnlyMemberCampusesAndIntersectingTargets() {
        assertThat(TemporaryBrowseLocation(region).ids()).containsExactly("any", "town", "region", "multi")
    }

    private class MemoryStore(initial: Preferences = mutablePreferencesOf()) : DataStore<Preferences> {
        override val data = MutableStateFlow(initial)
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            return transform(data.value).also { data.value = it }
        }
    }

    @Test fun firstVisitInheritsOnboardingThenEachSelectionPersists() = runBlocking {
        val prefs = MemoryStore(
            mutablePreferencesOf(
                stringPreferencesKey("preferred_school") to "中山大学",
                stringPreferencesKey("preferred_campus") to "南校园",
                stringPreferencesKey("unrelated") to "keep",
            ),
        )
        val store = BrowseLocationStore(prefs)
        assertThat(store.open().location).isEqualTo(south)
        store.updateHomeLocation(town)
        val reopened = BrowseLocationStore(prefs).open()
        assertThat(reopened.location).isEqualTo(town)
        assertThat(reopened.ids()).containsExactly("any", "town", "region")
        store.updateHomeLocation(region)
        assertThat(BrowseLocationStore(prefs).open().location).isEqualTo(region)
        assertThat(prefs.data.value[stringPreferencesKey("unrelated")]).isEqualTo("keep")
    }

    @Test fun explicitUpdatesRoundTripStableCodesAndClearStaleFields() = runBlocking {
        val prefs = MemoryStore()
        val store = BrowseLocationStore(prefs)
        assertThat(store.open().ids()).containsExactly("any")
        for ((home, code) in listOf(
            town to "CAMPUS", region to "REGION",
            SavedHomeLocation.Anywhere to "ANYWHERE", SavedHomeLocation.Unset to "UNSET",
        )) {
            store.updateHomeLocation(home)
            assertThat(prefs.data.value[stringPreferencesKey("home_location_kind")]).isEqualTo(code)
            val reopened = BrowseLocationStore(prefs).open()
            assertThat(reopened.location).isEqualTo(home)
            if (home == SavedHomeLocation.Anywhere) assertThat(reopened.ids()).containsExactly("any")
        }
        assertThat(prefs.data.value.asMap()).hasSize(1)
    }
}
