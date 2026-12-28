package com.campuseats.campus

import com.campuseats.storage.backup.ENTRY_KIND_PLACE
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.normalizeName

/**
 * B11 · 按店或美食看多人推荐（spec 90、94–100、139）。
 *
 * 目录清单按「已确认同一对象」聚合到商家 / 场所与菜品两个视角。聚合只使用公开投影，
 * 不携带联系方式；跨校区同名、同名分店不自动合并，身份优先取稳定标识（场所 ID）。
 */

/** 一条来自某份公开清单的推荐观点：保留作者、出处、理由与更新时间。 */
data class CatalogRecommendation(
    val author: String,
    val workId: String,
    val workName: String,
    val entryId: String,
    /** 商家 / 场所级推荐理由；仅推荐单品时为空。 */
    val storeReason: String,
    val dish: RecommendedDish?,
    /** 菜品级推荐理由。 */
    val dishReason: String,
    val updated: Long,
    val contentVersion: Int,
    val derived: Boolean,
    val school: String = "",
    val campus: String = "",
    val authorKey: String? = null,
)

/** 聚合后的单一菜品推荐组（挂在某个商家 / 场所之下）。 */
data class AggregatedDish(
    val key: String,
    val name: String,
    val parentName: String,
    val parentKey: String,
    val recommenders: List<CatalogRecommendation>,
    val authorCount: Int,
    val latestUpdated: Long,
)

/** 聚合后的商家 / 场所对象；只推荐单品的条目不计入商家推荐人数。 */
data class AggregatedPlace(
    val key: String,
    val entryKind: String,
    val name: String,
    val school: String,
    val campus: String,
    val placeId: String?,
    val recommenders: List<CatalogRecommendation>,
    val dishGroups: List<AggregatedDish>,
    val authorCount: Int,
    val latestUpdated: Long,
)

data class CatalogAggregation(
    val merchants: List<AggregatedPlace>,
    val dishes: List<AggregatedDish>,
)

private data class EntryRecord(val work: CatalogWork, val entry: CatalogEntry, val entryId: String)

/** 聚合入口：[works] 应由调用方先按学校 / 校区过滤；[query] 为空时返回全部聚合组。 */
fun aggregateCatalog(works: List<CatalogWork>, query: String = ""): CatalogAggregation {
    val groups = LinkedHashMap<String, MutableList<EntryRecord>>()
    works.forEach { work ->
        work.items.zip(work.merchants).forEach { (entry, merchant) ->
            val key = objectKey(work, entry, merchant.id)
            groups.getOrPut(key) { mutableListOf() }.add(EntryRecord(work, entry, merchant.id))
        }
    }
    val merchants = groups.map { (key, records) -> buildPlace(key, records) }
        .filter { it.recommenders.isNotEmpty() || it.dishGroups.isNotEmpty() }
        .filter { matchesPlaceQuery(it, query) }
        .sortedByDescending { it.latestUpdated }
    val dishes = merchants.flatMap { it.dishGroups }
        .filter { matchesDishQuery(it, query) }
        .sortedByDescending { it.latestUpdated }
    return CatalogAggregation(merchants, dishes)
}

/** 无可靠场所标识时只按作品内条目区分。商家即使同处一个场所，也需店名及具体档口一致。 */
private fun objectKey(work: CatalogWork, entry: CatalogEntry, id: String): String {
    val place = entry.placeId?.trim()?.takeIf { it.isNotEmpty() } ?: return "unique:${work.id}:$id"
    val scope = when (work.effectiveScopeKind()) {
        SCOPE_REGION -> work.region.orEmpty()
        SCOPE_MULTI_CAMPUS -> work.scopeTargets.orEmpty().map { "${it.school}/${it.campus}" }.sorted().toString()
        else -> "${normalizeName(work.school)}|${normalizeName(work.campus)}"
    }
    val identity = listOf(work.effectiveScopeKind(), scope, place, entry.parentCanteenId.orEmpty())
    val components = if (entry.entryKind == ENTRY_KIND_PLACE) identity else identity + listOf(
        entry.name, entry.canteen.orEmpty(), entry.floor.orEmpty(), entry.stall.orEmpty(), entry.supplyMode,
    ).map { normalizeName(it) }
    return components.joinToString("") { "${it.length}:$it" }
}

private fun hasStoreReason(entry: CatalogEntry) =
    !entry.ruleNote.isNullOrBlank() || !entry.publicIntro.isNullOrBlank()

