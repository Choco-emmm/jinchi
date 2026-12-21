package com.campuseats.storage

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import com.campuseats.storage.MerchantContactRepository.Companion.MAX_QR_BYTES
import java.io.ByteArrayOutputStream
import java.util.Base64

/** 保存图像内容，不保留原文件的外部访问权限或拍摄位置等元数据。 */
internal object ContactQrImage {
    private const val MAX_EDGE = 1024

    fun read(resolver: ContentResolver, uri: Uri): String {
        val source = ImageDecoder.createSource(resolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val size = info.size
            val longest = maxOf(size.width, size.height)
            if (longest > MAX_EDGE) {
                decoder.setTargetSize(
                    (size.width.toLong() * MAX_EDGE / longest).toInt().coerceAtLeast(1),
                    (size.height.toLong() * MAX_EDGE / longest).toInt().coerceAtLeast(1),
                )
            }
        }
        // 透明底二维码直接转 JPEG 后可能全黑。
        val opaque = if (!bitmap.hasAlpha()) bitmap else {
            Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
                Canvas(it).apply {
                    drawColor(android.graphics.Color.WHITE)
                    drawBitmap(bitmap, 0f, 0f, null)
                }
            }
        }
        val out = ByteArrayOutputStream()
        check(opaque.compress(Bitmap.CompressFormat.JPEG, 90, out))
        require(out.size() <= MAX_QR_BYTES)
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    fun decode(encoded: String): Bitmap? {
        if (encoded.length > (MAX_QR_BYTES + 2) / 3 * 4) return null
        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (bytes.size > MAX_QR_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..MAX_EDGE || bounds.outHeight !in 1..MAX_EDGE) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
