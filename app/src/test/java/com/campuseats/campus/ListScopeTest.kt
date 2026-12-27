package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import org.junit.Test

class ListScopeTest {
    private fun work(
        school: String = "", campus: String = "", kind: String? = null,
        targets: List<CampusScopeTarget>? = null, region: String? = null, min: Int? = null,
    ) = CatalogWork(
        id = "w", school = school, campus = campus, name = "n", author = "a", note = "",
        contentVersion = 1, updated = 1, schemaVersion = 2, senderAppVersion = AppVersion(code = 1, name = "1"),
        merchants = emptyList(), scopeKind = kind, scopeTargets = targets, region = region, minScopeVersion = min,
    )

    @Test fun stableCodes() {
        assertThat(SCOPE_KINDS).containsExactly("SINGLE_CAMPUS", "MULTI_CAMPUS", "REGION", "ANYWHERE").inOrder()
    }

    @Test fun legacyMissingSchoolIsNotAnywhere() {
        val legacy = work()
        assertThat(legacy.effectiveScopeKind()).isEqualTo(SCOPE_LEGACY_UNSCOPED)
        assertThat(legacy.matchesScope("某大学", "北区")).isFalse()
        assertThat(work(kind = SCOPE_ANYWHERE, min = 2).matchesScope("某大学", "北区")).isTrue()
        assertThat(work(school = "甲").effectiveScopeKind()).isEqualTo(SCOPE_SINGLE_CAMPUS)
    }

    @Test fun legacySingleCampusMatchesOriginalCampusOnly() {
        val w = work(school = "甲大学", campus = "北区")
        assertThat(w.matchesScope("甲大学", "北区")).isTrue()
        assertThat(w.matchesScope("甲大学", "南区")).isFalse()
    }

    @Test fun universityTownSeparatesCampusesOfSameSchool() {
        val region = work(kind = SCOPE_REGION, region = REGION_GZ_UNIVERSITY_TOWN, min = 2)
        assertThat(GuangzhouUniversityTown.schools).hasSize(10)
        assertThat(region.matchesScope("中山大学", UNIVERSITY_TOWN_CAMPUS)).isTrue()
        assertThat(region.matchesScope("中山大学", "南校园")).isFalse()
        assertThat(region.matchesScope("华南理工大学", "五山校区")).isFalse()
        assertThat(region.matchesScope(null, null, REGION_GZ_UNIVERSITY_TOWN)).isTrue()
    }

    @Test fun multiCampusMatchesOnlySelected() {
        val w = work(
            kind = SCOPE_MULTI_CAMPUS, min = 2,
            targets = listOf(CampusScopeTarget("中山大学", "南校园"), CampusScopeTarget("华南理工大学", "五山校区")),
        )
        assertThat(w.matchesScope("中山大学", "南校园")).isTrue()
        assertThat(w.matchesScope("中山大学", "东校园")).isFalse()
        assertThat(w.matchesScope("中山大学", UNIVERSITY_TOWN_CAMPUS)).isFalse()
    }

    @Test fun oldClientDetection() {
        assertThat(work(kind = SCOPE_ANYWHERE, min = 3).needsNewerClient()).isTrue()
        assertThat(work(kind = SCOPE_ANYWHERE, min = 2).needsNewerClient()).isFalse()
    }

    @Test fun oldDraftJsonDefaultsToSingleCampus() {
        val json = Json { ignoreUnknownKeys = true }
        val draft = json.decodeFromString<CampusListDraft>(
            """{"id":"i","name":"n","author":"a","note":"","merchants":{},"school":"甲","campus":"北"}""",
        )
        assertThat(draft.scopeKind).isEqualTo(SCOPE_SINGLE_CAMPUS)
        assertThat(draft.scopeTargets).isEmpty()
        assertThat(draft.scope().isValid()).isTrue()
        assertThat(draft.scope().minScopeVersion).isNull()
    }

    @Test fun schoollessScopesAreValid() {
        assertThat(ListScope(SCOPE_ANYWHERE).isValid()).isTrue()
        assertThat(ListScope(SCOPE_REGION, region = REGION_GZ_UNIVERSITY_TOWN).isValid()).isTrue()
        assertThat(ListScope(SCOPE_REGION).isValid()).isFalse()
        assertThat(ListScope(SCOPE_REGION).promisesCrossCampusDelivery).isFalse()
    }
}
