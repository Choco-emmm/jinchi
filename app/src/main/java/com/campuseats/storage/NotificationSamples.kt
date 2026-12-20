package com.campuseats.storage

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val sampleTime = DateTimeFormatter.ofPattern("MM-dd (EEE) HH:mm", Locale.SIMPLIFIED_CHINESE)
private val whitespace = Regex("\\s+")

/** 在首条通知的时间位置标注频次；保留正文中的数字，避免把不同场次压成同一条。 */
fun formatNotificationSamples(
    entries: List<DurableInboxEntry>,
    zoneId: ZoneId,
    maxUniqueMessages: Int = Int.MAX_VALUE,
    maxMessageChars: Int = Int.MAX_VALUE,
    maxTotalChars: Int = Int.MAX_VALUE,
    /** 可选前置标注（例如智能配置的触发命中状态），仅加在时间之后、正文之前。 */
    annotate: (DurableInboxEntry) -> String? = { null },
): String {
    if (entries.isEmpty() || maxUniqueMessages <= 0 || maxTotalChars <= 0) return ""
    val grouped = entries.sortedBy { it.receivedAt }
        .groupBy { it.rawBody.trim().replace(whitespace, " ") }
        .filterKeys { it.isNotEmpty() }
        .entries
        .toList()
        .let { if (it.size > maxUniqueMessages) it.takeLast(maxUniqueMessages) else it }
    val lines = grouped.map { (body, rows) ->
        val received = Instant.ofEpochMilli(rows.first().receivedAt).atZone(zoneId)
        val frequency = if (rows.size == 1) "" else " ×${rows.size}"
        val shown = if (body.length > maxMessageChars) body.take(maxMessageChars) + "…" else body
        val note = annotate(rows.first())?.trim()?.takeIf { it.isNotEmpty() }?.let { "[$it] " }.orEmpty()
        "${sampleTime.format(received)} $note$shown$frequency"
    }
    if (maxTotalChars == Int.MAX_VALUE) return lines.joinToString("\n")
    val kept = ArrayDeque<String>()
    var used = 0
    for (line in lines.asReversed()) {
        val added = if (kept.isEmpty()) line.length else used + 1 + line.length
        if (kept.isNotEmpty() && added > maxTotalChars) break
        kept.addFirst(if (line.length > maxTotalChars) line.take(maxTotalChars) else line)
        used = if (kept.size == 1) kept.first().length else added
    }
    return kept.joinToString("\n")
}
