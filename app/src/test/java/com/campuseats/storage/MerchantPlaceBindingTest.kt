package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantPlaceBindingTest {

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

    private suspend fun canteen(name: String): Place =
        places.upsert(PlaceDraft(name = name, kind = PlaceKind.CANTEEN, school = "广东工业大学", campus = "大学城校区"))

    @Test
    fun createMerchant_withProposal_createsStallAndLinksBothWays() = runTest {
        val canteen = canteen("三饭")

        val profile = merchants.createMerchant(
            MerchantDraft(
                name = "泰岛蛋",
                supplyMode = SupplyMode.ON_SITE,
                channels = emptyList(),
                placeProposal = MerchantPlaceProposal(
                    canteenPlaceId = canteen.id,
                    stallName = "泰岛蛋",
                    floor = "二楼",
                    stallNumber = "A12",
                    locationNote = "上扶梯左手边",
                ),
            ),
        )

        val linked = requireNotNull(places.getPlace(profile.merchant.placeId!!))
        assertThat(linked.kind).isEqualTo(PlaceKind.STALL)
        assertThat(linked.parentCanteenId).isEqualTo(canteen.id)
        assertThat(linked.merchantId).isEqualTo(profile.merchant.id)
        assertThat(linked.floor).isEqualTo("二楼")
        assertThat(linked.stallNumber).isEqualTo("A12")
        assertThat(linked.locationNote).isEqualTo("上扶梯左手边")
    }

    @Test
    fun reuseExistingStall_switchesMerchant_andClearsOldMerchantPlaceId() = runTest {
        val canteen = canteen("三饭")
        val first = merchants.createMerchant(
            MerchantDraft(
                name = "旧档口",
                supplyMode = SupplyMode.ON_SITE,
                channels = emptyList(),
                placeProposal = MerchantPlaceProposal(canteenPlaceId = canteen.id, stallName = "旧档口"),
            ),
        )
        val stallId = first.merchant.placeId!!

        val second = merchants.createMerchant(
            MerchantDraft(
                name = "麻辣烫",
                supplyMode = SupplyMode.ON_SITE,
                channels = emptyList(),
                placeProposal = MerchantPlaceProposal(canteenPlaceId = canteen.id, existingPlaceId = stallId, stallName = "麻辣烫"),
            ),
        )

        val stall = requireNotNull(places.getPlace(stallId))
        assertThat(stall.merchantId).isEqualTo(second.merchant.id)
        assertThat(second.merchant.placeId).isEqualTo(stallId)

        val oldMerchant = requireNotNull(merchants.getMerchant(first.merchant.id))
        assertThat(oldMerchant.merchant.placeId).isNull()
    }

    @Test
    fun moveMerchant_toNewCanteen_unbindsOldPlace_keepsOldPlaceRecord() = runTest {
        val oldCanteen = canteen("三饭")
        val newCanteen = canteen("四饭")
        val profile = merchants.createMerchant(
            MerchantDraft(
                name = "泰岛蛋",
                supplyMode = SupplyMode.ON_SITE,
                channels = emptyList(),
                placeProposal = MerchantPlaceProposal(canteenPlaceId = oldCanteen.id, floor = "二楼"),
            ),
        )
        val oldStallId = profile.merchant.placeId!!

        val moved = merchants.updateMerchant(
            MerchantDraft(
                id = profile.merchant.id,
                name = "泰岛蛋",
                supplyMode = SupplyMode.ON_SITE,
                channels = emptyList(),
                placeProposal = MerchantPlaceProposal(canteenPlaceId = newCanteen.id, floor = "一楼"),
            ),
        )

        val oldStall = requireNotNull(places.getPlace(oldStallId))
        assertThat(oldStall.merchantId).isNull()
        val newStall = requireNotNull(places.getPlace(moved.merchant.placeId!!))
        assertThat(newStall.parentCanteenId).isEqualTo(newCanteen.id)
        assertThat(newStall.merchantId).isEqualTo(profile.merchant.id)
    }

    @Test
    fun merchantWithoutProposal_keepsExistingBinding() = runTest {
        val canteen = canteen("三饭")
        val profile = merchants.createMerchant(
            MerchantDraft(
                name = "泰岛蛋",
                supplyMode = SupplyMode.ON_SITE,
                channels = emptyList(),
                placeProposal = MerchantPlaceProposal(canteenPlaceId = canteen.id, stallName = "泰岛蛋"),
            ),
        )

        val updated = merchants.updateMerchant(
            MerchantDraft(id = profile.merchant.id, name = "泰岛蛋", supplyMode = SupplyMode.ON_SITE, channels = emptyList()),
        )
        assertThat(updated.merchant.placeId).isEqualTo(profile.merchant.placeId)
        val stall = requireNotNull(places.getPlace(profile.merchant.placeId!!))
        assertThat(stall.merchantId).isEqualTo(profile.merchant.id)
    }
}
