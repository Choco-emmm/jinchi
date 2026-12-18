package com.campuseats.capture

import com.campuseats.core.Clock
import com.campuseats.parser.GroupBuyTimeParser
import com.campuseats.parser.HostedAction
import com.campuseats.parser.HostedActionType
import java.time.Instant

/**
 * Stops a single online notification from becoming several dated activities when the model invents dates.
 * Independent dates are retained only when both the original text and each action support a distinct day.
 */
internal object HostedActionEvidenceGuard {
    fun constrain(actions: List<HostedAction>, sourceText: String, clock: Clock): List<HostedAction> {
        val creates = actions.filter { it.type == HostedActionType.CREATE }
        if (creates.size <= 1) return actions

        // Only independently dated invitations justify multiple creations. A cutoff and delivery date are not two invitations.
        val invitations = Regex("(?:本|下)?(?:周|星期)[一二三四五六日天]\\s*(?:的|场)?(?:团|接龙)").findAll(sourceText)
            .mapNotNull { GroupBuyTimeParser.relayDate(it.value.replace("团", "接龙"), clock.today())?.toEpochDay() }.distinct().toList()
        val sourceDays = if (invitations.isNotEmpty()) invitations else GroupBuyTimeParser.parse(sourceText, clock)
            .filter { it.hasExplicitDate }
            .map { it.dateEpochDay }
            .distinct()
        val createDays = creates.map { action -> action.activityDays(clock) }
        val independentlySupported = invitations.size > 1 && creates.size == sourceDays.size &&
            createDays.all { days -> days != null && days.all { day -> day in sourceDays } } &&
            createDays.filterNotNull().distinct().size == creates.size
        if (independentlySupported) return actions

        val selected = if (sourceDays.size == 1) {
            creates.filter { sourceDays.single() in it.activityDays(clock).orEmpty() }
                .singleOrNull()
        } else null
        val survivor = selected ?: creates.first().copy(
            openAtEpochMillis = null,
            cutoffAtEpochMillis = null,
            pickupAtEpochMillis = null,
            deliveryStartEpochMillis = null,
            deliveryEndEpochMillis = null,
            confidence = com.campuseats.parser.HostedConfidence.LOW,
            openingIntentUncertain = true,
        )
        var retainedCreate = false
        return actions.filter { action ->
            if (action.type != HostedActionType.CREATE) return@filter true
            if (!retainedCreate && (action === selected || selected == null && action === creates.first())) {
                retainedCreate = true
                true
            } else false
        }.map { action -> if (selected == null && action.type == HostedActionType.CREATE) survivor else action }
    }

    fun HostedAction.activityDays(clock: Clock): Set<Long>? = listOfNotNull(
        deliveryStartEpochMillis, openAtEpochMillis,
        cutoffAtEpochMillis,
        pickupAtEpochMillis,
    ).map { Instant.ofEpochMilli(it).atZone(clock.zoneId()).toLocalDate().toEpochDay() }
        .distinct()
        .takeIf { it.size == 1 }
        ?.toSet()
}
