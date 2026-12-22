package com.campuseats.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import com.campuseats.storage.MealPlanningScene
import com.campuseats.ui.theme.CampusEatsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickAddVisualProofTest {

    @get:Rule
    val composeRule = androidx.compose.ui.test.junit4.createComposeRule()

    private val actions = QuickAddActions(
        onAddMerchant = {},
        onRecordMeal = {},
        onCaptureMeal = {},
        onRecordGroup = {},
        onCaptureGroup = {},
        onRecordOrder = {},
        onImportFavorites = {},
        onImportGroupList = {},
        onImportPantry = {},
        onAddPantry = {},
        onOpenLists = {},
    )

    @Test
    @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi")
    fun light360() = proof("light-360", dark = false, fontScale = 1f)

    @Test
    @Config(qualifiers = "w360dp-h800dp-night-xhdpi")
    fun dark360() = proof("dark-360", dark = true, fontScale = 1f)

    @Test
    @Config(qualifiers = "w320dp-h720dp-notnight-xhdpi")
    fun light320() = proof("light-320", dark = false, fontScale = 1.6f)

    @Test
    @Config(qualifiers = "w320dp-h720dp-night-xhdpi")
    fun dark320() = proof("dark-320", dark = true, fontScale = 1.6f)

    private fun proof(name: String, dark: Boolean, fontScale: Float) {
        lateinit var view: View
        composeRule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                CampusEatsTheme(darkTheme = dark) {
                    Surface(
                        modifier = androidx.compose.ui.Modifier
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        Column {
                            QuickAddSheetContent(
                                entries = buildQuickAddEntries(
                                    HomeTab.GROUP_BUYS,
                                    MealPlanningScene.entries.toSet(),
                                    actions,
                                ),
                                onPickImage = {},
                                onCaptureCamera = {},
                                onPasteText = {},
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val directory = File("build/reports/quickadd").apply { mkdirs() }
            File(directory, "$name.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            image.recycle()
        }
    }
}
