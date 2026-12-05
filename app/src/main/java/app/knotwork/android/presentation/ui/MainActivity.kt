package app.knotwork.android.presentation.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.knotwork.android.data.services.AgentForegroundService
import app.knotwork.android.domain.repositories.AppStateSettings
import app.knotwork.android.domain.repositories.AppearanceSettings
import app.knotwork.android.domain.repositories.AppearanceSettingsRepository
import app.knotwork.android.domain.services.AppUpdateCoordinator
import app.knotwork.android.presentation.startup.StartupMaintenance
import app.knotwork.android.presentation.state.AppRestartRequest
import app.knotwork.android.presentation.state.ChatEntryRequestRelay
import app.knotwork.android.presentation.state.TransientMessageRelay
import app.knotwork.android.presentation.theme.KnotworkAppTheme
import app.knotwork.android.presentation.theme.resolveDarkTheme
import app.knotwork.android.presentation.theme.setStatusBarAppearanceFor
import app.knotwork.android.presentation.ui.about.AppUpdateDialogHost
import app.knotwork.android.presentation.ui.guide.AppTourCoordinator
import app.knotwork.android.presentation.ui.navigation.AppNavGraph
import app.knotwork.android.presentation.ui.navigation.AppShellScaffold
import app.knotwork.android.presentation.ui.navigation.NavRoutes
import app.knotwork.android.presentation.ui.navigation.navigateToDeepLink
import com.jakewharton.processphoenix.ProcessPhoenix
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Provider

