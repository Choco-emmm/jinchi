package com.campuseats.notify

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WechatFoldedEvidenceEvaluatorTest {
    private val evaluator = WechatFoldedEvidenceEvaluator
    private val name = "午饭群"
    private val single = NotificationSnapshot(
        NotificationChannelPolicy.WECHAT_PACKAGE, null, "msg", name, "[20条]老板：开团",
        "key", null, 1, 123L, conversationTitle = name, isGroupConversation = true, groupKey = "g",
    )

    private fun result(snapshot: NotificationSnapshot) = evaluator.evaluate(evaluator.capture(snapshot), name)

    @Test
    fun acceptsEitherConsistentStructure() {
        assertThat(result(single)).isInstanceOf(FoldedOwnershipResult.SingleGroupConfirmed::class.java)
        val structured = single.copy(
            conversationTitle = null, isGroupConversation = null, messagingConversationTitles = listOf(name),
        )
        assertThat(result(structured)).isInstanceOf(FoldedOwnershipResult.SingleGroupConfirmed::class.java)
        assertThat(result(structured.copy(incompleteMessageTitles = true)))
            .isInstanceOf(FoldedOwnershipResult.Preserved::class.java)
    }

    @Test
    fun acceptsRealWechatSingleGroupFoldedWithoutMessagingStyle() {
        val realWechat = NotificationSnapshot(
            packageName = NotificationChannelPolicy.WECHAT_PACKAGE,
            channelId = "message_channel_new_id",
            category = "msg",
            title = name,
            text = "[18条]老板: 今天休息",
            key = "k-real",
            tag = null,
            id = 1808422457,
            postTimeMillis = 123L,
            expandedText = null,
            conversationTitle = null,
            isGroupConversation = null,
            groupKey = "0|com.tencent.mm|1808422457|null|10235",
        )
        assertThat(result(realWechat)).isInstanceOf(FoldedOwnershipResult.SingleGroupConfirmed::class.java)
        assertThat(result(realWechat.copy(title = "WeChat")))
            .isInstanceOf(FoldedOwnershipResult.Preserved::class.java)
    }

    @Test
    fun countLastLineAndConflictingEvidenceCannotProveOwnership() {
        val bare = single.copy(conversationTitle = null, isGroupConversation = null)
        listOf(
            bare.copy(text = "[20条]"),
            bare.copy(text = "[20条]甲: 你好\n乙群: 其他消息"),
            bare.copy(text = "[20条]甲:\r\n乙群: 其他消息"),
            bare.copy(text = "[20条]   : 未知来源"),
            bare.copy(expandedText = "乙群: 其他消息"),
            bare.copy(expandedText = "小王：你好\n午饭群：开团"),
            single.copy(title = "微信"),
            single.copy(bigTitle = "小王"),
            single.copy(title = " "),
            single.copy(title = "午饭群二", conversationTitle = "午饭群二"),
            single.copy(isGroupSummary = true),
            single.copy(isGroupConversation = false),
            single.copy(text = "[20条]3个联系人发来20条消息"),
            single.copy(subText = "2 个联系人发来消息"),
            single.copy(messagingConversationTitles = listOf("小王", name)),
        ).forEach { assertThat(result(it)).isInstanceOf(FoldedOwnershipResult.Preserved::class.java) }
    }

    @Test
    fun recheckRejectsMixedUpdateEvenWhenIdentityIsUnchanged() {
        val evidence = requireNotNull(evaluator.capture(single))
        assertThat(evaluator.stillMatches(evidence, single)).isTrue()
        val mixed = single.copy(messagingConversationTitles = listOf("小王", name))
        assertThat(evaluator.stillMatches(evidence, mixed)).isFalse()
        assertThat(evaluator.stillMatches(evidence, single.copy(groupKey = "other"))).isFalse()
        assertThat(evaluator.stillMatches(evidence, single.copy(isGroupSummary = true))).isFalse()
    }
}
