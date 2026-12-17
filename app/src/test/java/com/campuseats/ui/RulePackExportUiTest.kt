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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.backup.AndroidBackupDocumentStore
import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChannel
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.setThemedContent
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
    fun shareProviderGrantsAccessOnlyToRulePackCache() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = context.packageManager.resolveContentProvider(
            "${context.packageName}.rulepacks", PackageManager.GET_META_DATA,
        )!!
        assertThat(provider.exported).isFalse()
        assertThat(provider.grantUriPermissions).isTrue()
        // Different authorities must not reuse the APK or camera provider component.
        assertThat(Class.forName(provider.name).superclass).isEqualTo(FileProvider::class.java)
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
            name = "示例早茶", supplyMode = "CAMPUS_GROUP_MEAL", groups = listOf("早点"),
            channels = listOf(RulePackChannel(ChannelPlatform.WEIDIAN, "正门店", "https://example.com/tea")),
            groupTemplates = listOf(GroupRuleTemplate("早茶五群", open = listOf("开炉"))),
            ruleNote = "只在上课日发团",
        )
        val catalog = RulePackCatalog(
            listOf(
                RulePackChoice("a", shop, listOf("食堂东门", "私人地点")),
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
        compose.onNodeWithText("食堂东门").assertIsOff()
        click("食堂东门")
        click("预览规则包")
        listOf("共 1 家商家", "更新时间", "测试署名", "食堂东门", "早茶五群", "开炉", "只在上课日发团",
            "早点", "https://example.com/tea").forEach {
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
        assertThat(destination.readText()).isEqualTo(json)
    }
}
