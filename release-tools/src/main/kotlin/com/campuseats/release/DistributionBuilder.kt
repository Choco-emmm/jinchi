package com.campuseats.release

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** 一次分发产物的落盘位置，便于 CI 与日志引用。 */
data class Distribution(
    val manifest: File,
    val sitePage: File,
    val apk: File,
    val releaseNotes: File,
)

/**
 * 把清单、静态页、带版本号的 APK 与本次 Release 说明写到同一目录，
 * 目录内容可直接 rsync 到服务器静态根目录。
 */
class DistributionBuilder(
    private val outputDir: File,
    private val sitePagePath: Path,
) {
    fun write(version: VersionInfo, entries: List<ChangelogEntry>, apk: File): Distribution {
        return write(
            version,
            entries,
            apk,
            ReleaseManifest.defaultApkUrl(version.versionName),
            copyApk = true,
            external = false,
        )
    }

    fun writeExternal(version: VersionInfo, entries: List<ChangelogEntry>, apk: File, apkUrl: String): Distribution =
        write(version, entries, apk, apkUrl, copyApk = false, external = true)

    private fun write(
        version: VersionInfo,
        entries: List<ChangelogEntry>,
        apk: File,
        apkUrl: String,
        copyApk: Boolean,
        external: Boolean,
    ): Distribution {
        val manifest = File(outputDir, "latest.json")
        val sitePage = File(outputDir, "index.html")
        val versionedApk = if (copyApk) File(outputDir, apkUrl) else apk
        val releaseNotes = File(outputDir, "release-notes.md")

        require(version.versionName.matches(Regex("""\d+\.\d+\.\d+(?:[-+][A-Za-z0-9.-]+)?"""))) { "版本名无效" }
        require(apk.isFile && apk.length() > 0) { "安装包为空或缺失" }
        val payload = if (external) ReleaseManifest.buildExternal(version, entries, apk, apkUrl)
        else ReleaseManifest.build(version, entries, apk, apkUrl)
        val existing = copyApk && versionedApk.exists()
        require(!existing || Files.mismatch(apk.toPath(), versionedApk.toPath()) == -1L) {
            "不可替换已缓存的同版本安装包，请使用新版本号或独立演练目录"
        }
        outputDir.mkdirs()
        if (copyApk) versionedApk.parentFile.mkdirs()
        copySiteTree(sitePagePath.toAbsolutePath().parent, sitePagePath.toAbsolutePath().normalize(), outputDir.toPath())
        if (copyApk && !existing) Files.copy(apk.toPath(), versionedApk.toPath())
        Files.copy(sitePagePath, sitePage.toPath(), StandardCopyOption.REPLACE_EXISTING)
        releaseNotes.writeText(entries.first().notes + "\n", Charsets.UTF_8)
        manifest.writeText(payload, Charsets.UTF_8)

        return Distribution(
            manifest = manifest,
            sitePage = sitePage,
            apk = versionedApk,
            releaseNotes = releaseNotes,
        )
    }

    private fun copySiteTree(siteRoot: Path, sitePage: Path, outputRoot: Path) {
        val normalizedSiteRoot = siteRoot.toAbsolutePath().normalize()
        val normalizedOutputRoot = outputRoot.toAbsolutePath().normalize()
        if (!Files.exists(normalizedSiteRoot, LinkOption.NOFOLLOW_LINKS)) return
        require(Files.isDirectory(normalizedSiteRoot, LinkOption.NOFOLLOW_LINKS)) {
            "静态站点路径不是目录：$normalizedSiteRoot"
        }

        Files.walk(normalizedSiteRoot).use { paths ->
            paths.sorted().forEach { source ->
                if (source == normalizedSiteRoot || source == sitePage) return@forEach
                if (source.startsWith(normalizedOutputRoot)) return@forEach
                val relative = normalizedSiteRoot.relativize(source)
                if (shouldExcludeFromDistribution(relative)) return@forEach
                require(!Files.isSymbolicLink(source)) { "静态资源不支持符号链接：$source" }
                val target = normalizedOutputRoot.resolve(relative).normalize()
                require(target.startsWith(normalizedOutputRoot)) { "静态资源路径越界：$source" }
                if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(target)
                } else if (Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(target.parent)
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
                } else {
                    error("静态资源不是普通文件：$source")
                }
            }
        }
    }

    private fun shouldExcludeFromDistribution(relative: Path): Boolean {
        val segments = (0 until relative.nameCount).map { relative.getName(it).toString() }
        if (segments.any { it.startsWith(".") || it == "__pycache__" }) return true
        if (segments.first() in RESERVED_ROOT_ENTRIES) return true
        val fileName = segments.last()
        return fileName.endsWith(".py") ||
            fileName.endsWith(".pyc") ||
            fileName.endsWith(".apk") ||
            fileName == "README.md" ||
            fileName.endsWith(".template.html")
    }

    private companion object {
        val RESERVED_ROOT_ENTRIES = setOf("apk", "latest.json", "release-notes.md")
    }
}
