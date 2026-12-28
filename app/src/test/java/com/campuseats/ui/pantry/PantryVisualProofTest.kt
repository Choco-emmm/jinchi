package com.campuseats.ui.pantry

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.ReplenishmentEntry
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.ui.theme.CampusEatsTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 囤货页视觉证据：浅色 / 深色 × 360dp / 320dp，分别覆盖双列网格与紧凑列表。
 * 产物落到 build/reports/pantry/，由任务收尾复制到 s475-proof/486/。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class PantryVisualProofTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer
    private lateinit var merchants: List<MerchantProfile>

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        resourceRule.database = database
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resourceRule.prefsScope = prefsScope
        container = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = UserPreferencesRepository(
                TestFixtures.newTestDataStore(tempFolder.root, prefsScope),
            ),
            externalLaunchPort = FakeExternalLaunchPort(),
        )
        runBlocking {
            val profile = container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "面包房",
                    supplyMode = SupplyMode.ONLINE_BAKERY,
                    channels = emptyList(),
                ),
            )
            merchants = listOf(profile)
            val today = clock.today().toEpochDay().toInt()
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = "pantry-proof-1",
                    merchantId = profile.merchant.id,
                    itemName = "冷冻贝果",
                    quantity = 3,
                    unit = "袋",
                    storageType = PantryStorageType.FREEZER,
                    producedOnEpochDay = today - 3,
                    expiresOnEpochDay = today + 1,
                    referencePriceCents = 1200,
                ),
            )
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = "pantry-proof-later",
                    merchantId = profile.merchant.id,
                    itemName = "冷冻贝果",
                    quantity = 2,
                    unit = "袋",
                    storageType = PantryStorageType.FREEZER,
                    producedOnEpochDay = today - 3,
                    expiresOnEpochDay = today + 7,
                    referencePriceCents = 1200,
                ),
            )
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = "pantry-proof-2",
                    merchantId = profile.merchant.id,
                    itemName = "原味酸奶",
                    quantity = 2,
                    unit = "盒",
                    storageType = PantryStorageType.FRIDGE,
                    producedOnEpochDay = today - 1,
                    expiresOnEpochDay = today + 2,
                    referencePriceCents = 900,
                ),
            )
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = "pantry-proof-3",
                    merchantId = profile.merchant.id,
                    itemName = "葡萄干吐司",
                    quantity = 5,
                    unit = "包",
                    storageType = PantryStorageType.ROOM_TEMP,
                    producedOnEpochDay = today - 6,
                    expiresOnEpochDay = today + 9,
                    referencePriceCents = 1500,
                ),
            )
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = "pantry-proof-croissant",
                    merchantId = profile.merchant.id,
                    itemName = "原味可颂",
                    quantity = 5,
                    unit = "个",
                    storageType = PantryStorageType.ROOM_TEMP,
                    producedOnEpochDay = today - 6,
                    expiresOnEpochDay = today + 4,
                    referencePriceCents = 1500,
                ),
            )
            container.pantryRepository.upsert(
                PantryItemDraft(
                    id = "pantry-proof-4",
                    merchantId = profile.merchant.id,
                    itemName = "已吃完的吐司",
                    quantity = 0,
                    unit = "条",
                    storageType = PantryStorageType.FRIDGE,
                    producedOnEpochDay = today - 8,
                    expiresOnEpochDay = today - 2,
                    referencePriceCents = 800,
                ),
            )
        }
    }

    @Test
    fun pantryGrid_visualProof() = renderProof(grid = true, prefix = "grid")

    @Test
    fun pantryList_visualProof() = renderProof(grid = false, prefix = "list")

    private fun renderProof(grid: Boolean, prefix: String) {
        lateinit var view: View
        var dark by mutableStateOf(false)
        var widthDp by mutableStateOf(360)
        var fontScale by mutableStateOf(1.0f)
        val stock = runBlocking { container.pantryRepository.observeStock().first() }
        val snapshot = runBlocking { container.pantrySpaceInflightService.observeSnapshot().first() }
        val depleted = runBlocking { container.pantryRepository.observeDepleted().first() }

        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale),
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.background)
                            .then(if (widthDp == 320) Modifier.width(320.dp) else Modifier.fillMaxWidth()),
                    ) {
                        PantryTabContent(
                            stock = stock,
                            depleted = depleted,
                            merchants = merchants,
                            replenishment = emptyList<ReplenishmentEntry>(),
                            todayEpochDay = clock.today().toEpochDay().toInt(),
                            contentPadding = PaddingValues(0.dp),
                            onConsume = { false },
                            onConsumeGroup = { null },
                            onUndo = { false },
                            onSaveDraft = {},
                            onEditStock = { _, _ -> },
                            onAdjustStock = { _, _, _ -> },
                            onOpenMerchant = {},
                            onLogMeal = {},
                            onLaunchReplenishment = {},
                            onStapleFromPantry = {},
                            spaceSnapshot = snapshot,
                            onSetSpaceStatus = { _, _ -> },
                            onSetSpaceCap = { _, _ -> },
                            onSetSpaceNote = { _, _ -> },
                            grid = grid,
                            onGridChange = {},
                        )
                    }
                }
            }
        }

        fun capture(name: String) {
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                val target = File("build/reports/pantry/$prefix-$name.png")
                target.parentFile!!.mkdirs()
                target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                bitmap.recycle()
            }
        }

        capture("light-360")
        composeRule.runOnIdle { dark = true }
        capture("dark-360")
        composeRule.runOnIdle { dark = false; widthDp = 320 }
        capture("light-320")
        composeRule.runOnIdle { dark = true }
        capture("dark-320")
        if (grid) {
            composeRule.runOnIdle { dark = false; fontScale = 1.4f }
            capture("large-320")
        }
    }
}
