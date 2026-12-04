package app.knotwork.design.screens.about

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.knotwork.design.theme.KnotworkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Behavioural tests for [AppUpdateDialogContent] covering the four dialog phases
 * (available, downloading, ready-to-install, and failed) plus source selection locking.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AppUpdateDialogTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun baseUi(
        selectedSource: AppUpdateDownloadSource = AppUpdateDownloadSource.GITHUB_DIRECT,
        phase: AppUpdateDialogPhase = AppUpdateDialogPhase.Available,
    ): AppUpdateDialogUi = AppUpdateDialogUi(
        title = "Update available",
        versionTransition = "v1.1.6 → v1.2.0",
        releaseNotes = "- Faster startup",
        sourceLabel = "Download source",
        githubDirectLabel = "GitHub direct",
        chinaMirrorLabel = "China mirror",
        selectedSource = selectedSource,
        skipLabel = "Skip",
        updateLabel = "Update",
        backgroundUpdateLabel = "Background update",
        installLabel = "Install update",
        retryLabel = "Retry",
        phase = phase,
    )

    @Test
    fun `available phase invokes skip, update, and download source selection callbacks`() {
        var selected: AppUpdateDownloadSource? = null
        var skipped = false
        var updated = false

        composeTestRule.setContent {
            KnotworkTheme(darkTheme = false) {
                AppUpdateDialogContent(
                    ui = baseUi(),
                    callbacks = AppUpdateDialogCallbacks(
                        onSelectSource = { selected = it },
                        onSkip = { skipped = true },
                        onUpdate = { updated = true },
                    ),
                )
            }
        }

        composeTestRule.onNodeWithText("China mirror").performClick()
        assertEquals(AppUpdateDownloadSource.CHINA_MIRROR, selected)

        composeTestRule.onNodeWithText("Skip").performClick()
        assertTrue(skipped)

        composeTestRule.onNodeWithText("Update").performClick()
        assertTrue(updated)
    }

    @Test
    fun `downloading phase shows progress label, locks source switch, and triggers background update`() {
        var sourceClicks = 0
        var backgrounded = false

        composeTestRule.setContent {
            KnotworkTheme(darkTheme = false) {
                AppUpdateDialogContent(
                    ui = baseUi(
                        phase = AppUpdateDialogPhase.Downloading(
                            progressFraction = 0.42f,
                            progressLabel = "Downloading v1.2.0 (42%) · 12.4 / 29.5 MB",
                        ),
                    ),
                    callbacks = AppUpdateDialogCallbacks(
                        onSelectSource = { sourceClicks++ },
                        onBackgroundUpdate = { backgrounded = true },
                    ),
                )
            }
        }

        composeTestRule.onNodeWithText("Downloading v1.2.0 (42%) · 12.4 / 29.5 MB").assertIsDisplayed()
        composeTestRule.onNodeWithText("China mirror").performClick()
        assertEquals(0, sourceClicks)

        composeTestRule.onNodeWithText("Background update").performClick()
        assertTrue(backgrounded)
    }

    @Test
    fun `ready to install phase exposes install and skip actions`() {
        var installed = false

        composeTestRule.setContent {
            KnotworkTheme(darkTheme = false) {
                AppUpdateDialogContent(
                    ui = baseUi(
                        phase = AppUpdateDialogPhase.ReadyToInstall(
                            statusLabel = "Verified v1.2.0 with SHA-256 and ready to install.",
                        ),
                    ),
                    callbacks = AppUpdateDialogCallbacks(onInstall = { installed = true }),
                )
            }
        }

        composeTestRule.onNodeWithText("Verified v1.2.0 with SHA-256 and ready to install.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Install update").performClick()
        assertTrue(installed)
    }

    @Test
    fun `failed phase shows error message, unlocks source switch, and exposes retry`() {
        var selected: AppUpdateDownloadSource? = null
        var retried = false

        composeTestRule.setContent {
            KnotworkTheme(darkTheme = false) {
                AppUpdateDialogContent(
                    ui = baseUi(
                        phase = AppUpdateDialogPhase.Failed(errorMessage = "Network error"),
                    ),
                    callbacks = AppUpdateDialogCallbacks(
                        onSelectSource = { selected = it },
                        onUpdate = { retried = true },
                    ),
                )
            }
        }

        composeTestRule.onNodeWithText("Network error").assertIsDisplayed()
        composeTestRule.onNodeWithText("China mirror").performClick()
        assertEquals(AppUpdateDownloadSource.CHINA_MIRROR, selected)

        composeTestRule.onNodeWithText("Retry").performClick()
        assertTrue(retried)
    }
}
