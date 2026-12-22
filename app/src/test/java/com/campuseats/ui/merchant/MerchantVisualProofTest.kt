package com.campuseats.ui.merchant

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import com.campuseats.storage.MerchantFilter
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
 * A11 商家列表视觉证据：Robolectric 原生绘制浅色 / 深色、360 / 320 dp 首屏。
 * 截图落到 build/reports/merchants/，再由汇报流程复制到 s475-proof/488/。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class MerchantVisualProofTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun profile(
        id: String,
        name: String,
        supplyMode: SupplyMode,
        stance: MerchantStance,
        aliases: List<String> = emptyList(),
    ) = TestFixtures.merchantProfile(
        id = id,
        name = name,
        aliases = aliases,
        supplyMode = supplyMode,
        stance = stance,
    )

    private val merchants = listOf(
        profile("m1", "卷满满", SupplyMode.DELIVERY, MerchantStance.FAVORITE, aliases = listOf("卷饼团")),
        profile("m2", "深夜粥铺", SupplyMode.DELIVERY, MerchantStance.TO_EXPLORE, aliases = listOf("皮蛋瘦肉粥")),
        profile("m3", "山姆零食拼团", SupplyMode.ONLINE_BAKERY, MerchantStance.NEUTRAL, aliases = listOf("山姆拼团")),
        profile("m4", "麦香早餐车", SupplyMode.CAMPUS_GROUP_MEAL, MerchantStance.TO_EXPLORE),
        profile("m5", "农心食品", SupplyMode.RETAIL_BRAND, MerchantStance.FAVORITE),
        profile("m6", "焙友面包房", SupplyMode.ONLINE_BAKERY, MerchantStance.TO_EXPLORE),
    )

    private fun capture(view: View, name: String) {
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val target = File("build/reports/merchants/$name.png")
            target.parentFile.mkdirs()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    @Test
    fun light360_andDark360() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                MerchantListScreen(
                    merchants = merchants,
                    groups = emptyList(),
                    filter = MerchantFilter(),
                    onFilterChange = {},
                    onCreateMerchant = {},
                    onOpenDetail = {},
                    onLaunchPreferred = {},
                    onEditMerchant = {},
                    onCreateGroup = {},
                    onDeleteGroup = {},
                    showTopBar = false,
                )
            }
        }
        capture(view, "light-360")
        composeRule.runOnIdle { dark = true }
        capture(view, "dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun light320_andDark320() {
        lateinit var view: View
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                MerchantListScreen(
                    merchants = merchants,
                    groups = emptyList(),
                    filter = MerchantFilter(),
                    onFilterChange = {},
                    onCreateMerchant = {},
                    onOpenDetail = {},
                    onLaunchPreferred = {},
                    onEditMerchant = {},
                    onCreateGroup = {},
                    onDeleteGroup = {},
                    showTopBar = false,
                )
            }
        }
        capture(view, "light-320")
        composeRule.runOnIdle { dark = true }
        capture(view, "dark-320")
    }
}
