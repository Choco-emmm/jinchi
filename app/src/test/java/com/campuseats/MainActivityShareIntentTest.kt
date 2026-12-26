package com.campuseats

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.text.SpannableString
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityShareIntentTest {

    private val app get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun shareLinksOnlyAcceptAValidSingleCode() {
        val code = "P" + "b".repeat(22)
        fun received(url: String) = extractSharedText(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        assertThat(received("jinchi://share/$code")).isEqualTo(code)
        assertThat(received("jinchi://share/$code?message=bad")).isNull()
        assertThat(received("jinchi://share/extra/$code")).isNull()
        assertThat(received("jinchi://share/bad")).isNull()
        assertThat(received("jinchi://other/$code")).isNull()
    }

    @Test
    fun manifestReceivesTextSingleImageAndMultipleImagesButNotZipBackups() {
        val textShare = Intent(Intent.ACTION_SEND).setType("text/plain")
        val singleImage = Intent(Intent.ACTION_SEND).setType("image/png")
        val multiImage = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg")
        val zipBackup = Intent(Intent.ACTION_SEND).setType("application/zip")

        for (intent in listOf(textShare, singleImage, multiImage)) {
            val handlers = app.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            assertThat(handlers.map { it.activityInfo.name }).contains(MainActivity::class.java.name)
        }
        val zipHandlers = app.packageManager.queryIntentActivities(zipBackup, PackageManager.MATCH_DEFAULT_ONLY)
        assertThat(zipHandlers.map { it.activityInfo.name }).doesNotContain(MainActivity::class.java.name)
    }

    @Test
    fun extractsSharedTextFromStringAndCharSequenceOnlyForTextMime() {
        val plain = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "  老张轻食 开团啦  ")
        val spannable = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, SpannableString("半糖烘焙 11:30 截单"))
        val blank = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "   ")
        val json = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_TEXT, "{}")
        val zip = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_TEXT, "backup")

        assertThat(extractSharedText(plain)).isEqualTo("老张轻食 开团啦")
        assertThat(extractSharedText(spannable)).isEqualTo("半糖烘焙 11:30 截单")
        assertThat(extractSharedText(blank)).isNull()
        assertThat(extractSharedText(json)).isNull()
        assertThat(extractSharedText(zip)).isNull()
    }

    @Test
    fun extractsSingleMultiAndClipDataImagesWhileIgnoringNonImageIntents() {
        val first = Uri.parse("content://example.test/images/1.png")
        val second = Uri.parse("content://example.test/images/2.png")

        val single = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, first)
        val multi = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setType("image/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(second, first, second))
        val clipSingle = Intent(Intent.ACTION_SEND).setType("image/png").apply {
            clipData = ClipData.newRawUri("img", first)
        }
        val clipMulti = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").apply {
            clipData = ClipData.newRawUri("img", first).apply { addItem(ClipData.Item(second)) }
        }
        val json = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, first)
        val zip = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, first)

        assertThat(extractSharedImages(single)).containsExactly(first.toString())
        assertThat(extractSharedImages(multi)).containsExactly(second.toString(), first.toString()).inOrder()
        assertThat(extractSharedImages(clipSingle)).containsExactly(first.toString())
        assertThat(extractSharedImages(clipMulti)).containsExactly(first.toString(), second.toString()).inOrder()
        assertThat(extractSharedImages(json)).isEmpty()
        assertThat(extractSharedImages(zip)).isEmpty()
    }
}
