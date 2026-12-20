package com.campuseats.release

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

class StaticSiteTest {

    private val repoRoot = File(System.getProperty("user.dir")).parentFile
    private val page = repoRoot.resolve("release/site/index.html").readText()

    @Test
    fun `reads the manifest through a relative path so the page survives host changes`() {
        assertThat(page).contains("\"./latest.json\"")
    }

    @Test
    fun `loads no external assets so it works without a CDN`() {
        val externalAssetPattern = Regex(
            """(<(?:script|img|source|iframe)\b[^>]*\bsrc\s*=\s*[\"'](?:https?:)?//|<link\b[^>]*\bhref\s*=\s*[\"'](?:https?:)?//|url\(\s*[\"']?(?:https?:)?//|@import\b)""",
            RegexOption.IGNORE_CASE,
        )
        assertThat(externalAssetPattern.containsMatchIn(page)).isFalse()
    }

    @Test
    fun `every local page asset exists beside the static page`() {
        val localAssetPattern = Regex("""(?:src|href)=[\"']\./([^\"'#?]+)[\"']|url\([\"']?\./([^\"')?#]+)""")
        val assets = localAssetPattern.findAll(page).mapNotNull { match ->
            match.groups[1]?.value ?: match.groups[2]?.value
        }.filter { it.startsWith("assets/") }.toList()

        assertThat(assets).isNotEmpty()
        assets.forEach { asset ->
            assertThat(repoRoot.resolve("release/site").resolve(asset).isFile).isTrue()
        }
    }

    @Test
    fun `shows the installation and migration boundaries before download`() {
        assertThat(page).contains("Android 10（API 29）")
        assertThat(page).contains("arm64-v8a")
        assertThat(page).contains("cn.choconote.jinchi")
        assertThat(page).contains("旧内测版请先导出个人 ZIP")
        assertThat(page).contains("安装未知应用")
        assertThat(page).contains("粤ICP备2026099973号-3")
    }

    @Test
    fun `shows version size download button checksum and history`() {
        assertThat(page).contains("latest-version")
        assertThat(page).contains("apk-size")
        assertThat(page).contains("download-link")
        assertThat(page).contains("apk-sha256")
        assertThat(page).contains("history")
    }

    @Test
    fun `accepts the exact https release asset url while preserving relative production urls`() {
        assertThat(page).contains("var expectedApk = \"apk/jinchi-v\" + latest.versionName + \".apk\";")
        assertThat(page).contains("var validApkUrl = latest.apkUrl === expectedApk ||")
        assertThat(page).contains("/^https:\\/\\/github\\.com\\/Choco-emmm\\/jinchi\\/releases\\/download\\/v[^/]+\\/jinchi-v[^/]+\\.apk$/")
    }

    @Test
    fun `explains local data AI egress permissions and backup boundaries`() {
        assertThat(page).contains("id=\"privacy\"")
        assertThat(page).contains("AI 外发、脱敏与费用")
        assertThat(page).contains("个人备份与校园规则包")
        assertThat(page).contains("拒绝后的影响")
        assertThat(page).contains("48 小时")
        assertThat(page).contains("API Key")
    }

    @Test
    fun `relaunched 8-section site reads same-origin latest json and has no external assets`() {
        val siteDir = repoRoot.resolve("design/site-433")
        val home = siteDir.resolve("index.html").readText()
        val downloadJs = siteDir.resolve("download/main.js").readText()
        val changelog = siteDir.resolve("changelog/index.html").readText()
        val externalAssetPattern = Regex(
            """(<(?:script|img|source|iframe)\b[^>]*\bsrc\s*=\s*[\"'](?:https?:)?//|<link\b[^>]*\bhref\s*=\s*[\"'](?:https?:)?//|url\(\s*[\"']?(?:https?:)?//|@import\b)""",
            RegexOption.IGNORE_CASE,
        )

        assertThat(externalAssetPattern.containsMatchIn(home)).isFalse()
        assertThat(externalAssetPattern.containsMatchIn(changelog)).isFalse()
        assertThat(home).contains("粤ICP备2026099973号-3")
        assertThat(downloadJs).contains("new URL('latest.json', site)")
        assertThat(downloadJs).contains("apk/jinchi-v\${versionName}.apk")
        assertThat(changelog).contains("fetch('../latest.json'")
        listOf(
            "cover.css",
            "cover.js",
            "site.css",
            "download/index.html",
            "changelog/index.html",
            "privacy/index.html",
            "guide/index.html",
            "trial/main.js",
            "group/main.js",
            "pantry/main.js",
            "journal/main.js",
        ).forEach { rel ->
            assertThat(siteDir.resolve(rel).isFile).isTrue()
        }
    }

    @Test
    fun `repository changelog top entry matches the version properties`() {
        val version = VersionProperties.parse(repoRoot.resolve("app/version.properties").readText())
        val entries = Changelog.parse(repoRoot.resolve("CHANGELOG.md").readText())

        assertThat(entries.first().versionName).isEqualTo(version.versionName)
    }
}
