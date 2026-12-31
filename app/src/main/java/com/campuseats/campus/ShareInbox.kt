package com.campuseats.campus

import com.campuseats.core.AppContainer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

internal const val SHARE_URL = "https://jinchi.choconote.cn/s/#"
private val marked = Regex("""今吃食单【([A-Za-z0-9_-]{23})】|(?<![A-Za-z0-9./])https://jinchi[.]choconote[.]cn/s/#([A-Za-z0-9_-]{23})(?![A-Za-z0-9_/-])""")

internal fun shareCodes(text: String): List<String> {
    if (text.length > 65536 || com.campuseats.storage.backup.PERSONAL_FOOD_LIST_BACKUP in text) return emptyList()
    parseShopCode(text)?.let { return listOf(it) }
    return marked.findAll(text).mapNotNull { match ->
        parseShopCode(match.groupValues[1].ifEmpty { match.groupValues[2] })
    }.distinct().take(20).toList()
}

internal fun defaultShareIntro(code: String): String {
    require(parseShopCode(code) == code)
    val topic = when (code.first()) {
        'A' -> "一场开团快照"
        'I' -> "一份美食推荐"
        'R' -> "同学们的公开推荐"
        'P', 'S' -> "一家店的资料"
        else -> "一份食单"
    }
    return "分享给你$topic，点开链接就能看。"
}

internal fun shareMessage(code: String, intro: String = defaultShareIntro(code)): String {
    require(parseShopCode(code) == code)
    return listOf(intro.trim(), "今吃食单【$code】", SHARE_URL + code)
        .filter(String::isNotEmpty).joinToString("\n")
}

/** Keep only recognized tokens for this app session. Never retain unrelated clipboard text. */
internal class ShareInbox {
    private val ignored = linkedSetOf<String>()
    private val outgoing = Channel<String>(Channel.CONFLATED)
    val copied = outgoing.receiveAsFlow()
    val copiedEvents = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val pending = MutableStateFlow<List<String>>(emptyList())
    var opening: String? = null
    private fun ignore(code: String) {
        ignored += code
        if (ignored.size > 128) ignored.remove(ignored.first())
    }
    fun copied(code: String, message: String, showPanel: Boolean = true) {
        ignore(code)
        if (showPanel) outgoing.trySend(message)
        copiedEvents.tryEmit(Unit)
    }
    fun offer(codes: List<String>) {
        pending.value = (pending.value + codes.filterNot { it in ignored || it == opening }).distinct().take(20)
    }
    fun dismiss(code: String) {
        ignore(code)
        pending.value = pending.value - code
    }
    fun open(code: String) {
        dismiss(code)
        opening = code
    }
}

internal fun AppContainer.copySharePart(code: String, text: String) {
    require(shareCodes(text) == listOf(code))
    externalLaunchPort.copyToClipboard("今吃食单", text)
    shareInbox.copied(code, text, showPanel = false)
}

internal fun AppContainer.copyShare(text: String, showPanel: Boolean = true) {
    val code = requireNotNull(parseShopCode(text))
    val message = shareMessage(code)
    externalLaunchPort.copyToClipboard("今吃食单", message)
    shareInbox.copied(code, message, showPanel)
}
