package app.knotwork.android.presentation.tile

import android.service.quicksettings.Tile
import app.knotwork.android.R
import app.knotwork.android.domain.models.EntrySurface
import app.knotwork.android.domain.usecases.LaunchTilePipelineUseCase
import app.knotwork.android.domain.usecases.ResolveLaunchableSurfacePipelineUseCase
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric tests for [DutyPipelineTileService] verifying that Quick Settings tile state
 * updates cleanly for bound, unbound, and failing storage lookups.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DutyPipelineTileServiceTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var launchTilePipeline: LaunchTilePipelineUseCase
    private lateinit var resolveSurfacePipeline: ResolveLaunchableSurfacePipelineUseCase
    private lateinit var tile: Tile

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        launchTilePipeline = mockk(relaxed = true)
        resolveSurfacePipeline = mockk()
        tile = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun buildSpiedService(): DutyPipelineTileService {
        val controller = Robolectric.buildService(DutyPipelineTileService::class.java)
        val service = controller.get()
        val injectedField = service.javaClass.superclass!!.getDeclaredField("injected")
        injectedField.isAccessible = true
        injectedField.setBoolean(service, true)
        service.launchTilePipeline = launchTilePipeline
        service.resolveSurfacePipeline = resolveSurfacePipeline
        val spy = spyk(service)
        every { spy.qsTile } returns tile
        return spy
    }

    @Test
    fun `given bound tile pipeline when onStartListening then sets tile active`() = runTest {
        coEvery { resolveSurfacePipeline(EntrySurface.QUICK_TILE) } returns "duty-pipe"
        val service = buildSpiedService()
        val expectedSubtitle = service.getString(R.string.tile_subtitle_ready)

        service.onStartListening()
        testDispatcher.scheduler.advanceUntilIdle()

        verify {
            tile.state = Tile.STATE_ACTIVE
            tile.subtitle = expectedSubtitle
            tile.updateTile()
        }
    }

    @Test
    fun `given resolution throws when onStartListening then resets tile inactive safely`() = runTest {
        coEvery { resolveSurfacePipeline(EntrySurface.QUICK_TILE) } throws IllegalStateException("db down")
        val service = buildSpiedService()
        val expectedSubtitle = service.getString(R.string.tile_subtitle_unconfigured)

        service.onStartListening()
        testDispatcher.scheduler.advanceUntilIdle()

        verify {
            tile.state = Tile.STATE_INACTIVE
            tile.subtitle = expectedSubtitle
            tile.updateTile()
        }
    }
}
