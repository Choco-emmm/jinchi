package com.campuseats.storage.backup

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets

/** 与相机和更新安装器分开注册，避免同一组件复用另一套共享目录。 */
class RulePackFileProvider : FileProvider()

/**
 * SAF 文档读写接缝：支持按 URI 读写字节流（`.zip` / `.json`）与 UTF-8 文本，文档选择由 Compose 启动器负责。
 * 公共规则包只分享专用缓存目录内的文件，使用临时只读授权。
 */
class AndroidBackupDocumentStore(
    context: Context,
    private val shareUri: (Context, String, File) -> Uri = FileProvider::getUriForFile,
) {
    private val appContext = context.applicationContext

    suspend fun writeRulePack(uri: String, pack: RulePack) = withContext(Dispatchers.IO) {
        writeText(uri, pack.encode())
    }

    suspend fun rulePackShareIntent(pack: RulePack): Intent = withContext(Dispatchers.IO) {
        val directory = File(appContext.cacheDir, "rule-packs").apply { mkdirs() }
        val file = File.createTempFile("jinchi-rules-", ".json", directory)
        try {
            file.writeText(pack.encode())
            val uri = shareUri(appContext, "${appContext.packageName}.rulepacks", file)
            Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("同校规则包", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    suspend fun documentName(uri: String): String = withContext(Dispatchers.IO) {
        val document = Uri.parse(uri)
        val name = runCatching {
            appContext.contentResolver.query(document, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        name?.takeIf { it.isNotBlank() } ?: document.lastPathSegment?.substringAfter('/') ?: "收到的文件"
    }

    suspend fun readBytes(uri: String): ByteArray = withContext(Dispatchers.IO) {
        appContext.contentResolver.openInputStream(Uri.parse(uri))?.use { stream ->
            stream.readBytes()
        } ?: error("无法读取所选文档")
    }

    suspend fun writeBytes(uri: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        appContext.contentResolver.openOutputStream(Uri.parse(uri))?.use { stream ->
            stream.write(bytes)
        } ?: error("无法写入所选文档")
    }

    suspend fun readText(uri: String): String = withContext(Dispatchers.IO) {
        appContext.contentResolver.openInputStream(Uri.parse(uri))?.use { stream ->
            stream.readBytes().toString(StandardCharsets.UTF_8)
        } ?: error("无法读取所选文档")
    }

    suspend fun writeText(uri: String, text: String) = withContext(Dispatchers.IO) {
        appContext.contentResolver.openOutputStream(Uri.parse(uri))?.use { stream ->
            stream.write(text.toByteArray(StandardCharsets.UTF_8))
        } ?: error("无法写入所选文档")
    }
}
