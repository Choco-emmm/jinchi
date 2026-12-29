package com.campuseats.campus

internal fun rankDiscovery(
    works: List<CatalogWork>,
    location: SavedHomeLocation,
    nowMillis: Long,
): List<CatalogWork> {
    val weekMillis = 7L * 24 * 60 * 60 * 1000

    fun scopeRank(work: CatalogWork): Int = when (work.effectiveScopeKind()) {
        SCOPE_SINGLE_CAMPUS -> 0
        SCOPE_MULTI_CAMPUS -> 1
        SCOPE_REGION -> 2
        SCOPE_ANYWHERE -> 3
        else -> 4
    }

    // 整数分：导入封顶50(×3)，商家封顶20(×2)，推荐封顶20(×2)；
    // 近7天更新+20；近7天更新且导入<10的新作再+40，避免冷启动被埋没。
    fun score(work: CatalogWork): Long {
        val updatedMillis = if (work.updated < 100_000_000_000L) work.updated * 1000L else work.updated
        val fresh = updatedMillis in (nowMillis - weekMillis)..nowMillis
        val imports = work.importCount.coerceIn(0, 50)
        val merchants = work.merchants.size.coerceIn(0, 20)
        val recommendations = work.recommendations.size.coerceIn(0, 20)
        return imports * 3L + merchants * 2L + recommendations * 2L +
            (if (fresh) 20L else 0L) +
            (if (fresh && work.importCount < 10) 40L else 0L)
    }

    return works
        .distinctBy { it.id }
        .filter { it.matchesBrowseLocation(location) }
        .sortedWith(
            compareBy<CatalogWork> { scopeRank(it) }
                .thenByDescending { score(it) }
                .thenByDescending { it.updated }
                .thenBy { it.id },
        )
}
