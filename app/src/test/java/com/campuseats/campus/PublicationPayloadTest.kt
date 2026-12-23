package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.RulePackMerchant
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PublicationPayloadTest {

    @Test
    fun benignGroupMentionAndDefaultJoinMarkerAreKeptInSubmissionPayload() {
        val merchant = RulePackMerchant(
            name = "一末食光",
            supplyMode = "CAMPUS_GROUP_MEAL",
            ruleNote = "近期通知以@所有人的餐段送达和取餐提示为主，未出现新的开团词、截单时间或预订窗口信息。",
            groupTemplates = listOf(
                GroupRuleTemplate(
                    referenceName = "参考规则 1",
                    open = listOf("开团"),
                    block = listOf("加入了群聊"),
                ),
            ),
        )
        val draft = CampusListDraft("draft", "午餐", "作者", "简介", mapOf("m1" to merchant))

        val submission = draft.forReview("作者")
        val sentMerchant = submission.merchants.single()

        assertThat(sentMerchant.ruleNote).contains("@所有人")
        assertThat(sentMerchant.groupTemplates.single().block).contains("加入了群聊")
        assertThat(sentMerchant.channels).isEmpty()
    }
}
