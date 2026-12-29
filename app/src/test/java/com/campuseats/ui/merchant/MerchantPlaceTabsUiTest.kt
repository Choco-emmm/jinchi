package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import com.campuseats.ui.place.PlaceListScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h720dp")
class MerchantPlaceTabsUiTest {
    @get:Rule val compose = createComposeRule()

    private fun tag(value: String) = compose.onNodeWithTag(value)

    private fun samplePlaces(): List<Place> = List(40) { index ->
        Place(
            id = "p$index", name = "同名", kind = PlaceKind.STALL,
            campus = if (index % 2 == 0) "东区" else "西区", floor = "${index + 1}楼",
            createdAtEpochMillis = 0L, updatedAtEpochMillis = 0L,
        )
    }

    private fun render(
        dark: Boolean,
        inlinePlaces: Boolean = false,
        places: List<Place> = samplePlaces(),
        onOpenPlaces: () -> Unit = {},
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    val holder = rememberSaveableStateHolder()
                    var page by remember { mutableStateOf("merchants") }
                    var filter by remember { mutableStateOf(MerchantFilter()) }
                    Box(Modifier.width(320.dp)) {
                        holder.SaveableStateProvider(page) {
                            when (page) {
                                "merchants" -> MerchantDirectory(
                                    merchants = emptyList(), groups = emptyList(),
                                    filter = filter, onFilterChange = { filter = it },
                                    onCreateMerchant = { page = "newMerchant" },
                                    onOpenPlaces = {
                                        onOpenPlaces()
                                        if (!inlinePlaces) page = "places"
                                    },
                                    onOpenDetail = {}, onLaunchPreferred = {}, onEditMerchant = {},
                                    onCreateGroup = {}, onDeleteGroup = {},
                                    placesContent = if (inlinePlaces) {
                                        { onSwitchToMerchants, openLists ->
                                            PlaceListScreen(
                                                places = places,
                                                onOpenPlace = { page = "editPlace" },
                                                onAddPlace = { page = "newPlace" },
                                                onSwitchToMerchants = onSwitchToMerchants,
                                                onOpenLists = openLists,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                )
                                "places" -> {
                                    var loaded by remember { mutableStateOf(false) }
                                    LaunchedEffect(Unit) {
                                        withFrameNanos { }
                                        loaded = true
                                    }
                                    PlaceListScreen(
                                        places = if (loaded) places else emptyList(),
                                        onOpenPlace = { page = "editPlace" },
                                        onAddPlace = { page = "newPlace" },
                                        onBack = { page = "merchants" },
                                    )
                                }
                                else -> TextButton(onClick = {
                                    page = if (page.endsWith("Place")) "places" else "merchants"
                                }) { Text(page) }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun light_primarySwitchAndAddActions() {
        render(false)
        tag("merchant_primary").assertIsSelected()
        tag("merchant_add").performClick()
        tag("directory_action_0").assertTextEquals("新建商家").performClick()
        compose.onNodeWithText("newMerchant").performClick()
        tag("merchant_open_places").performClick()
        tag("place_list_title").assertIsSelected()
        tag("place_list_add").performClick()
        tag("directory_action_0").assertTextEquals("新增场所").performClick()
        compose.onNodeWithText("newPlace").performClick()
        tag("merchant_primary").performClick()
        tag("merchant_primary").assertIsSelected()
    }

    @Test fun dark_singleLineSearchAndFilterRowSurviveSwitch() {
        render(true)
        val buttons = listOf("merchant_sort_button", "merchant_filter_sheet_button", "merchant_favorite_only")
        val centers = buttons.map { id ->
            tag(id).performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y
        }
        centers.forEach { assertEquals(centers.first(), it, 1f) }
        tag("merchant_favorite_only").performClick()
        tag("merchant_search_input").performTextReplacement("商户")
        val height = tag("merchant_search_input").fetchSemanticsNode().boundsInRoot.height
        val longQuery = "商户".repeat(40)
        tag("merchant_search_input").performTextReplacement(longQuery)
        assertEquals(height, tag("merchant_search_input").fetchSemanticsNode().boundsInRoot.height, 1f)
        tag("merchant_open_places").performClick()
        tag("merchant_primary").performClick()
        tag("merchant_search_input").assertTextContains(longQuery)
        tag("merchant_favorite_only").performScrollTo().assertIsSelected()
    }

    @Test fun dark_placeKindLocationAndScrollSurviveEditing() {
        render(true)
        tag("merchant_open_places").performClick()
        PlaceKind.entries.forEach { kind ->
            tag("place_filter_${kind.code}").performScrollTo().assertIsDisplayed()
        }
        tag("place_filter_STALL").performScrollTo().performClick()
        tag("place_search_input").performTextReplacement("东区")
        tag("place_list").performScrollToKey("place:p30")
        tag("place_search_input").assertIsDisplayed()
        tag("place_filter_STALL").assertDoesNotExist()
        tag("place_list_entry_16").assertTextContains("档口 · 东区 · 33楼").performClick()
        compose.onNodeWithText("editPlace").performClick()
        tag("place_list_entry_16").assertIsDisplayed()
        tag("place_search_input").assertTextContains("东区")
        tag("place_list").performScrollToIndex(0)
        tag("place_filter_STALL").assertIsSelected()
    }

    @Test fun inPlaceTabsSwitchBetweenMerchantsAndPlacesWithoutOpenPlacesFallback() {
        var openPlacesCalls = 0
        render(dark = false, inlinePlaces = true, onOpenPlaces = { openPlacesCalls++ })
        tag("merchant_primary").assertIsSelected()
        tag("merchant_search_input").assertIsDisplayed()

        fun bounds(id: String) = tag(id).fetchSemanticsNode().boundsInRoot
        val merchantTab = bounds("merchant_primary")
        tag("merchant_primary").assertTextEquals("商家")
        tag("merchant_open_places").assertTextEquals("场所")
        val square = bounds("directory_food_lists")
        val placeTab = bounds("merchant_open_places")
        val search = bounds("merchant_search_input")
        val add = bounds("merchant_add")

        tag("merchant_open_places").performClick()
        tag("place_list_title").assertIsSelected()
        tag("place_list_add").assertIsDisplayed()
        tag("place_search_input").assertIsDisplayed()
        tag("place_list_entry_0").assertIsDisplayed()
        tag("merchant_search_input").assertDoesNotExist()
        assertEquals(0, openPlacesCalls)

        tag("place_list_back").assertDoesNotExist()
        tag("place_filter_RESTAURANT").assertDoesNotExist()
        tag("place_list_title").assertTextEquals("场所")
        assertEquals(square, bounds("directory_food_lists"))
        assertEquals(merchantTab, bounds("merchant_primary"))
        assertEquals(placeTab, bounds("place_list_title"))
        val placeSearch = bounds("place_search_input")
        assertEquals(search.left, placeSearch.left)
        assertEquals(search.top, placeSearch.top)
        assertEquals(search.bottom, placeSearch.bottom)
        assertEquals(add, bounds("place_list_add"))

        // 切回商家时也保持原位。
        tag("merchant_primary").performClick()
        tag("merchant_primary").assertIsSelected()
        tag("merchant_search_input").assertIsDisplayed()
        tag("place_list_title").assertDoesNotExist()
        assertEquals(placeTab, bounds("merchant_open_places"))
        assertEquals(search, bounds("merchant_search_input"))
        assertEquals(0, openPlacesCalls)
    }

    @Test fun canteensKeepTheirOwnSearchAndExcludeOrdinaryShops() {
        render(false, inlinePlaces = true, places = listOf(
            samplePlaces().first().copy(name = "茶屋", kind = PlaceKind.DRINK_SHOP),
            samplePlaces()[1].copy(name = "三饭", kind = PlaceKind.CANTEEN),
        ))
        tag("merchant_search_input").performTextReplacement("面馆")
        tag("merchant_open_places").performClick()
        compose.onNodeWithText("茶屋").assertDoesNotExist()
        tag("place_search_input").performTextReplacement("三饭")
        tag("merchant_primary").performClick()
        tag("merchant_search_input").assertTextContains("面馆")
        tag("merchant_open_places").performClick()
        tag("place_search_input").assertTextContains("三饭")
        tag("place_list_entry_0").assertExists()
    }

    @Test fun fallbackWithoutPlacesContentCallsOnOpenPlaces() {
        var openPlacesCalls = 0
        render(dark = false, onOpenPlaces = { openPlacesCalls++ })
        tag("merchant_open_places").performClick()
        assertEquals(1, openPlacesCalls)
        tag("place_list_title").assertIsSelected()
        tag("place_list_back").assertIsDisplayed()
    }

    @Test fun campusExpandIsFoodListSquareAndSortFilterControlsWork() {
        var openListsCalls = 0
        var latestSort: MerchantSort? = null
        var latestFilter: MerchantFilter? = null
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    var filter by remember { mutableStateOf(MerchantFilter()) }
                    var sort by remember { mutableStateOf(MerchantSort.FAVORITE_FIRST) }
                    Box(Modifier.width(320.dp)) {
                        MerchantDirectory(
                            merchants = emptyList(), groups = emptyList(),
                            filter = filter,
                            onFilterChange = {
                                filter = it
                                latestFilter = it
                            },
                            onCreateMerchant = {},
                            onOpenDetail = {}, onLaunchPreferred = {}, onEditMerchant = {},
                            onCreateGroup = {}, onDeleteGroup = {},
                            onOpenCampusLists = { openListsCalls++ },
                            sort = sort,
                            onSortChange = {
                                sort = it
                                latestSort = it
                            },
                        )
                    }
                }
            }
        }

        tag("directory_food_lists")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("食单")
            .performClick()
        assertEquals(1, openListsCalls)

        tag("merchant_sort_button").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("按名称排序").performClick()
        compose.waitForIdle()
        assertEquals(MerchantSort.NAME_ASC, latestSort)

        tag("merchant_favorite_only").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()
        tag("merchant_favorite_only").assertIsSelected()
        assertEquals(MerchantStance.FAVORITE, latestFilter?.stance)

        tag("merchant_filter_sheet_button").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("含归档").performClick()
        compose.waitForIdle()
        assertTrue(latestFilter?.includeArchived == true)
    }
}