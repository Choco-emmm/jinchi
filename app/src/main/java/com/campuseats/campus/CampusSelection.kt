package com.campuseats.campus

/**
 * 用户当前选定的学校与校区。校区为 null 表示该校未区分校区；
 * 读取侧不得在缺校区时猜测补全，不同校区的清单不混排。
 */
data class SelectedCampus(
    val school: String,
    val campus: String?,
) {
    /** 商家页 / 清单入口展示的校区标签；缺校区时只显示学校。 */
    val displayName: String
        get() = if (campus.isNullOrBlank()) school else "$school · $campus"
}

/**
 * 目录清单按学校 + 校区过滤：
 * - 学校为空不过滤；
 * - 校区为空表示该校不区分校区，展示同校全部清单；
 * - 校区为空的清单只在未选具体校区时出现，不与命名校区混在一起。
 */
fun CatalogWork.matchesCampus(school: String?, campus: String?): Boolean {
    if (school.isNullOrBlank()) return true
    return matchesScope(school, campus)
}

/** 发现与搜索共用。未设置地点时只展示明确声明不限地点的作品。 */
fun CatalogWork.matchesBrowseLocation(location: SavedHomeLocation): Boolean {
    if (effectiveScopeKind() == SCOPE_ANYWHERE) return true
    return when (location) {
        SavedHomeLocation.Unset, SavedHomeLocation.Anywhere -> false
        is SavedHomeLocation.Region -> matchesScope(null, null, location.region)
        is SavedHomeLocation.Campus -> {
            val (school, campus) = location.selection
            if (campus.isNullOrBlank()) {
                // 缺校区不能当作同校所有校区的通配符。
                effectiveScopeKind() == SCOPE_SINGLE_CAMPUS &&
                    this.school.trim() == school.trim() && this.campus.isBlank()
            } else {
                matchesScope(school, campus)
            }
        }
    }
}
