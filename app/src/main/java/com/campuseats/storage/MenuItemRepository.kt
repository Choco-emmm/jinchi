package com.campuseats.storage

import androidx.room.withTransaction
import com.campuseats.core.Clock
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.MenuItemEntity
import com.campuseats.storage.db.MenuItemPriceHistoryEntity
import com.campuseats.storage.db.MenuItemVariantEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * 单品档案仓库（ADR-0031）。
 *
 * 身份与归属：单品永远限定在所属商家内查询；跨商家同名互不影响。
 * 参考价历史只增不改、同值不重复追加；只记参考价，不写实际支付。
 * 相似提示只在新增时给出，可选用已有或仍然新建；仓库不自动合并两个已有单品及其关联。
 */
class MenuItemRepository(
    private val database: CampusEatsDatabase,
    private val clock: Clock,
) {
    private val itemDao = database.menuItemDao()
    private val variantDao = database.menuItemVariantDao()
    private val historyDao = database.menuItemPriceHistoryDao()

    fun observeMenu(merchantId: String): Flow<List<MenuItemEntry>> =
        itemDao.observeByMerchant(merchantId).combine(variantObserver()) { items, variants ->
            items.map { entity ->
                entity.toDomain().toEntry(
                    variants.filter { it.itemId == entity.id }.map { it.toDomain() },
                )
            }
        }

    /** 全部商家的菜单单品（只读汇总，用于食堂 / 档口菜品聚合；身份仍按 merchantId 区分）。 */
    fun observeAllMenuItems(): Flow<List<MenuItem>> =
        itemDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    suspend fun allMenuItems(): List<MenuItem> = itemDao.getAll().map { it.toDomain() }

    fun observeMealVariants(): Flow<List<MenuItemVariant>> =
        variantObserver().map { rows -> rows.map { it.toDomain() } }

    private fun variantObserver(): Flow<List<MenuItemVariantEntity>> =
        variantDao.observeAll()

    suspend fun getItem(itemId: String): MenuItemEntry? {
        val entity = itemDao.getById(itemId) ?: return null
        return entity.toDomain().toEntry(variantDao.getForItem(itemId).map { it.toDomain() })
    }

    suspend fun menuForMerchant(merchantId: String): List<MenuItemEntry> =
        itemDao.getByMerchant(merchantId).map { entity ->
            entity.toDomain().toEntry(variantDao.getForItem(entity.id).map { it.toDomain() })
        }

    suspend fun historyForItem(itemId: String): List<MenuItemPriceHistory> =
        historyDao.historyForItem(itemId).map {
            MenuItemPriceHistory(
                id = it.id,
                itemId = it.itemId,
                variantId = it.variantId,
                priceCents = it.priceCents,
                recordedAtEpochMillis = it.recordedAtEpochMillis,
            )
        }

    /** 新建或更新单品；规格按草稿整体对账；参考价 / 规格价变化时追加历史，同值不重复记。 */
    suspend fun upsert(draft: MenuItemDraft): MenuItemEntry {
        val merchantId = draft.merchantId.trim()
        require(merchantId.isNotEmpty()) { "单品需要归属商家" }
        val name = draft.name.trim()
        require(name.isNotEmpty()) { "单品名称不能为空" }
        val existing = draft.id?.takeIf { it.isNotBlank() }?.let { itemDao.getById(it) }
        require(existing == null || existing.merchantId == merchantId) { "不能跨商家改挂单品" }

        val now = clock.nowEpochMillis()
        val aliases = draft.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        // 草稿价格为 null 且既有单品已有价格时沿用既有价，避免局部编辑误清空。
        val effectivePrice = draft.referencePriceCents ?: existing?.referencePriceCents
        val previousPrice = existing?.referencePriceCents

        val entity = MenuItemEntity(
            id = existing?.id ?: draft.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            merchantId = merchantId,
            placeId = draft.placeId?.trim()?.takeIf { it.isNotEmpty() },
            name = name,
            aliases = aliases,
            referencePriceCents = effectivePrice,
            createdAtEpochMillis = existing?.createdAtEpochMillis ?: now,
            updatedAtEpochMillis = now,
        )

        database.withTransaction {
            if (existing != null) {
                itemDao.update(entity)
            } else {
                itemDao.insert(entity)
            }
            // 单品本级参考价变化：追加一条历史（含 null → 有值）；同值不重复记。
            if (effectivePrice != previousPrice) {
                effectivePrice?.let { cents ->
                    historyDao.insert(
                        MenuItemPriceHistoryEntity(
                            id = UUID.randomUUID().toString(),
                            itemId = entity.id,
                            variantId = null,
                            priceCents = cents,
                            recordedAtEpochMillis = now,
                        ),
                    )
                }
            }
            reconcileVariants(entity.id, draft.variants, now)
        }

        return requireNotNull(getItem(entity.id))
    }

    /** 改名：只改名称，id 不变；可选把旧名加入别名以保留检索 / 辨认。 */
    suspend fun rename(itemId: String, newName: String, rememberOldAlias: Boolean = true) {
        val existing = requireNotNull(itemDao.getById(itemId)) { "单品不存在" }
        val trimmed = newName.trim()
        require(trimmed.isNotEmpty()) { "单品名称不能为空" }
        val aliases = if (rememberOldAlias && existing.name !in existing.aliases) {
            existing.aliases + existing.name
        } else {
            existing.aliases
        }
        itemDao.update(
            existing.copy(
                name = trimmed,
                aliases = aliases.distinct(),
                updatedAtEpochMillis = clock.nowEpochMillis(),
            ),
        )
    }

    suspend fun setAliases(itemId: String, aliases: List<String>) {
        val existing = requireNotNull(itemDao.getById(itemId)) { "单品不存在" }
        itemDao.update(
            existing.copy(
                aliases = aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                updatedAtEpochMillis = clock.nowEpochMillis(),
            ),
        )
    }

    /** 直接改参考价；与当前值不同才追加历史。 */
    suspend fun setReferencePrice(itemId: String, cents: Long?) {
        val existing = requireNotNull(itemDao.getById(itemId)) { "单品不存在" }
        if (existing.referencePriceCents == cents) return
        val now = clock.nowEpochMillis()
        database.withTransaction {
            itemDao.update(existing.copy(referencePriceCents = cents, updatedAtEpochMillis = now))
            cents?.let {
                historyDao.insert(
                    MenuItemPriceHistoryEntity(
                        id = UUID.randomUUID().toString(),
                        itemId = itemId,
                        variantId = null,
                        priceCents = it,
                        recordedAtEpochMillis = now,
                    ),
                )
            }
        }
    }

    suspend fun upsertVariant(itemId: String, draft: MenuItemVariantDraft): MenuItemVariant {
        val existing = draft.id?.takeIf { it.isNotBlank() }?.let { variantDao.getForItem(itemId).firstOrNull { v -> v.id == it } }
        val now = clock.nowEpochMillis()
        val entity = MenuItemVariantEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            itemId = itemId,
            name = draft.name.trim(),
            referencePriceCents = draft.referencePriceCents,
            sortOrder = draft.sortOrder,
        )
        database.withTransaction {
            if (existing != null) {
                variantDao.update(entity)
                if (existing.referencePriceCents != entity.referencePriceCents) {
                    entity.referencePriceCents?.let { cents ->
                        historyDao.insert(
                            MenuItemPriceHistoryEntity(
                                id = UUID.randomUUID().toString(),
                                itemId = itemId,
                                variantId = entity.id,
                                priceCents = cents,
                                recordedAtEpochMillis = now,
                            ),
                        )
                    }
                }
            } else {
                variantDao.insert(entity)
                entity.referencePriceCents?.let { cents ->
                    historyDao.insert(
                        MenuItemPriceHistoryEntity(
                            id = UUID.randomUUID().toString(),
                            itemId = itemId,
                            variantId = entity.id,
                            priceCents = cents,
                            recordedAtEpochMillis = now,
                        ),
                    )
                }
            }
        }
        return entity.toDomain()
    }

    suspend fun deleteVariant(variantId: String) {
        variantDao.deleteById(variantId)
    }

    /**
     * 同商家内查找相似单品：归一化名称 / 别名完全相等，或名称互相包含、编辑距离 1 的保守相似。
     * 仅用于新增时提示，不自动合并；[excludeId] 用于编辑时排除自身。
     */
    suspend fun findSimilar(
        merchantId: String,
        name: String,
        aliases: List<String> = emptyList(),
        excludeId: String? = null,
    ): List<MenuItem> {
        val targetName = normalizeMenuItemName(name)
        val targetAliases = aliases.map { normalizeMenuItemName(it) }.filter { it.isNotEmpty() }
        if (targetName.isEmpty()) return emptyList()
        return itemDao.getByMerchant(merchantId)
            .asSequence()
            .filter { it.id != excludeId }
            .map { it.toDomain() }
            .filter { candidate -> isSimilar(targetName, targetAliases, candidate) }
            .toList()
    }

    private suspend fun reconcileVariants(
        itemId: String,
        drafts: List<MenuItemVariantDraft>,
        now: Long,
    ) {
        val existingVariants = variantDao.getForItem(itemId).associateBy { it.id }
        val incomingIds = drafts.mapNotNull { it.id?.takeIf { id -> id.isNotBlank() } }.toSet()
        existingVariants.values.filter { it.id !in incomingIds }.forEach { variantDao.deleteById(it.id) }

        drafts.forEachIndexed { index, draft ->
            val existing = draft.id?.takeIf { it.isNotBlank() }?.let { existingVariants[it] }
            val entity = MenuItemVariantEntity(
                id = existing?.id ?: UUID.randomUUID().toString(),
                itemId = itemId,
                name = draft.name.trim(),
                referencePriceCents = draft.referencePriceCents,
                sortOrder = draft.sortOrder.takeIf { it != 0 } ?: index,
            )
            if (existing != null) {
                variantDao.update(entity)
                if (existing.referencePriceCents != entity.referencePriceCents) {
                    entity.referencePriceCents?.let { cents ->
                        historyDao.insert(
                            MenuItemPriceHistoryEntity(
                                id = UUID.randomUUID().toString(),
                                itemId = itemId,
                                variantId = entity.id,
                                priceCents = cents,
                                recordedAtEpochMillis = now,
                            ),
                        )
                    }
                }
            } else {
                variantDao.insert(entity)
                entity.referencePriceCents?.let { cents ->
                    historyDao.insert(
                        MenuItemPriceHistoryEntity(
                            id = UUID.randomUUID().toString(),
                            itemId = itemId,
                            variantId = entity.id,
                            priceCents = cents,
                            recordedAtEpochMillis = now,
                        ),
                    )
                }
            }
        }
    }

    private fun isSimilar(
        targetName: String,
        targetAliases: List<String>,
        candidate: MenuItem,
    ): Boolean {
        val candidateName = normalizeMenuItemName(candidate.name)
        if (candidateName == targetName) return true
        val candidateAliases = candidate.aliases.map { normalizeMenuItemName(it) }
        if (targetName in candidateAliases || targetAliases.any { it == candidateName }) return true
        if (targetAliases.isNotEmpty() && targetAliases.any { it in candidateAliases }) return true
        // 保守相似：包含关系或编辑距离 1。
        if (targetName.length >= 2 && candidateName.length >= 2) {
            if (candidateName.contains(targetName) || targetName.contains(candidateName)) return true
            if (levenshtein(targetName, candidateName) <= 1) return true
        }
        return false
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1,
                    dp[i - 1][j - 1] + cost,
                )
            }
        }
        return dp[a.length][b.length]
    }

    private fun MenuItem.toEntry(variants: List<MenuItemVariant>): MenuItemEntry =
        MenuItemEntry(item = this, variants = variants)
}

private fun MenuItemVariantEntity.toDomain() = MenuItemVariant(
    id = id,
    itemId = itemId,
    name = name,
    referencePriceCents = referencePriceCents,
    sortOrder = sortOrder,
)
