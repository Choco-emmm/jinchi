package com.campuseats.storage.backup

import com.campuseats.update.AppVersion
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class CatalogRevision(val listId: String, val contentVersion: Int, val entryIds: List<String> = emptyList())

@Serializable
internal data class PendingListImport(
    val name: String,
    val sender: AppVersion,
    val catalog: CatalogRevision? = null,
    @kotlinx.serialization.Required val purpose: String = "incremental",
)

/** Private, outside backup and cache. The digest identifies one exact file or catalog revision. */
internal class PendingListImports(private val directory: File, private val current: AppVersion) {
    internal class Entry(val file: File, val info: PendingListImport?) {
        val name get() = info?.name ?: "失效的清单"
    }

    suspend fun entries() = withContext(Dispatchers.IO) {
        directory.listFiles().orEmpty().filter { it.extension == "pending" }
            .sortedByDescending { it.lastModified() }
            .map { Entry(it, runCatching { readHeader(it) }.getOrNull()) }
    }

    suspend fun readyFile() = entries().firstOrNull {
        val info = it.info
        info != null && info.catalog == null && info.sender.code <= current.code
    }

    suspend fun retain(info: PendingListImport, bytes: ByteArray? = null) = withContext(Dispatchers.IO) {
        require((info.catalog == null) == (bytes != null))
        directory.mkdirs()
        val temp = File.createTempFile("list", ".tmp", directory)
        try {
            temp.outputStream().buffered().let { java.io.DataOutputStream(it) }.use {
                it.writeUTF(Json.encodeToString(info))
                if (bytes != null) it.write(bytes)
            }
            val target = directory.resolve(digest(temp) + ".pending")
            check(temp.renameTo(target) || target.exists())
            Entry(target, info)
        } finally {
            temp.delete()
        }
    }

    suspend fun read(entry: Entry) = withContext(Dispatchers.IO) {
        check(digest(entry.file) == entry.file.nameWithoutExtension)
        entry.file.inputStream().buffered().let { java.io.DataInputStream(it) }.use {
            check(header(it.readUTF()) == entry.info)
            it.readBytes()
        }
    }

    suspend fun discard(entry: Entry) = withContext(Dispatchers.IO) {
        entry.file.delete() || !entry.file.exists()
    }

    private fun readHeader(file: File) =
        file.inputStream().buffered().let { java.io.DataInputStream(it) }.use { header(it.readUTF()) }

    private fun header(value: String) = Json.decodeFromString<PendingListImport>(value)
        .also { require(it.purpose == "incremental") }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.forEachBlock { bytes, size -> hash.update(bytes, 0, size) }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
}
