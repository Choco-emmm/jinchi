package com.campuseats.ui.lists

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.ui.theme.CampusEatsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class FoodListTemporaryFlipUiTest {
    @get:Rule val compose = createComposeRule()

    private val draft = CampusListDraft(
        id = "list",
        name = "午餐",
        author = "",
        note = "",
        merchants = mapOf(
            "1" to RulePackMerchant("本地饭团", "CAMPUS_GROUP_MEAL", ruleNote = "通常十一点截单"),
            "2" to RulePackMerchant("隐藏商家", "ON_SITE"),
        ),
        recommendations = listOf(ListRecommendation(id = "1", name = "未导入的米粉")),
    )
    private val imports = mutableListOf<String>()

    private fun show(dark: Boolean, keys: Set<String>) {
        compose.setContent {
            CampusEatsTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                    var open by remember { mutableStateOf(true) }
                    if (open) {
                        FoodListTemporaryFlipSheet(
                            draft = draft,
                            visibleApplicableKeys = keys,
                            onDismiss = { open = false },
                            onImportMerchant = { imports.add(it.entryKey) },
                        )
                    } else {
                        Button(onClick = { open = true }) { Text(draft.name) }
                    }
                }
            }
        }
    }

    private fun visible(label: String) =
        compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()

    @Test
    fun emptyScopeShowsNoFallbackOrActions() {
        show(false, emptySet())
        visible("当前食单范围内没有可翻的条目")
        compose.onNodeWithText("就吃这个").assertDoesNotExist()
        compose.onNodeWithText("导入商家资料").assertDoesNotExist()
        visible("返回食单").performClick()
        compose.onNodeWithText("午餐").assertIsDisplayed()
    }

    @Test fun lightLargeFont() = checkMixedSession(false)

    @Test fun darkLargeFont() = checkMixedSession(true)

    private fun checkMixedSession(dark: Boolean) {
        show(dark, setOf("m:1", "r:1"))
        val names = mutableSetOf<String>()
        repeat(2) {
            visible("今日开团情况未知")
            compose.onNodeWithText("隐藏商家").assertDoesNotExist()
            val merchant = compose.onAllNodesWithText("本地饭团").fetchSemanticsNodes().isNotEmpty()
            val name = if (merchant) "本地饭团" else "未导入的米粉"
            visible(name)
            names.add(name)
            visible("就吃这个").performClick()
            visible("已暂选，退出即清除。未下单、未记餐。")
            compose.runOnIdle { assertTrue(imports.isEmpty()) }
            visible("再翻一张").performClick()
        }
        assertEquals(setOf("本地饭团", "未导入的米粉"), names)
        visible("就吃这个").performClick()
        visible("返回食单").performClick()
        compose.onNodeWithText("午餐").performClick()
        visible("就吃这个")
        compose.runOnIdle { assertTrue(imports.isEmpty()) }
        visible("导入商家资料").performClick()
        compose.runOnIdle { assertEquals(1, imports.size) }
    }
}
