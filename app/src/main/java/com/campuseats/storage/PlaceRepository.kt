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
        val name = draft.name.trim()
        require(name.isNotEmpty()) { "场所名称不能为空" }
        val school = draft.school?.trim()?.takeIf { it.isNotEmpty() }
        val campus = draft.campus?.trim()?.takeIf { it.isNotEmpty() }
        val floor = draft.floor?.trim()?.takeIf { it.isNotEmpty() }
        val merchantId = draft.merchantId?.trim()?.takeIf { it.isNotEmpty() }

        val parentCanteenId: String?
        when (draft.kind) {
            PlaceKind.STALL -> {
                val canteenId = draft.parentCanteenId?.trim()?.takeIf { it.isNotEmpty() }
                requireNotNull(canteenId) { "档口需要选择所属食堂" }
                val canteen = requireNotNull(placeDao.getById(canteenId)) { "所属食堂不存在" }
                require(canteen.kind == PlaceKind.CANTEEN) { "档口只能隶属于食堂，不能挂到另一个档口" }
                parentCanteenId = canteenId
            }
            else -> parentCanteenId = null
        }

        if (merchantId != null) {
            requireNotNull(database.merchantDao().getMerchantWithRelations(merchantId)) { "挂靠商家不存在" }
        }

        val now = clock.nowEpochMillis()
        val existing = draft.id?.takeIf { it.isNotBlank() }?.let { placeDao.getById(it) }

        // 去重与校区守卫：同学校 + 同校区 + 同类型 + 同名视为重复，跨校区不合并。
        val normalizedName = name.lowercase()
        val conflict = placeDao.getAll().firstOrNull { row ->
            row.id != existing?.id &&
                row.kind == draft.kind &&
                campusKey(row.school, row.campus) == campusKey(school, campus) &&
                row.name.trim().lowercase() == normalizedName
        }
        require(conflict == null) { "该校区已存在同名${draft.kind.displayName}：$name" }

        val entity = PlaceEntity(
            id = existing?.id ?: draft.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            name = name,
            kind = draft.kind,
            school = school,
            campus = campus,
            floor = floor,
            parentCanteenId = parentCanteenId,
            merchantId = merchantId,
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
        val q = filter.query.trim()
        if (q.isNotEmpty() && !place.name.contains(q, ignoreCase = true)) return false
        return true
    }
}
