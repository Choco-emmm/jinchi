package com.campuseats

import com.campuseats.campus.*
import org.junit.Assert.*
import org.junit.Test

class SharePosterDeviceTest {
    @Test fun sharedPngIsReadableThroughGrantedContentUri() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val code = "S" + "y".repeat(22)
        val page = renderPoster(context, PosterContent("朋友的分享", "", "私人分享"), shareQr(code))
        val send = com.campuseats.ui.settings.posterIntent(context, page, com.campuseats.core.SystemClock())
        assertEquals("image/png", send.type)
        assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
        val uri = requireNotNull(send.clipData).getItemAt(0).uri!!
        assertEquals("content", uri.scheme)
        assertEquals(code, scanShareImage(context, uri))
    }

}
