package com.campuseats.ui.eat

import com.campuseats.recommend.BookableMealActivity
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationReason
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.DishAlternative
import com.campuseats.storage.MealSlot
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PantryFreshness
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.SupplyMode
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class MealAlternativeComparisonTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun buildComparisonEntries_mixesSourcesAndLeavesUnknownDataBlank() {
        val cutoffMillis = Instant.parse("2026-12-27T04:00:00Z").toEpochMilli() // 12:00 Shanghai
        val groupRec = Recommendation(
            profile = profile("g1", "一食堂拼团", SupplyMode.CAMPUS_GROUP_MEAL),
            score = 1.0,
            reasons = listOf(RecommendationReason.RecentGood(2)),
            lastEatenAtEpochMillis = 1_760_000_000_000L,
            referencePriceCents = 1650L,
            recentGoodCount = 2,
            urgentCutoffAtEpochMillis = cutoffMillis,
            session = BookableMealActivity(
                merchantId = "g1",
                mealDateEpochDay = 20_814L,
                mealSlot = CampusMealSlot.LUNCH,
                activityId = "a1",
                cutoff = cutoffMillis,
                summary = "卤肉饭套餐",
            ),
        )
        val deliveryUnknownPrice = Recommendation(
            profile = profile("d1", "未知价格外卖", SupplyMode.DELIVERY),
            score = 0.8,
            reasons = listOf(RecommendationReason.NeverEaten),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )
        val pantryRec = Recommendation(
            profile = profile("pantry:p1", "囤货·燕麦", SupplyMode.ON_SITE, aliases = listOf("校外商超")),
            score = 0.5,
            reasons = listOf(RecommendationReason.PantryExpiry(PantryFreshness.FRESH, 5)),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
            pantryItem = PantryItem(
                id = "p1",
                merchantId = null,
                itemName = "即食燕麦",
                quantity = 2,
                unit = "份",
                storageType = PantryStorageType.ROOM_TEMP,
                producedOnEpochDay = null,
                expiresOnEpochDay = 20_820,
                referencePriceCents = null,
                sourceOrderId = null,
                note = null,
                sourceLabel = "校外商超",
                depletedAtEpochMillis = null,
                createdAtEpochMillis = 1L,
                updatedAtEpochMillis = 1L,
            ),
        )
        val dish = DishAlternative(
            day = 20_814L,
            slot = MealSlot.LUNCH,
            dishName = "泰式打抛饭",
            merchantName = "泰岛蛋",
            canteen = "三饭",
            floor = "二楼",
            stall = "泰岛蛋",
            referencePriceCents = 1800L,
        )

        val entries = buildMealComparisonEntries(
            alternatives = listOf(groupRec, deliveryUnknownPrice, pantryRec),
            dishAlternatives = listOf(dish),
            unavailableKeys = listOf("stale-m" to "stale-a"),
            merchantNames = mapOf("stale-m" to "已截单团餐"),
            pickupLocations = mapOf("a1" to "北门自提柜"),
            zone = zone,
        )

        assertThat(entries).hasSize(5)

        val group = entries[0]
        assertThat(group.sourceLabel).isEqualTo("校园团餐")
        assertThat(group.priceText).isEqualTo("¥16.50")
        assertThat(group.pickupText).isEqualTo("北门自提柜")
        assertThat(group.cutoffText).isEqualTo("12月27日 12:00")
        assertThat(group.lastReviewText).isEqualTo("近 14 天 2 次好评")
        assertThat(group.isAvailable).isTrue()

        val delivery = entries[1]
        assertThat(delivery.sourceLabel).isEqualTo("外卖")
        assertThat(delivery.priceText).isNull()
        assertThat(delivery.pickupText).isEqualTo("配送")
        assertThat(delivery.cutoffText).isNull()
        assertThat(delivery.lastReviewText).isNull()
        assertThat(delivery.isAvailable).isTrue()

        val pantry = entries[2]
        assertThat(pantry.title).isEqualTo("即食燕麦")
        assertThat(pantry.sourceLabel).isEqualTo("囤货现货")
        assertThat(pantry.priceText).isNull()
        assertThat(pantry.pickupText).contains("常温")
        assertThat(pantry.cutoffText).isNull()
        assertThat(pantry.lastReviewText).isNull()
        assertThat(pantry.isAvailable).isTrue()

        val dishEntry = entries[3]
        assertThat(dishEntry.title).isEqualTo("泰式打抛饭")
        assertThat(dishEntry.sourceLabel).isEqualTo("食堂档口")
        assertThat(dishEntry.priceText).isEqualTo("¥18.00")
        assertThat(dishEntry.pickupText).isEqualTo("三饭 · 二楼 · 泰岛蛋")
        assertThat(dishEntry.cutoffText).isNull()
        assertThat(dishEntry.lastReviewText).isNull()
        assertThat(dishEntry.isAvailable).isTrue()

        val stale = entries[4]
        assertThat(stale.title).isEqualTo("已截单团餐")
        assertThat(stale.isAvailable).isFalse()
        assertThat(stale.cutoffText).isEqualTo("已截单或不可订")
        assertThat(stale.priceText).isNull()
    }

    @Test
    fun buildComparisonEntries_prefersExplicitRecentBadWarningInLastReview() {
        val rec = Recommendation(
            profile = profile("m1", "踩雷店", SupplyMode.DELIVERY),
            score = 0.2,
            reasons = listOf(RecommendationReason.RecentBad(1)),
            lastEatenAtEpochMillis = 1_760_000_000_000L,
            referencePriceCents = 2200L,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
        )

        val entries = buildMealComparisonEntries(
            alternatives = listOf(rec),
            dishAlternatives = emptyList(),
            unavailableKeys = emptyList(),
            merchantNames = emptyMap(),
            pickupLocations = emptyMap(),
            zone = zone,
        )

        assertThat(entries.single().lastReviewText).isEqualTo("近 14 天 1 次踩雷")
    }

    private fun profile(
        id: String,
        name: String,
        supplyMode: SupplyMode,
        aliases: List<String> = emptyList(),
    ) = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = aliases,
            supplyMode = supplyMode,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            notes = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )
}
