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
class PlaceStallFieldsTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var places: PlaceRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        places = PlaceRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun canteen(name: String): Place =
        places.upsert(PlaceDraft(name = name, kind = PlaceKind.CANTEEN, school = "广东工业大学", campus = "大学城校区"))

    @Test
    fun stall_fields_roundTrip() = runTest {
        val canteen = canteen("三饭")
        val stall = places.upsert(
            PlaceDraft(
                name = "泰岛蛋",
                kind = PlaceKind.STALL,
                parentCanteenId = canteen.id,
                floor = "二楼",
                stallNumber = "A12",
                locationNote = "上扶梯左手边",
                aliases = listOf("泰岛"),
            ),
        )

        val listed = places.observeStalls(canteen.id).first().single()
        assertThat(listed.stallNumber).isEqualTo("A12")
        assertThat(listed.locationNote).isEqualTo("上扶梯左手边")
        assertThat(listed.aliases).containsExactly("泰岛")
        assertThat(stall.floor).isEqualTo("二楼")
        // 档口自动沿用所属食堂的学校与校区。
        assertThat(listed.school).isEqualTo("广东工业大学")
        assertThat(listed.campus).isEqualTo("大学城校区")
    }

    @Test
    fun stallOnlyNumber_generatesDisplayName() = runTest {
        val canteen = canteen("三饭")

        val digits = places.upsert(
            PlaceDraft(name = "", kind = PlaceKind.STALL, parentCanteenId = canteen.id, stallNumber = "12"),
        )
        assertThat(digits.name).isEqualTo("12 号档口")

        val lettered = places.upsert(
            PlaceDraft(name = "", kind = PlaceKind.STALL, parentCanteenId = canteen.id, stallNumber = "A03"),
        )
        assertThat(lettered.name).isEqualTo("A03 档口")
    }

    @Test
    fun stallNumber_canRepeatAcrossCanteensAndFloors_notUniqueKey() = runTest {
        val canteenA = canteen("三饭")
        val canteenB = places.upsert(
            PlaceDraft(name = "四饭", kind = PlaceKind.CANTEEN, school = "广东工业大学", campus = "大学城校区"),
        )

        val first = places.upsert(
            PlaceDraft(name = "甲档", kind = PlaceKind.STALL, parentCanteenId = canteenA.id, floor = "二楼", stallNumber = "08"),
        )
        val second = places.upsert(
            PlaceDraft(name = "乙档", kind = PlaceKind.STALL, parentCanteenId = canteenB.id, floor = "一楼", stallNumber = "08"),
        )

        assertThat(first.id).isNotEqualTo(second.id)
        assertThat(places.allPlaces().filter { it.kind == PlaceKind.STALL }.map { it.stallNumber }).containsExactly("08", "08")
    }

    @Test
    fun stallNameLaterFilled_keepsSameIdentity() = runTest {
        val canteen = canteen("三饭")
        val numbered = places.upsert(
            PlaceDraft(name = "", kind = PlaceKind.STALL, parentCanteenId = canteen.id, stallNumber = "12"),
        )

        val renamed = places.upsert(
            PlaceDraft(id = numbered.id, name = "泰岛蛋", kind = PlaceKind.STALL, parentCanteenId = canteen.id, stallNumber = "12"),
        )
        assertThat(renamed.id).isEqualTo(numbered.id)
        assertThat(renamed.name).isEqualTo("泰岛蛋")
    }
}
