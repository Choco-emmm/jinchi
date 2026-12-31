package com.campuseats.delivery

import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.storage.PickupPoint
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeliveryNoticeClassifierTest {

    private fun point(id: String, name: String, aliases: List<String> = emptyList()) =
        PickupPoint(
            id = id,
            name = name,
            aliases = aliases,
            sortOrder = 0,
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        )

    private val own = point("p-own", "华工二饭", listOf("二饭"))
    private val other = point("p-other", "广工三饭", listOf("三饭"))

    private fun target(joined: Boolean = true) =
        DeliveryTarget(joined = joined, ownPoint = own, otherPoints = listOf(other))

    private fun notice(
        body: String,
        sender: String? = null,
        attachments: Set<TriggerAttachmentKind> = emptySet(),
        epoch: Long = 1_000L,
    ) = DeliveryNotice(
        body = body,
        senderName = sender,
        attachments = attachments,
        epochMillis = epoch,
    )

    @Test
    fun arrivedAtOwnPoint_withConfirmedTextConvention_remindsAndDoesNotPreserve() {
        val result = DeliveryNoticeClassifier.classify(
            notice("二饭的餐已到了，过来取"),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT),
        )

        assertThat(result.stage).isEqualTo(DeliveryStage.ARRIVED)
        assertThat(result.pointMatch).isEqualTo(DeliveryPointMatch.OWN_POINT)
        assertThat(result.matchedPointId).isEqualTo("p-own")
        assertThat(result.remindUser).isTrue()
        assertThat(result.preserveOriginal).isFalse()
        assertThat(result.evidenceKind).isEqualTo(DeliveryEvidenceKind.TEXT)
    }

    @Test
    fun firstOtherPointThenOwnPoint_onlyOwnPointReminds() {
        val first = DeliveryNoticeClassifier.classify(
            notice("三饭的餐先到了"),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT),
        )
        assertThat(first.pointMatch).isEqualTo(DeliveryPointMatch.OTHER_POINT)
        assertThat(first.stage).isEqualTo(DeliveryStage.ARRIVED)
        assertThat(first.remindUser).isFalse()
        assertThat(first.preserveOriginal).isTrue()

        val second = DeliveryNoticeClassifier.classify(
            notice("二饭这边也送到了"),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT),
        )
        assertThat(second.pointMatch).isEqualTo(DeliveryPointMatch.OWN_POINT)
        assertThat(second.remindUser).isTrue()
    }

    @Test
    fun nearOwnPoint_remindsButEnRouteOwnPointIsProgressOnly() {
        val near = DeliveryNoticeClassifier.classify(
            notice("二饭快到了"),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT),
        )
        assertThat(near.stage).isEqualTo(DeliveryStage.NEAR)
        assertThat(near.remindUser).isTrue()

        val enRoute = DeliveryNoticeClassifier.classify(
            notice("二饭那边已经出发"),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT),
        )
        assertThat(enRoute.stage).isEqualTo(DeliveryStage.EN_ROUTE)
        assertThat(enRoute.pointMatch).isEqualTo(DeliveryPointMatch.OWN_POINT)
        assertThat(enRoute.remindUser).isFalse()
        assertThat(enRoute.preserveOriginal).isTrue()
    }

    @Test
    fun unconfirmedConvention_bareLocationWithoutVerb_isNotArrivalEvidence() {
        val result = DeliveryNoticeClassifier.classify(
            notice("二饭"),
            target(),
            DeliveryConvention(), // 未知通知习惯
        )

        assertThat(result.stage).isEqualTo(DeliveryStage.UNKNOWN)
        assertThat(result.pointMatch).isEqualTo(DeliveryPointMatch.OWN_POINT)
        assertThat(result.remindUser).isFalse()
        assertThat(result.preserveOriginal).isTrue()
    }

    @Test
    fun imageOnlyNotice_preservesOriginalAndDoesNotGuessLocation() {
        val result = DeliveryNoticeClassifier.classify(
            notice("[图片]", attachments = setOf(TriggerAttachmentKind.IMAGE)),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.IMAGE_ONLY),
        )

        assertThat(result.evidenceKind).isEqualTo(DeliveryEvidenceKind.IMAGE_ONLY)
        assertThat(result.stage).isEqualTo(DeliveryStage.UNKNOWN)
        assertThat(result.pointMatch).isEqualTo(DeliveryPointMatch.UNMATCHED)
        assertThat(result.remindUser).isFalse()
        assertThat(result.preserveOriginal).isTrue()
    }

    @Test
    fun imageWithText_isImageWithTextEvidenceKind() {
        val result = DeliveryNoticeClassifier.classify(
            notice("[图片] 二饭已到", attachments = setOf(TriggerAttachmentKind.IMAGE)),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.IMAGE_WITH_TEXT),
        )

        assertThat(result.evidenceKind).isEqualTo(DeliveryEvidenceKind.IMAGE_WITH_TEXT)
        assertThat(result.stage).isEqualTo(DeliveryStage.ARRIVED)
        assertThat(result.pointMatch).isEqualTo(DeliveryPointMatch.OWN_POINT)
        assertThat(result.remindUser).isTrue()
    }

    @Test
    fun designatedCourier_mismatchSender_doesNotRemindAndPreserves() {
        val result = DeliveryNoticeClassifier.classify(
            notice("二饭已到", sender = "隔壁群的小张"),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT, designatedCourier = "送餐员阿强"),
        )

        assertThat(result.remindUser).isFalse()
        assertThat(result.preserveOriginal).isTrue()
    }

    @Test
    fun designatedCourier_matchingSender_isAccepted() {
        val result = DeliveryNoticeClassifier.classify(
            notice("二饭已到", sender = "送餐员阿强"),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT, designatedCourier = "送餐员阿强"),
        )

        assertThat(result.remindUser).isTrue()
    }

    @Test
    fun ambiguousMultiplePoints_preservesOriginal() {
        val result = DeliveryNoticeClassifier.classify(
            notice("二饭和三饭都到了"),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT),
        )

        assertThat(result.pointMatch).isEqualTo(DeliveryPointMatch.AMBIGUOUS)
        assertThat(result.matchedPointId).isNull()
        assertThat(result.matchedAlias).isNull()
        assertThat(result.evidenceKind).isEqualTo(DeliveryEvidenceKind.AMBIGUOUS)
        assertThat(result.remindUser).isFalse()
        assertThat(result.preserveOriginal).isTrue()
    }

    @Test
    fun notJoined_evenOwnArrivalDoesNotRemind() {
        val result = DeliveryNoticeClassifier.classify(
            notice("二饭已到"),
            target(joined = false),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT),
        )

        assertThat(result.remindUser).isFalse()
    }

    @Test
    fun elapsedTimeAloneNeverImpliesArrival() {
        // 超过半小时仍无明确到餐文字：不能凭时间间隔推断本人已到餐。
        val result = DeliveryNoticeClassifier.classify(
            notice("二饭那边"),
            target(),
            DeliveryConvention(mode = DeliveryMessageMode.TEXT),
        )

        assertThat(result.stage).isEqualTo(DeliveryStage.UNKNOWN)
        assertThat(result.remindUser).isFalse()
        assertThat(result.preserveOriginal).isTrue()
    }

    @Test
    fun unknownStageEnumFallsBackSafely() {
        assertThat(DeliveryStage.fromRaw("NOT_A_STAGE")).isEqualTo(DeliveryStage.UNKNOWN)
        assertThat(DeliveryMessageMode.fromRaw(null)).isEqualTo(DeliveryMessageMode.UNKNOWN)
        assertThat(DeliveryEvidenceKind.fromRaw("??")).isEqualTo(DeliveryEvidenceKind.AMBIGUOUS)
    }
}
