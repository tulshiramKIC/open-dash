package com.example.opendash.ui.navigation

import com.example.opendash.ui.components.ConnectivityBanner
import com.example.opendash.ui.components.DashHealthBanner
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.screens.*
import com.example.opendash.ui.theme.*
import com.example.opendash.viewmodel.AppViewModel
import com.example.opendash.viewmodel.ConnStage
import com.example.opendash.viewmodel.ConnectionState
import com.example.opendash.viewmodel.DashViewModel
import com.example.opendash.viewmodel.RouteViewModel

sealed class Screen(val route: String) {
    object Home     : Screen("home")
    object Expenses : Screen("expenses")
    object Route    : Screen("route")
    object Trails   : Screen("trails")
    object Dash     : Screen("dash")
    object Garage   : Screen("garage")
    object Rides    : Screen("rides")
    object Settings : Screen("settings")
    object OfflineMaps : Screen("offline_maps")
}

private data class NavTab(val screen: Screen, val icon: ImageVector, val label: String)

private val bottomTabs = listOf(
    NavTab(Screen.Home,   OpenDashIcons.Home,    "Home"),
    NavTab(Screen.Route,  OpenDashIcons.Navi,    "Navigate"),
    NavTab(Screen.Trails, OpenDashIcons.Pin,     "Trails"),
    NavTab(Screen.Expenses, OpenDashIcons.Chart, "Expenses"),
    NavTab(Screen.Garage, OpenDashIcons.Motor,  "Garage"),
    NavTab(Screen.Settings, OpenDashIcons.Gear, "More"),
)

private val bottomRoutes = bottomTabs.map { it.screen.route }
private val homeChildRoutes = listOf(Screen.Dash.route, Screen.Rides.route)
private val shellRoutes = bottomRoutes + homeChildRoutes

