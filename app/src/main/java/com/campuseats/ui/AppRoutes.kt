package com.campuseats.ui

import android.net.Uri
import com.campuseats.storage.SupplyMode

object AppRoutes {
    const val HOME = "home"
    const val MERCHANTS = "merchants"
    const val MERCHANT_NEW = "merchant/new?supplyMode={supplyMode}"
    const val MERCHANT_DETAIL = "merchant/{merchantId}?smart={smart}"
    const val MERCHANT_EDIT = "merchant/{merchantId}/edit"
    const val CANTEEN_PICKER = "canteen/{merchantId}"
    const val PLACE_DETAIL = "place/{placeId}"
    const val PLACE_LIST = "places"
    const val NEW_CANTEEN = "place/new-canteen"
    const val PLACE_NEW = "place/new?parent={parentCanteenId}"
    const val PLACE_EDIT = "place/{placeId}/edit"
    const val DISH_DETAIL = "dish/{dishName}?merchantId={merchantId}"
    const val MENU_ITEM_DETAIL = "menuItem/{itemId}"
    const val MEAL_NEW = "meal/new?merchantId={merchantId}"
    const val MEAL_NEW_UNBOUND = "meal/new/unbound"
    const val MEAL_EDIT = "meal/{recordId}/edit?merchantId={merchantId}"
    const val GROUP_CALENDAR = "groupbuy/calendar"
    const val GROUP_ACTIVITY_NEW = "groupbuy/new"
    const val GROUP_ACTIVITY_DETAIL = "groupbuy/{activityId}"
    const val GROUP_ACTIVITY_EDIT = "groupbuy/{activityId}/edit"
    const val SHARE_IMPORT = "share/import"
    const val SHARE_ORDER = "share/order"
    const val FAVORITES_IMPORT = "favorites/import"
    const val PANTRY_IMPORT = "pantry/import?uri={uri}"
    const val GROUP_LIST_IMPORT = "group-list/import?uri={uri}&merchantId={merchantId}"
    const val PRICE_CHECK_NEW = "pricecheck/new"
    const val PRICE_CHECK_EDIT = "pricecheck/{planId}/edit"
    const val MEAL_CAPTURE = "capture/meal?uri={uri}"
    const val TASTE_PROFILE = "taste/profile"
    const val BACKUP = "settings/backup"
    const val BACKUP_TEMPLATE_IMPORT = "settings/backup/template"
    const val CAMPUS_LISTS = "campus-lists/{section}"
    const val CONTACT_REPORT = "settings/contact-report"
    const val CONTACT_EXTRACTION = "settings/contact-extraction"
    const val BYOK_SETTINGS = "settings/l2"
    const val SETTINGS_NOTIFY = "settings/notify"
    const val SETTINGS_MESSAGE_HEALTH = "settings/notify-health"
    const val SETTINGS_SCHEDULE = "settings/schedule"
    const val SETTINGS_PICKUP_POINTS = "settings/pickup-points"
    const val MEAL_PLANNING_PREFERENCES = "settings/meal-planning"
    const val SETTINGS_KEYWORDS = "settings/keywords"
    const val UPDATE = "settings/update"
    const val GROUP_CAPTURE = "capture/groupbuy?uri={uri}"
    const val MEAL_LEDGER = "meals"
    const val MEAL_REVIEW = "meals/review"
    const val MEAL_CALENDAR = "meals/calendar"

    fun newMerchant(supplyMode: SupplyMode = SupplyMode.DELIVERY): String =
        "merchant/new?supplyMode=${supplyMode.code}"

    fun merchantDetail(merchantId: String): String = "merchant/$merchantId"
    fun campusLists(creator: Boolean = false) = if (creator) "campus-lists/create" else "campus-lists/discover"

    /** 食单宿主分区：`discover` 发现、`imported` 已导入与关注、`create` 创作中心。路由模式不变。 */
    fun campusListsSection(section: String) = "campus-lists/$section"
    fun merchantEdit(merchantId: String): String = "merchant/$merchantId/edit"
    fun canteenPicker(merchantId: String): String = "canteen/$merchantId"
    fun placeDetail(placeId: String): String = "place/$placeId"
    fun placeNew(parentCanteenId: String? = null): String =
        if (parentCanteenId.isNullOrBlank()) "place/new" else "place/new?parent=${Uri.encode(parentCanteenId)}"
    fun placeEdit(placeId: String): String = "place/$placeId/edit"
    fun dishDetail(dishName: String, merchantId: String? = null): String =
        "dish/${Uri.encode(dishName)}?merchantId=${Uri.encode(merchantId.orEmpty())}"
    fun menuItemDetail(itemId: String): String = "menuItem/$itemId"
    fun newMealRecord(merchantId: String): String = "meal/new?merchantId=$merchantId"
    fun newUnboundMealRecord(): String = MEAL_NEW_UNBOUND
    fun editMealRecord(recordId: String, merchantId: String?): String =
        if (merchantId.isNullOrBlank()) "meal/$recordId/edit" else "meal/$recordId/edit?merchantId=$merchantId"
    fun newGroupActivity(): String = "groupbuy/new"
    fun groupActivityDetail(activityId: String): String = "groupbuy/$activityId"
    fun editGroupActivity(activityId: String): String = "groupbuy/$activityId/edit"
    fun priceCheckEdit(planId: String): String = "pricecheck/$planId/edit"
    fun mealCapture(uri: String): String = "capture/meal?uri=${Uri.encode(uri)}"

    fun groupCapture(uri: String): String = "capture/groupbuy?uri=${Uri.encode(uri)}"

    fun pantryImport(uri: String): String = "pantry/import?uri=${Uri.encode(uri)}"

    fun groupListImport(uri: String = "", merchantId: String = ""): String =
        "group-list/import?uri=${Uri.encode(uri)}&merchantId=${Uri.encode(merchantId)}"
}
