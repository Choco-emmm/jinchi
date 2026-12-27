package com.campuseats.takeout

import com.campuseats.core.Clock
import com.campuseats.core.DAY_MILLIS
import com.campuseats.core.PlatformPackages
import com.campuseats.notify.NotificationSnapshot
import com.campuseats.storage.ChannelPlatform
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * 脱敏后的单条外卖通知诊断样本（ADR-0030）。
 * 仅在 Debug 包本地采集，不含真实取餐码、手机号、详细地址、原始订单号或个人姓名；
 * 不进入个人备份，7 天自动过期并支持一键彻底清空。
 */
@Serializable
data class RedactedTakeoutDiagnosticEntry(
    val capturedAtEpochMillis: Long,
    val postTimeEpochMillis: Long,
    val packageName: String,
    val channelId: String? = null,
    val category: String? = null,
    val isGroupSummary: Boolean = false,
    val isOngoing: Boolean = false,
    val hasCustomContentView: Boolean = false,
    val keyHash: String,
    val extrasKeys: List<String> = emptyList(),
    val redactedTitle: String? = null,
    val redactedText: String? = null,
    val redactedExpandedText: String? = null,
    val redactedSubText: String? = null,
    val redactedBigTitle: String? = null,
    val hasLiveFocusPayload: Boolean = false,
    val redactedFocusBusiness: String? = null,
    val redactedFocusSummary: String? = null,
    val redactedFocusFields: Map<String, String> = emptyMap(),
    val localParserKind: String,
    val localParserHasMerchant: Boolean,
    val localParserPickup: String? = null,
)

/**
 * 外卖通知 Debug 脱敏采样端口：Release 固定绑定 [NoOpTakeoutDiagnosticRecorder]。
 */
interface TakeoutDiagnosticRecorder {
    val isAvailable: Boolean
    fun observeEnabledPackages(): Flow<Set<String>>
    fun observeEntries(): Flow<List<RedactedTakeoutDiagnosticEntry>>
    fun setPackageEnabled(packageName: String, enabled: Boolean)
    fun record(snapshot: NotificationSnapshot)
    fun exportJsonl(): String
    fun clearAll()
}

/** 正式版空实现：零落盘、零采集。 */
object NoOpTakeoutDiagnosticRecorder : TakeoutDiagnosticRecorder {
    private val emptyPackages = MutableStateFlow(emptySet<String>())
    private val emptyEntries = MutableStateFlow(emptyList<RedactedTakeoutDiagnosticEntry>())

    override val isAvailable: Boolean = false
    override fun observeEnabledPackages(): Flow<Set<String>> = emptyPackages.asStateFlow()
    override fun observeEntries(): Flow<List<RedactedTakeoutDiagnosticEntry>> = emptyEntries.asStateFlow()
    override fun setPackageEnabled(packageName: String, enabled: Boolean) = Unit
    override fun record(snapshot: NotificationSnapshot) = Unit
    override fun exportJsonl(): String = ""
    override fun clearAll() = Unit
}

/**
 * 纯函数脱敏器：在落盘前强制替换全部高敏隐私字段，绝不保留原始取餐凭证、手机号、订单号、地址或人名。
 */
object TakeoutDiagnosticRedactor {

    private val phoneRegex = Regex("(?<!\\d)1[3-9]\\d{9}(?!\\d)")
    private val codeRegex = Regex(
        "(取餐码|开柜码|核销码|取件码|验证码|密码)\\s*[:：#]?\\s*[A-Za-z0-9\\-]{2,12}",
    )
    private val phoneTailRegex = Regex("尾号\\s*[:：]?\\s*\\d{3,4}")
    private val dormOrAddressRegex = Regex(
        "(?:[一-龥]{1,4}|[A-Za-z]{1,2}\\d{0,3}|(?<!\\d)\\d{1,3})(?:栋|幢|号楼|座|单元|宿舍楼|公寓|舍)\\s*[A-Za-z0-9\\-]{1,8}(?:室|房|寝|宿舍)?",
    )
    private val riderNameRegex = Regex(
        "(骑手|配送员|小哥)\\s*[（(]?(?!已|正|将|为|在|到|取|接|赶|配|送|帮)[一-龥]{1,3}(?:师傅|先生|女士)?[）)]?",
    )
    private val longDigitsRegex = Regex("\\d{4,}")

    fun redact(raw: String?): String? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        var result = phoneRegex.replace(text, "<PHONE>")
        result = codeRegex.replace(result) { match -> "${match.groupValues[1]}:<CODE>" }
        result = phoneTailRegex.replace(result, "尾号:<PHONE_TAIL>")
        result = dormOrAddressRegex.replace(result, "<ADDR>")
        result = riderNameRegex.replace(result) { match -> "${match.groupValues[1]}<NAME>" }
        result = longDigitsRegex.replace(result) { match -> "<NUM_${match.value.length}>" }
        return result
    }

    fun hashKey(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }

    fun toRedactedEntry(
        snapshot: NotificationSnapshot,
        nowEpochMillis: Long,
    ): RedactedTakeoutDiagnosticEntry {
        val platform = ChannelPlatform.byPackage(snapshot.packageName) ?: ChannelPlatform.MEITUAN
        val focus = TakeoutFocusNotificationExtractor.extract(snapshot.liveFocusPayload)
        val (effectiveTitle, effectiveBody) = TakeoutFocusNotificationExtractor.resolveEffectiveTitleAndBody(snapshot)
        val parsed = TakeoutNotificationParser.classify(
            effectiveTitle,
            effectiveBody,
            platform,
        )
        val redactedFocusFields = focus?.diagnosticFields?.entries?.associate { (k, v) ->
            val sanitized = if (k.contains("order", ignoreCase = true) || k.contains("bizId", ignoreCase = true)) {
                "<ID_${v.length}>"
            } else {
                redact(v).orEmpty()
            }
            k to sanitized
        }.orEmpty()
        return RedactedTakeoutDiagnosticEntry(
            capturedAtEpochMillis = nowEpochMillis,
            postTimeEpochMillis = snapshot.postTimeMillis,
            packageName = snapshot.packageName,
            channelId = snapshot.channelId,
            category = snapshot.category,
            isGroupSummary = snapshot.isGroupSummary,
            isOngoing = snapshot.isOngoing,
            hasCustomContentView = snapshot.hasCustomContentView,
            keyHash = hashKey(snapshot.key),
            extrasKeys = snapshot.extrasKeys,
            redactedTitle = redact(snapshot.title),
            redactedText = redact(snapshot.text),
            redactedExpandedText = redact(snapshot.expandedText),
            redactedSubText = redact(snapshot.subText),
            redactedBigTitle = redact(snapshot.bigTitle),
            hasLiveFocusPayload = !snapshot.liveFocusPayload.isNullOrBlank(),
            redactedFocusBusiness = redact(focus?.business),
            redactedFocusSummary = redact(focus?.combinedText),
            redactedFocusFields = redactedFocusFields,
            localParserKind = parsed.kind.name,
            localParserHasMerchant = !parsed.merchantName.isNullOrBlank(),
            localParserPickup = redact(parsed.pickupPointRaw),
        )
    }
}