@Composable
fun AppNavigation(
    appViewModel: AppViewModel = viewModel(),
    dashViewModel: DashViewModel = viewModel(),
    routeViewModel: RouteViewModel = viewModel(),
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val customTrailsEnabled by com.example.opendash.data.NavSettings.customTrailsEnabled.collectAsState()
    val expensesEnabled by com.example.opendash.data.NavSettings.expensesEnabled.collectAsState()
    val garageEnabled by com.example.opendash.data.NavSettings.garageEnabled.collectAsState()
    val activeBottomTabs = remember(customTrailsEnabled, expensesEnabled, garageEnabled) {
        bottomTabs.filter {
            (customTrailsEnabled || it.screen != Screen.Trails) &&
                (expensesEnabled || it.screen != Screen.Expenses) &&
                (garageEnabled || it.screen != Screen.Garage)
        }
    }

    var settingsSubPage by remember { mutableStateOf(false) }
    val showBottomNav = currentRoute in shellRoutes && currentRoute != Screen.Route.route && !settingsSubPage
    // No tab-swipe on the Route tab — horizontal drags there pan the map.
    val canSwipeBottomTabs = currentRoute in bottomRoutes && currentRoute != Screen.Route.route

    val garageTab by appViewModel.garageTab.collectAsState()
    val routeState by routeViewModel.state.collectAsState()

    // Single source of truth for connection status: the real dash stage. Fixes Home
    // claiming "Connected" while the Dash screen says it isn't.
    val dashUi by dashViewModel.ui.collectAsState()
    val conn = when (dashUi.stage) {
        ConnStage.STREAMING -> ConnectionState.Connected
        ConnStage.WIFI, ConnStage.AUTH -> ConnectionState.Searching
        else -> ConnectionState.Offline
    }

    // Prefetch map tiles the moment a destination resolves (internet still reachable here)
    LaunchedEffect(routeState.destination?.lat, routeState.destination?.lng) {
        val d = routeState.destination
        if (d?.lat != null && d.lng != null) dashViewModel.prefetchTiles(d.lat, d.lng)
    }

    // Auto-navigate to Route when a Maps share arrives
    LaunchedEffect(routeState.pendingNavigate, currentRoute) {
        if (routeState.pendingNavigate && currentRoute != null) {
            if (currentRoute != Screen.Route.route) {
                navController.navigate(Screen.Route.route) { launchSingleTop = true }
            }
            routeViewModel.onNavigated()
        }
    }

    fun navigateHome() {
        // Home is the start destination, so it's always below us in the stack — popping
        // back to it is the reliable move. navigate(home) { popUpTo(home) } silently
        // no-ops from some routes, which left the Home tab dead.
        if (!navController.popBackStack(Screen.Home.route, false)) {
            navController.navigate(Screen.Home.route) { launchSingleTop = true }
        }
    }

    /** Cross-tab jump (Trails <-> Navigate). Swaps the tab instead of stacking one screen on
     *  another and saves nothing, so a tab never comes back with a stale screen on top
     *  (e.g. Record trail reappearing when you reopen Trails). */
    fun jumpTo(screen: Screen) {
        navController.navigate(screen.route) {
            popUpTo(Screen.Home.route)
            launchSingleTop = true
        }
    }

    fun navigateTopLevel(screen: Screen) {
        if (screen.route == Screen.Home.route) {
            navigateHome()
            return
        }
        navController.navigate(screen.route) {
            popUpTo(Screen.Home.route) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BackHandler(enabled = showBottomNav && currentRoute != Screen.Home.route) {
        navigateHome()
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .pointerInput(canSwipeBottomTabs, currentRoute) {
                    if (!canSwipeBottomTabs) return@pointerInput
                    var dragX = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { dragX = 0f },
                        onHorizontalDrag = { _, amount -> dragX += amount },
                        onDragEnd = {
                            val activeRoutes = activeBottomTabs.map { it.screen.route }
                            val currentIndex = activeRoutes.indexOf(currentRoute)
                            if (currentIndex == -1 || kotlin.math.abs(dragX) < 80f) return@detectHorizontalDragGestures
                            val nextIndex = if (dragX < 0) currentIndex + 1 else currentIndex - 1
                            val next = activeBottomTabs.getOrNull(nextIndex)?.screen ?: return@detectHorizontalDragGestures
                            navigateTopLevel(next)
                        },
                    )
                }
        ) {
            NavHost(
                navController = navController,
                startDestination = Screen.Home.route,
                // Tabs swap with a quick crossfade — a full-width slide made switching feel laggy.
                enterTransition = { fadeIn(tween(150)) },
                exitTransition = { fadeOut(tween(100)) },
                popEnterTransition = { fadeIn(tween(150)) },
                popExitTransition = { fadeOut(tween(100)) },
            ) {
                composable(Screen.Home.route) {
                    HomeScreen(
                        conn = conn,
                        onNavigate = { dest ->
                            when (dest) {
                                "route" -> navController.navigate(Screen.Route.route)
                                "dash" -> navController.navigate(Screen.Dash.route)
                                "rides" -> navController.navigate(Screen.Rides.route)
                                "garage" -> navController.navigate(Screen.Garage.route)
                                "settings" -> navController.navigate(Screen.Settings.route)
                                "expenses" -> navigateTopLevel(Screen.Expenses)
                                "record" -> {
                                    // Trails owns the "end navigation first?" dialog.
                                    if (routeState.navigating && customTrailsEnabled) {
                                        navigateTopLevel(Screen.Trails)
                                    } else if (!routeState.navigating) {
                                        routeViewModel.prepareRecordingRoute()
                                        navController.navigate(Screen.Route.route) { launchSingleTop = true }
                                    }
                                }
                            }
                        },
                        onStopNavigation = {
                            routeViewModel.clear()
                            dashViewModel.exitNavigation()
                        },
                        routeViewModel = routeViewModel,
                        dashViewModel = dashViewModel,
                    )
                }

                composable(Screen.Expenses.route) {
                    ExpensesScreen()
                }

                composable(Screen.Trails.route) {
                    var showRecordingConflictDialog by remember { mutableStateOf(false) }

                    if (showRecordingConflictDialog) {
                        com.example.opendash.ui.screens.ConfirmSheet(
                            title = "End navigation?",
                            body = "Recording a trail ends the navigation that's running now.",
                            confirm = "End & record",
                            danger = true,
                            onConfirm = {
                                showRecordingConflictDialog = false
                                routeViewModel.clear()
                                dashViewModel.exitNavigation()
                                routeViewModel.prepareRecordingRoute()
                                jumpTo(Screen.Route)
                            },
                            onDismiss = { showRecordingConflictDialog = false },
                        )
                    }


                    TrailsScreen(
                        routeViewModel = routeViewModel,
                        onNavigateToRoute = {
                            jumpTo(Screen.Route)
                        },
                        onStartRecording = {
                            if (routeState.navigating) {
                                showRecordingConflictDialog = true
                            } else {
                                routeViewModel.prepareRecordingRoute()
                                jumpTo(Screen.Route)
                            }
                        },
                        isActiveNavigation = routeState.navigating,
                        onExitNavigation = {
                            routeViewModel.clear()
                            dashViewModel.exitNavigation()
                        },
                    )
                }

                composable(Screen.Route.route) {
                    RouteScreen(
                        routeViewModel = routeViewModel,
                        onBack = { navigateHome() },
                        onNavigateToTrails = {
                            jumpTo(Screen.Trails)
                        },
                        onSentToDash = { destName ->
                            dashViewModel.setDestination(
                                name = destName,
                                lat  = routeState.destination?.lat,
                                lng  = routeState.destination?.lng,
                                initialRoute = routeState.route,
                                initialAlternates = routeState.routes,
                                isCustomTrail = routeState.isCustomTrail,
                                trailStart = routeState.trailStart?.let { it.lat to it.lng }
                            )
                            // Start navigation: open the dash view. DashScreen owns the
                            // connect — it requests the runtime permissions first (starting
                            // the location-type FGS without them is a fatal crash on 14+)
                            // and then begins the WiFi → auth → stream flow.
                            navController.navigate(Screen.Dash.route) {
                                popUpTo(Screen.Home.route)
                            }
                        },
                        onNavigateToDash = {
                            navController.navigate(Screen.Dash.route) {
                                popUpTo(Screen.Home.route)
                            }
                        }
                    )
                }

                composable(Screen.Dash.route) {
                    DashScreen(vm = dashViewModel)
                }

                composable(Screen.Garage.route) {
                    GarageScreen(
                        tab = garageTab,
                        onTabChange = { appViewModel.setGarageTab(it) },
                    )
                }

                composable(Screen.Rides.route) {
                    RidesScreen()
                }

                composable(Screen.Settings.route) {
                    SettingsScreen(
                        conn = conn,
                        onConnChange = { appViewModel.setConn(it) },
                        dashViewModel = dashViewModel,
                        onBack = { navController.navigate(Screen.Home.route) { launchSingleTop = true } },
                        onOpenOfflineMaps = { navController.navigate(Screen.OfflineMaps.route) },
                        onSubPage = { settingsSubPage = it },
                    )
                }

                composable(Screen.OfflineMaps.route) {
                    OfflineMapsScreen(onBack = { navController.popBackStack() })
                }
            }
        }

        if (showBottomNav) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .height(140.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.45f to MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                            1f to MaterialTheme.colorScheme.background,
                        )
                    )
            )

            // Floating "now navigating" bar above the dock (not on Navigate/Dash: they show full guidance).
            if (routeState.navigating && currentRoute != Screen.Dash.route) {
                NavMiniBar(
                    maneuverType = dashUi.maneuverType,
                    nextTurnM = dashUi.nextTurnM,
                    instruction = dashUi.maneuver,
                    destination = routeState.destination?.name,
                    remainingKm = dashUi.remainingKm,
                    etaMinutes = dashUi.etaMinutes,
                    totalKm = routeState.route?.totalMeters?.div(1000.0),
                    onOpen = { navigateTopLevel(Screen.Route) },
                    onStop = { routeViewModel.clear(); dashViewModel.exitNavigation() },
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 86.dp),
                )
            }

            OpenDashBottomNav(
                currentRoute = activeBottomRoute(currentRoute),
                activeTabs = activeBottomTabs,
                onNavSelect = { screen -> navigateTopLevel(screen) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            )
        }
        // "No internet" / "Back online" bar at the top for a few seconds.
        DashHealthBanner()
        ConnectivityBanner()
        ConnectionReportHost()
        UpdateSheetHost()
        // Quiet update check on start (release builds, at most every 6 h).
        val updCtx = androidx.compose.ui.platform.LocalContext.current
        LaunchedEffect(Unit) { com.example.opendash.data.AppUpdate.autoCheck(updCtx) }
        // First launch: walk the rider through the one-time bike setup.
        val setupCtx = androidx.compose.ui.platform.LocalContext.current
        var firstSetup by remember { mutableStateOf(!BikeSetup.shownOnce(setupCtx)) }
        if (firstSetup) BikeSetupSheet(dashViewModel) { BikeSetup.markShown(setupCtx); firstSetup = false }
    }
}

