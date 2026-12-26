package com.campuseats.recommend

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealRecordRepository
import com.campuseats.storage.MealSlot
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.PlaceDraft
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.PlaceRepository
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures.merchantProfile
import com.campuseats.ui.eat.MealDeckPolicy
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MultiCanteenDeckScopeTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var places: PlaceRepository
    private lateinit var merchants: MerchantRepository
    private lateinit var meals: MealRecordRepository
    private lateinit var service: RecommendationService

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        places = PlaceRepository(database, clock)
        merchants = MerchantRepository(database, clock)
        meals = MealRecordRepository(database, clock)
        service = RecommendationService(
            merchantRepository = merchants,
            mealRecordRepository = meals,
            urgentProvider = NoUrgentGroupMeals,
            clock = clock,
            placeFlow = places.observePlaces(),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun stratifiedWeightsPreventManyStallCanteenFromDominatingSingleStallCanteen() {
        val canteenACards = List(10) { idx ->
            Recommendation(
                profile = merchantProfile("a-$idx", name = "A档口$idx", supplyMode = SupplyMode.ON_SITE),
                score = 20.0,
                reasons = emptyList(),
                lastEatenAtEpochMillis = null,
                referencePriceCents = null,
                recentGoodCount = 0,
                urgentCutoffAtEpochMillis = null,
                canteenGroupId = "canteen-a",
            )
        }
        val canteenBCard = Recommendation(
            profile = merchantProfile("b-0", name = "B档口0", supplyMode = SupplyMode.ON_SITE),
            score = 20.0,
            reasons = emptyList(),
            lastEatenAtEpochMillis = null,
            referencePriceCents = null,
            recentGoodCount = 0,
            urgentCutoffAtEpochMillis = null,
            canteenGroupId = "canteen-b",
        )
        val pool = canteenACards + canteenBCard
        val draws = List(100) { i ->
            val deck = MealDeckPolicy(sample = { i / 100.0 })
            deck.advance(pool)
            deck.summary(pool).current!!.canteenGroupId
        }
        assertThat(draws.count { it == "canteen-a" }).isEqualTo(50)
        assertThat(draws.count { it == "canteen-b" }).isEqualTo(50)
    }

    @Test
    fun subsequentDrawPrefersDifferentCanteenStratumBeforeRepeatingSameCanteen() {
        val pool = listOf(
            Recommendation(
                profile = merchantProfile("a-1", name = "三饭甲"),
                score = 20.0, reasons = emptyList(), lastEatenAtEpochMillis = null,
                referencePriceCents = null, recentGoodCount = 0, urgentCutoffAtEpochMillis = null,
                canteenGroupId = "canteen-3",
            ),
            Recommendation(
                profile = merchantProfile("a-2", name = "三饭乙"),
                score = 20.0, reasons = emptyList(), lastEatenAtEpochMillis = null,
                referencePriceCents = null, recentGoodCount = 0, urgentCutoffAtEpochMillis = null,
                canteenGroupId = "canteen-3",
            ),
            Recommendation(
                profile = merchantProfile("b-1", name = "二饭甲"),
                score = 20.0, reasons = emptyList(), lastEatenAtEpochMillis = null,
                referencePriceCents = null, recentGoodCount = 0, urgentCutoffAtEpochMillis = null,
                canteenGroupId = "canteen-2",
            ),
        )
        val deck = MealDeckPolicy(sample = { 0.0 })
        deck.advance(pool)
        val firstCanteen = deck.summary(pool).current!!.canteenGroupId
        deck.advance(pool)
        val secondCanteen = deck.summary(pool).current!!.canteenGroupId
        assertThat(setOf(firstCanteen, secondCanteen)).containsExactly("canteen-3", "canteen-2")
    }

    @Test
    fun multiCanteenFilterIncludesSelectedCanteensAndExcludesOthers() = runTest {
        val sanFan = places.upsert(PlaceDraft(name = "三饭", kind = PlaceKind.CANTEEN, school = "广工", campus = "大学城"))
        val erFan = places.upsert(PlaceDraft(name = "二饭", kind = PlaceKind.CANTEEN, school = "广工", campus = "大学城"))
        val yiFan = places.upsert(PlaceDraft(name = "一饭", kind = PlaceKind.CANTEEN, school = "广工", campus = "大学城"))

        val stall3 = places.upsert(PlaceDraft(name = "泰岛蛋", kind = PlaceKind.STALL, parentCanteenId = sanFan.id, floor = "二楼"))
        val stall2 = places.upsert(PlaceDraft(name = "烧腊档", kind = PlaceKind.STALL, parentCanteenId = erFan.id, floor = "一楼"))
        val stall1 = places.upsert(PlaceDraft(name = "肠粉档", kind = PlaceKind.STALL, parentCanteenId = yiFan.id, floor = "一楼"))

        merchants.createMerchant(MerchantDraft(channels = emptyList(), name = "泰岛蛋", supplyMode = SupplyMode.ON_SITE, venueKind = OnSiteKind.CANTEEN, placeId = stall3.id))
        merchants.createMerchant(MerchantDraft(channels = emptyList(), name = "烧腊档", supplyMode = SupplyMode.ON_SITE, venueKind = OnSiteKind.CANTEEN, placeId = stall2.id))
        merchants.createMerchant(MerchantDraft(channels = emptyList(), name = "肠粉档", supplyMode = SupplyMode.ON_SITE, venueKind = OnSiteKind.CANTEEN, placeId = stall1.id))
        merchants.createMerchant(MerchantDraft(channels = emptyList(), name = "校外轻食", supplyMode = SupplyMode.DELIVERY))

        val scoped = service.observeRecommendations(
            filters = RecommendationFilters(canteenPlaceIds = setOf(sanFan.id, erFan.id)),
        ).first()

        assertThat(scoped.map { it.merchantName }).containsExactly("泰岛蛋", "烧腊档")
        assertThat(scoped.associate { it.merchantName to it.canteenGroupId }).containsExactly(
            "泰岛蛋", sanFan.id,
            "烧腊档", erFan.id,
        )
    }

    @Test
    fun mealPlanningPersistsPerSlotDefaultCanteenScopeIndependently() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = UserPreferencesRepository(
            com.campuseats.testutil.TestFixtures.newTestDataStore(
                context.cacheDir, backgroundScope, "scope-${java.util.UUID.randomUUID()}.preferences_pb",
            ),
        )
        repo.updateMealPlanningPreferences(
            MealPlanningPreferences(
                defaultCanteenIdsBySlot = mapOf(
                    MealSlot.LUNCH to setOf("canteen-3", "canteen-2"),
                    MealSlot.DINNER to setOf("canteen-1"),
                ),
            ),
        )
        val loaded = repo.observePreferences().first().mealPlanning
        assertThat(loaded.defaultCanteenIdsBySlot).containsExactly(
            MealSlot.LUNCH, setOf("canteen-3", "canteen-2"),
            MealSlot.DINNER, setOf("canteen-1"),
        )
    }
}
