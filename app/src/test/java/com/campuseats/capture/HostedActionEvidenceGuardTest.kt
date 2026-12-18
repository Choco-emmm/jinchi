package com.campuseats.capture

import com.campuseats.core.Clock
import com.campuseats.parser.GroupBuyTimeParser
import com.campuseats.parser.HostedAction
import com.campuseats.parser.HostedActionType
import com.campuseats.parser.HostedConfidence
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class HostedActionEvidenceGuardTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 19)
    private val clock = object : Clock {
        override fun nowEpochMillis() = today.atStartOfDay(zone).toInstant().toEpochMilli()
        override fun zoneId() = zone
    }

    @Test
    fun conflictingModelDatesForOneSourceSessionCollapseToOneEvidenceBackedAction() {
        val sourceText = "周六配送｜上限30份"
        val supportedDay = GroupBuyTimeParser.parse(sourceText, clock).single().dateEpochDay
        val actions = listOf(
            create(today),
            create(LocalDate.of(2027, 1, 4)),
            create(LocalDate.of(2027, 1, 2)),
        )

        val result = HostedActionEvidenceGuard.constrain(actions, sourceText, clock)

        assertThat(result).hasSize(1)
        assertThat(result.single().openAtEpochMillis).isEqualTo(today.atStartOfDay(zone).toInstant().toEpochMilli())
        assertThat(result.single().openAtEpochMillis?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toEpochDay() })
            .isEqualTo(supportedDay)
    }

    @Test
    fun separateSaturdayAndSundayInvitationsKeepTheirOwnDates() {
        val saturday = today
        val sunday = today.plusDays(1)
        val sourceText = "周六团，周日团"
        val actions = listOf(create(saturday), create(sunday))

        val result = HostedActionEvidenceGuard.constrain(actions, sourceText, clock)

        assertThat(result).hasSize(2)
        assertThat(result.mapNotNull { it.openAtEpochMillis }.map {
            java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
        }).containsExactly(saturday, sunday).inOrder()
    }

    @Test
    fun unsupportedMultipleDatesBecomeOnePendingActionWithoutInventedTimes() {
        val actions = listOf(create(LocalDate.of(2027, 1, 4)), create(LocalDate.of(2027, 1, 2)))

        val result = HostedActionEvidenceGuard.constrain(actions, "周六配送｜上限30份", clock)

        assertThat(result).hasSize(1)
        assertThat(result.single().openAtEpochMillis).isNull()
        assertThat(result.single().confidence).isEqualTo(HostedConfidence.LOW)
        assertThat(result.single().openingIntentUncertain).isTrue()
    }

    private fun create(date: LocalDate) = HostedAction(
        type = HostedActionType.CREATE,
        openAtEpochMillis = date.atStartOfDay(zone).toInstant().toEpochMilli(),
        summary = "同一配送上限通知",
    )
}
