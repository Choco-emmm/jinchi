package com.campuseats.ui.pantry

import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 批次分组聚合为只读派生：同来源 / 温区 / 单位 / 品名的批次合并展示，
 * 汇总总件数、批次数与最近到期日；同名不同来源 / 温区 / 单位 / 商家不强并。
 */
class PantryBatchingTest {

    private val today = 19_000

    @Test
    fun groupsBatchesWithSameKey_totalsQuantityCountAndNearestExpiry() {
        val first = batch(
            id = "a",
            name = "原味贝果",
            merchantId = "bakery",
            unit = "袋",
            zone = PantryStorageType.FREEZER,
            quantity = 3,
            expiresOn = today + 5,
            createdAt = 100L,
        )
        val second = batch(
            id = "b",
            name = "原味贝果",
            merchantId = "bakery",
            unit = "袋",
            zone = PantryStorageType.FREEZER,
            quantity = 2,
            expiresOn = today + 12,
            createdAt = 200L,
        )

        val groups = groupPantryBatches(listOf(second, first))

        assertThat(groups).hasSize(1)
        val group = groups.single()
        assertThat(group.totalQuantity).isEqualTo(5)
        assertThat(group.batchCount).isEqualTo(2)
        assertThat(group.nearestExpiryEpochDay).isEqualTo(today + 5)
        // 组内按最早到期优先（EFEF），与入库先后无关。
        assertThat(group.batches.map { it.id }).containsExactly("a", "b").inOrder()
    }

    @Test
    fun doesNotMergeDifferentZoneUnitSourceLabelOrMerchant() {
        val base = batch(
            id = "base",
            name = "核桃",
            merchantId = null,
            unit = "份",
            zone = PantryStorageType.ROOM_TEMP,
            quantity = 1,
            expiresOn = null,
            sourceLabel = "老家寄的",
        )
        val differentZone = base.copy(id = "zone", storageType = PantryStorageType.FRIDGE)
        val differentUnit = base.copy(id = "unit", unit = "罐")
        val differentSource = base.copy(id = "source", sourceLabel = "朋友送的")
        val differentMerchant = base.copy(id = "merchant", merchantId = "shop")

        val groups = groupPantryBatches(listOf(base, differentZone, differentUnit, differentSource, differentMerchant))

        assertThat(groups).hasSize(5)
        assertThat(groups.flatMap { it.batches }.map { it.id })
            .containsExactly("base", "zone", "unit", "source", "merchant")
    }

    @Test
    fun batchesWithSameKeyMergeRegardlessOfExpiry_andTotalSumsRemaining() {
        val noExpiry = batch(
            id = "no-expiry",
            name = "核桃",
            merchantId = null,
            unit = "份",
            zone = PantryStorageType.ROOM_TEMP,
            quantity = 4,
            expiresOn = null,
            sourceLabel = "老家寄的",
        )
        val withExpiry = batch(
            id = "with-expiry",
            name = "核桃",
            merchantId = null,
            unit = "份",
            zone = PantryStorageType.ROOM_TEMP,
            quantity = 3,
            expiresOn = today + 9,
            sourceLabel = "老家寄的",
        )

        // 分组只按来源 / 温区 / 单位 / 品名，到期日不参与分组；同键并入同一组，最近到期日取最早。
        val groups = groupPantryBatches(listOf(noExpiry, withExpiry))

        assertThat(groups).hasSize(1)
        val group = groups.single()
        assertThat(group.totalQuantity).isEqualTo(7)
        assertThat(group.nearestExpiryEpochDay).isEqualTo(today + 9)
        // 组内最早到期优先，无到期日靠后。
        assertThat(group.batches.map { it.id }).containsExactly("with-expiry", "no-expiry").inOrder()
    }

