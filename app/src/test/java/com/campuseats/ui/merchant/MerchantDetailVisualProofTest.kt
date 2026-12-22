package com.campuseats.ui.merchant

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.TestFixtures
import com.campuseats.ui.theme.CampusEatsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File

/**
 * A12 商家详情与编辑器视觉证据：Robolectric 原生绘制浅色 / 深色、360 / 320 dp。
 * 截图落到 build/reports/merchant-detail/，再由汇报流程复制到 s475-proof/489/。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class MerchantDetailVisualProofTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val detailProfile = TestFixtures.merchantProfile(
        id = "m-1",
        name = "卷满满",
        aliases = listOf("卷饼团"),
        supplyMode = SupplyMode.DELIVERY,
        stance = MerchantStance.FAVORITE,
        noteUrl = "https://example.com/menu",
    )

    private fun capture(view: View, name: String) {
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val target = File("build/reports/merchant-detail/$name.png")
            target.parentFile.mkdirs()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    @Test
    fun detailLight360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                MerchantDetailScreen(
                    profile = detailProfile,
                    onBack = {},
                    onEdit = {},
                    onUpdateStance = {},
                    onToggleArchive = {},
                    onSoftDelete = {},
                    onLaunchChannel = {},
                    onLaunchNoteUrl = {},
                )
            }
        }
        capture(view, "detail-light-360")
        composeRule.runOnIdle { dark = true }
        capture(view, "detail-dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun detailLight320_andDark320() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                MerchantDetailScreen(
                    profile = detailProfile,
                    onBack = {},
                    onEdit = {},
                    onUpdateStance = {},
                    onToggleArchive = {},
                    onSoftDelete = {},
                    onLaunchChannel = {},
                    onLaunchNoteUrl = {},
                )
            }
        }
        capture(view, "detail-light-320")
        composeRule.runOnIdle { dark = true }
        capture(view, "detail-dark-320")
    }

    @Test
    fun editorLight360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                MerchantEditorScreen(
                    existingProfile = detailProfile,
                    initialSupplyMode = SupplyMode.DELIVERY,
                    groups = emptyList(),
                    onBack = {},
                    onCreateGroupInline = { _, _ -> },
                    onSave = {},
                )
            }
        }
        capture(view, "editor-light-360")
        composeRule.runOnIdle { dark = true }
        capture(view, "editor-dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun editorLight320_andDark320() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                MerchantEditorScreen(
                    existingProfile = detailProfile,
                    initialSupplyMode = SupplyMode.DELIVERY,
                    groups = emptyList(),
                    onBack = {},
                    onCreateGroupInline = { _, _ -> },
                    onSave = {},
                )
            }
        }
        capture(view, "editor-light-320")
        composeRule.runOnIdle { dark = true }
        capture(view, "editor-dark-320")
    }
}
