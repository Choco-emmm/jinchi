package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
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
class PlaceRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var places: PlaceRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        merchants = MerchantRepository(database, clock)
        places = PlaceRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun canteen(name: String, campus: String? = "大学城校区", school: String? = "广东工业大学"): Place =
        places.upsert(
            PlaceDraft(
                name = name,
                kind = PlaceKind.CANTEEN,
                school = school,
                campus = campus,
            ),
        )

    @Test
    fun upsert_canteen_isListedAsCanteen() = runTest {
        val canteen = canteen("三饭")

        val listed = places.observeCanteens().first()
        assertThat(listed.map { it.id }).contains(canteen.id)
        assertThat(listed.first { it.id == canteen.id }.kind).isEqualTo(PlaceKind.CANTEEN)
    }

    @Test
    fun upsert_stall_requiresExistingCanteenParent() = runTest {
        val canteen = canteen("三饭")

        val stall = places.upsert(
            PlaceDraft(
                name = "泰岛蛋",
                kind = PlaceKind.STALL,
                parentCanteenId = canteen.id,
                campus = "大学城校区",
                school = "广东工业大学",
            ),
        )

        val stalls = places.observeStalls(canteen.id).first()
        assertThat(stalls.map { it.id }).contains(stall.id)
        assertThat(stall.parentCanteenId).isEqualTo(canteen.id)
    }

    @Test
    fun upsert_stall_rejectsMissingParentCanteen() = runTest {
        val failure = runCatching {
            places.upsert(
                PlaceDraft(
                    name = "无名档口",
                    kind = PlaceKind.STALL,
                    parentCanteenId = "missing-id",
                ),
            )
        }
        assertThat(failure.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun upsert_stall_rejectsParentBeingAnotherStall() = runTest {
        val canteen = canteen("三饭")
        val firstStall = places.upsert(
            PlaceDraft(
                name = "一楼档口",
                kind = PlaceKind.STALL,
                parentCanteenId = canteen.id,
            ),
        )

        val failure = runCatching {
            places.upsert(
                PlaceDraft(
                    name = "子档口",
                    kind = PlaceKind.STALL,
                    parentCanteenId = firstStall.id,
                ),
            )
        }
        assertThat(failure.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun upsert_duplicateSameCampusSameKindRejected_butCrossCampusAllowed() = runTest {
        canteen("三饭", campus = "大学城校区")

        val duplicate = runCatching {
            places.upsert(
                PlaceDraft(
                    name = "三饭",
                    kind = PlaceKind.CANTEEN,
                    campus = "大学城校区",
                    school = "广东工业大学",
                ),
            )
        }
        assertThat(duplicate.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)

        val otherCampus = places.upsert(
            PlaceDraft(
                name = "三饭",
                kind = PlaceKind.CANTEEN,
                campus = "东风路校区",
                school = "广东工业大学",
            ),
        )
        assertThat(otherCampus.id).isNotNull()
        assertThat(places.observeCanteens().first()).hasSize(2)
    }

    @Test
    fun upsert_stall_canLinkOptionalMerchant_withoutRequiringMerchant() = runTest {
        val canteen = canteen("三饭")
        val merchant = merchants.createMerchant(
            MerchantDraft(
                name = "泰岛蛋档",
                supplyMode = SupplyMode.ON_SITE,
                channels = emptyList(),
            ),
        )

        val linked = places.upsert(
            PlaceDraft(
                name = "泰岛蛋",
                kind = PlaceKind.STALL,
                parentCanteenId = canteen.id,
                merchantId = merchant.merchant.id,
            ),
        )
        assertThat(linked.merchantId).isEqualTo(merchant.merchant.id)

        // 不挂商家也能建档：档口存在不要求先建商家。
        val standalone = places.upsert(
            PlaceDraft(
                name = "面档",
                kind = PlaceKind.STALL,
                parentCanteenId = canteen.id,
            ),
        )
        assertThat(standalone.merchantId).isNull()
    }

    @Test
    fun mealRecord_canReferenceCanteenPlace_withoutVirtualMerchant() = runTest {
        val mealRepository = MealRecordRepository(database, clock)
        val canteen = canteen("三饭")

        val record = mealRepository.upsert(
            MealRecordDraft(
                itemNames = listOf("套餐"),
                paidPriceCents = 1200,
                placeId = canteen.id,
            ),
        )

        assertThat(record.placeId).isEqualTo(canteen.id)
        assertThat(record.merchantId).isNull()
        val byPlace = mealRepository.recordsForPlace(canteen.id)
        assertThat(byPlace.map { it.id }).contains(record.id)
    }
}
