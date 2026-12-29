package com.campuseats.campus

import com.campuseats.storage.MerchantStance
import kotlinx.coroutines.Dispatchers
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
    private val file = File(directory, "saved-entry-favorites.json")

    suspend fun list(): List<SavedEntryFavorite> = withRows { rows -> rows.mapNotNull { it.favorite } }

    suspend fun isFavorite(key: SavedEntryKey): Boolean = state(key).favorite != null

    suspend fun taste(key: SavedEntryKey): SavedEntryTaste? = state(key).taste

    suspend fun add(entry: SavedEntryFavorite) = update(entry.key) { it.copy(favorite = entry) }

    suspend fun remove(key: SavedEntryKey) = update(key) { it.copy(favorite = null) }

    suspend fun setTaste(key: SavedEntryKey, taste: SavedEntryTaste?) =
        update(key) { it.copy(taste = taste) }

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
        val row = state(key)
        return row.taste?.recommendationStance
            ?: if (row.legacyMigrated) MerchantStance.NEUTRAL else legacy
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
    }
}
