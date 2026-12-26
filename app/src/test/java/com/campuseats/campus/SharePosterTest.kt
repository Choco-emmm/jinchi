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

    @Test fun blankImageAndArbitraryTextAreRejected() {
        assertNull(scanShareBitmap(Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)))
        assertTrue(runCatching { shareQr("私人电话") }.isFailure)
    }
}
