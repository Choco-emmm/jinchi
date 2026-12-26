package com.campuseats.campus

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only tokens explicitly opened by the user. No clipboard text, delivered content or authorization. */
internal class PendingShareCodes(private val dir: File) {
    private fun file(code: String): File {
        require(parseShopCode(code) == code)
        // Codes are case sensitive even on Windows.
        val id = MessageDigest.getInstance("SHA-256").digest(code.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        return dir.resolve("$id.token")
    }

    suspend fun retain(code: String) = withContext(Dispatchers.IO) {
        val target = file(code)
        dir.mkdirs()
        if (!target.exists()) {
            val temp = File.createTempFile("share", ".tmp", dir)
            try {
                temp.writeText(code)
                if (!temp.renameTo(target) && !target.exists()) throw java.io.IOException()
            } finally { temp.delete() }
        }
    }

    suspend fun entries() = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty().filter { it.extension == "token" && it.length() == 23L }
            .sortedByDescending { it.lastModified() }
            .mapNotNull { f -> runCatching { f.readText().takeIf { file(it) == f } }.getOrNull() }
    }

    suspend fun discard(code: String) = withContext(Dispatchers.IO) {
        val target = file(code)
        if (!target.delete() && target.exists()) throw java.io.IOException()
    }
}
