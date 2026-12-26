package com.campuseats.delivery

import com.campuseats.storage.DeliveryEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B31 配送历史规律归纳：常见路线 / 典型间隔只来自明确落到点位的历史证据；
 * 样本不足不声称稳定规律；实选取餐点单独保留，规律不充当本次送达证据。
 */
class DeliveryPatternAnalyzerTest {

    private fun event(
        activityId: String,
        stage: DeliveryStage,
        pointId: String?,
        epochMillis: Long,
        detail: String = "配送消息",
    ) = DeliveryEvent(
        id = "$activityId-$pointId-$epochMillis",
        activityId = activityId,
        stage = stage,
        pointId = pointId,
        matchedAlias = pointId,
        senderName = "阿强",
        evidenceKind = DeliveryEvidenceKind.TEXT,
        detail = detail,
        sourceKey = "src-1",
        recordedAtEpochMillis = epochMillis,
    )

    @Test
    fun commonRouteIsOrderedByFrequencyThenFirstSeen() {
        val events = listOf(
            event("a-1", DeliveryStage.ARRIVED, "pp-2", 1_000),
            event("a-1", DeliveryStage.ARRIVED, "pp-1", 2_000),
            event("a-2", DeliveryStage.ARRIVED, "pp-2", 3_000),
            event("a-2", DeliveryStage.ARRIVED, "pp-1", 4_000),
            event("a-3", DeliveryStage.ARRIVED, "pp-2", 5_000),
        )

        val summary = DeliveryPatternAnalyzer.summarize(events, chosenPointId = "pp-1")

        // pp-2 出现 3 次排前，pp-1 出现 2 次在后。
        assertThat(summary.commonPointIds).containsExactly("pp-2", "pp-1")
        assertThat(summary.sufficientSample).isTrue()
        assertThat(summary.chosenPointId).isEqualTo("pp-1")
        assertThat(summary.isReferenceOnly).isTrue()
    }

    @Test
    fun onlyLocationEvidenceCountsTowardPattern() {
        val events = listOf(
            event("a-1", DeliveryStage.EN_ROUTE, "pp-1", 1_000),
            event("a-1", DeliveryStage.UNKNOWN, null, 2_000),
            event("a-1", DeliveryStage.ARRIVED, "pp-2", 3_000),
            event("a-2", DeliveryStage.ARRIVED, "pp-2", 4_000),
            event("a-2", DeliveryStage.ARRIVED, "pp-2", 5_000),
        )

        val summary = DeliveryPatternAnalyzer.summarize(events, chosenPointId = null)

        // 出发 / 未知 / 纯图片式无点位证据不计入规律；只有两条 ARRIVED pp-2 有效。
        assertThat(summary.commonPointIds).containsExactly("pp-2")
        assertThat(summary.sampleSize).isEqualTo(3)
    }

    @Test
    fun insufficientSampleReportsCautionWithoutInterval() {
        val events = listOf(
            event("a-1", DeliveryStage.ARRIVED, "pp-1", 1_000),
            event("a-1", DeliveryStage.ARRIVED, "pp-2", 2_000),
        )

        val summary = DeliveryPatternAnalyzer.summarize(events, chosenPointId = "pp-1")

        assertThat(summary.sufficientSample).isFalse()
        assertThat(summary.typicalIntervalMillis).isNull()
        assertThat(summary.cautionNote).isNotNull()
    }

    @Test
    fun typicalIntervalIsMedianOfConsecutiveGapsPerActivity() {
        val events = listOf(
            event("a-1", DeliveryStage.ARRIVED, "pp-1", 0L),
            event("a-1", DeliveryStage.ARRIVED, "pp-2", 10_000L),
            event("a-2", DeliveryStage.ARRIVED, "pp-1", 20_000L),
            event("a-2", DeliveryStage.ARRIVED, "pp-2", 30_000L),
            event("a-3", DeliveryStage.ARRIVED, "pp-1", 40_000L),
            event("a-3", DeliveryStage.ARRIVED, "pp-2", 55_000L),
        )

        val summary = DeliveryPatternAnalyzer.summarize(events, chosenPointId = null)

        // 间隔 10m、10m、15m，中位数 10m。
        assertThat(summary.typicalIntervalMillis).isEqualTo(10_000L)
    }

    @Test
    fun emptyHistoryHasConservativeNote() {
        val summary = DeliveryPatternAnalyzer.summarize(emptyList(), chosenPointId = null)

        assertThat(summary.commonPointIds).isEmpty()
        assertThat(summary.typicalIntervalMillis).isNull()
        assertThat(summary.cautionNote).isNotNull()
    }
}
