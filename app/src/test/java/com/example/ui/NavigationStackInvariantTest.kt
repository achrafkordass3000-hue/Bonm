package com.example.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.StudioEntity
import android.os.Looper
import com.example.network.StashPerformer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NavigationStackInvariantTest {

    private lateinit var app: Application
    private lateinit var viewModel: MainViewModel

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        viewModel = MainViewModel(app)
    }

    @Test
    fun homeRemainsPinnedAtBottomAndDeduplicatesSecondaryRoutes() {
        viewModel.navigateTo(ScreenState.Saved)
        viewModel.navigateTo(ScreenState.History)
        // Re-navigating to Saved should deduplicate and move Saved to top cleanly
        viewModel.navigateTo(ScreenState.Saved)

        assertEquals(ScreenState.Saved, viewModel.screenState.value)
        assertTrue(viewModel.navigateBack())
        assertEquals(ScreenState.History, viewModel.screenState.value)
        assertTrue(viewModel.navigateBack())
        assertEquals(ScreenState.Home, viewModel.screenState.value)
        assertFalse(viewModel.navigateBack())
    }

    @Test
    fun returningToHomeClearsSecondaryBackStack() {
        viewModel.navigateTo(ScreenState.Saved)
        viewModel.navigateTo(ScreenState.Notifications)
        viewModel.navigateTo(ScreenState.Home)

        assertEquals(ScreenState.Home, viewModel.screenState.value)
        assertFalse(viewModel.navigateBack())
    }

    @Test
    fun bookmarksAndDownloadsOwnHomeTabAndPreserveHomeSearch() {
        viewModel.searchQuery.value = "custom search"

        viewModel.navigateTo(ScreenState.Bookmarks)
        assertEquals("home", viewModel.screenState.value.routePolicy.ownerTabId)
        assertTrue(viewModel.screenState.value.routePolicy.showBottomBar)
        assertEquals("custom search", viewModel.searchQuery.value)

        viewModel.navigateTo(ScreenState.Downloads)
        assertEquals("home", viewModel.screenState.value.routePolicy.ownerTabId)
        assertTrue(viewModel.screenState.value.routePolicy.showBottomBar)
        assertEquals("custom search", viewModel.searchQuery.value)

        viewModel.navigateTo(ScreenState.Settings)
        assertEquals("", viewModel.searchQuery.value)
    }

    @Test
    fun openStudioProfileRoutesJavAndSexMexCorrectly() {
        viewModel.openStudioProfile(
            StudioEntity(
                id = "st_jav_1",
                stashDbId = "jav_studio_id",
                name = "S1 No.1 Style",
                isJavStash = true
            )
        )
        val javDest = viewModel.screenState.value as ScreenState.HomeStudio
        assertTrue(javDest.isJavStash)
        assertEquals("jav_studio_id", javDest.studioId)

        viewModel.openStudioProfile(
            StudioEntity(
                id = "st_sexmex",
                stashDbId = "sexmex",
                name = "SexMex",
                isJavStash = false
            )
        )
        val sexMexDest = viewModel.screenState.value as ScreenState.CatalogFeed
        assertEquals(CatalogFeedType.SEXMEX, sexMexDest.type)
    }

    @Test
    fun openSavedActorAndStudioByIdFallbackSafelyToActorStudio() {
        viewModel.openSavedActorById("non_existent_actor")
        assertEquals(ScreenState.ActorStudio, viewModel.screenState.value)
        assertEquals(ActorStudioTab.ACTORS, viewModel.actorStudioActiveTab.value)

        viewModel.openSavedStudioById("non_existent_studio")
        assertEquals(ScreenState.ActorStudio, viewModel.screenState.value)
        assertEquals(ActorStudioTab.STUDIOS, viewModel.actorStudioActiveTab.value)

        viewModel.openSavedActorProfile(
            ActorEntity(
                id = "local_1",
                stashDbId = "sexmex_actor:maria",
                name = "Maria"
            )
        )
        assertTrue(viewModel.screenState.value is ScreenState.SexMexPerformer)
    }

    @Test
    fun reactiveSettingsSectionRequestAndBackgroundLockGuards() {
        viewModel.requestSettingsSection("notifications")
        assertEquals("notifications", viewModel.initialSettingsSectionRequest.value)
        assertEquals("notifications", viewModel.consumeInitialSettingsSection())
        assertNull(viewModel.initialSettingsSectionRequest.value)

        viewModel.enablePasscode("1234")
        val deadlineMs = System.currentTimeMillis() + 5_000L
        while (!viewModel.settings.value.isPasscodeEnabled && System.currentTimeMillis() < deadlineMs) {
            org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(25L)
        }
        assertTrue(viewModel.settings.value.isPasscodeEnabled)
        assertFalse(viewModel.isAppLocked.value)

        // Configuration change & PiP must NOT lock app
        viewModel.lockAppOnBackground(isInPipMode = true, isChangingConfigurations = false)
        assertFalse(viewModel.isAppLocked.value)
        viewModel.lockAppOnBackground(isInPipMode = false, isChangingConfigurations = true)
        assertFalse(viewModel.isAppLocked.value)

        // Explicit external picker suppression skips once, then real background locks
        viewModel.suppressNextBackgroundLock()
        viewModel.lockAppOnBackground(isInPipMode = false, isChangingConfigurations = false)
        assertFalse(viewModel.isAppLocked.value)

        viewModel.lockAppOnBackground(isInPipMode = false, isChangingConfigurations = false)
        assertTrue(viewModel.isAppLocked.value)
        assertTrue(viewModel.unlockApp("1234"))
        assertFalse(viewModel.isAppLocked.value)

        viewModel.disablePasscode()
    }
}
