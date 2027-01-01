package com.campuseats.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.campuseats.campus.CatalogEntry
import com.campuseats.campus.CatalogMerchant
import com.campuseats.campus.CatalogWork
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.update.AppVersion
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

    @Test fun narrowPublicPostcardPreviewsOnlySelectedRowsInAuthorOrder() {
        val work = CatalogWork(
            "w", "大学", "校区", "东门的午餐和下午茶", "小橘", "全本介绍", 2, 1L, 1, AppVersion.current,
            merchants = listOf(CatalogMerchant("a", "米饭"), CatalogMerchant("b", "云吞面")),
            items = listOf(CatalogEntry("b", "云吞面", publicIntro = "手工鲜虾馅")),
            recommendations = listOf(ListRecommendation(id = "c", name = "可颂")),
            entryOrder = listOf("m:1", "r:c", "m:0"),
        )
        var whole by mutableStateOf(false)
        render(true) {
            SharePostcardDialog(whole, false, {}, {}, { error("no upload") }, {}, publicLayout = true) {
                PublicPostcard(work, null, if (whole) emptySet() else setOf("b"))
                ShareCheck("分享整份食单", whole, true) { whole = it }
            }
        }
        compose.onNodeWithText("今吃 Jinchi").assertExists()
        compose.onNodeWithText("同学推荐").assertDoesNotExist()
        compose.onNodeWithText("云吞面").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("手工鲜虾馅").assertExists()
        compose.onNodeWithText("可颂").assertDoesNotExist()
        compose.onNodeWithText("米饭").assertDoesNotExist()
        compose.onNodeWithText("全本介绍").assertDoesNotExist()
        compose.onNodeWithText("分享整份食单").performScrollTo().performClick()
        compose.onNodeWithText("全本介绍").assertExists()
        compose.onNodeWithText("云吞面").assertExists()
        compose.onNodeWithText("可颂").assertExists()
        compose.onNodeWithText("米饭").assertExists()
        compose.onNodeWithText("取消").assertIsDisplayed()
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
        compose.onNodeWithText("有效期").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("7 天").performScrollTo().assertIsSelected()
        compose.onNodeWithText("生成后", substring = true).assertDoesNotExist()
        compose.onNodeWithText("取消").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(closed)
            assertEquals(0, generated)
            assertEquals(0, uploaded)
        }
    }

    @Test fun localShopOnlyOffersSourceSelectionWhenPublicOriginalExists() {
        val imported = CatalogImport("w", "entry", "a", 1, "", "", "午饭", "小橘", "")
        var selected by mutableStateOf<CatalogImport?>(null)
        render(true) {
            ShopShareSource(listOf(imported), selected, true) { selected = it }
        }
        compose.onNodeWithText("本机资料").assertIsSelected()
        compose.onNodeWithText("公开原版 · 小橘《午饭》").performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(imported, selected) }
        compose.onNodeWithText("本机资料").performClick()
        compose.runOnIdle { assertNull(selected) }
    }

    @Test fun narrowDarkOptInSurvivesRetryAndCopyRetryReusesCode() {
        var attempts = 0
        var copies = 0
        var payload = ""
        var closed = false
        render(true) {
            var checked by remember { mutableStateOf(emptySet<PostcardContact>()) }
            var busy by remember { mutableStateOf(false) }
            SharePostcardDialog(
                checked, busy, { busy = it }, { closed = true },
                generate = {
                    attempts++
                    if (attempts == 1) error("offline")
                    payload = batchPostcardEntries(listOf(shop), emptyMap(), checked).toString()
                    "code"
                },
                copy = { copies++; if (copies == 1) error("clipboard unavailable") },
            ) {
                SharePostcardPreviewCard("面馆", "我的配置", 1, 7)
                ShopContactChoice(shop, checked, !busy) { checked = it }
            }
        }
        val toggle = compose.onNodeWithText("电话 · 123456")
        toggle.performScrollTo().assertIsOff().performClick()
        toggle.performScrollTo().assertIsOn()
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

    @Test fun contactConsentIsPerShopAndPerFieldAndNeverFollowsAnEditedValue() {
        val a = shop.copy(availableContacts = listOf(
            RulePackContact(phone = "123456", wechatId = "secret_handle", joinInstructions = "private_notes", qrBase64 = "privateQR"),
            RulePackContact(wechatId = "second_handle"),
        ))
        val b = a.copy(id = "b")
        var chosen by mutableStateOf(emptySet<PostcardContact>())
        render(false) { ShopContactChoice(a, chosen, true) { chosen = it } }
        compose.onNodeWithText("微信 · secret_handle").assertIsOff()
        compose.onNodeWithText("入群说明 · private_notes").assertIsOff()
        compose.onNodeWithText("电话 · 123456").assertIsOff().performClick()
        compose.onNodeWithText("微信 · second_handle").assertIsOff().performClick()
        compose.runOnIdle {
            assertEquals(listOf(RulePackContact(phone = "123456"), RulePackContact(wechatId = "second_handle")),
                a.postcardSnapshot(chosen).contacts)
            assertTrue(b.postcardSnapshot(chosen).contacts.isEmpty())
            val edited = a.copy(availableContacts = listOf(RulePackContact(phone = "456789")))
            assertTrue(edited.postcardSnapshot(chosen).contacts.isEmpty())
            val payload = batchPostcardEntries(listOf(a, b), emptyMap(), chosen).toString()
            assertTrue(payload.contains("123456"))
            assertTrue(payload.contains("second_handle"))
            listOf("secret_handle", "private_notes", "privateQR", "群绑定").forEach { assertFalse(payload.contains(it)) }
        }
    }

    @Test fun qrOnlyHasNoOptInAndPublicReferenceIgnoresStaleConsent() {
        val qrOnly = shop.copy(availableContacts = listOf(RulePackContact(qrBase64 = "privateQR")))
        render(false) { ShopContactChoice(qrOnly, emptySet(), true) {} }
        compose.onNode(isToggleable()).assertDoesNotExist()
        val ref = CatalogImport("work", "entry", "b", 1, "", "", "", "", "privateSnapshot")
        val payload = batchPostcardEntries(
            listOf(shop, shop.copy(id = "b")), mapOf("b" to ref), shop.copy(id = "b").contactOptions().toSet(),
        ).toString()
        listOf("123456", "privateQR", "私人备注", "群绑定", "privateSnapshot").forEach {
            assertFalse(payload.contains(it))
        }
        assertTrue(payload.contains("\"includeContacts\":false"))
    }
}
