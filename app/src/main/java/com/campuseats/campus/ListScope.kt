package com.campuseats.campus

import kotlinx.serialization.Serializable

/** 食单适用范围的稳定持久化代码。不得用 `::class.simpleName`，也不得改名。 */
const val SCOPE_SINGLE_CAMPUS = "SINGLE_CAMPUS"
const val SCOPE_MULTI_CAMPUS = "MULTI_CAMPUS"
const val SCOPE_REGION = "REGION"
const val SCOPE_ANYWHERE = "ANYWHERE"

/** 旧版本缺 scopeKind 且 school 为空的历史数据；它不是 ANYWHERE。 */
const val SCOPE_LEGACY_UNSCOPED = "LEGACY_UNSCOPED"

/** 使用 MULTI_CAMPUS / REGION / ANYWHERE 的作品携带的最低范围版本；旧客户端据此提示升级。 */
const val SCOPE_VERSION = 2

const val REGION_GZ_UNIVERSITY_TOWN = "GZ_UNIVERSITY_TOWN"
const val UNIVERSITY_TOWN_CAMPUS = "大学城校区"

val SCOPE_KINDS = listOf(SCOPE_SINGLE_CAMPUS, SCOPE_MULTI_CAMPUS, SCOPE_REGION, SCOPE_ANYWHERE)

@Serializable
data class CampusScopeTarget(val school: String, val campus: String)

/** 作者在缺少校区/区域时提交给管理员审核的建议；未批准前不会扩大可搜索范围。 */
@Serializable
data class LocationSuggestion(
    val kind: String,
    val school: String = "",
    val campus: String = "",
    val name: String = "",
    val region: String = "",
    val note: String = "",
    val id: String = "",
    val status: String = "pending",
) {
    companion object {
        const val KIND_CAMPUS = "CAMPUS"
        const val KIND_REGION = "REGION"
    }
}

/** 一份食单的适用范围。 */
data class ListScope(
    val kind: String = SCOPE_SINGLE_CAMPUS,
    val school: String = "",
    val campus: String = "",
    val targets: List<CampusScopeTarget> = emptyList(),
    val region: String = "",
) {
    /** 区域只用于发现，不承诺跨校区送达。 */
    val promisesCrossCampusDelivery: Boolean get() = false

    /** 是否为无学校提交（REGION / ANYWHERE）。 */
    val isSchoolless: Boolean get() = kind == SCOPE_REGION || kind == SCOPE_ANYWHERE

    fun isValid(): Boolean = when (kind) {
        SCOPE_SINGLE_CAMPUS -> school.isNotBlank() && campus.isNotBlank()
        SCOPE_MULTI_CAMPUS -> targets.distinct().size in 2..20 && targets.none { it.school.isBlank() || it.campus.isBlank() }
        SCOPE_REGION -> region.isNotBlank()
        SCOPE_ANYWHERE -> true
        else -> false
    }

    /** 新范围需要新客户端；单校区与旧客户端兼容。 */
    val minScopeVersion: Int? get() = if (kind == SCOPE_SINGLE_CAMPUS) null else SCOPE_VERSION
}

/** 大学城十校：每校的大学城校区与其他校区分开匹配。 */
object GuangzhouUniversityTown {
    val schools = listOf(
        "中山大学", "华南理工大学", "华南师范大学", "广东工业大学", "广东外语外贸大学",
        "广州大学", "广州中医药大学", "广东药科大学", "广州美术学院", "星海音乐学院",
    )
    val members: Set<CampusScopeTarget> = schools.map { CampusScopeTarget(it, UNIVERSITY_TOWN_CAMPUS) }.toSet()
    val otherCampuses: Map<String, List<String>> = mapOf(
        "中山大学" to listOf("南校园", "东校园", "北校园", "珠海校区", "深圳校区"),
        "华南理工大学" to listOf("五山校区", "国际校区"),
        "华南师范大学" to listOf("石牌校区", "南海校区"),
    )
    fun contains(school: String, campus: String) = CampusScopeTarget(school.trim(), campus.trim()) in members
}

fun regionMembers(region: String): Set<CampusScopeTarget> =
    if (region == REGION_GZ_UNIVERSITY_TOWN) GuangzhouUniversityTown.members else emptySet()

/** 缺 scopeKind 时：school 非空按单校区，否则是历史无范围数据（不是 ANYWHERE）。 */
fun CatalogWork.effectiveScopeKind(): String =
    scopeKind ?: if (school.isNotBlank()) SCOPE_SINGLE_CAMPUS else SCOPE_LEGACY_UNSCOPED

/** 本客户端读不懂该作品的范围时为 true，应提示升级。 */
fun CatalogWork.needsNewerClient(): Boolean = (minScopeVersion ?: 1) > SCOPE_VERSION

/** 学校/校区/区域筛选；null 或空白表示不限制该维度。 */
fun CatalogWork.matchesScope(school: String?, campus: String?, region: String? = null): Boolean {
    val s = school?.trim().orEmpty()
    val c = campus?.trim().orEmpty()
    val r = region?.trim().orEmpty()
    return when (effectiveScopeKind()) {
        SCOPE_ANYWHERE -> true
        SCOPE_MULTI_CAMPUS -> {
            val pairs = scopeTargets.orEmpty()
            (s.isEmpty() && c.isEmpty() || pairs.any { (s.isEmpty() || it.school == s) && (c.isEmpty() || it.campus == c) }) &&
                (r.isEmpty() || pairs.any { it in regionMembers(r) })
        }
        SCOPE_REGION -> {
            val members = regionMembers(this.region.orEmpty())
            (r.isEmpty() || r == this.region) &&
                (s.isEmpty() && c.isEmpty() || members.any { (s.isEmpty() || it.school == s) && (c.isEmpty() || it.campus == c) })
        }
        SCOPE_SINGLE_CAMPUS, SCOPE_LEGACY_UNSCOPED -> {
            (s.isEmpty() || this.school.trim() == s) && (c.isEmpty() || this.campus == c) &&
                (r.isEmpty() || CampusScopeTarget(this.school.trim(), this.campus) in regionMembers(r))
        }
        else -> false
    }
}
