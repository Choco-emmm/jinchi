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

internal enum class PosterStyle(val label: String) {
    COVER("封面"), PICKS("代表推荐"), GUIDE("长图攻略")
}

internal data class PosterEntry(
    val name: String, val detail: String, val section: String = "", val art: String? = null,
)

internal data class PosterContent(
    val title: String, val caption: String, val source: String, val art: String? = null,
    val entries: List<PosterEntry> = emptyList(), val chapters: List<String> = emptyList(),
) {
    val rows get() = entries.ifEmpty { listOf(PosterEntry(title, caption, art = art)) }

    fun guidePages(): List<List<PosterEntry>> {
        val groups = rows.groupBy { it.section }
        return (chapters + groups.keys).distinct().flatMap { groups[it].orEmpty().chunked(5) }
    }
}

internal fun posterPageCount(data: PosterContent, style: PosterStyle) = when (style) {
    PosterStyle.COVER -> 1
    PosterStyle.PICKS -> data.rows.size
    PosterStyle.GUIDE -> data.guidePages().size
}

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
    val rows = entries.map { entry ->
        val detail = listOf("dish", "price", "location", "merchant", "reason", "intro", "groupInfo")
            .map { entry.field(it).trim() }.filter(String::isNotEmpty).distinct().joinToString(" · ")
        PosterEntry(entry.field("name"), detail, entry.field("section"), entry.field("art").takeIf { it in foodPictures })
    }
    return PosterContent(
        title.ifBlank { "朋友的分享" }, caption, source, rows.first().art, rows,
        body["sections"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
    )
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

internal fun renderPoster(
    context: Context, data: PosterContent, qr: Bitmap,
    style: PosterStyle = PosterStyle.COVER, pageIndex: Int = 0,
): Bitmap {
    val total = posterPageCount(data, style)
    require(pageIndex in 0 until total)
    val page = Bitmap.createBitmap(1080, if (style == PosterStyle.GUIDE) 1920 else 1440, Bitmap.Config.ARGB_8888)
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
    val gold = Color.rgb(255, 213, 69)
    val ivory = Color.rgb(255, 248, 232)
    fun illustration(title: String, art: String?, x: Int, y: Int, size: Int) {
        val key = art ?: resolveFoodArt(FoodArtInput(item = title)).id
        val picture = foodPictures[key] ?: foodPictures.values.first()
        context.getDrawable(picture.drawable)?.apply {
            setBounds(x, y, x + size, y + size)
            draw(canvas)
        }
    }
    canvas.drawColor(ivory)
    brush.color = gold
    val guide = style == PosterStyle.GUIDE
    val edge = if (guide) 340 else 858
    canvas.drawRoundRect(48f, 48f, 1032f, edge.toFloat(), 52f, 52f, brush)
    brush.color = Color.argb(31, 92, 48, 0)
    repeat(19) { i ->
        val x = 84f + i * 48
        canvas.drawRect(x, edge - 24f, x + 24f, edge.toFloat(), brush)
    }
    block("今吃  Jinchi", 94, 88, 495, 42, 1)
    block(when (style) {
        PosterStyle.COVER -> "${data.rows.size} 项推荐"
        else -> "${style.label}  ${pageIndex + 1} / $total"
    }, 628, 98, 365, 32, 1, orange)
    if (guide) {
        block(data.title, 94, 163, 890, 58, 1)
        val pages = data.guidePages()
        val rows = pages[pageIndex]
        val chapter = rows.first().section.ifBlank { "推荐清单" }
        val continued = pageIndex > 0 && pages[pageIndex - 1].first().section == rows.first().section
        block(chapter + if (continued) " · 续" else "", 94, 252, 860, 38, 1, orange)
        val offset = pages.take(pageIndex).sumOf { it.size }
        rows.forEachIndexed { i, row ->
            val y = 390 + i * 208
            illustration(row.name, row.art, 66, y, 148)
            block("%02d".format(offset + i + 1), 236, y + 7, 84, 33, 1, orange)
            block(row.name, 318, y, 670, 43, 1)
            block(row.detail, 238, y + 69, 750, 33, 2)
            canvas.drawRect(78f, y + 178f, 1002f, y + 181f, brush)
        }
    } else {
        val pick = if (style == PosterStyle.PICKS) data.rows[pageIndex] else null
        val title = pick?.name ?: data.title
        block(title, 94, 182, 886, 78, 2)
        block(pick?.detail ?: data.caption, 94, 420, 442, 39, 5)
        val featured = pick ?: data.rows.first()
        illustration(featured.name, if (pick == null) data.art ?: featured.art else featured.art, 540, 390, 435)
        if (pick != null && data.title != title) block("《${data.title}》", 94, 716, 442, 32, 2, orange)
    }
    val bottom = page.height
    block("扫码查看", 86, bottom - 456, 425, 64, 1)
    block(data.source, 86, bottom - 332, 435, 35, 3, orange)
    block("今吃或微信扫一扫", 86, bottom - 155, 440, 36, 1)
    brush.isFilterBitmap = false
    brush.color = Color.WHITE
    canvas.drawBitmap(qr, null, Rect(554, bottom - 512, 1018, bottom - 48), brush)
    return page
}
