package com.campuseats.campus

internal fun browseChoices(works: List<CatalogWork>): List<SavedHomeLocation> {
    val choices = buildSet<SavedHomeLocation> {
        for (work in works) {
            when (work.effectiveScopeKind()) {
                SCOPE_SINGLE_CAMPUS -> {
                    val school = work.school.trim()
                    if (school.isNotEmpty()) {
                        val campus = work.campus.trim().takeIf { it.isNotEmpty() }
                        add(SavedHomeLocation.Campus(SelectedCampus(school, campus)))
                    }
                }

                SCOPE_MULTI_CAMPUS -> {
                    for (target in work.scopeTargets.orEmpty()) {
                        val school = target.school.trim()
                        val campus = target.campus.trim()
                        if (school.isNotEmpty() && campus.isNotEmpty()) {
                            add(SavedHomeLocation.Campus(SelectedCampus(school, campus)))
                        }
                    }
                }

                SCOPE_REGION -> {
                    val region = work.region?.trim().orEmpty()
                    if (region.isNotEmpty()) {
                        add(SavedHomeLocation.Region(region))
                    }
                }
            }
        }
    }
    return choices.toList()
}