/**
 * The main activity of the application, serving as the entry point.
 * It sets up the platform splash, edge-to-edge insets, foreground service,
 * and the Compose nav graph hosted inside [AppShellScaffold].
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val splashExitCoordinator = SplashExitCoordinator()

    @Inject lateinit var appStateSettings: AppStateSettings

    @Inject lateinit var appearanceSettings: AppearanceSettingsRepository

    @Inject lateinit var transientMessageRelay: TransientMessageRelay

    @Inject lateinit var startupMaintenance: Provider<StartupMaintenance>

    @Inject lateinit var chatEntryRequestRelay: ChatEntryRequestRelay

    @Inject lateinit var appRestartRequest: AppRestartRequest

    @Inject lateinit var appUpdateCoordinator: AppUpdateCoordinator

    @Inject lateinit var appTourCoordinator: AppTourCoordinator

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _: Boolean ->
        // Permission outcome is observed lazily by features that need it.
    }

    /**
     * Bridges [onNewIntent] (a non-Compose Activity callback) into the Compose
     * NavController. Because [MainActivity] is `singleTask`, a deep link that
     * arrives while the app is already running reuses this instance and lands
     * here instead of a fresh `onCreate`; the collector in `setContent` routes
     * it. Buffered (capacity 1) so an emit that races composition is not lost.
     */
    private val deepLinkIntents = MutableSharedFlow<Intent>(extraBufferCapacity = 1)

    /**
     * Forwards a deep link delivered to the already-running single-task instance
     * (launcher shortcut / share / notification) to the live NavController. The
     * `onCreate` intent is auto-handled by the NavHost; this covers every
     * *subsequent* intent so a warm tap navigates in place instead of stacking a
     * second chat.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLinkIntents.tryEmit(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Platform splash (Android 12+) — must be installed BEFORE
        // `super.onCreate` so the system swaps the activity-theme splash
        // window for the SplashScreen-managed window before any content
        // attempts to draw. `Theme.App.Splash` supplies the light or dark
        // background and the brand-mark foreground; the post-splash theme
        // declared there takes over when the first Compose frame commits.
        installSplashScreen().setOnExitAnimationListener { splash ->
            // The platform stage is a blank launch colour, so there is no
            // platform animation to resume: the loading page weaves the mark
            // from its first frame (the checklist's "system stage is the same
            // colour, the loading page weaves the icon from blank for ~1 s").
            // Restarting the clock here would skip the first stretch of the
            // weave and make the mark pop in half-drawn.
            splashExitCoordinator.onPlatformExit {
                splash.view.postOnAnimation { splash.remove() }
            }
        }
        super.onCreate(savedInstanceState)

        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // ReportDrawnWhen holds this callback until Onboarding or the normal app UI
        // has drawn. Schedule onto Main so the draw callback itself stays light.
        fullyDrawnReporter.addOnReportDrawnListener {
            lifecycleScope.launch(Dispatchers.Main) {
                lifecycle.withResumed {
                    startDeferredWork(refreshShortcuts = savedInstanceState == null)
                }
            }
        }

        // Pin transparent status- and navigation-bar
        // scrims so the Knotwork design system can paint surfaces all the
        // way to the device edges. `SystemBarStyle.auto(...)` flips between
        // the light- and dark-content variants based on the current theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)

        // The `knotwork://` deep link this cold launch carried (launcher
        // shortcut / share / notification), or null for a normal launch. The
        // NavHost no longer auto-handles it; the splash handler applies it
        // explicitly after landing on the chat home so the back stack is a
        // deterministic [CHAT_TAB, target]. Warm deep links (the activity is
        // `singleTask`) arrive via onNewIntent and are routed by the collector
        // below instead.
        val pendingDeepLink = intent?.takeIf { it.data?.scheme == NavRoutes.DEEP_LINK_SCHEME }

        setContent {
            val appearance by appearanceSettings.settings.collectAsState(initial = AppearanceSettings())
            val systemDarkTheme = isSystemInDarkTheme()
            val darkTheme = appearance.resolveDarkTheme(systemDarkTheme)
            KnotworkAppTheme(appearance = appearance, darkTheme = darkTheme) {
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route
                // Before the graph is attached, the window still uses the platform launch style.
                // On process death / Activity recreation the NavHost restores a non-splash route
                // directly, so release the platform splash overlay immediately instead of waiting
                // for NavRoutes.SPLASH (which will never compose).
                SideEffect {
                    if (currentRoute != null && currentRoute != NavRoutes.SPLASH) {
                        splashExitCoordinator.onContentReady()
                        insetsController.isAppearanceLightStatusBars = !darkTheme
                    }
                }

                // Route deep links that arrive on the already-running single-task
                // instance (onNewIntent) into the live NavController. If received
                // while Splash or Onboarding is still in front, queue and dispatch as
                // soon as the host settles onto a non-gating destination.
                var queuedWarmDeepLink by remember { mutableStateOf<Intent?>(null) }
                LaunchedEffect(navController) {
                    deepLinkIntents.collect { newIntent ->
                        val route = navController.currentDestination?.route
                        if (route == null || route == NavRoutes.SPLASH || route == NavRoutes.ONBOARDING) {
                            queuedWarmDeepLink = newIntent
                        } else {
                            navController.navigateToDeepLink(newIntent, chatEntryRequestRelay)
                        }
                    }
                }
                LaunchedEffect(currentRoute, queuedWarmDeepLink) {
                    val queued = queuedWarmDeepLink ?: return@LaunchedEffect
                    if (currentRoute != null &&
                        currentRoute != NavRoutes.SPLASH &&
                        currentRoute != NavRoutes.ONBOARDING
                    ) {
                        queuedWarmDeepLink = null
                        navController.navigateToDeepLink(queued, chatEntryRequestRelay)
                    }
                }
                // Onboarding gate: invert `hasCompletedOnboarding` instead
                // of reusing `isFirstLaunch` — the latter is cleared by
                // `InitializeAppUseCase` during cold-start init (which
                // runs while the splash screen is still in front), so by
                // the time `SplashScreen.onInitialized` fires it has
                // already been flipped to `false`. The dedicated
                // `hasCompletedOnboarding` flag survives initialization
                // and is the right gate for the UI surface. Re-emits if
                // the user resets onboarding from Settings.
                // Default `initial = false` (i.e. "treat as
                // returning user until DataStore confirms otherwise") so
                // we never flash onboarding for a returning user during
                // the brief read window; on a fresh install, the splash
                // screen blocks long enough for DataStore to emit the
                // real `false` value before the navigation decision.
                val hasCompletedOnboarding by appStateSettings.hasCompletedOnboarding
                    .collectAsState(initial = false)
                val hasCompletedAppTour by appStateSettings.hasCompletedAppTour
                    .collectAsState(initial = true)
                val replayTourActive by appTourCoordinator.replayActive.collectAsStateWithLifecycle()
                val showAppTour = (hasCompletedOnboarding && !hasCompletedAppTour) || replayTourActive

                // A committed restore is applied at the next start, so the app restarts as soon as it is asked —
                // or, asked while in the background, once it is started again. Here and not on the screen that
                // asked: that screen may have been left while the commit finished.
                val restartRequested by appRestartRequest.requested.collectAsStateWithLifecycle()
                LaunchedEffect(restartRequested) {
                    if (restartRequested) ProcessPhoenix.triggerRebirth(applicationContext)
                }

                ReportDrawnWhen { currentRoute != null && currentRoute != NavRoutes.SPLASH }

                AppShellScaffold(
                    navController = navController,
                    transientMessageRelay = transientMessageRelay,
                    showAppTour = showAppTour,
                    onAppTourFinished = {
                        appTourCoordinator.clearReplay()
                        lifecycleScope.launch { appStateSettings.setHasCompletedAppTour(true) }
                    },
                ) { innerPadding ->
                    AppNavGraph(
                        navController = navController,
                        showOnboarding = !hasCompletedOnboarding,
                        pendingDeepLink = pendingDeepLink,
                        chatEntryRequestRelay = chatEntryRequestRelay,
                        onSplashContentReady = splashExitCoordinator::onContentReady,
                        onSplashBackgroundChanged = { background ->
                            // A splash composition may still be present during its exit.
                            if (navController.currentDestination?.route == NavRoutes.SPLASH) {
                                insetsController.setStatusBarAppearanceFor(background)
                            }
                        },
                        modifier = Modifier.padding(innerPadding),
                    )
                }

                AppUpdateDialogHost(
                    coordinator = appUpdateCoordinator,
                    currentRoute = currentRoute,
                )
            }
        }
    }

    private fun startDeferredWork(refreshShortcuts: Boolean) {
        // Starting a running, demoted service again would re-arm the Android
        // foreground deadline even though the service is idle.
        if (!AgentForegroundService.isRunning) {
            startForegroundService(Intent(this, AgentForegroundService::class.java))
        }

        // Resolve and run upkeep after initialization, outside the main thread.
        lifecycleScope.launch(Dispatchers.Default) {
            startupMaintenance.get().run(refreshShortcuts)
        }
    }
}
