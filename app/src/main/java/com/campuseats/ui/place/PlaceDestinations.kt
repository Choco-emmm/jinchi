package com.campuseats.ui.place

import com.campuseats.storage.forPlaceScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.campuseats.core.AppContainer
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantPlaceProposal
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceDraft
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.AppRoutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 场所（食堂 / 档口 / 餐厅 / 饮品店 / 通用）详情与编辑器路由（ADR-0029 / #559）。
 * 注册顺序：具体的 `place/new` 必须排在通配 `place/{placeId}` 之前，避免路径遮蔽。
 */
internal fun NavGraphBuilder.placeDestinations(
    container: AppContainer,
    navController: NavHostController,
    scope: CoroutineScope,
    showMessage: (String) -> Unit,
    onPrefillMeal: (MealRecordDraft) -> Unit,
    onOpenMerchant: (String) -> Unit,
) {
    composable(AppRoutes.PLACE_LIST) {
        val places by remember { container.placeRepository.observePlaces() }
            .collectAsState(initial = emptyList())
        PlaceListScreen(
            places = places,
            onOpenPlace = { id -> navController.navigate(AppRoutes.placeDetail(id)) },
            onAddPlace = { navController.navigate(AppRoutes.placeNew()) },
            onBack = { navController.popBackStack() },
        )
    }

    listOf(AppRoutes.NEW_CANTEEN, AppRoutes.PLACE_NEW).forEach { route ->
        composable(
            route,
            arguments = if (route == AppRoutes.NEW_CANTEEN) emptyList() else listOf(
                navArgument("parentCanteenId") {
                    NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { entry ->
            val parentId = entry.arguments?.getString("parentCanteenId")?.takeIf { it.isNotBlank() }
            val canteens by remember { container.placeRepository.observeCanteens() }
                .collectAsState(initial = emptyList())
            PlaceEditorScreen(
                existing = null,
                startAsCanteen = route == AppRoutes.NEW_CANTEEN,
                initialParentCanteenId = parentId,
                canteens = canteens,
                onBack = { navController.popBackStack() },
                onSave = { draft ->
                    scope.launch {
                        runCatching { savePlaceWithLinkedMerchant(container, draft, ensureMerchant = draft.kind == PlaceKind.STALL) }
                            .onSuccess { saved ->
                                navController.popBackStack()
                                if (saved.second != null && draft.kind == PlaceKind.STALL) {
                                    showMessage("已保存档口“${saved.first.name}”及关联商家")
                                } else {
                                    showMessage("已保存场所“${saved.first.name}”")
                                }
                            }
                            .onFailure { showMessage(it.message ?: "保存场所失败") }
                    }
                },
                onAddMenuItem = { draft ->
                    scope.launch {
                        runCatching { savePlaceWithLinkedMerchant(container, draft, ensureMerchant = true) }
                            .onSuccess { (saved, profile) ->
                                navController.popBackStack()
                                val merchantId = profile?.merchant?.id ?: saved.merchantId
                                if (merchantId != null) {
                                    navController.navigate(AppRoutes.merchantDetail(merchantId))
                                } else {
                                    showMessage("已保存档口“${saved.name}”")
                                }
                            }
                            .onFailure { showMessage(it.message ?: "保存场所失败") }
                    }
                },
            )
        }
    }

    composable(AppRoutes.PLACE_DETAIL, arguments = listOf(navArgument("placeId") { NavType.StringType })) { entry ->
        val placeId = entry.arguments?.getString("placeId").orEmpty()
        val place by produceState<Place?>(initialValue = null, placeId) {
            value = container.placeRepository.getPlace(placeId)
        }
        val stalls by remember(placeId) {
            container.placeRepository.observeStalls(placeId)
        }.collectAsState(initial = emptyList())
        val allRecords by remember {
            container.mealRecordRepository.observeAllRecords()
        }.collectAsState(initial = emptyList())
        val allMenuItems by remember {
            container.menuItemRepository.observeAllMenuItems()
        }.collectAsState(initial = emptyList())
        val parentName by produceState<String?>(initialValue = null, place?.parentCanteenId) {
            val parentId = place?.parentCanteenId
            value = if (parentId == null) null else container.placeRepository.getPlace(parentId)?.name
        }
        val merchants by remember(placeId) {
            container.merchantRepository.observeMerchants()
        }.collectAsState(initial = emptyList())
        val linkedMerchantNames = merchants.associate { it.merchant.id to it.merchant.name }

        val current = place
        if (current != null) {
            val scopePlaceIds = (listOf(current.id) + stalls.map { it.id }).toSet()
            val scopeMerchantIds = buildSet {
                current.merchantId?.takeIf { it.isNotBlank() }?.let(::add)
                stalls.mapNotNullTo(this) { it.merchantId?.takeIf(String::isNotBlank) }
            }
            val records = allRecords.mapNotNull { it.forPlaceScope(scopePlaceIds, scopeMerchantIds) }
            val menuItems = allMenuItems.filter { item ->
                if (item.placeId != null) item.placeId in scopePlaceIds else item.merchantId in scopeMerchantIds
            }
            PlaceDetailScreen(
                favoriteEntry = {
                    com.campuseats.ui.settings.FavoriteActions(
                        container, com.campuseats.ui.settings.localFavorite("place", current.id, current.name, place = parentName.orEmpty()),
                        showMessage,
                    )
                },
                place = current,
                stalls = stalls,
                records = records,
                parentName = parentName,
                zoneId = container.clock.zoneId(),
                onOpenPlace = { id -> navController.navigate(AppRoutes.placeDetail(id)) },
                onAddStall = { navController.navigate(AppRoutes.placeNew(current.id)) },
                onPickStall = { navController.navigate(AppRoutes.canteenPicker(current.id)) },
                onEdit = { navController.navigate(AppRoutes.placeEdit(current.id)) },
                onAddRecord = {
                    onPrefillMeal(MealRecordDraft(placeId = current.id))
                    navController.navigate(AppRoutes.MEAL_NEW_UNBOUND)
                },
                linkedMerchantNames = linkedMerchantNames,
                onOpenMerchant = onOpenMerchant,
                menuItems = menuItems,
                onOpenMenuItem = { itemId -> navController.navigate(AppRoutes.menuItemDetail(itemId)) },
            )
        }
    }

    composable(
        AppRoutes.PLACE_EDIT,
        arguments = listOf(navArgument("placeId") { NavType.StringType }),
    ) { entry ->
        val placeId = entry.arguments?.getString("placeId").orEmpty()
        val existing by produceState<Place?>(initialValue = null, placeId) {
            value = container.placeRepository.getPlace(placeId)
        }
        val canteens by remember { container.placeRepository.observeCanteens() }
            .collectAsState(initial = emptyList())
        val current = existing
        if (current != null) {
            PlaceEditorScreen(
                existing = current,
                initialParentCanteenId = current.parentCanteenId,
                canteens = canteens,
                onBack = { navController.popBackStack() },
                onSave = { draft ->
                    scope.launch {
                        runCatching { savePlaceWithLinkedMerchant(container, draft, ensureMerchant = false) }
                            .onSuccess { (saved, _) ->
                                navController.popBackStack()
                                showMessage("已更新场所“${saved.name}”")
                            }
                            .onFailure { showMessage(it.message ?: "更新场所失败") }
                    }
                },
                onAddMenuItem = if (current.isStall) {
                    { draft ->
                        scope.launch {
                            runCatching { savePlaceWithLinkedMerchant(container, draft, ensureMerchant = true) }
                                .onSuccess { (saved, profile) ->
                                    navController.popBackStack()
                                    val merchantId = profile?.merchant?.id ?: saved.merchantId
                                    if (merchantId != null) {
                                        navController.navigate(AppRoutes.merchantDetail(merchantId))
                                    } else {
                                        showMessage("已更新档口“${saved.name}”")
                                    }
                                }
                                .onFailure { showMessage(it.message ?: "更新场所失败") }
                        }
                    }
                } else {
                    null
                },
            )
        }
    }
}

/**
 * 保存场所；新建档口时自动建立并挂靠同名到店商家，用户只需添加一次档口。
 * 已有商家 / 已有非档口场所保持原行为，不重复建档。
 */
private suspend fun savePlaceWithLinkedMerchant(
    container: AppContainer,
    draft: PlaceDraft,
    ensureMerchant: Boolean,
): Pair<Place, MerchantProfile?> {
    val effectiveDraft = if (draft.kind == PlaceKind.STALL) {
        val canteen = draft.parentCanteenId?.takeIf { it.isNotBlank() }?.let {
            container.placeRepository.getPlace(it)
        }
        draft.copy(
            school = draft.school ?: canteen?.school,
            campus = draft.campus ?: canteen?.campus,
        )
    } else {
        draft
    }
    var saved = container.placeRepository.upsert(effectiveDraft)
    if (!ensureMerchant || saved.kind != PlaceKind.STALL || !saved.merchantId.isNullOrBlank()) {
        return saved to null
    }
    val canteenId = saved.parentCanteenId?.takeIf { it.isNotBlank() }
        ?: return saved to null
    val profile = container.merchantRepository.createMerchant(
        MerchantDraft(
            name = saved.name,
            supplyMode = SupplyMode.ON_SITE,
            venueKind = OnSiteKind.CANTEEN,
            channels = emptyList(),
            placeProposal = MerchantPlaceProposal(
                canteenPlaceId = canteenId,
                existingPlaceId = saved.id,
                stallName = saved.name,
                floor = saved.floor,
                stallNumber = saved.stallNumber,
                locationNote = saved.locationNote,
                aliases = saved.aliases,
            ),
        ),
    )
    saved = container.placeRepository.getPlace(saved.id) ?: saved
    return saved to profile
}
