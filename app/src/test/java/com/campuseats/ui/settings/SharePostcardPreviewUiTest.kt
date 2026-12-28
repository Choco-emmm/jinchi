package com.campuseats.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.db.CatalogImport
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
class SharePostcardPreviewUiTest {
    @get:Rule val compose = createComposeRule()

    private val shop = RulePackChoice(
        "a", RulePackMerchant("面馆", "GROUP_BUY", ruleNote = "私人备注"), emptyList(),
        availableContacts = listOf(RulePackContact(phone = "123456", qrBase64 = "privateQR")),
        groups = listOf("群绑定"),
    )

    private fun render(dark: Boolean, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) { content() }
            }
        }
    }

    @Test fun narrowLightActivityCancelNeverGeneratesOrUploads() {
        var generated = 0
        var uploaded = 0
        var closed = false
        render(false) {
            SharePostcardDialog(
                "activity", false, {}, { closed = true },
                generate = { generated++; uploaded++; "code" }, copy = { error("unexpected copy") },
            ) {
                SharePostcardPreviewCard("面馆", "本场开团快照", days = 7)
                ShareDuration(7, true) {}
            }
        }
        compose.onNodeWithText("面馆").assertIsDisplayed()
        compose.onNodeWithText("本场开团快照").assertExists()
        compose.onNodeWithText("0 家", substring = true).assertDoesNotExist()
        compose.onNodeWithText("生成后 7 天 有效").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("取消").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(closed)
            assertEquals(0, generated)
            assertEquals(0, uploaded)
        }
    }

    @Test fun narrowDarkOptInSurvivesRetryAndCopyRetryReusesCode() {
        var attempts = 0
        var copies = 0
        var payload = ""
        var closed = false
        render(true) {
            var checked by remember { mutableStateOf(false) }
            var busy by remember { mutableStateOf(false) }
            SharePostcardDialog(
                checked, busy, { busy = it }, { closed = true },
                generate = {
                    attempts++
                    if (attempts == 1) error("offline")
                    payload = batchPostcardEntries(listOf(shop), emptyMap(), if (checked) setOf("a") else emptySet()).toString()
                    "code"
                },
                copy = { copies++; if (copies == 1) error("clipboard unavailable") },
            ) {
                SharePostcardPreviewCard("面馆", "我的配置", 1, 7)
                ShopContactChoice(shop, checked, !busy) { checked = it }
            }
        }
        val toggle = compose.onNodeWithText("附上面馆的文字联系方式")
        toggle.performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText("123456").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("share_confirm").performClick()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText("复制失败，请重试。").assertIsDisplayed()
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle {
            assertTrue(closed)
            assertEquals(2, attempts)
            assertEquals(2, copies)
            assertTrue(payload.contains("123456"))
            assertFalse(payload.contains("privateQR"))
        }
    }

    @Test fun qrOnlyHasNoOptInAndPublicReferenceIgnoresStaleConsent() {
        val qrOnly = shop.copy(availableContacts = listOf(RulePackContact(qrBase64 = "privateQR")))
        render(false) { ShopContactChoice(qrOnly, false, true) {} }
        compose.onNode(isToggleable()).assertDoesNotExist()
        val ref = CatalogImport("work", "entry", "b", 1, "", "", "", "", "privateSnapshot")
        val payload = batchPostcardEntries(
            listOf(shop, shop.copy(id = "b")), mapOf("b" to ref), setOf("b"),
        ).toString()
        listOf("123456", "privateQR", "私人备注", "群绑定", "privateSnapshot").forEach {
            assertFalse(payload.contains(it))
        }
        assertTrue(payload.contains("\"includeContacts\":false"))
    }
}