/** 列入清单即视为推荐该店；仅挂单品、无店铺理由的条目不算整店推荐。 */
private fun recommendsStore(entry: CatalogEntry) =
    hasStoreReason(entry) || entry.recommendedDish == null

private fun hasOwnDishReco(entry: CatalogEntry) =
    entry.recommendedDish != null && !entry.recommendedDish!!.reason.isBlank()

/** 派生清单只复制、未增加本人推荐时，不形成独立推荐观点。 */
private fun isBareCopy(record: EntryRecord): Boolean {
    if (record.work.derivedFrom == null) return false
    return !hasStoreReason(record.entry) && !hasOwnDishReco(record.entry)
}

private fun buildPlace(key: String, records: List<EntryRecord>): AggregatedPlace {
    val originals = records.associate { it.work.id to it.entry }
    fun original(record: EntryRecord) = record.work.derivedFrom?.workId?.let { originals[it] }
    val eligible = records.filterNot(::isBareCopy)
    val first = records.first().entry
    val storeRecos = eligible.filter { record ->
        val prior = original(record)
        recommendsStore(record.entry) && (prior == null ||
            prior.ruleNote.orEmpty().trim() != record.entry.ruleNote.orEmpty().trim() ||
            prior.publicIntro.orEmpty().trim() != record.entry.publicIntro.orEmpty().trim())
    }.map { record ->
        record.toRecommendation(storeReason = record.entry.ruleNote?.trim().orIfBlank(record.entry.publicIntro?.trim()))
    }
    val dedupStore = dedupByAuthor(storeRecos)
    val dishGroups = eligible.filter {
        it.entry.recommendedDish != null && original(it)?.recommendedDish != it.entry.recommendedDish
    }
        .groupBy { normalizeName(it.entry.recommendedDish!!.name) }
        .map { (dishKey, byDish) ->
            val recos = dedupByAuthor(byDish.map { record ->
                record.toRecommendation(dishReason = record.entry.recommendedDish!!.reason.trim())
            })
            AggregatedDish(
                key = dishKey,
                name = byDish.first().entry.recommendedDish!!.name.trim(),
                parentName = first.name,
                parentKey = key,
                recommenders = recos,
                authorCount = recos.size,
                latestUpdated = recos.maxOf { it.updated },
            )
        }
        .sortedByDescending { it.latestUpdated }
    return AggregatedPlace(
        key = key,
        entryKind = first.entryKind,
        name = first.name,
        school = records.first().work.school,
        campus = records.first().work.campus,
        placeId = first.placeId,
        recommenders = dedupStore,
        dishGroups = dishGroups,
        authorCount = dedupStore.size,
        latestUpdated = records.maxOf { it.work.updated },
    )
}

private fun EntryRecord.toRecommendation(storeReason: String = "", dishReason: String = "") = CatalogRecommendation(
    author = work.author,
    workId = work.id,
    workName = work.name,
    entryId = entryId,
    storeReason = storeReason,
    dish = entry.recommendedDish,
    dishReason = dishReason,
    updated = work.updated,
    contentVersion = work.contentVersion,
    derived = work.derivedFrom != null,
    school = work.school,
    campus = work.campus,
    authorKey = work.authorKey,
)

/** 同一作者只保留最新一条观点；按更新时间倒序。 */
private fun dedupByAuthor(recos: List<CatalogRecommendation>): List<CatalogRecommendation> =
    recos.groupBy { it.authorKey ?: it.author }
        .map { (_, byAuthor) -> byAuthor.maxByOrNull { it.updated }!! }
        .sortedByDescending { it.updated }

private fun String?.orIfBlank(other: String?): String =
    if (this.isNullOrBlank()) other?.trim().orEmpty() else trim()

private fun matchesPlaceQuery(place: AggregatedPlace, query: String): Boolean {
    if (query.isBlank()) return true
    val q = normalizeName(query)
    return normalizeName(place.name).contains(q) ||
        place.recommenders.any {
            normalizeName(it.author).contains(q) || normalizeName(it.workName).contains(q)
        } ||
        place.dishGroups.any { normalizeName(it.name).contains(q) }
}

private fun matchesDishQuery(dish: AggregatedDish, query: String): Boolean {
    if (query.isBlank()) return true
    val q = normalizeName(query)
    return normalizeName(dish.name).contains(q) || normalizeName(dish.parentName).contains(q) ||
        dish.recommenders.any {
            normalizeName(it.author).contains(q) || normalizeName(it.workName).contains(q)
        }
}
