package com.campuseats.notify

sealed interface FoldedOwnershipResult {
    data class SingleGroupConfirmed(val evidence: String) : FoldedOwnershipResult
    data class Preserved(val reason: String) : FoldedOwnershipResult
}

/** 仅在当前监听会话传递判定所需字段，不保存消息正文。 */
data class WechatConversationEvidence(
    val title: String?,
    val conversationTitle: String?,
    val isGroupConversation: Boolean?,
    val groupKey: String?,
    val messageTitles: Set<String>,
    val incompleteMessageTitles: Boolean,
    val summary: Boolean,
    val folded: Boolean,
    val singleSenderFoldedLine: Boolean = false,
)

object WechatFoldedEvidenceEvaluator {
    private val policy = NotificationChannelPolicy()
    private val contacts = Regex("""[0-9０-９]+\s*(?:个|位)\s*(?:联系人|好友|会话|群聊)""")
    private val foldedSenderLine = Regex("""\[[0-9０-９]+条\][ \t　]*[^:：\s][^:：\r\n]{0,39}[:：][ \t　]*\S.*""")

    fun capture(snapshot: NotificationSnapshot): WechatConversationEvidence? {
        if (snapshot.packageName != NotificationChannelPolicy.WECHAT_PACKAGE) return null
        val title = snapshot.title?.trim()
        val expandedTitle = snapshot.bigTitle?.trim()
        val summary = snapshot.isGroupSummary || title.isNullOrBlank() ||
            title == "微信" || title.equals("WeChat", ignoreCase = true) ||
            (!expandedTitle.isNullOrEmpty() && expandedTitle != title) ||
            listOfNotNull(title, snapshot.text, snapshot.expandedText, snapshot.bigTitle, snapshot.subText)
                .any(contacts::containsMatchIn)
        val textTrimmed = snapshot.text?.trim().orEmpty()
        // Without MessagingStyle, a matching first line cannot vouch for other conversations.
        val expanded = snapshot.expandedText?.trim().orEmpty()
        val singleSenderFoldedLine = textTrimmed.none { it.isISOControl() && it != '\t' } &&
            foldedSenderLine.matches(textTrimmed) && (expanded.isEmpty() || expanded == textTrimmed)
        return WechatConversationEvidence(
            title, snapshot.conversationTitle?.trim(), snapshot.isGroupConversation, snapshot.groupKey,
            snapshot.messagingConversationTitles.map { it.trim() }.toSet(), snapshot.incompleteMessageTitles,
            summary, policy.isFolded(snapshot), singleSenderFoldedLine,
        )
    }

    fun evaluate(evidence: WechatConversationEvidence?, boundGroupName: String): FoldedOwnershipResult {
        if (evidence == null || evidence.summary || boundGroupName.isBlank() ||
            evidence.title != boundGroupName.trim() ||
            conflicts(evidence)
        ) return FoldedOwnershipResult.Preserved("无法确认唯一绑定群")
        if (evidence.isGroupConversation == true && evidence.conversationTitle == evidence.title) {
            return FoldedOwnershipResult.SingleGroupConfirmed("群会话标题一致")
        }
        if (!evidence.incompleteMessageTitles && evidence.messageTitles == setOf(evidence.title)) {
            return FoldedOwnershipResult.SingleGroupConfirmed("各消息会话标题一致")
        }
        if (evidence.conversationTitle == null && evidence.isGroupConversation == null &&
            evidence.messageTitles.isEmpty() && !evidence.incompleteMessageTitles &&
            evidence.singleSenderFoldedLine
        ) {
            return FoldedOwnershipResult.SingleGroupConfirmed("微信单群折叠格式一致")
        }
        return FoldedOwnershipResult.Preserved("缺少单群结构证据")
    }

    private fun conflicts(e: WechatConversationEvidence) =
        e.isGroupConversation == false || e.messageTitles.any { it != e.title } ||
            (e.incompleteMessageTitles && e.messageTitles.isNotEmpty()) ||
            (e.conversationTitle != null && e.conversationTitle != e.title)

    internal fun allows(e: WechatConversationEvidence?, folded: Boolean, boundName: String): Boolean =
        if (folded || e?.folded == true) {
            evaluate(e, boundName) is FoldedOwnershipResult.SingleGroupConfirmed
        } else {
            e == null || (!e.summary && !conflicts(e))
        }

    internal fun stillMatches(expected: WechatConversationEvidence, active: NotificationSnapshot): Boolean =
        capture(active) == expected && allows(expected, expected.folded, expected.title.orEmpty())
}
