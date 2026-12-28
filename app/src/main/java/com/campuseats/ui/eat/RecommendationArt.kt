package com.campuseats.ui.eat

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.FoodArtSource
import com.campuseats.recommend.Recommendation
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.components.foodArtInput
import com.campuseats.ui.components.FoodArtTags
import com.campuseats.ui.components.LocalFoodArt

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
    val choices = LocalFoodArt.current
    val exact = pantry?.foodArtInput() ?: menu?.let { FoodArtInput(merchantId = merchant.id, dish = it) }
    val category = FoodArtInput(
        merchantId = merchant.id, merchant = merchant.name, aliases = merchant.aliases, merchantView = true,
    )
    when {
        exact != null && choices.resolve(exact).source != FoodArtSource.FALLBACK -> FoodArtImage(exact, modifier)
        pantry == null && choices.resolve(category).source != FoodArtSource.FALLBACK -> FoodArtImage(category, modifier)
        else -> Box(modifier.testTag(FoodArtTags.STORE), contentAlignment = Alignment.Center) {
            val name = card.merchantName.trim()
            Text(
                name.substring(0, name.offsetByCodePoints(0, if (name.isEmpty()) 0 else 1)),
                modifier = Modifier.clearAndSetSemantics { },
                style = MaterialTheme.typography.displayLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
