package com.campuseats.campus

import com.campuseats.core.Clock
import com.campuseats.storage.UserPreferencesRepository
import kotlinx.coroutines.flow.first

/**
 * 清单更新提醒条目（spec 101–105、109、140）。
 *
 * 条目级 / 单品级范围各自记录；同一对象被多份关注范围重叠覆盖时，
 * [dedupeKey] 去重后只提醒一次。仅导入与已取消关注的来源不进入普通更新提醒。
 * [ended] 为 true 表示该条目/单品已被作者移除、追更结束，仅提醒一次。
 */
data class CatalogFollowNotice(
    val workId: String,
    val workName: String,
    val author: String,
    val adoptedVersion: Int,
    val latestVersion: Int,
    val scopeKind: FollowScopeKind,
    val entryId: String? = null,
    val dishName: String? = null,
    val ended: Boolean = false,
) {
    val dedupeKey: String get() = "$workId|$entryId|$dishName"
}

/** 核对结果三态：复用短期缓存、成功核对、失败（保留上次本地提醒，不标已是最新）。 */
sealed interface CatalogCheckOutcome {
    /** 自动检查已停用（手动强制检查仍可继续）。 */
    data class Skipped(val reason: String) : CatalogCheckOutcome

    /** 距上次成功核对不足短期复用窗口，直接沿用本地结果。 */
    data class Reused(val notices: List<CatalogFollowNotice>) : CatalogCheckOutcome

    /** 本次联网核对成功；[notices] 为去重后的更新提醒。 */
    data class Checked(val notices: List<CatalogFollowNotice>, val checkedAt: Long) : CatalogCheckOutcome

    /** 核对失败；保留上次本地提醒，时间戳未回写，不能解读为「已是最新」。 */
    data class Failed(val notices: List<CatalogFollowNotice>, val reason: String) : CatalogCheckOutcome
}

/**
 * B13 · 分范围追更核对（spec 101、102、103、105、109、140）。
 *
 * 冷启动 / 长时间离开后先以本机已有关注与基线展示，再由本服务异步联网核对；
 * 成功结果在 [CHECK_TTL_MILLIS] 内复用，手动刷新可强制跳过缓存。核对失败保留上次
 * 本地提醒且不回写成功时间戳，避免被界面误判为已是最新。仅导入、已取消关注的来源
 * 不产生普通更新提示；停用联系方式核对走独立链路，不在此处处理。
 */
