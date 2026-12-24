package com.campuseats.ui.place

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
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceDraft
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
) {
    composable(AppRoutes.PLACE_LIST) {
        val places by remember { container.placeRepository.observePlaces() }
            .collectAsState(initial = emptyList())
        PlaceListScreen(
            places = places,
            onOpenPlace = { id -> navController.navigate(AppRoutes.placeDetail(id)) },
            onAddPlace = { navController.navigate(AppRoutes.placeNew()) },
        )
    }

    composable(
        AppRoutes.PLACE_NEW,
        arguments = listOf(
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
            initialParentCanteenId = parentId,
            canteens = canteens,
            onBack = { navController.popBackStack() },
            onSave = { draft ->
                scope.launch {
                    runCatching { container.placeRepository.upsert(draft) }
                        .onSuccess {
                            navController.popBackStack()
                            showMessage("已保存场所“${it.name}”")
                        }
                        .onFailure { showMessage(it.message ?: "保存场所失败") }
                }
            },
        )
    }

    composable(AppRoutes.PLACE_DETAIL, arguments = listOf(navArgument("placeId") { NavType.StringType })) { entry ->
        val placeId = entry.arguments?.getString("placeId").orEmpty()
        val place by produceState<Place?>(initialValue = null, placeId) {
            value = container.placeRepository.getPlace(placeId)
        }
        val stalls by remember(placeId) {
            container.placeRepository.observeStalls(placeId)
        }.collectAsState(initial = emptyList())
        val records by remember(placeId) {
            container.mealRecordRepository.observeRecordsForPlace(placeId)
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
            PlaceDetailScreen(
                place = current,
                stalls = stalls,
                records = records,
                parentName = parentName,
                zoneId = container.clock.zoneId(),
                onOpenPlace = { id -> navController.navigate(AppRoutes.placeDetail(id)) },
                onAddStall = { navController.navigate(AppRoutes.placeNew(current.id)) },
                onPickStall = { /* 档口已在本页列出，入口保留用于聚焦档口分区 */ },
                onEdit = { navController.navigate(AppRoutes.placeEdit(current.id)) },
                onAddRecord = {
                    onPrefillMeal(MealRecordDraft(placeId = current.id))
                    navController.navigate(AppRoutes.MEAL_NEW_UNBOUND)
                },
                linkedMerchantNames = linkedMerchantNames,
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
                        runCatching { container.placeRepository.upsert(draft) }
                            .onSuccess {
                                navController.popBackStack()
                                showMessage("已更新场所“${it.name}”")
                            }
                            .onFailure { showMessage(it.message ?: "更新场所失败") }
                    }
                },
            )
        }
    }
}
