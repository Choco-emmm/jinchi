package com.campuseats.campus

import com.campuseats.storage.backup.GroupRuleTemplate
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SubmissionErrorFormatterTest {
    @Test
    fun formatsMerchantGroupTemplateBlockKeywordWithNameAndSnippet() {
        val merchants = MutableList(18) { index ->
            if (index == 17) {
                RulePackMerchant(
                    name = "壹口麻糍",
                    supplyMode = "CAMPUS_GROUP_MEAL",
                    groupTemplates = listOf(
                        GroupRuleTemplate(
                            referenceName = "参考规则 1",
                            block = listOf("微信红包"),
                        ),
                    ),
                )
            } else {
                RulePackMerchant(name = "店$index", supplyMode = "CAMPUS_GROUP_MEAL")
            }
        }
        val error = CampusServiceError(
            status = 400,
            reason = "invalid_content",
            field = "merchants[17].groupTemplates[0].block[0]",
            detail = "contact_or_link",
        )
        val message = formatCampusValidationError(error, merchants = merchants)
        assertThat(message).contains("壹口麻糍")
        assertThat(message).contains("群消息屏蔽词")
        assertThat(message).contains("微信红包")
        assertThat(message).contains("联系方式")
    }

    @Test
    fun formatsPublicIntroRuleNoteAndRecommendationReason() {
        val merchants = listOf(
            RulePackMerchant(
                name = "央觅轻食",
                supplyMode = "CAMPUS_GROUP_MEAL",
                publicIntro = "加微信下单更快更优惠",
                ruleNote = "A".repeat(40),
            ),
        )
        val recommendations = listOf(
            ListRecommendation(
                id = "r1",
                kind = ListRecommendation.KIND_ITEM,
                name = "青柠茶",
                reason = "找店主wx领券",
            ),
        )

        val introMsg = formatCampusValidationError(
            CampusServiceError(400, "invalid_content", "merchants[0].publicIntro", "contact_or_link"),
            merchants = merchants,
        )
        assertThat(introMsg).contains("央觅轻食")
        assertThat(introMsg).contains("公开简介")
        assertThat(introMsg).contains("加微信下单更快更优惠")

        val noteMsg = formatCampusValidationError(
            CampusServiceError(400, "invalid_content", "merchants[0].ruleNote", "invalid_text"),
            merchants = merchants,
        )
        assertThat(noteMsg).contains("发团规律说明")
        assertThat(noteMsg).contains("文字格式或长度不符合要求")
        assertThat(noteMsg).contains("…")

        val recMsg = formatCampusValidationError(
            CampusServiceError(400, "invalid_content", "recommendations[0].reason", "contact_or_link"),
            recommendations = recommendations,
        )
        assertThat(recMsg).contains("推荐「青柠茶」")
        assertThat(recMsg).contains("推荐理由")
        assertThat(recMsg).contains("找店主wx领券")
    }

    @Test
    fun handlesTopLevelOutOfBoundsAndBlankErrorsGracefully() {
        val topLevel = formatCampusValidationError(
            CampusServiceError(400, "invalid_content", "note", "contact_or_link"),
        )
        assertThat(topLevel).contains("食单简介")
        assertThat(topLevel).contains("联系方式")

        val oob = formatCampusValidationError(
            CampusServiceError(400, "invalid_content", "merchants[5].pickupPoints[0]", "contact_or_link"),
            merchants = emptyList(),
        )
        assertThat(oob).contains("第 6 家商家")
        assertThat(oob).contains("取餐点")

        val blank = formatCampusValidationError(
            CampusServiceError(400, "invalid_content", "", ""),
            suffix = "，草稿已保留",
        )
        assertThat(blank).contains("内容校验未通过")
        assertThat(blank).endsWith("，草稿已保留")
    }
}
