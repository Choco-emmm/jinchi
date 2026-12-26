package com.campuseats.campus

import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.ImportSummary
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal val ImportSummary.wroteMerchant get() = merchantsAdded > 0 || (merchantsFilled ?: 0) > 0

// Only invoked after the business transaction has committed. A failed acknowledgement never repeats the import.
internal suspend fun AppContainer.recordShareWrite(receipt: String) {
    if (receipt.isBlank()) return
    try {
        campusListService.post("shares/import", buildJsonObject {
            put("receipt", receipt)
            put("deviceToken", catalogDeviceId)
        }, null)
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { /* Anonymous counts are best effort. */ }
}

internal suspend fun CampusListService.shareCount(row: PrivateShareRow): Int {
    val data = post("shares/count", buildJsonObject {
        put("code", row.code)
        put("management", row.management)
    }, null)
    return data.getValue("importCount").jsonPrimitive.int.also { require(it >= 0) }
}
