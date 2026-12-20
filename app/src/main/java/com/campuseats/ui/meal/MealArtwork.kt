package com.campuseats.ui.meal

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campuseats.foodart.FoodArtInput
import com.campuseats.ui.components.FoodArtImage

@Composable
internal fun MealArtwork(merchantId: String?, itemNames: List<String>, modifier: Modifier = Modifier) {
    FoodArtImage(
        input = FoodArtInput(
            merchantId = merchantId?.takeIf { it.isNotBlank() },
            item = itemNames.firstOrNull { it.isNotBlank() }.orEmpty(),
        ),
        modifier = modifier.size(48.dp),
    )
}
