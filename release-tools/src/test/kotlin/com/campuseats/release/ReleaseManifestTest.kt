package com.campuseats.release

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReleaseManifestTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val version = VersionInfo(versionCode = 7, versionName = "0.3.0", minSdk = 29)
    private val entries = listOf(
        ChangelogEntry("0.3.0", "2026-12-20", "- 应用内更新。"),
        ChangelogEntry("0.2.0", "2026-12-08", "- 首页横幅。"),
    )

    @Test
    fun `hashes apk bytes with sha256 in lowercase hex`() {
        val apk = temporaryFolder.newFile("jinchi.apk").apply { writeText("abc") }

        assertThat(ApkChecksum.sha256(apk)).isEqualTo(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        )
    }

    @Test
    fun `writes schema version latest metadata and newest first history`() {
        val apk = temporaryFolder.newFile("jinchi.apk").apply { writeText("apk-bytes") }

        val json = ReleaseManifest.build(
            version = version,
            entries = entries,
            apk = apk,
            apkUrl = "apk/jinchi-v0.3.0.apk",
        )
        val root = Json.parseToJsonElement(json).jsonObject

        assertThat(root["schemaVersion"]!!.jsonPrimitive.int).isEqualTo(1)
        val latest = root["latest"]!!.jsonObject
        assertThat(latest["versionCode"]!!.jsonPrimitive.int).isEqualTo(7)
        assertThat(latest["versionName"]!!.jsonPrimitive.content).isEqualTo("0.3.0")
        assertThat(latest["publishedAt"]!!.jsonPrimitive.content).isEqualTo("2026-12-20")
        assertThat(latest["apkUrl"]!!.jsonPrimitive.content).isEqualTo("apk/jinchi-v0.3.0.apk")
        assertThat(latest["apkSizeBytes"]!!.jsonPrimitive.long).isEqualTo(apk.length())
        assertThat(latest["sha256"]!!.jsonPrimitive.content).isEqualTo(ApkChecksum.sha256(apk))
        assertThat(latest["minSdk"]!!.jsonPrimitive.int).isEqualTo(29)
        assertThat(latest["abis"]!!.jsonArray.map { it.jsonPrimitive.content }).containsExactly("arm64-v8a")
        assertThat(latest["notes"]!!.jsonPrimitive.content).isEqualTo("- 应用内更新。")

        val history = root["history"]!!.jsonArray.map { it.jsonObject }
        assertThat(history.map { it["versionName"]!!.jsonPrimitive.content })
            .containsExactly("0.3.0", "0.2.0").inOrder()
        assertThat(history[1]["publishedAt"]!!.jsonPrimitive.content).isEqualTo("2026-12-08")
        assertThat(history[1]["notes"]!!.jsonPrimitive.content).isEqualTo("- 首页横幅。")
    }

    @Test
    fun `rejects a changelog whose top version differs from version properties`() {
        val apk = temporaryFolder.newFile("jinchi.apk").apply { writeText("apk-bytes") }

        val failure = assertThrows(IllegalArgumentException::class.java) {
            ReleaseManifest.build(
                version = version,
                entries = listOf(ChangelogEntry("0.2.0", "2026-12-08", "- 首页横幅。")),
                apk = apk,
                apkUrl = "apk/jinchi-v0.3.0.apk",
            )
        }

        assertThat(failure).hasMessageThat().contains("0.2.0")
        assertThat(failure).hasMessageThat().contains("0.3.0")
    }

    @Test
    fun `defaults apk url to a relative path for the versioned apk`() {
        assertThat(ReleaseManifest.defaultApkUrl("0.3.0")).isEqualTo("apk/jinchi-v0.3.0.apk")
    }

    @Test
    fun `builds a manifest that references the verified external release asset`() {
        val apk = temporaryFolder.newFile("jinchi-v1.0.0.apk").apply { writeText("official-release-bytes") }
        val officialEntries = listOf(ChangelogEntry("1.0.0", "2026-12-20", "- 正式版发布。"))
        val releaseUrl = "https://github.com/Choco-emmm/jinchi/releases/download/v1.0.0/jinchi-v1.0.0.apk"

        val root = Json.parseToJsonElement(
            ReleaseManifest.buildExternal(VersionInfo(8, "1.0.0", 29), officialEntries, apk, releaseUrl),
        ).jsonObject
        val latest = root["latest"]!!.jsonObject

        assertThat(latest["apkUrl"]!!.jsonPrimitive.content).isEqualTo(releaseUrl)
        assertThat(latest["apkSizeBytes"]!!.jsonPrimitive.long).isEqualTo(apk.length())
        assertThat(latest["sha256"]!!.jsonPrimitive.content).isEqualTo(ApkChecksum.sha256(apk))
    }

    @Test
    fun `does not allow an external release asset over plain http`() {
        val apk = temporaryFolder.newFile("jinchi.apk").apply { writeText("apk-bytes") }

        assertThrows(IllegalArgumentException::class.java) {
            ReleaseManifest.buildExternal(version, entries, apk, "http://example.test/jinchi.apk")
        }
    }

    @Test
    fun `is deterministic for the same inputs`() {
        val apk = temporaryFolder.newFile("jinchi.apk").apply { writeText("apk-bytes") }
        fun build() = ReleaseManifest.build(version, entries, apk, ReleaseManifest.defaultApkUrl("0.3.0"))

        assertThat(build()).isEqualTo(build())
        assertThat(Json.parseToJsonElement(build()) as JsonObject).isEqualTo(
            Json.parseToJsonElement(build()) as JsonObject,
        )
    }

    @Test
    fun `writes versioned apk site page and notes into the distribution directory`() {
        val apk = temporaryFolder.newFile("app-release.apk").apply { writeText("apk-bytes") }
        val siteRoot = temporaryFolder.newFolder("site")
        val sitePage = File(siteRoot, "index.html").apply { writeText("<html><img src=\"./assets/icons/hero.svg\"></html>") }
        val sourceAsset = File(siteRoot, "assets/icons/hero.svg").apply {
            parentFile.mkdirs()
            writeText("<svg>hero</svg>")
        }
        val output = File(temporaryFolder.root, "dist")

        val distribution = DistributionBuilder(output, sitePage.toPath()).write(version, entries, apk)

        assertThat(distribution.manifest.isFile).isTrue()
        assertThat(File(output, "index.html").readText()).isEqualTo(sitePage.readText())
        assertThat(File(output, "assets/icons/hero.svg").readBytes()).isEqualTo(sourceAsset.readBytes())
        assertThat(File(output, "apk/jinchi-v0.3.0.apk").readBytes()).isEqualTo(apk.readBytes())
        assertThat(File(output, "release-notes.md").readText().trim()).isEqualTo("- 应用内更新。")
    }

    @Test
    fun `a failed republish cannot replace a cached version or advertise a broken release`() {
        val apk = temporaryFolder.newFile("app-release.apk").apply { writeText("known good") }
        val page = temporaryFolder.newFile("index.html").apply { writeText("original") }
        val builder = DistributionBuilder(temporaryFolder.newFolder("dist"), page.toPath())
        val deployed = builder.write(version, entries, apk)
        val originalManifest = deployed.manifest.readText()
        apk.writeText("different")
        page.writeText("replacement")
        assertThrows(IllegalArgumentException::class.java) { builder.write(version, entries, apk) }
        assertThat(deployed.apk.readText()).isEqualTo("known good")
        assertThat(deployed.sitePage.readText()).isEqualTo("original")
        assertThat(deployed.manifest.readText()).isEqualTo(originalManifest)
    }

    @Test
    fun `copies nested static site pages and assets while excluding dev scripts`() {
        val apk = temporaryFolder.newFile("app-release.apk").apply { writeText("apk-bytes") }
        val siteRoot = temporaryFolder.newFolder("site-433")
        val sitePage = File(siteRoot, "index.html").apply { writeText("<html>home</html>") }
        File(siteRoot, "site.css").writeText("body{}")
        File(siteRoot, "build.py").writeText("# dev script")
        File(siteRoot, "README.md").writeText("# docs")
        File(siteRoot, "cover.template.html").writeText("template")
        File(siteRoot, "download/main.js").apply { parentFile.mkdirs(); writeText("console.log('ok')") }
        File(siteRoot, "download/check.py").writeText("# test")
        File(siteRoot, "__pycache__/build.cpython-312.pyc").apply { parentFile.mkdirs(); writeText("pyc") }
        val output = File(temporaryFolder.root, "multi-page-dist")

        DistributionBuilder(output, sitePage.toPath()).write(version, entries, apk)

        assertThat(File(output, "index.html").readText()).isEqualTo("<html>home</html>")
        assertThat(File(output, "site.css").isFile).isTrue()
        assertThat(File(output, "download/main.js").isFile).isTrue()
        assertThat(File(output, "build.py").exists()).isFalse()
        assertThat(File(output, "README.md").exists()).isFalse()
        assertThat(File(output, "cover.template.html").exists()).isFalse()
        assertThat(File(output, "download/check.py").exists()).isFalse()
        assertThat(File(output, "__pycache__").exists()).isFalse()
    }

    @Test
    fun `external release distribution does not create a same origin apk copy`() {
        val apk = temporaryFolder.newFile("official.apk").apply { writeText("official bytes") }
        val siteRoot = temporaryFolder.newFolder("external-site")
        val page = File(siteRoot, "index.html").apply { writeText("<html></html>") }
        val output = File(temporaryFolder.root, "external-dist")
        val url = "https://github.com/Choco-emmm/jinchi/releases/download/v0.3.0/jinchi-v0.3.0.apk"

        val distribution = DistributionBuilder(output, page.toPath()).writeExternal(version, entries, apk, url)

        assertThat(distribution.manifest.readText()).contains(url)
        assertThat(distribution.apk).isEqualTo(apk)
        assertThat(File(output, "apk/jinchi-v0.3.0.apk").exists()).isFalse()
    }
}