private fun activeBottomRoute(route: String?): String? =
    if (route in homeChildRoutes) Screen.Home.route else route

private fun transitionDirection(fromRoute: String?, toRoute: String?): Int =
    if (navOrderIndex(toRoute) >= navOrderIndex(fromRoute)) 1 else -1

private fun navOrderIndex(route: String?): Int = when (route) {
    Screen.Home.route -> 0
    Screen.Rides.route -> 3
    Screen.Route.route -> 10
    Screen.Dash.route -> 11
    Screen.Expenses.route -> 20
    Screen.Garage.route -> 30
    Screen.Settings.route -> 40
    else -> 0
}

/**
 * Floating ink pill with circular buttons; the active tab is a lime circle.
 * Same look in light and dark themes.
 */
@Composable
private fun OpenDashBottomNav(
    currentRoute: String?,
    activeTabs: List<NavTab>,
    onNavSelect: (Screen) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(InkCard)
            .padding(horizontal = dockPad(activeTabs.size), vertical = 6.dp),
        // Fewer tabs → more breathing room: 6 tabs 6 dp, 5 → 11, 4 → 16, 3 → 21, capped at 24.
        horizontalArrangement = Arrangement.spacedBy(dockGap(activeTabs.size)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        activeTabs.forEach { tab ->
            val active = currentRoute == tab.screen.route
            val bg by androidx.compose.animation.animateColorAsState(
                if (active) Lime else InkCardHi, tween(220), label = "dockBg",
            )
            val fg by androidx.compose.animation.animateColorAsState(
                if (active) Ink else OnInk, tween(220), label = "dockFg",
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable { onNavSelect(tab.screen) }
                    .semantics { contentDescription = tab.label },
            ) {
                Icon(tab.icon, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
            }
        }
    }
}


private fun dockGap(tabs: Int): androidx.compose.ui.unit.Dp = (6 + (6 - tabs).coerceAtLeast(0) * 5).coerceAtMost(24).dp
private fun dockPad(tabs: Int): androidx.compose.ui.unit.Dp = if (tabs >= 5) 6.dp else 10.dp
