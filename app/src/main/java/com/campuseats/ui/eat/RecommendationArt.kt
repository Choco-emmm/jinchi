package com.campuseats.ui.eat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Store
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.campuseats.foodart.FoodArtInput
import com.campuseats.recommend.Recommendation
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.components.FoodArtImage

internal val Recommendation.currentMenu: String?
    get() = when {
        session != null -> session.summary
        profile.merchant.supplyMode == SupplyMode.CAMPUS_GROUP_MEAL -> null
        else -> profile.merchant.menuText
    }?.takeIf { it.isNotBlank() }

@Composable
internal fun RecommendationArt(card: Recommendation, modifier: Modifier) {
    val merchant = card.profile.merchant
    val pantry = card.pantryItem
    val menu = card.currentMenu
    val input = when {
        pantry != null -> FoodArtInput(merchantId = pantry.merchantId, item = pantry.itemName, pantryId = pantry.id)
        menu == null -> {
            Icon(
                Icons.Default.Store,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = modifier.testTag("food_art_store"),
            )
            return
        }
        card.session != null -> FoodArtInput(merchantId = merchant.id, dish = menu)
        else -> FoodArtInput(
            merchantId = merchant.id, merchant = merchant.name, aliases = merchant.aliases, merchantView = true,
        )
    }
    FoodArtImage(input, modifier)
}
