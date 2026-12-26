package com.campuseats.campus

import androidx.room.withTransaction
import com.campuseats.core.AppContainer
import com.campuseats.storage.*
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.update.AppVersion
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal val activityCode = Regex("A[A-Za-z0-9_-]{22}")

@Serializable
internal data class SharedActivity(
    val merchant: String,
    val mode: GroupBuyActivityMode,
    val mealDay: Long? = null,
    val slot: CampusMealSlot? = null,
    val cutoff: Long? = null,
    val closed: Boolean,
    val points: List<String> = emptyList(),
    val summary: String = "",
) {
    val supply get() = if (mode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL)
        SupplyMode.CAMPUS_GROUP_MEAL else SupplyMode.ONLINE_BAKERY
}

private val GroupBuyActivity.isDirectEvidence get() = timeSource != TimeSource.HISTORY && timeSource != TimeSource.ESTIMATE

internal fun GroupBuyActivity.forActivityShare(merchant: String, pointNames: Map<String, String>) = SharedActivity(
    merchant, activityMode, mealDateEpochDay.takeIf { isDirectEvidence }, mealSlot.takeIf { isDirectEvidence },
    cutoffAtEpochMillis.takeIf { isDirectEvidence && !cutoffIsEstimated },
    closed = isClosed || bookingState == BookingState.CLOSED,
    points = providedPickupPointIds.mapNotNull(pointNames::get).distinct(),
)

@Serializable
internal data class ActivityPreview(
    val activity: SharedActivity, val created: Long, val expires: Long,
    val schemaVersion: Int, val senderAppVersion: AppVersion,
) {
    fun status(now: Long, merchantId: String?, local: List<GroupBuyActivity>): String {
        if (activity.closed || activity.cutoff?.let { it <= now } == true) return "已截单"
        if (merchantId != null && activity.mealDay != null && activity.slot != null &&
            activity.mode == GroupBuyActivityMode.CAMPUS_GROUP_MEAL) {
            val match = local.singleOrNull {
                it.merchantId == merchantId && it.activityMode == activity.mode &&
                    it.mealDateEpochDay == activity.mealDay && it.mealSlot == activity.slot && it.isDirectEvidence
            }
            if (match != null && match.updatedAtEpochMillis > created * 1000 && match.updatedAtEpochMillis <= now &&
                (match.isClosed || match.bookingState == BookingState.CLOSED ||
                    (!match.cutoffIsEstimated && match.cutoffAtEpochMillis?.let { it <= now } == true))) {
                return "已截单 · 本机有更新的同场信息"
            }
        }
        return "分享时的快照，请向商家核实是否仍可预订"
    }
}

internal suspend fun CampusListService.activityPreview(code: String, confirming: Boolean = false, receipt: (String) -> Unit = {}): ActivityPreview {
    require(activityCode.matches(code))
    val response = post(if (confirming) "shares/deliver" else "shares/preview",
        buildJsonObject {
            put("code", code)
            if (confirming) put("withReceipt", true)
        }, null)
    response["importReceipt"]?.let { receipt(it.jsonPrimitive.content) }
    val value = Json.decodeFromJsonElement<ActivityPreview>(JsonObject(response - "importReceipt"))
    if (value.schemaVersion != RULE_PACK_VERSION || value.senderAppVersion.code > AppVersion.current.code) {
        throw CampusServiceError(426, "upgrade_required")
    }
    return value
}

internal suspend fun AppContainer.saveActivityMerchant(snapshot: SharedActivity) = database.withTransaction {
    val matches = database.merchantDao().getAllMerchants().filter {
        it.deletedAtEpochMillis == null && it.name == snapshot.merchant && it.supplyMode == snapshot.supply
    }
    require(matches.size <= 1) { "有多个同名商家，请到商家页核对。" }
    if (matches.isNotEmpty()) return@withTransaction false
    merchantRepository.createQuickMerchant(snapshot.merchant, snapshot.supply)
    true
}
