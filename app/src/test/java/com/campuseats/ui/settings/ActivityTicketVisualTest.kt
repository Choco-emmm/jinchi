package com.campuseats.ui.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import com.campuseats.campus.SharedActivity
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.ui.theme.CampusEatsTheme
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class ActivityTicketVisualTest {
    @get:Rule val rule = createComposeRule()

    @Test fun dark() = preview(true)
    @Test fun light() = preview(false)

    private fun preview(dark: Boolean) {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.of(2027, 1, 2)
        val activity = SharedActivity("食全食美", GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
            day.toEpochDay(), CampusMealSlot.LUNCH, day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli(),
            closed = false, points = listOf("广工三饭"))
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        ActivityShareTicket(activity, zone, "1月1日 21:06", "能否预订，请向商家核实")
                        SharePostcardPreviewCard("兰州启虎牛肉面（拉面·拌饭·饺子·南亭店）", "", days = 1)
                    }
                }
            }
        }
        rule.onNodeWithText("广工三饭").assertIsDisplayed()
        rule.onNodeWithText("1月2日 10:00").assertIsDisplayed()
        rule.runOnIdle {
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val file = File("build/reports/activity-ticket", if (dark) "dark.png" else "light.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            image.recycle()
        }
    }
}
