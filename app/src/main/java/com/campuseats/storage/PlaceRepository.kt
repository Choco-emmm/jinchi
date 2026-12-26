package com.campuseats.storage

import com.campuseats.core.Clock
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.PlaceEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * 场所仓库（ADR-0029 / #559）。食堂与档口是独立场所，归属只走稳定标识，不靠名称文本匹配。
 *
 * 守卫口径沿用既有商家语义：
 * - 档口必须挂到一个已存在的食堂场所，且档口不能再下辖档口；
 * - 同名同校同校区的场所不重复建档；跨校区同名场所互不串店；
 * - 档口挂靠商家为可选项，档口存在不要求先建商家。
 */
class PlaceRepository(
    private val database: CampusEatsDatabase,
    private val clock: Clock,
) {
    private val placeDao = database.placeDao()

    fun observePlaces(filter: PlaceFilter = PlaceFilter()): Flow<List<Place>> =
        placeDao.observeAll().map { rows ->
            rows.map { it.toDomain() }.filter { matchesFilter(it, filter) }
        }

    fun observeCanteens(): Flow<List<Place>> =
        placeDao.observeByKind(PlaceKind.CANTEEN).map { rows -> rows.map { it.toDomain() } }

    fun observeStalls(canteenId: String): Flow<List<Place>> =
        placeDao.observeStallsForCanteen(canteenId).map { rows -> rows.map { it.toDomain() } }

    suspend fun getPlace(placeId: String): Place? = placeDao.getById(placeId)?.toDomain()

    suspend fun allPlaces(): List<Place> = placeDao.getAll().map { it.toDomain() }

    suspend fun upsert(draft: PlaceDraft): Place {
        val rawName = draft.name.trim()
        val stallNumber = draft.stallNumber?.trim()?.takeIf { it.isNotEmpty() }
        // 档口名称与档口号至少一项；只填档口号时由系统生成展示名，之后补名称保持同一身份。
        val name = when {
            rawName.isNotEmpty() -> rawName
            draft.kind == PlaceKind.STALL && stallNumber != null -> stallDisplayName(stallNumber)
            else -> rawName
        }
        require(name.isNotEmpty()) { "场所名称不能为空" }
        val floor = draft.floor?.trim()?.takeIf { it.isNotEmpty() }
        val locationNote = draft.locationNote?.trim()?.takeIf { it.isNotEmpty() }
        val aliases = draft.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val merchantId = draft.merchantId?.trim()?.takeIf { it.isNotEmpty() }

        val parentCanteenId: String?
        val school: String?
        val campus: String?
        when (draft.kind) {
            PlaceKind.STALL -> {
                val canteenId = draft.parentCanteenId?.trim()?.takeIf { it.isNotEmpty() }
                requireNotNull(canteenId) { "档口需要选择所属食堂" }
                val canteen = requireNotNull(placeDao.getById(canteenId)) { "所属食堂不存在" }
                require(canteen.kind == PlaceKind.CANTEEN) { "档口只能隶属于食堂，不能挂到另一个档口" }
                parentCanteenId = canteenId
                // 档口直接沿用所属食堂的学校与校区，避免重复填写或与所属食堂冲突。
                school = canteen.school?.trim()?.takeIf { it.isNotEmpty() }
                campus = canteen.campus?.trim()?.takeIf { it.isNotEmpty() }
            }
            else -> {
                parentCanteenId = null
                school = draft.school?.trim()?.takeIf { it.isNotEmpty() }
                campus = draft.campus?.trim()?.takeIf { it.isNotEmpty() }
            }
        }

        if (merchantId != null) {
            requireNotNull(database.merchantDao().getMerchantWithRelations(merchantId)) { "挂靠商家不存在" }
        }

        val now = clock.nowEpochMillis()
        val existing = draft.id?.takeIf { it.isNotBlank() }?.let { placeDao.getById(it) }

        // 去重与校区守卫：档口按所属食堂限定，跨食堂同名档口可独立存在；其余场所按学校 + 校区 + 类型 + 同名判定。
        val normalizedName = name.lowercase()
        val conflict = placeDao.getAll().firstOrNull { row ->
            row.id != existing?.id &&
                row.kind == draft.kind &&
                (if (draft.kind == PlaceKind.STALL) {
                    row.parentCanteenId == parentCanteenId
                } else {
                    campusKey(row.school, row.campus) == campusKey(school, campus)
                }) &&
                row.name.trim().lowercase() == normalizedName
        }
        require(conflict == null) {
            if (school != null || campus != null) {
                "该校区已存在同名${draft.kind.displayName}：$name"
            } else {
                "已存在同名${draft.kind.displayName}：$name"
            }
        }

        val entity = PlaceEntity(
            id = existing?.id ?: draft.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            name = name,
            kind = draft.kind,
            school = school,
            campus = campus,
            floor = floor,
            parentCanteenId = parentCanteenId,
            merchantId = merchantId,
            stallNumber = stallNumber,
            locationNote = locationNote,
            aliases = aliases,
            createdAtEpochMillis = existing?.createdAtEpochMillis ?: now,
            updatedAtEpochMillis = now,
        )

        if (existing != null) {
            placeDao.update(entity)
        } else {
            placeDao.insert(entity)
        }
        return requireNotNull(placeDao.getById(entity.id)).toDomain()
    }

    suspend fun delete(placeId: String) {
        placeDao.delete(placeId)
    }

    private fun matchesFilter(place: Place, filter: PlaceFilter): Boolean {
        if (filter.parentCanteenId != null) {
            if (place.parentCanteenId != filter.parentCanteenId) return false
        } else if (filter.kind != null) {
            if (place.kind != filter.kind) return false
        }
        filter.stallNumber?.trim()?.takeIf { it.isNotEmpty() }?.let { number ->
            val haystack = listOfNotNull(place.stallNumber, place.name)
            if (haystack.none { it.contains(number, ignoreCase = true) }) return false
        }
        val q = filter.query.trim()
        if (q.isNotEmpty() && !place.name.contains(q, ignoreCase = true)) return false
        return true
    }
}

/** 只填档口号时的默认展示名：纯数字为「12 号档口」，含字母为「A12 档口」。 */
internal fun stallDisplayName(stallNumber: String): String =
    if (stallNumber.all { it.isDigit() }) "$stallNumber 号档口" else "$stallNumber 档口"
