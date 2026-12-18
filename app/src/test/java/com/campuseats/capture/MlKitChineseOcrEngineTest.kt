package com.campuseats.capture

import android.net.Uri
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MlKitChineseOcrEngineTest {
    @Test
    fun privateAbsolutePathBecomesFileUriForMlKit() {
        val path = "/data/user/0/cn.choconote.jinchi.debug/files/meal_photos/meal-test.jpg"

        assertThat(inputImageUri(path)).isEqualTo(Uri.fromFile(File(path)))
        assertThat(inputImageUri(path).scheme).isEqualTo("file")
    }

    @Test
    fun pickerContentUriIsPreserved() {
        val uri = Uri.parse("content://com.example.photos/item/1")

        assertThat(inputImageUri(uri.toString())).isEqualTo(uri)
    }

    @Test
    fun explicitFileUriIsPreserved() {
        val uri = Uri.fromFile(File("/data/local/tmp/screenshot.jpg"))

        assertThat(inputImageUri(uri.toString())).isEqualTo(uri)
    }
}