/**
 * Debug 专属本地脱敏诊断存储器：仅允许收录授权的外卖平台包名，自动清理超过 7 天的记录。
 */
class FileTakeoutDiagnosticRecorder(
    private val dir: File,
    private val clock: Clock,
    private val retentionMillis: Long = RETENTION_DAYS * DAY_MILLIS,
    private val maxEntries: Int = MAX_ENTRIES,
) : TakeoutDiagnosticRecorder {

    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val logFile = File(dir, "takeout_diagnostics.jsonl")
    private val configFile = File(dir, "enabled_packages.txt")

    private val enabledPackagesFlow = MutableStateFlow(loadEnabledPackages())
    private val entriesFlow = MutableStateFlow(loadFreshEntries())

    override val isAvailable: Boolean = true

    override fun observeEnabledPackages(): Flow<Set<String>> = enabledPackagesFlow.asStateFlow()

    override fun observeEntries(): Flow<List<RedactedTakeoutDiagnosticEntry>> = entriesFlow.asStateFlow()

    override fun setPackageEnabled(packageName: String, enabled: Boolean) {
        if (packageName !in ALLOWED_PACKAGES) return
        synchronized(lock) {
            val current = enabledPackagesFlow.value
            val next = if (enabled) current + packageName else current - packageName
            dir.mkdirs()
            configFile.writeText(next.sorted().joinToString("\n"), Charsets.UTF_8)
            enabledPackagesFlow.value = next
        }
    }

    override fun record(snapshot: NotificationSnapshot) {
        if (snapshot.packageName !in ALLOWED_PACKAGES) return
        if (snapshot.packageName !in enabledPackagesFlow.value) return
        synchronized(lock) {
            if (snapshot.packageName !in enabledPackagesFlow.value) return
            val now = clock.nowEpochMillis()
            val entry = TakeoutDiagnosticRedactor.toRedactedEntry(snapshot, now)
            val fresh = (loadFreshEntriesLocked(now) + entry).takeLast(maxEntries)
            writeEntriesLocked(fresh)
            entriesFlow.value = fresh
        }
    }

    override fun exportJsonl(): String = synchronized(lock) {
        val now = clock.nowEpochMillis()
        val fresh = loadFreshEntriesLocked(now)
        if (fresh.size != entriesFlow.value.size) {
            writeEntriesLocked(fresh)
            entriesFlow.value = fresh
        }
        fresh.joinToString("\n") { json.encodeToString(it) }
    }

    override fun clearAll() {
        synchronized(lock) {
            if (logFile.exists()) logFile.delete()
            entriesFlow.value = emptyList()
        }
    }

    private fun loadEnabledPackages(): Set<String> = synchronized(lock) {
        if (!configFile.exists()) return emptySet()
        runCatching {
            configFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it in ALLOWED_PACKAGES }
                .toSet()
        }.getOrDefault(emptySet())
    }

    private fun loadFreshEntries(): List<RedactedTakeoutDiagnosticEntry> = synchronized(lock) {
        loadFreshEntriesLocked(clock.nowEpochMillis())
    }

    private fun loadFreshEntriesLocked(now: Long): List<RedactedTakeoutDiagnosticEntry> {
        if (!logFile.exists()) return emptyList()
        val cutoff = now - retentionMillis
        val parsed = runCatching {
            logFile.readLines(Charsets.UTF_8)
                .filter { it.isNotBlank() }
                .mapNotNull { line ->
                    runCatching { json.decodeFromString<RedactedTakeoutDiagnosticEntry>(line) }.getOrNull()
                }
        }.getOrDefault(emptyList())
        return parsed.filter { it.capturedAtEpochMillis >= cutoff }.takeLast(maxEntries)
    }

    private fun writeEntriesLocked(entries: List<RedactedTakeoutDiagnosticEntry>) {
        dir.mkdirs()
        if (entries.isEmpty()) {
            if (logFile.exists()) logFile.delete()
        } else {
            logFile.writeText(entries.joinToString("\n") { json.encodeToString(it) }, Charsets.UTF_8)
        }
    }

    companion object {
        const val RETENTION_DAYS = 7L
        const val MAX_ENTRIES = 200
        val ALLOWED_PACKAGES: Set<String> = setOf(
            PlatformPackages.MEITUAN,
            PlatformPackages.TAOBAO,
        )
    }
}
