package com.campuseats.ui.home

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.testutil.*
import com.campuseats.ui.CampusEatsApp
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class OnboardingLocationAndSharePriorityUiTest {
    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, compose, temp)

    private val work = CatalogWork(
        id = "work-1", school = "中山大学", campus = "南校园", name = "午餐", author = "甲",
        note = "", contentVersion = 2, updated = 1_760_000_000L, schemaVersion = RULE_PACK_VERSION,
        senderAppVersion = AppVersion.current, merchants = listOf(CatalogMerchant("e1", "面馆")),
        scopeKind = SCOPE_SINGLE_CAMPUS,
    )

    private fun container(service: CampusListService = CampusListService { _, _, _ -> throw IOException("offline") }): AppContainer {
        val db = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext<Context>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.register(db, scope)
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.newFolder(), scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            pendingImportsDir = temp.newFolder(),
            privateSharesDir = temp.newFolder(),
        )
    }

    private fun scenes(app: AppContainer) {
        compose.setContent { CampusEatsApp(container = app) }
        compose.waitForTag("meal_planning_onboarding_setup").performClick()
        compose.waitForTag("onboarding_location").assertExists()
    }

    private fun choose(app: AppContainer, vararg labels: String): TemporaryBrowseLocation {
        scenes(app)
        compose.onNodeWithTag("onboarding_location").performScrollTo().performClick()
        labels.dropLast(1).forEach { compose.waitForText(it).performScrollTo().performClick() }
        compose.waitForText(labels.last()).performClick()
        compose.waitForCondition("location dialog closed after local save") {
            compose.onAllNodesWithText("保存地点").fetchSemanticsNodes().isEmpty()
        }
        return runBlocking { app.preferencesRepository.browseLocations.open() }
    }

    @Test fun southCampusExcludesUniversityTownAtSameSchool() {
        val location = choose(container(), "学校 + 具体校区", "中山大学", "南校园", "保存地点")
        assertThat(location.matches(work)).isTrue()
        assertThat(location.matches(work.copy(campus = UNIVERSITY_TOWN_CAMPUS))).isFalse()
    }

    @Test fun universityTownCampusExcludesSouthCampus() {
        val location = choose(container(), "学校 + 具体校区", "中山大学", UNIVERSITY_TOWN_CAMPUS, "保存地点")
        assertThat(location.matches(work)).isFalse()
        assertThat(location.matches(work.copy(campus = UNIVERSITY_TOWN_CAMPUS))).isTrue()
    }

    @Test fun regionUsesStableCodeAndCompletesOffline() {
        val app = container()
        val location = choose(app, "其他地域", "广州大学城", "保存地点")
        assertThat(location.location).isEqualTo(SavedHomeLocation.Region(REGION_GZ_UNIVERSITY_TOWN))
        compose.onNodeWithTag("meal_planning_onboarding_skip").performClick()
        compose.waitForCondition("offline guide completion") {
            runBlocking { app.preferencesRepository.observePreferences().first().mealPlanning.onboardingCompleted }
        }
        assertThat(runBlocking { app.preferencesRepository.browseLocations.open() }).isEqualTo(location)
    }

    @Test fun customRegionTrimsWhitespaceAndPersistsOffline() {
        val app = container()
        scenes(app)
        compose.onNodeWithTag("onboarding_location").performClick()
        compose.waitForText("其他地域").performClick()
        compose.waitForText("自定义地域").performTextInput("  海珠  ")
        compose.onNodeWithText("保存地点").performClick()
        compose.waitForText("海珠").assertExists()
        assertThat(runBlocking { app.preferencesRepository.browseLocations.open().location })
            .isEqualTo(SavedHomeLocation.Region("海珠"))
    }

    @Test fun skipExcludesCampusRegionAndLegacyWorks() {
        val location = choose(container(), "暂时跳过")
        assertThat(location.location).isEqualTo(SavedHomeLocation.Anywhere)
        assertThat(location.matches(work)).isFalse()
        assertThat(location.matches(work.copy(scopeKind = SCOPE_REGION, region = REGION_GZ_UNIVERSITY_TOWN))).isFalse()
        val legacy = work.copy(scopeKind = null, school = "", campus = "")
        assertThat(location.matches(legacy)).isFalse()
        assertThat(location.matches(legacy.copy(scopeKind = SCOPE_ANYWHERE))).isTrue()
    }

    @Test fun existingCampusIsUsedWithoutPrompt() {
        val app = container()
        runBlocking { app.preferencesRepository.setPreferredCampus("中山大学", "南校园") }
        scenes(app)
        compose.waitForText("中山大学 · 南校园").assertExists()
        compose.onNodeWithText("保存地点").assertDoesNotExist()
    }

    private val code = "P" + "x".repeat(22)
    private fun sharingApp() = container(CampusListService { path, body, _ ->
        when (path) {
            "catalog" -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
            "catalog/notices" -> buildJsonObject { put("notices", buildJsonArray {}) }
            "shares/resolve" -> {
                assertThat(body.getValue("code").jsonPrimitive.content).isEqualTo(code)
                buildJsonObject {
                    put("id", work.id)
                    put("contentVersion", 2)
                    put("entryId", "e1")
                }
            }
            else -> error(path)
        }
    })

    private fun verifyPreviewAndReturn(app: AppContainer, target: String) {
        compose.waitForTag("shared_shop_original").assertExists()
        compose.waitForCondition("preview covers onboarding") {
            compose.onAllNodesWithTag(target).fetchSemanticsNodes().isEmpty()
        }
        compose.waitForTag("campus_lists_back").performClick()
        compose.waitForTag(target).assertExists()
        runBlocking {
            assertThat(app.merchantRepository.observeAllMerchants().first()).isEmpty()
            assertThat(app.database.catalogImportDao().all()).isEmpty()
            assertThat(app.preferencesRepository.browseLocations.open().location).isEqualTo(SavedHomeLocation.Unset)
        }
    }

    @Test fun coldSharePreviewsBeforeWelcomeWithoutImport() {
        val app = sharingApp()
        compose.setContent { CampusEatsApp(container = app, sharedText = shareMessage(code)) }
        verifyPreviewAndReturn(app, "meal_planning_onboarding_setup")
    }

    @Test fun retainedCodeResumesOnceBeforeWelcome() {
        val app = sharingApp()
        runBlocking { app.pendingShareCodes.retain(code) }
        compose.setContent { CampusEatsApp(container = app) }
        verifyPreviewAndReturn(app, "meal_planning_onboarding_setup")
    }

    @Test fun inboxDuringSetupReturnsToScenesWithoutImport() {
        val app = sharingApp()
        scenes(app)
        compose.runOnIdle { app.shareInbox.offer(listOf(code)) }
        verifyPreviewAndReturn(app, "onboarding_location")
    }
}
