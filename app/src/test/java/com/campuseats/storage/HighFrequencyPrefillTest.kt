package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test

internal fun prefillOrder(time: Long, vararg items: GroupBuyOrderItem) = GroupBuyOrder(
    id = "order-$time",
    activityId = "old",
    items = items.toList(),
    totalPaidCents = 9900L,
    totalManuallyOverridden = true,
    shipDateEpochDay = 1L,
    courier = null,
    origin = "旧发货地",
    orderImagePaths = listOf("old.jpg"),
    pickupPointId = "old-point",
    received = true,
    createdAtEpochMillis = time,
    updatedAtEpochMillis = time,
)

internal fun prefillBatch(name: String, zone: PantryStorageType, time: Long = 1L) = PantryItem(
    id = "$name-$time",
    merchantId = "m",
    itemName = name,
    quantity = 3,
    unit = "份",
    storageType = zone,
    producedOnEpochDay = null,
    expiresOnEpochDay = null,
    referencePriceCents = 500L,
    sourceOrderId = null,
    note = "旧备注",
    depletedAtEpochMillis = null,
    createdAtEpochMillis = time,
    updatedAtEpochMillis = time,
)

class HighFrequencyPrefillTest {
    private val merchants = mapOf("old" to "m", "new" to "m", "other" to "x")
    private val bread = GroupBuyOrderItem("面包", 4, 300L, 2)
    private val zones = PantryStorageType.physicalZones.toSet()

    @Test fun latestMatchingLineIgnoresOtherMerchantsAndUnrelatedNewerOrders() {
        val history = OrderQuantityHistory(
            listOf(
                prefillOrder(2, bread, GroupBuyOrderItem("牛奶", 6)),
                prefillOrder(3, GroupBuyOrderItem("牛奶", 9)),
                prefillOrder(4, bread.copy(quantity = 8)).copy(activityId = "other"),
                prefillOrder(1, bread.copy(quantity = 2)).copy(updatedAtEpochMillis = 99),
            ),
            merchants,
        )
        assertThat(history.quantity("new", " 面包 ")).isEqualTo(4)
        assertThat(history.quantity("new", "牛奶")).isEqualTo(9)
        assertThat(history.quantity("new", "面")).isNull()
        assertThat(history.quantity("", "面包")).isNull()
        assertThat(history.quantity("new", "面包", "x")).isNull()
        assertThat(history.quantity("", "面包", "m")).isEqualTo(4)
    }

    @Test fun ambiguousOrInvalidLatestQuantityDoesNotReuseOlderValue() {
        for (latest in listOf(prefillOrder(2, bread, bread), prefillOrder(2, bread.copy(quantity = 0)))) {
            val history = OrderQuantityHistory(listOf(prefillOrder(1, bread), latest), merchants)
            assertThat(history.quantity("new", "面包")).isNull()
        }
    }

    @Test fun missingFullOrUnavailableZoneCannotBeSuggested() {
        val batch = prefillBatch("面包", PantryStorageType.FREEZER)
        for (status in listOf(PantrySpaceStatus.FULL, PantrySpaceStatus.UNAVAILABLE)) {
            val summary = ZoneSpaceSummary(batch.storageType, 3, status, null, null, status, null)
            val history = PantryZoneHistory.from(listOf(batch), listOf(summary))
            assertThat(history.zone("m", "面包")).isNull()
            assertThat(history.defaultZone(batch.storageType)).isEqualTo(PantryStorageType.UNSET)
        }
        assertThat(PantryZoneHistory(listOf(batch), emptySet()).zone("m", "面包")).isNull()
    }

    @Test fun latestBatchMustBeUnambiguousAndHavePhysicalZone() {
        val old = prefillBatch("面包", PantryStorageType.FREEZER)
        val recent = prefillBatch("面包", PantryStorageType.ROOM_TEMP, 2)
        fun resolve(vararg batches: PantryItem) = PantryZoneHistory(listOf(old, *batches), zones)
            .zone("m", "面包")
        assertThat(resolve(recent)).isEqualTo(PantryStorageType.ROOM_TEMP)
        assertThat(resolve(recent.copy(merchantId = "x"))).isEqualTo(PantryStorageType.FREEZER)
        assertThat(resolve(recent.copy(storageType = PantryStorageType.UNSET))).isNull()
        assertThat(resolve(recent.copy(recognizedSpec = "500g"))).isNull()
        assertThat(resolve(recent, recent.copy(storageType = PantryStorageType.FRIDGE))).isNull()
    }
}
