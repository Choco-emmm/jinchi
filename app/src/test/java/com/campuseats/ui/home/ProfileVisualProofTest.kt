package com.campuseats.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.CampusEatsApp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ProfileVisualProofTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = tempFolder.newFolder("profile_proof_prefs")
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
            scope = prefsScope,
        )
        container = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope
        runBlocking {
            container.preferencesRepository.updateMealPlanningPreferences(
                MealPlanningPreferences(enabledScenes = MealPlanningScene.entries.toSet()),
            )
        }
    }

    private fun seedHistory() = runBlocking {
        val shop = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "柳园早茶",
                aliases = emptyList(),
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.FAVORITE,
                noteUrl = null,
                channels = emptyList(),
            ),
        )
        val now = clock.nowEpochMillis()
        container.mealRecordRepository.upsert(
            MealRecordDraft(
                merchantId = shop.merchant.id,
                itemNames = listOf("虾饺"),
                paidPriceCents = 1800L,
                eatenAtEpochMillis = now,
            ),
        )
        container.mealRecordRepository.upsert(
            MealRecordDraft(
                merchantNameSnapshot = "山茶小馆",
                itemNames = listOf("罗勒饭"),
                paidPriceCents = 2200L,
                eatenAtEpochMillis = now,
            ),
        )
    }

    private fun mountAndCapture(name: String, seed: Boolean) {
        if (seed) seedHistory()
        lateinit var view: View
        composeRule.setContent {
            view = LocalView.current
            CampusEatsApp(container)
        }
        composeRule.waitForTag("tab_PROFILE").performClick()
        composeRule.waitForTag("profile_greeting").assertIsDisplayed()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val directory = File("build/reports/profile").apply { mkdirs() }
            File(directory, "$name.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            bitmap.recycle()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi")
    fun lightProfileEmpty() = mountAndCapture("light-360-empty", seed = false)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h720dp-night-xhdpi")
    fun darkProfileNarrowEmpty() = mountAndCapture("dark-320-empty", seed = false)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi")
    fun lightProfileHistory() = mountAndCapture("light-360-history", seed = true)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h720dp-night-xhdpi")
    fun darkProfileHistory() = mountAndCapture("dark-320-history", seed = true)
}
