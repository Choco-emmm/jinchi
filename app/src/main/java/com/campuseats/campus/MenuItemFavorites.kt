package com.campuseats.campus

import com.campuseats.storage.backup.ListRecommendation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** 读者在食单里单独收藏的单品/场所；只记公开快照，不写商家印象、不关注商家（#565）。 */
@Serializable
data class FavoriteMenuItem(
    val workId: String,
    val workName: String,
    val recommendationId: String,
    val kind: String,
    val name: String,
    val merchantName: String = "",
    val placeName: String = "",
    val priceText: String = "",
    val reason: String = "",
    val coverIllustration: String? = null,
    val school: String = "",
    val campus: String = "",
    val author: String = "",
    val savedAtEpochMillis: Long = 0,
    /** 本地商家收藏的供给形态编码；非本地商家为空。 */
    val supplyMode: String = "",
    /** 本地商家/单品收藏时自动带出的公开团购摘要。 */
    val groupBuyInfo: String = "",
) {
    val key: String get() = "$workId|$recommendationId"
}

/** 食单内临时翻牌的候选。翻牌只在当前页面内生效，不改个人日常翻牌范围（#565）。 */
data class FlipCandidate(
    val title: String,
    val subtitle: String,
    val reason: String,
    val kind: String,
    val recommendationId: String?,
    val sourceEntryIds: List<String>,
)

class MenuItemFavoriteStore(private val directory: File) {
    internal val updates = kotlinx.coroutines.flow.MutableStateFlow(0L)
    internal val notice = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun fileFor(workId: String, recommendationId: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$workId|$recommendationId".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(directory, "$digest.json")
    }

    suspend fun list(): List<FavoriteMenuItem> = withContext(Dispatchers.IO) {
        directory.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { file ->
            runCatching { json.decodeFromString<FavoriteMenuItem>(file.readText()) }.getOrNull()
        }.sortedByDescending { it.savedAtEpochMillis }
    }

    suspend fun isFavorite(workId: String, recommendationId: String): Boolean =
        withContext(Dispatchers.IO) { fileFor(workId, recommendationId).exists() }

    suspend fun add(item: FavoriteMenuItem): FavoriteMenuItem = withContext(Dispatchers.IO) {
        directory.mkdirs()
        val target = fileFor(item.workId, item.recommendationId)
        val temp = File.createTempFile("menu-favorite", ".tmp", directory)
        try {
            temp.writeText(json.encodeToString(item))
            Files.move(
                temp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            temp.delete()
        }
        updates.value++
        item
    }

    suspend fun remove(workId: String, recommendationId: String): Boolean =
        withContext(Dispatchers.IO) {
            val file = fileFor(workId, recommendationId)
            (!file.exists() || file.delete()).also { if (it) updates.value++ }
        }

    suspend fun toggle(item: FavoriteMenuItem): Boolean = withContext(Dispatchers.IO) {
        if (isFavorite(item.workId, item.recommendationId)) {
            check(remove(item.workId, item.recommendationId))
            false
        } else {
            add(item)
            true
        }
    }
}

fun favoriteMenuItemFrom(
    work: CatalogWork,
    recommendation: ListRecommendation,
    now: Long,
): FavoriteMenuItem = FavoriteMenuItem(
    workId = work.id, workName = work.name, recommendationId = recommendation.id,
    kind = recommendation.kind, name = recommendation.name,
    merchantName = recommendation.merchantName, placeName = recommendation.placeName,
    priceText = recommendation.priceText, reason = recommendation.reason,
    coverIllustration = recommendation.coverIllustration,
    school = work.school, campus = work.campus, author = work.author,
    savedAtEpochMillis = now,
    supplyMode = recommendation.supplyMode.orEmpty(),
    groupBuyInfo = recommendation.groupBuyInfo,
)

/**
 * 订阅来源只解析到清单公开条目：单品推荐挂来源商家/档口，场所推荐挂对应场所条目。
 * 导入时仍由用户确认，不因为收藏自动整单导入，也不触碰商家印象/关注范围。
 */
fun sourceEntryIdsFor(work: CatalogWork, recommendation: ListRecommendation): List<String> {
    val targetName = when (recommendation.kind) {
        ListRecommendation.KIND_PLACE ->
            recommendation.placeName.ifBlank { recommendation.merchantName }
        else -> recommendation.merchantName
    }
    val place = recommendation.kind == ListRecommendation.KIND_PLACE
    val candidates = work.items.filter {
        (it.entryKind == com.campuseats.storage.backup.ENTRY_KIND_PLACE) == place
    }
    if (place && !recommendation.sourcePlaceId.isNullOrBlank()) {
        val exact = candidates.filter { it.placeId == recommendation.sourcePlaceId }
        if (exact.isNotEmpty()) return listOfNotNull(exact.singleOrNull()?.id)
    }
    if (targetName.isBlank()) return emptyList()
    val detailed = candidates.filter {
        it.name.trim() == targetName.trim() &&
            (place || recommendation.placeName.isBlank() || it.stall == recommendation.placeName ||
                it.canteen == recommendation.placeName || (it.stall == null && it.canteen == null))
    }.map { it.id }
    val legacy = work.merchants.filter { merchant ->
        merchant.name.trim() == targetName.trim() && work.items.none { it.id == merchant.id }
    }.map { it.id }
    return listOfNotNull((detailed + legacy).distinct().singleOrNull())
}

/** 把食单整理成临时翻牌队列：优先食单推荐的具体单品/场所，旧食单则退回商家条目。 */
fun flipCandidates(work: CatalogWork): List<FlipCandidate> {
    val recommendations = work.recommendations.mapNotNull { it.normalized() }.map { rec ->
        FlipCandidate(
            title = rec.name,
            subtitle = listOf(
                if (rec.kind == ListRecommendation.KIND_ITEM) "单品" else "场所",
                rec.merchantName, rec.placeName, rec.priceText,
            ).filter { it.isNotBlank() }.joinToString(" · "),
            reason = rec.reason,
            kind = rec.kind,
            recommendationId = rec.id,
            sourceEntryIds = sourceEntryIdsFor(work, rec),
        )
    }
    if (recommendations.isNotEmpty()) return recommendations
    val itemsByEntry = work.items.associateBy { it.id }
    return work.merchants.map { merchant ->
        val detail = itemsByEntry[merchant.id]
        FlipCandidate(
            title = merchant.name,
            subtitle = listOfNotNull(detail?.stall, detail?.floor, detail?.canteen)
                .filter { it.isNotBlank() }.joinToString(" · "),
            reason = detail?.publicIntro.orEmpty(),
            kind = ListRecommendation.KIND_PLACE,
            recommendationId = null,
            sourceEntryIds = listOf(merchant.id),
        )
    }
}