package com.campuseats.campus

import com.campuseats.storage.MerchantStance
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.db.CampusEatsDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
enum class SavedEntryKind {
    @SerialName("MERCHANT") MERCHANT,
    @SerialName("PLACE") PLACE,
    @SerialName("STALL") STALL,
    @SerialName("ITEM") ITEM,
}

@Serializable
enum class SavedEntryTaste(val displayName: String, val recommendationStance: MerchantStance) {
    @SerialName("WANT_TO_TRY") WANT_TO_TRY("想尝试", MerchantStance.TO_EXPLORE),
    @SerialName("OKAY") OKAY("一般", MerchantStance.NEUTRAL),
    @SerialName("LIKE") LIKE("喜欢", MerchantStance.FAVORITE),
    @SerialName("AVOID") AVOID("避雷", MerchantStance.AVOID),
}

/** sourceId 为稳定来源标识，entryId 只需在该来源和类型内唯一。 */
@Serializable
data class SavedEntryKey(val kind: SavedEntryKind, val sourceId: String, val entryId: String) {
    init {
        require(sourceId.isNotBlank() && entryId.isNotBlank())
    }
}

@Serializable
data class SavedEntryFavorite(
    val key: SavedEntryKey,
    val name: String,
    val sourceName: String,
) {
    init {
        require(name.isNotBlank() && sourceName.isNotBlank())
    }
}

@Serializable
data class SavedEntryState(
    val key: SavedEntryKey,
    val favorite: SavedEntryFavorite? = null,
    val taste: SavedEntryTaste? = null,
    val legacyMigrated: Boolean = false,
)

/** 使用独立于本地商家、场所和食单缓存的持久目录。 */
class SavedEntryFavoriteStore(private val directory: File) {
    internal val changes: StateFlow<Long> get() = revision

    private val file = File(directory, "saved-entry-favorites.json")

    suspend fun list(): List<SavedEntryFavorite> = withRows { rows -> rows.mapNotNull { it.favorite } }

    internal suspend fun selection(key: SavedEntryKey, legacy: MerchantStance?): Pair<Boolean, SavedEntryTaste?> {
        val row = state(key)
        val taste = legacy?.let { stance ->
            SavedEntryTaste.entries.first { it.recommendationStance == row.resolve(stance) }
        } ?: row.taste
        return (row.favorite != null) to taste
    }

    suspend fun isFavorite(key: SavedEntryKey): Boolean = state(key).favorite != null

    suspend fun taste(key: SavedEntryKey): SavedEntryTaste? = state(key).taste

    suspend fun add(entry: SavedEntryFavorite) = update(entry.key) { it.copy(favorite = entry) }

    suspend fun remove(key: SavedEntryKey) = update(key) { it.copy(favorite = null) }

    suspend fun setTaste(key: SavedEntryKey, taste: SavedEntryTaste?) =
        update(key) { it.copy(taste = taste) }

    internal suspend fun migratedKeys() = withRows { rows ->
        rows.filter { it.legacyMigrated }.mapTo(mutableSetOf()) { it.key }
    }

    /** 仅首次导入旧收藏。即使后来取消收藏并清空印象，也保留迁移标记。 */
    suspend fun migrateLegacyFavorite(entry: SavedEntryFavorite, stance: MerchantStance) {
        if (stance != MerchantStance.FAVORITE) return
        require(entry.key.kind == SavedEntryKind.MERCHANT)
        update(entry.key) {
            if (it.legacyMigrated) it else it.copy(
                favorite = it.favorite ?: entry,
                taste = it.taste ?: SavedEntryTaste.LIKE,
                legacyMigrated = true,
            )
        }
    }

    /** 传给现有推荐引擎的唯一印象，收藏本身不参与加权。 */
    suspend fun recommendationStance(key: SavedEntryKey, legacy: MerchantStance): MerchantStance {
        return state(key).resolve(legacy)
    }

