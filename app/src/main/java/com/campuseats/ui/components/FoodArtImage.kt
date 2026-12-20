package com.campuseats.ui.components

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.foodPictures

/** 仅展示内置示意图，品名由宿主以文字提供。 */
@Composable
fun FoodArtImage(input: FoodArtInput, modifier: Modifier = Modifier) {
    val choices = LocalFoodArt.current
    val picture = remember(input, choices) { foodPictures.getValue(choices.resolve(input).id) }
    Image(
        painter = painterResource(picture.drawable),
        contentDescription = null,
        modifier = modifier.testTag("food_art_${picture.key}"),
    )
}
