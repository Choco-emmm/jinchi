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
        PosterEntry(entry.field("name"), detail, entry.field("section"), entry.field("art").takeIf { it in foodPictures }
            ?: resolveFoodArt(FoodArtInput(item = entry.field("name"), dish = entry.field("dish"))).id)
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

private fun PosterEntry.pictureKey() = art?.takeIf { it in foodPictures }
    ?: resolveFoodArt(FoodArtInput(item = name)).id

internal fun posterArtKeys(entries: List<PosterEntry>): List<String> =
    entries.asSequence().map { it.pictureKey() }.filterNot { it == "food_g01_plate" }
        .distinct().take(3).toList().ifEmpty { listOf(entries.first().pictureKey()) }

// Same 52 × 48 smile and steam as the Jinchi app mark, drawn on the export canvas.
private fun Canvas.posterBrand(ink: Int) {
    save()
    translate(46f, 45f)
    scale(1.6f, 1.6f)
    val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 89, 46)
        strokeWidth = 3.5f
        strokeCap = Paint.Cap.ROUND
    }
    val bowl = Path().apply {
        moveTo(4f, 19f)
        quadTo(5f, 41f, 26f, 41f)
        quadTo(47f, 41f, 48f, 19f)
        close()
    }
    drawPath(bowl, pen)
    pen.color = ink
    pen.style = Paint.Style.STROKE
    drawPath(bowl, pen)
    drawPath(Path().apply {
        for (x in listOf(15f, 24f, 33f)) {
            moveTo(x, 13f)
            rQuadTo(-4f, -4f, 1f, -9f)
        }
        moveTo(20f, 44f)
        lineTo(32f, 44f)
        moveTo(18f, 26f)
        lineTo(18f, 28f)
        moveTo(34f, 26f)
        lineTo(34f, 28f)
        moveTo(22f, 30f)
        quadTo(26f, 36f, 30f, 30f)
    }, pen)
    restore()
}

internal fun renderPoster(
    context: Context, data: PosterContent, qr: Bitmap,
    style: PosterStyle = PosterStyle.COVER, pageIndex: Int = 0,
): Bitmap {
    val total = posterPageCount(data, style)
    require(pageIndex in 0 until total)
    val guide = style == PosterStyle.GUIDE
    val pages = if (guide) data.guidePages() else emptyList()
    val pick = if (style == PosterStyle.PICKS) data.rows[pageIndex] else null
    val rows = if (guide) pages[pageIndex] else if (pick != null) listOf(pick) else data.rows
    val height = if (guide) 960 + 192 * rows.size else 1440
    val page = Bitmap.createBitmap(1080, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(page)
    val ink = Color.rgb(52, 36, 25)
    val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    fun block(value: String, x: Int, y: Int, width: Int, size: Int, lines: Int, bold: Boolean = true,
              align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): Int {
        val pen = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size.toFloat()
            color = ink
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val text = value.replace(Regex("[\\p{Cntrl}]"), " ")
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, pen, width)
            .setAlignment(align).setMaxLines(lines).setIncludePad(false)
            .setEllipsize(TextUtils.TruncateAt.END).build()
        canvas.save()
        canvas.translate(x.toFloat(), y.toFloat())
        layout.draw(canvas)
        canvas.restore()
        return layout.height
    }
    fun illustration(key: String, x: Int, y: Int, size: Int) {
        context.getDrawable(foodPictures.getValue(key).drawable)?.apply {
            setBounds(x, y, x + size, y + size)
            draw(canvas)
        }
    }
    canvas.drawColor(Color.rgb(255, 206, 61))
    canvas.posterBrand(ink)
    block("今吃 Jinchi", 148, 56, 440, 43, 1)
    val count = if (style == PosterStyle.COVER) "${rows.size} 个推荐" else "${style.label}  ${pageIndex + 1} / $total"
    block(count, 600, 58, 430, 40, 1, align = Layout.Alignment.ALIGN_OPPOSITE)
    val titleBottom = 157 + block(data.title, 48, 157, 984, if (guide) 78 else 94, if (guide) 1 else 2)
    val artTop = titleBottom + 14
    val artEnd = if (guide) 492 else if (pick != null) 794 else 870
    val size = artEnd - artTop
    brush.color = Color.argb(36, 173, 88, 34)
    val tile = if (guide) 30 else 45
    val bands = size / tile
    val start = artTop + (size - bands * tile) / 2
    repeat(bands) { row ->
        val y = (start + row * tile).toFloat()
        for (x in (row % 2) * tile until 1080 step 2 * tile) {
            canvas.drawRect(x.toFloat(), y, x + tile.toFloat(), y + tile, brush)
        }
    }
    val keys = posterArtKeys(rows)
    val side = size * 2 / 3
    val center = if (keys.size == 2) 640 else 540
    keys.getOrNull(1)?.let { illustration(it, center - size / 2 - side / 2, artTop + size / 4, side) }
    keys.getOrNull(2)?.let { illustration(it, center + size / 2 - side / 2, artTop + size / 12, side) }
    illustration(keys.first(), center - size / 2, artTop, size)
    when {
        guide -> {
            val chapter = rows.first().section.ifBlank { "推荐清单" }
            val continued = pageIndex > 0 && pages[pageIndex - 1].first().section == rows.first().section
            block(chapter + if (continued) " · 续" else "", 48, 514, 984, 52, 1)
            val offset = pages.take(pageIndex).sumOf { it.size }
            rows.forEachIndexed { i, row ->
                val y = 600 + i * 192
                brush.color = Color.argb(75, 61, 36, 25)
                canvas.drawRect(48f, y.toFloat(), 1032f, y + 3f, brush)
                block("%02d".format(offset + i + 1), 48, y + 20, 88, 38, 1)
                block(row.name, 145, y + 16, 880, 46, 1)
                block(row.detail, 145, y + 82, 880, 36, 2, bold = false)
            }
        }
        pick != null -> {
            block(pick.name, 48, 806, 984, 57, 1)
            block(pick.detail, 48, 894, 984, 40, 3, bold = false)
        }
        else -> block(data.caption, 48, 910, 984, 45, 2)
    }

    val seam = height - 350f
    brush.color = ink
    brush.strokeWidth = 5f
    brush.pathEffect = DashPathEffect(floatArrayOf(17f, 12f), 0f)
    canvas.drawLine(48f, seam, 1032f, seam, brush)
    brush.pathEffect = null
    block(data.source, 48, height - 266, 640, 45, 2)
    block("扫码查看", 48, height - 124, 645, 39, 1, bold = false)
    brush.isFilterBitmap = false
    canvas.drawBitmap(qr, null, Rect(732, height - 326, 1032, height - 26), brush)
    return page
}
