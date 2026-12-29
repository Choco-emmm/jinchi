package com.campuseats.ui.meal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.text.StaticLayout
import android.text.TextPaint
import com.campuseats.core.Money
import com.campuseats.storage.ReviewSummary

internal val ReviewSummary.journalTitle get() = "${period.label}饮食手账"

internal object JournalLongPosterRenderer {
    private const val WIDTH = 900
    private const val INK = 0xff253d36.toInt()
    private const val ACCENT = 0xffaa4023.toInt()

    // Only aggregate display names may cross the boundary. Skip contact and price-like labels.
    private val privateLabel = Regex(
        """群|备注|联系|电话|手机|微信|微号|vx|wechat|qq|@|https?://|(?:\d[\s-]*){7}|[¥￥$€£]|\d\s*(?:元|块|圆|rmb)|\d+\.\d{2}""",
        RegexOption.IGNORE_CASE,
    )

    internal fun lines(summary: ReviewSummary, hideAmounts: Boolean): List<String> = with(summary) {
        buildList {
            add(journalTitle)
            add(periodLabel)
            if (eatenCount > 0) add("已记餐数  $eatenCount")
            if (!hideAmounts) {
                spentCents?.let { add("已记支出  ${Money.formatYuan(it)}") }
                averageCents?.let { add("单餐均价  ${Money.formatYuan(it)}") }
                mealSpentCents?.let { add("用餐  ${Money.formatYuan(it)}") }
                purchaseSpentCents?.let { add("采购  ${Money.formatYuan(it)}") }
                consumedValueCents?.let { add("库存消耗参考价值（不计入总支出）  ${Money.formatYuan(it)}") }
            }
            if (unknownCount > 0) add("价格未知  $unknownCount")
            if (giftedCount > 0) add("赠送  $giftedCount")
            if (depletedPantryCount > 0) add("清空囤货  $depletedPantryCount 件")
            fun section(title: String, rows: List<String>) {
                val safe = rows.filterNot(privateLabel::containsMatchIn)
                if (safe.isNotEmpty()) {
                    add("◆  $title")
                    addAll(safe)
                }
            }
            section("新发现的店", newMerchants.take(3).map { it.name })
            section("常吃商家", merchants.take(6).map { "${it.name}  ·  ${it.count} 次" })
            section("常吃单品", dishes.take(6).map { "${it.name}  ·  ${it.count} 次" })
            section("餐段来源", slots.take(6).map { "${it.label}  ·  ${it.count} 次" })
        }
    }

    internal fun layouts(lines: List<String>) = lines.mapIndexed { index, line ->
        val heading = line.startsWith("◆")
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = when {
                index == 0 -> 76f
                heading -> 48f
                else -> 43f
            }
            color = if (heading) ACCENT else INK
            isFakeBoldText = heading || index == 0
        }
        StaticLayout.Builder.obtain(line, 0, line.length, paint, WIDTH - 120).build()
    }

    fun render(lines: List<String>): Bitmap {
        val blocks = layouts(lines)
        val height = 292 + blocks.sumOf { it.height + 20 }
        require(height in 1..16000)
        val bitmap = Bitmap.createBitmap(WIDTH, height.coerceAtLeast(1050), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xfffff6e4.toInt())
        canvas.translate(60f, 32f)
        drawBowl(canvas)
        canvas.translate(0f, 196f)
        for (block in blocks) {
            block.draw(canvas)
            canvas.translate(0f, block.height + 20f)
        }
        return bitmap
    }

    fun drawBowl(canvas: Canvas) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xffffd38a.toInt()
        canvas.drawCircle(90f, 90f, 90f, paint)
        paint.color = INK
        paint.strokeWidth = 6f
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(98f, 95f, 135f, 28f, paint)
        canvas.drawLine(110f, 95f, 153f, 36f, paint)
        paint.color = 0xffffffff.toInt()
        canvas.drawCircle(76f, 89f, 36f, paint)
        paint.color = ACCENT
        canvas.drawArc(23f, 36f, 157f, 148f, 0f, 180f, true, paint)
        canvas.drawLine(68f, 148f, 112f, 148f, paint)
    }
}
