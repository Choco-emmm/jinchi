package com.campuseats.capture

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Stable local fingerprint for a compressed screenshot copy. */
suspend fun screenshotFingerprint(
    path: String,
    dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
): String? = withContext(dispatcher) {
    runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        File(path).inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }.getOrNull()
}
