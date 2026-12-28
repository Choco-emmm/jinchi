package com.campuseats.ui.merchant

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.junit4.createComposeRule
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
import java.io.File

/** 商家目录视觉证据：Robolectric 原生绘制 360dp 浅色首屏。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class MerchantDirectoryVisualProofTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val profiles = listOf(
        TestFixtures.merchantProfile(
            id = "m-1", name = "卷满满", supplyMode = SupplyMode.DELIVERY,
            stance = MerchantStance.FAVORITE,
        ),
        TestFixtures.merchantProfile(
            id = "m-2", name = "三饭二楼烧腊", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.TO_EXPLORE,
        ),
        TestFixtures.merchantProfile(
            id = "m-3", name = "山姆代购小分队", supplyMode = SupplyMode.ONLINE_BAKERY,
            stance = MerchantStance.NEUTRAL,
        ),
        TestFixtures.merchantProfile(
            id = "m-4", name = "楼下便利店", supplyMode = SupplyMode.RETAIL_BRAND,
            stance = MerchantStance.NEUTRAL,
        ),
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
    fun directoryLight360() {
        lateinit var view: View
        composeRule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                CampusEatsTheme(darkTheme = false) {
                    var filter by remember { mutableStateOf(MerchantFilter()) }
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()) {
                        MerchantDirectory(
                            merchants = profiles,
                            groups = emptyList(),
                            filter = filter,
                            onFilterChange = { filter = it },
                            onCreateMerchant = {},
                            onOpenDetail = {},
                            onLaunchPreferred = {},
                            onEditMerchant = {},
                            onCreateGroup = {},
                            onDeleteGroup = {},
                            preferredSchool = "广东工业大学",
                            preferredCampus = "大学城校区",
                        )
                    }
                    }
                }
            }
        }
        capture(view, "directory-light-360")
    }
}