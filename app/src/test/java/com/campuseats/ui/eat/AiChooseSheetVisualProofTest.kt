package com.campuseats.ui.eat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import com.campuseats.recommend.CandidateBucket
import com.campuseats.recommend.DailyRecommendationResult
import com.campuseats.recommend.LastAiRecommendation
import com.campuseats.recommend.RecommendSlot
import com.campuseats.recommend.RecommendedMerchant
import com.campuseats.recommend.RecommendationSource
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.TemporaryStatus
import com.campuseats.testutil.TestFixtures
import com.campuseats.ui.theme.CampusEatsTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId

/**
 * A06「AI 帮我选」面板视觉证据：浅色 / 深色、窄屏 / 大字。
 * 面板主体复用 [DailyRecommendationSection]，结果含来源徽章、理由、历史召回与再推荐入口。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class AiChooseSheetVisualProofTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedEpoch = 1_760_000_000_000L
    private lateinit var view: View

    private fun coordinator(): DailyRecommendationCoordinator {
        val profile = TestFixtures.merchantProfile(
            id = "m1",
            name = "泰式打抛饭",
            stance = MerchantStance.FAVORITE,
        )
        val result = DailyRecommendationResult(
            items = listOf(
                RecommendedMerchant(
                    profile = profile,
                    slot = RecommendSlot.SAFE,
                    badge = "稳妥复购",
                    reason = "三饭二楼，12 元就能吃到肉和煎蛋",
                    bucket = CandidateBucket.SAFE,
                ),
            ),
            source = RecommendationSource.AI,
            fallbackNotice = null,
        )
        val lastAi = LastAiRecommendation(
            generatedAtEpochMillis = fixedEpoch,
            demandSnapshot = "想吃辣",
            items = listOf(
                RecommendedMerchant(
                    profile = TestFixtures.merchantProfile(id = "m2", name = "麻辣香锅"),
                    slot = RecommendSlot.SAFE,
                    badge = "稳妥复购",
                    reason = "回购辣香锅",
                    bucket = CandidateBucket.SAFE,
                ),
            ),
        )
        return DailyRecommendationCoordinator(
            runner = { _, _, _, _ -> result },
            localRunner = { result },
            onDirty = {},
            scope = TestScope(UnconfinedTestDispatcher()),
            slot = null,
            recallSnapshot = { lastAi },
        ).apply {
            this.result = result
            this.lastAi = lastAi
            this.aiAvailable = true
        }
    }

    @Test
    fun aiChooseSheet_visualProof() {
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                    AiChooseSheetContent("今天午餐") {
                        DailyRecommendationSection(
                            coordinator = coordinator(),
                            activeStatuses = emptyList(),
                            onOpenProfile = {},
                            onMerchantClick = {},
                            zoneId = zone,
                        )
                    }
                }
            }
        }
        capture("light-result")
        composeRule.onNodeWithText("泰式打抛饭").assertIsDisplayed()
        composeRule.runOnIdle { dark = true }
        capture("dark-result")
    }

    @Test
    fun aiChooseSheet_narrowLargeTextVisualProof() {
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.6f)) {
                    Surface(
                        Modifier
                            .width(320.dp)
                            .background(MaterialTheme.colorScheme.surface),
                    ) {
                        AiChooseSheetContent("今天午餐") {
                            DailyRecommendationSection(
                                coordinator = coordinator(),
                                activeStatuses = emptyList(),
                                onOpenProfile = {},
                                onMerchantClick = {},
                                zoneId = zone,
                            )
                        }
                    }
                }
            }
        }
        capture("narrow-large-light")
        composeRule.onNodeWithText("泰式打抛饭").assertIsDisplayed()
        composeRule.runOnIdle { dark = true }
        capture("narrow-large-dark")
    }

    private fun capture(name: String) {
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val target = File("build/reports/ai-choose/$name.png")
            target.parentFile.mkdirs()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }
}