    @Test
    fun groupNearestExpiryIsNullWhenNoBatchHasExpiry() {
        val item = batch(
            id = "no-expiry",
            name = "木耳",
            merchantId = null,
            unit = "份",
            zone = PantryStorageType.ROOM_TEMP,
            quantity = 4,
            expiresOn = null,
            sourceLabel = null,
        )

        val group = groupPantryBatches(listOf(item)).single()

        assertThat(group.nearestExpiryEpochDay).isNull()
        assertThat(group.totalQuantity).isEqualTo(4)
    }

    @Test
    fun sortExpiryPinsExpiredAndExpiringBeforeFreshAndNoExpiry() {
        val expired = groupOf(
            id = "expired",
            name = "陈面包",
            expiresOn = today - 2,
            createdAt = 1L,
        )
        val expiring = groupOf(
            id = "expiring",
            name = "临期吐司",
            expiresOn = today + 2,
            createdAt = 1L,
        )
        val fresh = groupOf(
            id = "fresh",
            name = "新鲜法棍",
            expiresOn = today + 20,
            createdAt = 1L,
        )
        val noExpiry = groupOf(
            id = "no-expiry",
            name = "干货木耳",
            expiresOn = null,
            createdAt = 1L,
        )

        val sorted = sortPantryGroups(
            listOf(fresh, noExpiry, expired, expiring),
            PantrySortOption.EXPIRY,
            today,
        )

        assertThat(sorted.map { it.batches.first().id })
            .containsExactly("expired", "expiring", "fresh", "no-expiry")
            .inOrder()
    }

    @Test
    fun sortRecentUsesLatestCreation_quantityUsesTotalDesc_nameUsesDisplayName() {
        val old = groupOf(id = "old", name = "贝果", expiresOn = today + 10, createdAt = 10L, total = 3)
        val recent = groupOf(id = "recent", name = "可颂", expiresOn = today + 10, createdAt = 90L, total = 5)
        val large = groupOf(id = "large", name = "吐司", expiresOn = today + 10, createdAt = 1L, total = 9)

        assertThat(sortPantryGroups(listOf(old, recent), PantrySortOption.RECENT, today).map { it.batches.first().id })
            .containsExactly("recent", "old").inOrder()
        assertThat(sortPantryGroups(listOf(old, large), PantrySortOption.QUANTITY, today).map { it.batches.first().id })
            .containsExactly("large", "old").inOrder()
        // 名称按大小写不敏感的字符串自然序排列（可颂先于贝果）。
        assertThat(sortPantryGroups(listOf(old, recent), PantrySortOption.NAME, today).map { it.batches.first().id })
            .containsExactly("recent", "old").inOrder()
    }

    private fun batch(
        id: String,
        name: String,
        merchantId: String?,
        unit: String,
        zone: PantryStorageType,
        quantity: Int,
        expiresOn: Int?,
        createdAt: Long = 1L,
        sourceLabel: String? = null,
    ) = PantryItem(
        id = id,
        merchantId = merchantId,
        itemName = name,
        quantity = quantity,
        unit = unit,
        storageType = zone,
        producedOnEpochDay = null,
        expiresOnEpochDay = expiresOn,
        referencePriceCents = null,
        sourceOrderId = null,
        note = null,
        sourceLabel = sourceLabel,
        depletedAtEpochMillis = null,
        createdAtEpochMillis = createdAt,
        updatedAtEpochMillis = createdAt,
    )

    private fun groupOf(
        id: String,
        name: String,
        expiresOn: Int?,
        createdAt: Long,
        total: Int = 1,
    ): PantryBatchGroup {
        val item = batch(
            id = id,
            name = name,
            merchantId = "bakery",
            unit = "袋",
            zone = PantryStorageType.FRIDGE,
            quantity = total,
            expiresOn = expiresOn,
            createdAt = createdAt,
        )
        return PantryBatchGroup(
            key = pantryBatchKey(item),
            batches = listOf(item),
            totalQuantity = total,
            batchCount = 1,
            nearestExpiryEpochDay = expiresOn,
        )
    }
}
