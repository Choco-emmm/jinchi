package com.campuseats.campus

import android.graphics.Bitmap
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharePosterTest {
    @Test fun onlyEntryInQrAndReadableInsideLongTitlePoster() {
        for (prefix in "PMRSBIA") {
            val code = prefix + "x".repeat(22)
            val qr = shareQr(code)
            val pixels = IntArray(qr.width * qr.height)
            qr.getPixels(pixels, 0, qr.width, 0, 0, qr.width, qr.height)
            val raw = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(
                RGBLuminanceSource(qr.width, qr.height, pixels)))).text
            assertEquals(SHARE_URL + code, raw)
            val page = renderPoster(RuntimeEnvironment.getApplication(),
                PosterContent("泰岛蛋".repeat(30), "三饭二楼".repeat(30), "食单作者".repeat(30)), qr)
            assertEquals(code, scanShareBitmap(page))
            assertEquals(code, scanShareBitmap(Bitmap.createScaledBitmap(page, 540, 720, true)))
        }
    }

    @Test fun guideGroupsInterleavedChaptersAndAllFormatsScanAtHalfSize() {
        val code = "P" + "x".repeat(22)
        val qr = shareQr(code)
        val data = PosterContent("新生攻略", "周末", "作者", entries = (1..11).map {
            PosterEntry("店$it", "推荐".repeat(50), if (it % 2 == 0) "晚餐" else "午餐")
        }, chapters = listOf("晚餐", "午餐"))
        assertEquals(listOf("店2", "店4", "店6", "店8", "店10"), data.guidePages().first().map { it.name })
        assertEquals(11, data.guidePages().flatten().distinct().size)
        assertEquals(3, posterPageCount(data, PosterStyle.GUIDE))
        assertEquals(11, posterPageCount(data, PosterStyle.PICKS))
        PosterStyle.entries.forEach { style ->
            val page = renderPoster(RuntimeEnvironment.getApplication(), data, qr, style, posterPageCount(data, style) - 1)
            assertEquals(code, scanShareBitmap(Bitmap.createScaledBitmap(page, 540, page.height / 2, true)))
            page.recycle()
        }
    }

    @Test fun posterUsesOnlySafeOverviewFields() = kotlinx.coroutines.runBlocking {
        val code = "P" + "x".repeat(22)
        val service = CampusListService { path, body, token ->
            assertEquals("shares/overview", path)
            assertEquals(setOf("code"), body.keys)
            assertNull(token)
            kotlinx.serialization.json.Json.decodeFromString<kotlinx.serialization.json.JsonObject>(
                """{"private":true,"sections":["正餐"],"entries":[
                    {"name":"小店","section":"正餐","price":"12元","location":"东门",
                    "contacts":"隐藏电话","note":"隐藏备注","author":"隐藏作者","campus":"隐藏校区"}
                ]}"""
            )
        }
        val content = service.posterContent(code)
        assertEquals("12元 · 东门", content.rows.single().detail)
        assertEquals(listOf("正餐"), content.chapters)
        assertFalse(content.toString().contains("隐藏"))
    }

    @Test fun collageUsesDistinctSharedDishesBeforeGenericPlaceholders() {
        val rows = listOf(PosterEntry("店1", ""), PosterEntry("手作贝果", ""), PosterEntry("手作贝果", ""),
            PosterEntry("云吞", ""), PosterEntry("可颂", ""), PosterEntry("面包", ""))
        val pictures = posterArtKeys(rows)
        assertEquals(3, pictures.distinct().size)
        assertFalse("food_g01_plate" in pictures)
        assertEquals(1, posterArtKeys(rows.take(1)).size)
    }

    @Test fun samplePosterExportsHaveReadableCodes() {
        val code = "P" + "x".repeat(22)
        val data = PosterContent("大学城觅食小记", "泰式打抛饭 · 招牌云吞面 · 手作贝果", "自由基 · 大学城校区",
            entries = listOf(
                PosterEntry("泰式打抛饭", "三饭二楼 · 12 元 · 现炒的罗勒很香，记得加一个流心煎蛋。", "日常正餐"),
                PosterEntry("招牌云吞面", "一饭南门 · 13 元 · 虾籽汤底，推荐加一份青菜。", "日常正餐"),
                PosterEntry("手作贝果", "东门 · 8 元 · 外脆内软，周末有肉桂限定。", "日常正餐"),
                PosterEntry("番茄牛腩饭", "一饭二楼 · 15 元 · 番茄微酸，拌饭刚刚好。", "日常正餐"),
                PosterEntry("三明治", "小卖部旁 · 9 元 · 赶课时可以顺路带走。", "日常正餐"),
            ))
        val dir = java.io.File("build/reports/food-posters").apply { mkdirs() }
        PosterStyle.entries.forEach { style ->
            val page = renderPoster(RuntimeEnvironment.getApplication(), data, shareQr(code), style, 0)
            assertEquals(code, scanShareBitmap(page))
            assertEquals(code, scanShareBitmap(Bitmap.createScaledBitmap(page, 540, page.height / 2, true)))
            assertEquals(android.graphics.Color.rgb(255, 249, 236), page.getPixel(10, 10))
            assertEquals(android.graphics.Color.rgb(255, 220, 111), page.getPixel(540, 165))
            dir.resolve("${style.name}.png").outputStream().use {
                assertTrue(page.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            page.recycle()
        }
    }

    @Test fun blankImageAndArbitraryTextAreRejected() {
        assertNull(scanShareBitmap(Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)))
        assertTrue(runCatching { shareQr("私人电话") }.isFailure)
    }
}
