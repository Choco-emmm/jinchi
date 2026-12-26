package com.campuseats.storage.backup

import com.campuseats.update.AppVersion
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 待处理分享保留原因：接收时分享者版本高于本机，需要升级今吃后再导入。 */
const val PENDING_REASON_UPGRADE = "upgrade"

/** 待处理分享保留原因：暂时无法联网或原食单在线暂不可用，稍后从「我的食单」重新校验后继续。 */
const val PENDING_REASON_OFFLINE = "offline"

@Serializable
internal data class CatalogRevision(
    val listId: String, val contentVersion: Int, val entryIds: List<String> = emptyList(),
    val followSelectedOnly: Boolean = false,
)

@Serializable
internal data class PendingListImport(
    val name: String,
    val sender: AppVersion,
    val catalog: CatalogRevision? = null,
    @kotlinx.serialization.Required val purpose: String = "incremental",
    /** 保留原因：[PENDING_REASON_UPGRADE] 需升级；[PENDING_REASON_OFFLINE] 需稍后联网。 */
    val reason: String = PENDING_REASON_UPGRADE,
) {
    /** 在线目录版次待续：没有本地文件字节，续接时需联网重新换取同版次。 */
    val isOnlineRevision: Boolean get() = catalog != null
}

/** Private, outside backup and cache. The digest identifies one exact file or catalog revision. */
internal class PendingListImports(private val directory: File, private val current: AppVersion) {
    internal class Entry(val file: File, val info: PendingListImport?) {
        val name get() = info?.name ?: "失效的食单"

        /** 头损坏或版本回退导致无法解析：属于可清理的无效项，不进入续接预览。 */
        val isInvalid get() = info == null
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
        // 取消、重启和重复回调不得产生第二条待处理分享：同一版次或同一文件重复保留时复用既有条目。
        entries().firstOrNull { matches(it.info, info) }?.let { return@withContext it }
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

    /** 本机版本是否已可续接这份保留：版本落后仍需升级；在线版次始终要等联网重新校验。 */
    fun canResume(info: PendingListImport): Boolean =
        !info.isOnlineRevision && info.sender.code <= current.code

    /** 分享者版本高于本机，续接前需要先升级今吃。 */
    fun needsUpgrade(info: PendingListImport): Boolean = info.sender.code > current.code

    private fun readHeader(file: File) =
        file.inputStream().buffered().let { java.io.DataInputStream(it) }.use { header(it.readUTF()) }

    private fun header(value: String) = Json.decodeFromString<PendingListImport>(value)
        .also { require(it.purpose == "incremental") }

    private fun matches(a: PendingListImport?, b: PendingListImport): Boolean {
        if (a == null) return false
        if (a.isOnlineRevision || b.isOnlineRevision) return a.catalog == b.catalog
        return a.sender.code == b.sender.code && a.name == b.name && a.reason == b.reason
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.forEachBlock { bytes, size -> hash.update(bytes, 0, size) }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
}
