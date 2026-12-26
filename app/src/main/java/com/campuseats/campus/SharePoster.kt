package com.campuseats.campus

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.foodPictures
import com.campuseats.foodart.resolveFoodArt
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.serialization.json.*

class SharePosterProvider : androidx.core.content.FileProvider()

internal data class PosterContent(val title: String, val caption: String, val source: String, val art: String? = null)

// The same allowlisted overview as the landing page, never the local shop or contacts delivery.
internal suspend fun CampusListService.posterContent(code: String): PosterContent {
    require(parseShopCode(code) == code)
    val body = post("shares/overview", buildJsonObject { put("code", code) }, null)
    val entries = body.getValue("entries").jsonArray.map { it.jsonObject }
    val first = entries.first()
    fun JsonObject.field(key: String) = get(key)?.jsonPrimitive?.contentOrNull.orEmpty()
    val privateShare = body.getValue("private").jsonPrimitive.boolean
    val list = entries.size > 1
    val title = when {
        code.startsWith("R") -> body.field("title").ifBlank { first.field("name") }
        list && !privateShare -> first.field("work")
        list -> "朋友分享了 ${entries.size} 项"
        else -> first.field("name")
    }
    val caption = if (list) entries.take(3).joinToString(" · ") { it.field("name") }
        else listOf(first.field("location"), first.field("dish"), first.field("price")).filter(String::isNotBlank).joinToString(" · ")
    val source = when {
        privateShare -> "私人分享 · 限时查看"
        code.startsWith("R") && list -> entries.map { it.field("author") }.distinct().take(3).joinToString("、") + " 推荐"
        else -> first.field("author") + " · " + first.field("campus")
    }
    return PosterContent(title.ifBlank { "朋友的分享" }, caption, source, first.field("art").takeIf { it in foodPictures })
}

internal fun shareQr(code: String, size: Int = 600): Bitmap {
    require(parseShopCode(code) == code)
    val bits = QRCodeWriter().encode(SHARE_URL + code, BarcodeFormat.QR_CODE, size, size,
        mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
    val pixels = IntArray(size * size) { i -> if (bits[i % size, i / size]) Color.BLACK else Color.WHITE }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

internal fun scanShareBitmap(image: Bitmap): String? {
    val pixels = IntArray(image.width * image.height)
    image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
    val source = RGBLuminanceSource(image.width, image.height, pixels)
    return try {
        val raw = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
        shareCodes(raw).singleOrNull()
    } catch (_: ReaderException) { null }
}

internal fun scanShareImage(context: Context, uri: Uri): String? {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val largest = maxOf(info.size.width, info.size.height)
        if (largest > 2048) decoder.setTargetSampleSize((largest + 2047) / 2048)
    }
    return try { scanShareBitmap(bitmap) } finally { bitmap.recycle() }
}

internal fun renderPoster(context: Context, data: PosterContent, qr: Bitmap): Bitmap {
    val page = Bitmap.createBitmap(1080, 1440, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(page)
    val ink = Color.rgb(61, 36, 25)
    val orange = Color.rgb(185, 63, 13)
    val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    fun block(value: String, x: Int, y: Int, width: Int, size: Int, lines: Int, color: Int = ink) {
        val pen = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size.toFloat()
            this.color = color
            typeface = Typeface.DEFAULT_BOLD
        }
        val text = value.replace(Regex("[\\p{Cntrl}]"), " ")
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, pen, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(lines)
            .setIncludePad(false).setEllipsize(TextUtils.TruncateAt.END).build()
        canvas.save()
        canvas.translate(x.toFloat(), y.toFloat())
        layout.draw(canvas)
        canvas.restore()
    }
    canvas.drawColor(Color.rgb(255, 248, 232))
    brush.color = Color.rgb(255, 218, 111)
    canvas.drawRoundRect(54f, 54f, 1026f, 832f, 64f, 64f, brush)
    block("今吃  Jinchi", 104, 97, 800, 48, 1)
    block(data.title, 104, 201, 870, 80, 2)
    block(data.caption, 104, 439, 470, 40, 3)
    val key = data.art ?: resolveFoodArt(FoodArtInput(item = data.title)).id
    val picture = foodPictures[key] ?: foodPictures.values.first()
    context.getDrawable(picture.drawable)?.apply {
        setBounds(565, 405, 974, 814)
        draw(canvas)
    }
    block(data.source, 104, 677, 455, 32, 2, orange)
    block("扫码查看", 86, 953, 420, 68, 1)
    block("用今吃或微信扫一扫", 86, 1080, 445, 39, 2)
    block("打开后由你选择是否保存", 86, 1222, 420, 31, 2, orange)
    brush.isFilterBitmap = false
    canvas.drawBitmap(qr, null, Rect(536, 897, 1020, 1381), brush)
    return page
}
