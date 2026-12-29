package com.campuseats.campus

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SavedPublicWork(
    val workId: String,
    val name: String,
    val author: String,
    val statusCode: String,
    val school: String? = null,
    val campus: String? = null,
    val scopeKind: String? = null,
    val region: String? = null,
    val contentVersion: Int? = null,
    val entryCount: Int? = null,
    val savedAtEpochMillis: Long? = null,
) {
    companion object {
        const val ACTIVE = "ACTIVE"
        const val TAKEN_DOWN = "TAKEN_DOWN"
    }
}

private fun CatalogWork.summary(now: Long) = SavedPublicWork(
    id, name, author, SavedPublicWork.ACTIVE,
    school, campus, effectiveScopeKind(), region, contentVersion, merchants.size + recommendations.size, now,
)

class WorkFavoriteStore(private val directory: File) {
    // 同一目录可能被多个实例打开。只在本地读改写期间持锁。
    private companion object {
        val lock = Any()
        val json = Json { ignoreUnknownKeys = true }
    }

    private fun fileFor(id: String): File {
        require(id.isNotBlank())
        val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(directory, "work-$digest.json")
    }

    private fun read(file: File): SavedPublicWork =
        json.decodeFromString<SavedPublicWork>(file.readText()).also {
            require(fileFor(it.workId) == file)
        }

    suspend fun list(): List<SavedPublicWork> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            directory.listFiles().orEmpty()
                .filter { it.name.startsWith("work-") && it.extension == "json" }
                .mapNotNull { runCatching { read(it) }.getOrNull() }
                .sortedByDescending { it.savedAtEpochMillis }
        }
    }

    internal suspend fun backupWorks() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val files = directory.listFiles()
            check(!directory.exists() || files != null) { "无法读取作品收藏目录" }
            files.orEmpty().filter { it.name.startsWith("work-") && it.extension == "json" }
                .map(::read).sortedByDescending { it.savedAtEpochMillis }
        }
    }

    suspend fun get(workId: String): SavedPublicWork? = withContext(Dispatchers.IO) {
        synchronized(lock) { fileFor(workId).takeIf { it.exists() }?.let(::read) }
    }

    private suspend fun update(
        id: String,
        change: (SavedPublicWork?) -> SavedPublicWork?,
    ): SavedPublicWork? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val target = fileFor(id)
            val old = if (target.exists()) read(target) else null
            val next = change(old)
            if (next == null || next == old) return@synchronized old
            directory.mkdirs()
            val temp = File.createTempFile("work-favorite", ".tmp", directory)
            try {
                temp.writeText(json.encodeToString(next))
                Files.move(
                    temp.toPath(), target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                )
            } finally {
                temp.delete()
            }
            next
        }
    }

    suspend fun save(work: CatalogWork, now: Long = com.campuseats.core.SystemClock().nowEpochMillis()): SavedPublicWork =
        checkNotNull(update(work.id) { it ?: work.summary(now) })

    /** 仅在调用方已确认该 ID 下架时使用，目录缺项或整个目录的 404 均不足以确认。 */
    suspend fun markTakenDown(workId: String): SavedPublicWork? = update(workId) { old ->
        old?.let { SavedPublicWork(workId, it.name, it.author, SavedPublicWork.TAKEN_DOWN) }
    }

    internal suspend fun applyPublished(work: CatalogWork): SavedPublicWork? = update(work.id) { old ->
        if (old?.statusCode == SavedPublicWork.ACTIVE &&
            work.contentVersion >= checkNotNull(old.contentVersion)
        ) work.summary(checkNotNull(old.savedAtEpochMillis)) else old
    }

    internal suspend fun restore(entries: List<SavedPublicWork>, replace: Boolean) {
        if (replace) {
            val keep = entries.map { it.workId }.toSet()
            list().filterNot { it.workId in keep }.forEach { check(remove(it.workId)) }
        }
        entries.forEach { entry ->
            update(entry.workId) { local -> if (replace) entry else local ?: entry }
        }
    }

    suspend fun remove(workId: String): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val file = fileFor(workId)
            !file.exists() || file.delete()
        }
    }
}

/** 只读取公开目录。未收藏、已下架、暂不可用或版本过旧时不返回可打开的作品。 */
suspend fun refreshSavedPublicWork(
    workId: String,
    store: WorkFavoriteStore,
    service: CampusListService,
): CatalogWork? {
    if (store.get(workId)?.statusCode != SavedPublicWork.ACTIVE) return null
    val published = try {
        service.readCatalog(workId)
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: NoSuchElementException) {
        null
    } ?: return null
    val latest = published.works.filter { it.id == workId }.maxByOrNull { it.contentVersion }
    if (published.removedWorkId == workId) {
        if (latest == null) store.markTakenDown(workId)
        return null
    }
    if (latest == null) return null
    val saved = store.applyPublished(latest)
    return latest.takeIf { saved?.contentVersion == it.contentVersion }
}