class CatalogFollowCheckService(
    private val followStore: CampusFollowStore,
    private val catalogService: CampusListService,
    private val preferencesRepository: UserPreferencesRepository,
    private val clock: Clock,
) {
    private var cachedNotices: List<CatalogFollowNotice>? = null

    suspend fun check(force: Boolean = false): CatalogCheckOutcome {
        val prefs = preferencesRepository.observePreferences().first()
        val now = clock.nowEpochMillis()

        if (!prefs.catalogAutoCheckEnabled && !force) {
            return CatalogCheckOutcome.Skipped("自动检查已停用")
        }

        val lastSuccess = prefs.lastCatalogCheckEpochMillis
        val fresh = lastSuccess != null && now - lastSuccess < CHECK_TTL_MILLIS
        if (!force && fresh) {
            return CatalogCheckOutcome.Reused(cachedNotices.orEmpty())
        }

        val works = try {
            catalogService.catalog()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // 失败保留上次本地提醒；不回写成功时间戳，调用方不得据此显示「已是最新」。
            return CatalogCheckOutcome.Failed(cachedNotices.orEmpty(), e.message ?: "网络检查失败")
        }

        val notices = try {
            buildNotices(followStore.list(), works)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return CatalogCheckOutcome.Failed(cachedNotices.orEmpty(), e.message ?: "核对食单失败")
        }
        cachedNotices = notices
        preferencesRepository.recordCatalogCheck(now)
        return CatalogCheckOutcome.Checked(notices, now)
    }

    // 旧记录缺少完整快照时仍保留版本提示。只读取公开差异，不交付联系方式。
    private suspend fun changedShopIds(followed: FollowedList, work: CatalogWork): Set<String>? {
        val baseline = followed.baseline
        if (baseline.entryIds.size != baseline.content.merchants.size || work.needsNewerClient()) return null
        val scope = followed.scope
        val ids = work.merchants.map { it.id }.filter {
            scope.kind == FollowScopeKind.WHOLE_WORK || it in scope.entryIds
        }
        if (ids.isEmpty()) return baseline.entryIds.toSet()
        val latest = catalogService.select(work, ids)
        val diff = buildCatalogUpdatePreview(work, followed.scoped(baseline), latest)
        return buildSet {
            addAll(diff.added.map { it.first })
            addAll(diff.removed.map { it.entryId })
            addAll(diff.updated.map { it.entryId })
        }
    }

    private suspend fun buildNotices(
        follows: List<FollowedList>,
        works: List<CatalogWork>,
    ): List<CatalogFollowNotice> {
        val byWork = works.associateBy { it.id }
        val deduped = LinkedHashMap<String, CatalogFollowNotice>()
        follows.filter { it.followsUpdates }.forEach { followed ->
            val work = byWork[followed.workId] ?: return@forEach
            if (!followed.hasUpdate(work.contentVersion)) return@forEach
            val latestEntryIds = work.merchants.map { it.id }.toSet()
            val latestDishes = work.items.mapNotNull { entry ->
                entry.recommendedDish?.let { entry.id to it.name }
            }
            val scope = followed.scope
            val changed = changedShopIds(followed, work)

            when (scope.kind) {
                FollowScopeKind.WHOLE_WORK -> {
                    if (changed != null && changed.isEmpty()) return@forEach
                    val notice = CatalogFollowNotice(
                        work.id, work.name, work.author,
                        followed.adoptedVersion, work.contentVersion, scope.kind,
                    )
                    deduped.putIfAbsent(notice.dedupeKey, notice)
                }
                FollowScopeKind.SELECTED_ENTRIES -> scope.entryIds.forEach { entryId ->
                    if (entryId in followed.endedEntries) return@forEach
                    if (entryId !in latestEntryIds) {
                        // 作者已移除：结束该条目追更，只提醒一次；本机资料与绑定保留。
                        followStore.markEnded(work.id, listOf(entryId))
                        val notice = CatalogFollowNotice(
                            work.id, work.name, work.author, followed.adoptedVersion,
                            work.contentVersion, scope.kind, entryId = entryId, ended = true,
                        )
                        deduped.putIfAbsent(notice.dedupeKey, notice)
                    } else if (changed == null || entryId in changed) {
                        val notice = CatalogFollowNotice(
                            work.id, work.name, work.author,
                            followed.adoptedVersion, work.contentVersion, scope.kind, entryId = entryId,
                        )
                        deduped.putIfAbsent(notice.dedupeKey, notice)
                    }
                }
                FollowScopeKind.SELECTED_DISHES -> Unit
            }
            if (scope.kind != FollowScopeKind.WHOLE_WORK) {
                scope.dishes.filterNot { scope.kind == FollowScopeKind.SELECTED_ENTRIES && it.entryId in scope.entryIds }.forEach { dish ->
                    if (followed.hasEndedDish(dish)) return@forEach
                    val stillThere = latestDishes.any { it.first == dish.entryId && it.second == dish.dishName }
                    val previousIndex = followed.baseline.entryIds.indexOf(dish.entryId)
                    val prior = followed.baseline.content.merchants.getOrNull(previousIndex)?.recommendedDish
                        ?: scope.dishBaselines[dish.entryId]
                    val current = work.items.firstOrNull { it.id == dish.entryId }?.recommendedDish
                    if (stillThere && prior != null && prior == current) return@forEach
                    if (!stillThere) {
                        followStore.markEnded(work.id, emptyList(), listOf(dish))
                        val notice = CatalogFollowNotice(
                            work.id, work.name, work.author, followed.adoptedVersion,
                            work.contentVersion, FollowScopeKind.SELECTED_DISHES, entryId = dish.entryId,
                            dishName = dish.dishName, ended = true,
                        )
                        deduped.putIfAbsent(notice.dedupeKey, notice)
                    } else {
                        val notice = CatalogFollowNotice(
                            work.id, work.name, work.author,
                            followed.adoptedVersion, work.contentVersion, FollowScopeKind.SELECTED_DISHES,
                            entryId = dish.entryId, dishName = dish.dishName,
                        )
                        deduped.putIfAbsent(notice.dedupeKey, notice)
                    }
                }
            }
        }
        return deduped.values.toList()
    }

    companion object {
        /** 短期复用窗口（建议 30 分钟，spec 101）。 */
        const val CHECK_TTL_MILLIS: Long = 30 * 60 * 1000L
    }
}