    // Room 兼容字段仍用 FAVORITE 表示喜欢。新评价先记录已处理，避免重启补星。
    suspend fun setLocalTaste(id: String, taste: SavedEntryTaste) =
        update(localMerchantKey(id)) { it.copy(taste = taste, legacyMigrated = true) }

    suspend fun recommendationProfiles(profiles: List<MerchantProfile>): List<MerchantProfile> =
        withRows { rows ->
            val byKey = rows.associateBy { it.key }
            profiles.map { profile ->
                val merchant = profile.merchant
                val row = byKey[localMerchantKey(merchant.id)]
                val stance = row?.resolve(merchant.stance) ?: merchant.stance
                if (stance == merchant.stance) profile else profile.copy(merchant = merchant.copy(stance = stance))
            }
        }

    private suspend fun state(key: SavedEntryKey) = withRows { rows ->
        rows.firstOrNull { it.key == key } ?: SavedEntryState(key)
    }

    internal suspend fun backupRows() = withRows { it }

    internal suspend fun restoreRows(entries: List<SavedEntryState>, replace: Boolean) {
        withRows { rows ->
            val next = if (replace) entries else {
                val merged = rows.associateBy { it.key }.toMutableMap()
                for (entry in entries) {
                    val local = merged[entry.key]
                    merged[entry.key] = when {
                        local == null -> entry
                        local.legacyMigrated -> local
                        else -> local.copy(favorite = local.favorite ?: entry.favorite, taste = local.taste ?: entry.taste)
                    }
                }
                merged.values.toList()
            }
            if (next != rows) writeRows(next)
        }
    }

    private suspend fun update(key: SavedEntryKey, change: (SavedEntryState) -> SavedEntryState) {
        withRows { rows ->
            val empty = SavedEntryState(key)
            val old = rows.firstOrNull { it.key == key } ?: empty
            val next = change(old)
            if (old == next) return@withRows
            val updated = rows.associateBy { it.key }.toMutableMap()
            if (next == empty) updated.remove(key) else updated[key] = next
            writeRows(updated.values.toList())
        }
    }

    private fun writeRows(rows: List<SavedEntryState>) {
        directory.mkdirs()
        val temp = File.createTempFile("saved-entry-", ".tmp", directory)
        try {
            temp.writeText(Json.encodeToString(rows))
            Files.move(
                temp.toPath(), file.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
            revision.value++
        } finally {
            temp.delete()
        }
    }

    private suspend fun <T> withRows(block: (List<SavedEntryState>) -> T): T = withContext(Dispatchers.IO) {
        synchronized(lock) {
            block(if (file.exists()) Json.decodeFromString<List<SavedEntryState>>(file.readText()) else emptyList())
        }
    }

    private companion object {
        val lock = Any()
        val revision = MutableStateFlow(0L)
    }
}

private fun SavedEntryState.resolve(legacy: MerchantStance) =
    taste?.recommendationStance ?: if (legacyMigrated) MerchantStance.NEUTRAL else legacy

fun localMerchantKey(id: String) = SavedEntryKey(SavedEntryKind.MERCHANT, "local", id)

fun localMerchantFavorite(id: String, name: String) =
    SavedEntryFavorite(localMerchantKey(id), name.ifBlank { "未命名商家" }, "本机商家")

class LegacyFavoriteMigrator(
    private val database: CampusEatsDatabase,
    private val savedEntryFavoriteStore: SavedEntryFavoriteStore,
) {
    suspend fun migrate() {
        val migrated = savedEntryFavoriteStore.migratedKeys()
        database.merchantDao().getAllMerchants().forEach { merchant ->
            if (localMerchantKey(merchant.id) in migrated) return@forEach
            if (merchant.stance == MerchantStance.FAVORITE && merchant.deletedAtEpochMillis == null) {
                savedEntryFavoriteStore.migrateLegacyFavorite(
                    localMerchantFavorite(merchant.id, merchant.name), merchant.stance,
                )
            }
        }
    }
}
