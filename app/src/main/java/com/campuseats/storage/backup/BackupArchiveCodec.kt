package com.campuseats.storage.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 解包后的备份数据与相对路径图片字节映射。 */
data class BackupArchive(
    val file: BackupFile,
    val images: Map<String, ByteArray> = emptyMap(),
)

/**
 * `.zip` 个人全量备份归档编解码与格式自动判别（ADR-0019）。
 *
 * - 压缩包根目录包含 `backup.json`，图片按相对路径存于 `photos/...`；
 * - 导入侧按 ZIP 魔数（`0x50, 0x4B`）自动区分 `.zip` 归档与纯文本 `.json`。
 */
object BackupArchiveCodec {

    const val BACKUP_JSON_ENTRY = "backup.json"

    fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()

    fun encodeArchive(
        jsonText: String,
        images: Map<String, ByteArray>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry(BACKUP_JSON_ENTRY))
            zos.write(jsonText.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            for (entryName in images.keys.sorted()) {
                val data = images[entryName] ?: continue
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun decodeArchive(
        bytes: ByteArray,
        decodeJson: (String) -> BackupFile,
    ): BackupArchive {
        // ZipInputStream 读完本地条目就会结束，丢失整个中央目录时仍可能返回完整 JSON。
        val buffer = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val end = (bytes.size - 22 downTo maxOf(0, bytes.size - 65557)).firstOrNull { offset ->
            buffer.getInt(offset) == 0x06054b50 &&
                offset + 22 + (buffer.getShort(offset + 20).toInt() and 0xffff) == bytes.size
        }
        requireNotNull(end) { "备份压缩包不完整" }
        val directorySize = buffer.getInt(end + 12)
        require(directorySize in 46..end && buffer.getInt(end - directorySize) == 0x02014b50) {
            "备份压缩包目录损坏"
        }
        var jsonText: String? = null
        val images = linkedMapOf<String, ByteArray>()

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val normalized = entry.name.replace('\\', '/').trimStart('/')
                    if (!normalized.contains("..")) {
                        val content = readEntryBytes(zis)
                        if (normalized == BACKUP_JSON_ENTRY) {
                            jsonText = content.decodeToString(throwOnInvalidSequence = true)
                        } else if (normalized.isNotEmpty()) {
                            images[normalized] = content
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val rawJson = requireNotNull(jsonText) { "备份压缩包缺少 $BACKUP_JSON_ENTRY" }
        return BackupArchive(
            file = decodeJson(rawJson),
            images = images,
        )
    }

    fun decodeAuto(
        bytes: ByteArray,
        decodeJson: (String) -> BackupFile,
    ): BackupArchive = if (isZip(bytes)) {
        decodeArchive(bytes, decodeJson)
    } else {
        BackupArchive(
            file = decodeJson(bytes.decodeToString(throwOnInvalidSequence = true)),
            images = emptyMap(),
        )
    }

    private fun readEntryBytes(zis: ZipInputStream): ByteArray {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val read = zis.read(chunk)
            if (read <= 0) break
            buffer.write(chunk, 0, read)
        }
        return buffer.toByteArray()
    }
}
