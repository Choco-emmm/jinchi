package com.campuseats.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.backup.AndroidBackupDocumentStore
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.MessageAccessAdvice
import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChannel
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.settings.RulePackExportScreen
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RulePackExportUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun savingRevisionKeepsExistingPhotoAndMultiWordTheme() {
        val merchant = RulePackMerchant("饭团", "CAMPUS_GROUP_MEAL")
        val draft = CampusListDraft(
            "draft", "午餐", "甲", "", mapOf("entry" to merchant),
            workId = "work", baseVersion = 1, themes = listOf("校园 午餐"),
            cover = ListCover(kind = "PHOTO", image = "YWJj"),
        )
        var saved: CampusListDraft? = null
        compose.setThemedContent {
            RulePackExportScreen(
                draft.resume(RulePackCatalog(emptyList(), 1L)), onCancel = {}, onSave = {}, onShare = {},
                draft = draft, onSaveDraft = { saved = it },
            )
        }
        compose.onNodeWithText("保存草稿").performScrollTo().performClick()
        compose.runOnIdle { assertThat(saved).isEqualTo(draft) }
    }

    @Test
    fun shareProviderGrantsAccessOnlyToRulePackCache() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = context.packageManager.resolveContentProvider(
            "${context.packageName}.rulepacks", PackageManager.GET_META_DATA,
        )!!
        assertThat(provider.exported).isFalse()
        assertThat(provider.grantUriPermissions).isTrue()
        // Different authorities must not reuse the APK or camera provider component.
        assertThat(Class.forName(provider.name)).isAssignableTo(FileProvider::class.java)
        val roots = mutableListOf<String>()
        provider.loadXmlMetaData(context.packageManager, "android.support.FILE_PROVIDER_PATHS")!!.use {
            while (it.next() != XmlPullParser.END_DOCUMENT) {
                if (it.eventType == XmlPullParser.START_TAG && it.name != "paths") {
                    roots += "${it.name} ${it.getAttributeValue(null, "name")} ${it.getAttributeValue(null, "path")}"
                }
            }
        }
        assertThat(roots).containsExactly("cache-path packs rule-packs/")
    }

    @Test
    fun narrowLargeTextReviewCanCancelOrSaveAndShareExactlyTheSelectedPackOffline() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // AndroidX FileProvider assumes POSIX separators. Verify the declared root on Windows.
        val store = if (File.separatorChar == '/') {
            AndroidBackupDocumentStore(context)
        } else {
            AndroidBackupDocumentStore(context) { app, authority, file ->
                check(file.parentFile == File(app.cacheDir, "rule-packs"))
                Uri.parse("content://$authority/packs/${file.name}")
            }
        }
        val shop = RulePackMerchant(
            name = "示例早茶", supplyMode = "CAMPUS_GROUP_MEAL",
            channels = listOf(RulePackChannel(ChannelPlatform.WEIDIAN, "正门店", "https://example.com/tea")),
            groupTemplates = listOf(GroupRuleTemplate("早茶五群", open = listOf("开炉"))),
            ruleNote = "只在上课日发团",
        )
        val catalog = RulePackCatalog(
            listOf(
                RulePackChoice("a", shop, listOf("食堂东门", "私人地点"), groups = listOf("早点"), availableContacts = listOf(
                    RulePackContact(wechatId = "wx_tea"), RulePackContact(phone = "5550000"),
                )),
                RulePackChoice("b", RulePackMerchant("另一家", "DELIVERY"), emptyList()),
            ),
            1_760_000_000_000L,
        )
        var saved: RulePack? = null
        var shared: RulePack? = null
        var cancelled = false
        compose.setThemedContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                Box(Modifier.width(300.dp)) {
                    RulePackExportScreen(
                        catalog, onCancel = { cancelled = true },
                        onSave = { saved = it }, onShare = { shared = it },
                    )
                }
            }
        }
        fun click(label: String) = compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("预览规则包").assertIsNotEnabled()
        compose.onNodeWithTag("pack_author").performScrollTo().performTextInput("测试署名")
        click("另一家")
        click("示例早茶")
        click("另一家")
        // 勾选后默认折叠，展开才能勾选取餐点与联系方式。
        compose.onNodeWithTag("pack_merchant_summary_a").performScrollTo().performClick()
        compose.onNodeWithText("食堂东门").assertIsOff()
        click("食堂东门")
        // 已有联系方式默认勾选；逐项取消未采用的电话。
        compose.onNodeWithTag("pack_contact_1").performScrollTo().assertIsOn()
        compose.onNodeWithTag("pack_contact_1").performScrollTo().performClick()
        compose.onNodeWithText("微信号 wx_tea").assertIsOn()
        click("预览规则包")
        compose.onNodeWithText("微信号 wx_tea").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("直接读取和转发", substring = true).performScrollTo().assertIsDisplayed()
        listOf("共 1 家商家", "更新时间", "测试署名", "食堂东门", "早茶五群", "开炉", "只在上课日发团",
            "https://example.com/tea").forEach {
            compose.onNodeWithText(it, substring = true).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("私人地点", substring = true).assertDoesNotExist()
        compose.onNodeWithText("另一家", substring = true).assertDoesNotExist()
        click("返回修改")
        assertThat(saved).isNull()
        assertThat(shared).isNull()
        click("取消")
        assertThat(cancelled).isTrue()
        assertThat(shared).isNull()
        click("预览规则包")
        click("保存 JSON 文件")
        click("分享规则包")
        assertThat(shared).isEqualTo(saved!!)
        val intent = runBlocking { store.rulePackShareIntent(shared!!) }
        assertThat(intent.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(intent.type).isEqualTo("application/json")
        assertThat(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
        assertThat(intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION).isEqualTo(0)
        val uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertThat(uri).isEqualTo(intent.clipData!!.getItemAt(0).uri)
        assertThat(uri.authority).isEqualTo("${context.packageName}.rulepacks")
        val json = if (File.separatorChar == '/') {
            runBlocking { store.readText(uri.toString()) }
        } else File(context.cacheDir, "rule-packs/${uri.lastPathSegment}").readText()
        val destination = File(context.cacheDir, "offline.json")
        runBlocking { store.writeRulePack(Uri.fromFile(destination).toString(), saved!!) }
        assertThat(json).isEqualTo(saved!!.encode())
        assertThat(json).contains("wx_tea")
        assertThat(json).doesNotContain("早点")
        assertThat(json).doesNotContain("5550000")
        assertThat(destination.readText()).isEqualTo(json)
    }

    @Test
    fun filteredBatchSharesOnlySelectedPublicValuesWithoutChangingLocalRules() {
        val shop = RulePackMerchant(
            "柳园早茶", "CAMPUS_GROUP_MEAL", ruleNote = "本机规则",
        )
        val catalog = RulePackCatalog(
            listOf(
                RulePackChoice("local-tea", shop, listOf("南门", "宿舍"), MerchantStance.FAVORITE,
                    groups = listOf("早餐", "私人分组")),
                RulePackChoice("local-bun", shop.copy(name = "柳园包点", ruleNote = null),
                    emptyList(), MerchantStance.FAVORITE, groups = listOf("早餐")),
                RulePackChoice("local-other", shop.copy(name = "未选早餐"), emptyList()),
            ), 1_760_000_000_000L,
        )
        var shared: RulePack? = null
        compose.setThemedContent {
            RulePackExportScreen(catalog, onCancel = {}, onSave = {}, onShare = { shared = it })
        }
        fun click(tag: String) = compose.waitForTag(tag).performScrollTo().performClick()
        compose.onNodeWithTag("pack_filter_sheet_button").performClick()
        click("pack_sheet_supply_CAMPUS_GROUP_MEAL")
        click("pack_sheet_group_0")
        click("pack_sheet_stance_FAVORITE")
        click("pack_filter_sheet_done")
        compose.onNodeWithText("全选当前 2 家").performScrollTo().performClick()
        // 默认折叠，展开后才能勾选取餐点并编辑对外资料。
        compose.onNodeWithTag("pack_merchant_summary_local-tea").performScrollTo().performClick()
        compose.onNodeWithText("南门").performScrollTo().performClick()
        click("pack_edit_local-tea")
        compose.onNodeWithTag("pack_rule_note").performScrollTo().performTextReplacement("每周一开团")
        compose.onNodeWithText("分组 · 私人分组").assertDoesNotExist()
        compose.onNodeWithText("预览规则包").performScrollTo().performClick()
        compose.onNodeWithText("分享规则包").performScrollTo().performClick()
        assertThat(shared!!.merchants.map { it.name }).containsExactly("柳园早茶", "柳园包点")
        val json = shared!!.encode()
        assertThat(json).contains("每周一开团")
        assertThat(json).contains("南门")
        listOf("私人分组", "早餐", "groups", "本机规则", "宿舍", "未选早餐", "local-", "FAVORITE", "stance").forEach {
            assertThat(json).doesNotContain(it)
        }
        assertThat(catalog.preview(setOf("local-tea")).merchants.single().ruleNote).isEqualTo("本机规则")
    }

    @Test
    fun searchAndFilterRulePackMerchantsLikeMerchantLibrary() {
        fun choice(
            id: String,
            name: String,
            mode: String,
            aliases: List<String> = emptyList(),
            groups: List<String> = emptyList(),
            stance: MerchantStance = MerchantStance.TO_EXPLORE,
            archived: Boolean = false,
        ) = RulePackChoice(
            id = id,
            merchant = RulePackMerchant(name = name, supplyMode = mode, aliases = aliases), groups = groups,
            availablePoints = emptyList(),
            stance = stance,
            isArchived = archived,
        )
        val catalog = RulePackCatalog(
            listOf(
                choice(
                    "beili", "北理雪媚娘", "CAMPUS_GROUP_MEAL", aliases = listOf("雪媚娘"),
                    groups = listOf("甜品", "夜宵"), stance = MerchantStance.FAVORITE,
                ),
                choice(
                    "chaoshan", "潮汕姐弟甜品屋", "ONLINE_BAKERY", aliases = listOf("潮汕甜品"),
                    groups = listOf("甜品"),
                ),
                choice(
                    "breakfast", "老街早餐", "DELIVERY", groups = listOf("早点"),
                    stance = MerchantStance.AVOID, archived = true,
                ),
                choice(
                    "store", "街角便利店", "RETAIL_BRAND", aliases = listOf("MILK"),
                    stance = MerchantStance.NEUTRAL,
                ),
            ),
            1_760_000_000_000L,
        )
        compose.setThemedContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                Box(Modifier.width(300.dp)) {
                    RulePackExportScreen(catalog, onCancel = {}, onSave = {}, onShare = {})
                }
            }
        }
        compose.onNodeWithTag("pack_compact_top_bar").assertIsDisplayed()
        compose.onNodeWithText("北理雪媚娘").assertExists()
        compose.onNodeWithText("老街早餐").assertDoesNotExist()

        // 搜索商家名 / 别名；已选但被筛选隐藏的商家不丢选择。
        compose.onNodeWithTag("pack_search_input").performTextInput("潮汕")
        compose.onNodeWithText("潮汕姐弟甜品屋").assertExists()
        compose.onNodeWithText("北理雪媚娘").assertDoesNotExist()
        compose.onNodeWithText("筛选后可分享 1 / 4 家", substring = true).assertExists()
        compose.onNodeWithText("潮汕姐弟甜品屋").performScrollTo().performClick()
        compose.onNodeWithText("已选 1 家商家").assertExists()
        compose.onNodeWithTag("pack_search_clear").performClick()
        compose.onNodeWithText("北理雪媚娘").assertExists()
        compose.onNodeWithText("已选 1 家商家").assertExists()

        // 底部筛选面板：供给形态 + 自定义分组组合筛选，角标显示激活条件数。
        compose.onNodeWithTag("pack_filter_sheet_button").performClick()
        compose.waitForTag("pack_filter_bottom_sheet").assertIsDisplayed()
        compose.onNodeWithTag("pack_sheet_supply_CAMPUS_GROUP_MEAL").performScrollTo().performClick()
        compose.onNodeWithTag("pack_sheet_group_0").performScrollTo().performClick()
        compose.onNodeWithTag("pack_filter_sheet_done").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pack_filter_active_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextEquals("2")
        compose.onNodeWithText("筛选后可分享 1 / 4 家", substring = true).assertExists()
        compose.onNodeWithText("北理雪媚娘").assertExists()
        compose.onNodeWithText("潮汕姐弟甜品屋").assertDoesNotExist()
        compose.onNodeWithText("已选 1 家商家").assertExists()

        // 重置筛选不影响搜索词（此时为空），被隐藏的已选商家重新出现。
        compose.onNodeWithTag("pack_filter_sheet_button").performClick()
        compose.onNodeWithTag("pack_filter_sheet_reset").performScrollTo().performClick()
        compose.onNodeWithTag("pack_filter_sheet_done").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag("pack_filter_active_badge").assertCountEquals(0)
        compose.onNodeWithText("潮汕姐弟甜品屋").assertExists()

        // 别名搜索与「含已归档」筛选。
        compose.onNodeWithTag("pack_search_input").performTextInput("MILK")
        compose.onNodeWithText("街角便利店").assertExists()
        compose.onNodeWithText("北理雪媚娘").assertDoesNotExist()
        compose.onNodeWithTag("pack_search_clear").performClick()
        compose.onNodeWithTag("pack_filter_sheet_button").performClick()
        compose.onNodeWithTag("pack_sheet_include_archived").performScrollTo().performClick()
        compose.onNodeWithTag("pack_filter_sheet_done").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("老街早餐").assertExists()
        compose.onNodeWithTag("pack_filter_active_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextEquals("1")

        // 空结果给出一键清除搜索与筛选，清除后回到默认（归档商家重新隐藏）。
        compose.onNodeWithTag("pack_search_input").performTextInput("不存在")
        compose.onNodeWithTag("pack_no_filtered_merchants").assertExists()
        compose.onNodeWithTag("pack_clear_all_filters").performScrollTo().performClick()
        compose.onNodeWithText("老街早餐").assertDoesNotExist()
        compose.onNodeWithText("北理雪媚娘").assertExists()
        compose.onAllNodesWithTag("pack_filter_active_badge").assertCountEquals(0)
    }

    @Test
    fun checkedMerchantsDefaultSelectExistingContactsCollapseToSummaryAndQuickAddEntersPreview() {
        val shop = RulePackMerchant(
            name = "速食便当", supplyMode = "CAMPUS_GROUP_MEAL",
            contacts = listOf(RulePackContact(wechatId = "wx_existing"), RulePackContact(phone = "13800000000")),
            pickupPoints = listOf("南门"),
        )
        val catalog = RulePackCatalog(
            listOf(RulePackChoice(
                "lunch", shop, listOf("南门"),
                availableContacts = listOf(
                    RulePackContact(wechatId = "wx_existing"),
                    RulePackContact(phone = "13800000000"),
                ),
            )),
            1_760_000_000_000L,
        )
        var saved: RulePack? = null
        var shared: RulePack? = null
        compose.setThemedContent {
            RulePackExportScreen(catalog, onCancel = {}, onSave = { saved = it }, onShare = { shared = it })
        }
        compose.onNodeWithText("速食便当").performScrollTo().performClick()
        // 默认折叠：摘要显示已选联系方式/取餐点数量；详情、联系方式选择器与取餐点不展开。
        compose.onNodeWithTag("pack_merchant_summary_lunch").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("联系方式 2 · 取餐点 0").assertIsDisplayed()
        compose.onNodeWithText("微信号 wx_existing").assertDoesNotExist()
        compose.onNodeWithText("南门").assertDoesNotExist()

        // 已有联系方式默认勾选；可逐项取消。
        compose.onNodeWithTag("pack_merchant_summary_lunch").performScrollTo().performClick()
        compose.onNodeWithTag("pack_contact_0").performScrollTo().assertIsOn()
        compose.onNodeWithTag("pack_contact_1").performScrollTo().assertIsOn()
        compose.onNodeWithTag("pack_contact_1").performScrollTo().performClick()
        compose.onNodeWithTag("pack_merchant_summary_lunch").performScrollTo()
        compose.onNodeWithText("联系方式 1 · 取餐点 0").assertIsDisplayed()

        // 展开后勾选取餐点，并直接补充一条本次清单使用的联系方式。
        compose.onNodeWithText("南门").performScrollTo().performClick()
        compose.onNodeWithTag("quick_contact_wechat").performScrollTo().performTextInput("wx_new")
        compose.onNodeWithTag("quick_contact_add_lunch").performScrollTo().performClick()
        compose.onNodeWithTag("pack_merchant_summary_lunch").performScrollTo()
        compose.onNodeWithText("联系方式 2 · 取餐点 1").assertIsDisplayed()

        // 新增联系方式实际进入预览与导出内容；被取消的电话不夹带。
        compose.onNodeWithText("预览规则包").performScrollTo().performClick()
        compose.onNodeWithText("微信号 wx_new").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("分享规则包").performScrollTo().performClick()
        val contacts = shared!!.merchants.single().contacts
        assertThat(contacts.map { it.wechatId }).contains("wx_existing")
        assertThat(contacts.map { it.wechatId }).contains("wx_new")
        assertThat(contacts.map { it.phone }).doesNotContain("13800000000")
        assertThat(saved).isNull()
    }

    @Test
    fun messageAdviceDefaultsComboPresetAndPersistsIndependentAdjustments() {
        val shop = RulePackMerchant("建议店", "CAMPUS_GROUP_MEAL")
        val catalog = RulePackCatalog(
            listOf(RulePackChoice("a", shop, emptyList())),
            1_760_000_000_000L,
        )
        var saved: RulePack? = null
        compose.setThemedContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                Box(Modifier.width(300.dp)) {
                    RulePackExportScreen(catalog, onCancel = {}, onSave = { saved = it }, onShare = {})
                }
            }
        }
        fun click(label: String) = compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()

        click("建议店")
        // 商家默认折叠，先展开摘要行再进入编辑。
        compose.onNodeWithTag("pack_merchant_summary_a").performScrollTo().performClick()
        compose.waitForTag("pack_edit_a").performScrollTo().performClick()

        // 默认：组合三者一起勾选；关闭免打扰、关注特定成员默认未勾。
        compose.waitForTag("pack_advice_combo").assertIsOn()
        compose.onNodeWithTag("pack_advice_no_mute_all").assertIsOff()
        compose.onNodeWithTag("pack_advice_follow").assertIsOff()

        // 展开单独调整：取消 @所有人，保留 @我、群公告；关注特定成员独立勾选。
        compose.onNodeWithTag("pack_advice_combo_expand").performScrollTo().performClick()
        compose.onNodeWithTag("pack_advice_mute_allow_me").assertIsOn()
        compose.onNodeWithTag("pack_advice_mute_allow_all").assertIsOn()
        compose.onNodeWithTag("pack_advice_group_announcement").assertIsOn()
        compose.onNodeWithTag("pack_advice_mute_allow_all").performScrollTo().performClick()
        compose.onNodeWithTag("pack_advice_follow").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pack_advice_mute_allow_all").assertIsOff()
        compose.onNodeWithTag("pack_advice_follow").assertIsOn()

        click("预览规则包")
        click("保存 JSON 文件")
        check(saved != null) { "SAVE_NULL" }

        val advice = saved!!.merchants.single().messageAccess!!
        assertThat(advice.options)
            .containsExactly("MUTE_ALLOW_ME", "GROUP_ANNOUNCEMENT", "FOLLOW_MEMBERS")
            .inOrder()
    }

    @Test
    fun advicePreservedThroughPreviewWithEdits() {
        val shop = RulePackMerchant("建议店", "CAMPUS_GROUP_MEAL")
        val catalog = RulePackCatalog(listOf(RulePackChoice("a", shop, emptyList())), 1_760_000_000_000L)
        val edited = shop.copy(messageAccess = MessageAccessAdvice(listOf("MUTE_ALLOW_ME", "GROUP_ANNOUNCEMENT", "FOLLOW_MEMBERS"), ""))
        val pack = catalog.preview(setOf("a"), edits = mapOf("a" to edited))
        assertThat(pack.merchants.single().messageAccess?.options)
            .containsExactly("MUTE_ALLOW_ME", "GROUP_ANNOUNCEMENT", "FOLLOW_MEMBERS")
            }
}
