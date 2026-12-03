package com.example.opendash.ui.screens

import androidx.compose.ui.draw.shadow

import androidx.compose.foundation.horizontalScroll

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.ui.zIndex
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.opendash.dash.nav.Router
import com.example.opendash.dash.nav.VoiceMode
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.components.*
import com.example.opendash.ui.theme.*
import com.example.opendash.viewmodel.RouteViewModel

/**
 * Navigate tab, structured like Google Maps:
 *  - Explore: full-screen map, search pill, layers/recenter, directions FAB.
 *  - Directions: full-screen from/to panel with travel mode + saved places.
 *  - Route preview: map + bottom sheet (duration, alternatives, Start).
 */
@Composable
fun RouteScreen(
    onBack: () -> Unit,
    onSentToDash: (String) -> Unit,
    onNavigateToTrails: () -> Unit = {},
    onNavigateToDash: () -> Unit = {},
    routeViewModel: RouteViewModel = viewModel(),
) {
    val routeState by routeViewModel.state.collectAsState()
    val customTrailsEnabled by com.example.opendash.data.NavSettings.customTrailsEnabled.collectAsState()
    val dest       = routeState.destination
    val destName   = dest?.name?.ifBlank { "Shared location" } ?: "Shared location"
    val destSub    = when {
        dest?.lat != null && dest.lng != null ->
            "%.5f, %.5f".format(dest.lat, dest.lng)
        dest?.url != null -> "Maps link"
        else              -> ""
    }

    val savedList by routeViewModel.saved.collectAsState()
    val ctx = LocalContext.current
    val voiceManager = remember { com.example.opendash.dash.nav.VoiceManager.get(ctx) }
    val voiceMode by voiceManager.mode.collectAsState()

    var sent by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<com.example.opendash.data.SavedLocation?>(null) }
    var searchingForStopIndex by remember { mutableStateOf(-1) }
    var isSearchingDestination by remember { mutableStateOf(false) }
    var dragOffsetY by remember { mutableStateOf(0f) }
    var activeDragIdx by remember { mutableStateOf(-1) }
    var satellite by rememberSaveable { mutableStateOf(false) }
    var recenterKey by remember { mutableStateOf(0) }
    // While riding: follow the rider (heading-up, chevron) unless the rider asked for an overview.
    var navOverview by remember { mutableStateOf(false) }
    var showGroupRide by remember { mutableStateOf(false) }
    val groupRideState by com.example.opendash.data.GroupRide.state.collectAsState()
    // Measured height of the route bottom sheet — the floating map controls sit just
    // above it (a fixed offset overlaps the search card on tall sheets/small screens).
    val density = androidx.compose.ui.platform.LocalDensity.current
    var sheetHeight by remember { mutableStateOf(0.dp) }
    var idleHeight by remember { mutableStateOf(0.dp) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    // Search + routing need Mapbox or Google. Until one is set, Navigate leads with a card
    // offering to add the key or to share a place from Google Maps instead.
    val keyUser by com.example.opendash.data.ApiKeys.user.collectAsState()
    val hasRoutingKey = remember(keyUser) {
        com.example.opendash.data.ApiKeys.mapbox.isNotBlank() || com.example.opendash.data.ApiKeys.googleMaps.isNotBlank()
    }
    var keyCardDismissed by rememberSaveable { mutableStateOf(false) }
    // A key just got added while a "no key" preview is open: route straight away.
    LaunchedEffect(hasRoutingKey) {
        if (hasRoutingKey && routeState.routeError == "no_key") routeViewModel.retryRoute()
    }
    var showKeySheet by remember { mutableStateOf(false) }

    // The activity-scoped DashViewModel: the one actually streaming to the dash (a
    // screen-scoped copy would end or switch routes on a ride that isn't running).
    val dashViewModel: com.example.opendash.viewmodel.DashViewModel = viewModel(viewModelStoreOwner = findActivity(ctx))
    val dashUi by dashViewModel.ui.collectAsState()
    val isActiveNavigation = routeState.navigating
    LaunchedEffect(isActiveNavigation) { if (isActiveNavigation) dashViewModel.startNavEngine() }

    var showStartAlert by remember { mutableStateOf(false) }
    var showedStartAlert by rememberSaveable { mutableStateOf(false) }

    // Live rider position for the "you are here" blue dot (like Google Maps).
    fun locationGranted(): Boolean = listOf(
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.ACCESS_COARSE_LOCATION,
    ).any {
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, it) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val tracker = remember { com.example.opendash.dash.map.LocationTracker(ctx) }
    val riderLoc by tracker.location.collectAsState()
    var hasLocation by remember { mutableStateOf(locationGranted()) }
    val locPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasLocation = grants.values.any { it }
        if (hasLocation) tracker.start()
    }
    DisposableEffect(Unit) {
        if (hasLocation) tracker.start()
        else locPermLauncher.launch(
            arrayOf(
                android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.ACCESS_COARSE_LOCATION,
            )
        )
        onDispose { tracker.stop() }
    }

    LaunchedEffect(isActiveNavigation, riderLoc, routeState.trailStart) {
        if (!isActiveNavigation) {
            showedStartAlert = false
            showStartAlert = false
            return@LaunchedEffect
        }
        val startPt = routeState.trailStart
        val loc = riderLoc
        if (startPt != null && loc != null && !showedStartAlert) {
            val riderGeo = com.example.opendash.dash.nav.GeoPoint(loc.latitude, loc.longitude)
            val dist = com.example.opendash.dash.nav.GeoPoint.distMeters(riderGeo, startPt)
            if (dist <= 10.0) {
                showStartAlert = true
                showedStartAlert = true
            }
        }
    }

    // Keep search proximity-biased to where the rider actually is right now.
    LaunchedEffect(riderLoc) {
        riderLoc?.let { loc ->
            routeViewModel.updateOrigin(loc.latitude, loc.longitude)
        }
    }

    val canStart = dest?.lat != null && dest.lng != null && !routeState.isResolving
    val inRoutePreview = dest != null || routeState.isResolving
    // Idle explore: nothing picked, not typing, not choosing a stop, not recording.
    val idleExplore = !isActiveNavigation && !inRoutePreview && searchingForStopIndex < 0 && !isSearchingDestination &&
        !routeState.isRecordingRoute && !routeState.isPreparingRouteRecording

    LaunchedEffect(sent) {
        if (sent) {
            kotlinx.coroutines.delay(650)
            onSentToDash(destName)
        }
    }

    fun exitPreview() {
        routeViewModel.clear()
        searchingForStopIndex = -1
        sent = false
    }

    val onBackAction = {
        when {
            routeState.isCustomTrail -> { exitPreview(); onNavigateToTrails() }
            routeViewModel.returnHome -> { routeViewModel.returnHome = false; exitPreview(); onBack() }
            else -> exitPreview()
        }
    }

    // In-screen back: route preview → explore.
    // When active navigation is running, back does NOT clear it — only the X button does.
    BackHandler(enabled = !isActiveNavigation && (inRoutePreview || searchingForStopIndex >= 0 || isSearchingDestination)) {
        if (isSearchingDestination) {
            isSearchingDestination = false
        } else if (searchingForStopIndex >= 0) {
            val currentStop = routeState.stops.getOrNull(searchingForStopIndex)
            if (currentStop != null && currentStop.name.isBlank()) {
                routeViewModel.removeStop(searchingForStopIndex)
            }
            searchingForStopIndex = -1
        } else if (routeState.isCustomTrail) {
            exitPreview()
            onNavigateToTrails()
        } else if (routeViewModel.returnHome) {
            routeViewModel.returnHome = false
            exitPreview()
            onBack()
        } else {
            exitPreview()
        }
    }
    // When active navigation is on, back handler just collapses search if open, otherwise no-op.
    // Record-trail setup is a one-off screen: back returns to Trails, and leaving the
    // Navigate tab any other way also drops it, so it never lingers on the tab.
    BackHandler(enabled = routeState.isPreparingRouteRecording && !routeState.isRecordingRoute) {
        routeViewModel.cancelRecordingPrep()
        onNavigateToTrails()
    }
    DisposableEffect(Unit) { onDispose { routeViewModel.cancelRecordingPrep() } }

    BackHandler(enabled = isActiveNavigation && isSearchingDestination) {
        isSearchingDestination = false
    }

    run {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val navBarDp = with(density) {
            androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(this).toDp()
        }
        Box(Modifier.fillMaxSize().background(MapBase)) {
            // ── Full-screen map ──
            // Blue-dot compass beam: follows the phone's orientation while standing still,
            // hands off to GPS travel bearing once moving (camera never rotates with it).
            // Like Google: stopped/walking (< 5 km/h) the arrow follows the phone's compass;
            // riding, GPS travel direction. The map camera always uses GPS (riderBearing below).
            val deviceAzimuth by rememberDeviceAzimuth()
            val dotBearing =
                if ((dashUi.speedKmh ?: 0) < 5) deviceAzimuth else dashUi.riderBearing
            OpenDashMap(
                // Fit routes into the area between the from/to card and the bottom sheet.
                // Fit area: preview = between from/to card and sheet; ride overview = between
                // the turn card and the speed/strip panels.
                fitTopDp = when { isActiveNavigation && navOverview -> 150; inRoutePreview && !isActiveNavigation -> 190; else -> 0 },
                fitBottomDp = when { isActiveNavigation && navOverview -> 200; inRoutePreview && !isActiveNavigation -> sheetHeight.value.toInt(); else -> 0 },
                riderLat = riderLoc?.latitude,
                riderLng = riderLoc?.longitude,
                dest = dest?.let { d -> if (d.lat != null && d.lng != null) d.lat to d.lng else null },
                routePoints = routeState.route?.geometry.orEmpty(),
                routeCongestion = routeState.route?.congestion.orEmpty(),
                allRoutes = routeState.routes.map { it.geometry },
                // Planning: full time on every route. Riding (Google Maps style): only the
                // alternatives get a capsule, showing the difference from the current route.
                routeDurations = if (!isActiveNavigation) routeState.routes.map { routeDurationShort(it.totalSeconds) }
                else routeState.routes.mapIndexed { i, r ->
                    val cur = routeState.routes.getOrNull(routeState.selectedRouteIndex)
                    if (i == routeState.selectedRouteIndex || cur == null) "" else {
                        val d = ((r.totalSeconds - cur.totalSeconds) / 60.0).let { kotlin.math.round(it).toInt() }
                        when { d > 0 -> "+$d min"; d < 0 -> "${-d} min faster"; else -> "Same time" }
                    }
                },
                selectedRouteIndex = routeState.selectedRouteIndex,
                onSelectRoute = { i ->
                    routeViewModel.selectRoute(i)
                    if (isActiveNavigation) routeState.routes.getOrNull(i)?.let { dashViewModel.switchRoute(it, routeState.routes) }
                },
                hasLocationPermission = hasLocation,
                fitRoute = !routeState.isRecordingRoute && !(isActiveNavigation && !navOverview),
                navMode = isActiveNavigation && !navOverview,
                // Heading-up 3D ride view (compass when stopped, GPS when moving), rider low on
                // screen with the road ahead; north-up toggle gives a flat 2D view.
                // Camera follows GPS travel direction only (same as the dash); the compass only turns the arrow.
                riderBearing = if (isActiveNavigation && !navOverview) dashUi.riderBearing else 0f,
                cameraAheadOffset = isActiveNavigation && !navOverview,
                zoom = if (isActiveNavigation && !navOverview) 16.5 else null,
                navTiltDeg = if (isActiveNavigation && !navOverview) 50.0 else 0.0,
                cameraBottomPadDp = if (isActiveNavigation && !navOverview) 170f else 0f,
                maneuverPoint = if (isActiveNavigation && dashUi.maneuverLat != null && dashUi.maneuverLng != null)
                    dashUi.maneuverLat!! to dashUi.maneuverLng!! else null,
                maneuverType = if (isActiveNavigation) dashUi.maneuverType else null,
                maneuverText = dashUi.maneuver,
                recenterKey = recenterKey,
                satellite = satellite,
                showAttribution = false,
                markerBearing = dotBearing,
                // Grey the ridden part of the route while actually navigating.
                showTravelledGrey = isActiveNavigation,
                peers = groupRideState.peers,
                modifier = Modifier.fillMaxSize(),
                recordedPoints = routeState.recordedPoints,
                stops = routeState.stops.mapNotNull { if (it.lat != null && it.lng != null) com.example.opendash.dash.nav.GeoPoint(it.lat, it.lng) else null },
                isCustomTrail = routeState.isCustomTrail,
                trailStart = routeState.trailStart?.let { it.lat to it.lng }
            )

            if (isActiveNavigation) {
                // Active nav: floating card OR inline search overlay
                if (isSearchingDestination) {
                    // Inline search overlay for rerouting without leaving navigation
                    Column(
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            MapBackButton(onClick = { isSearchingDestination = false })
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                shadowElevation = 4.dp,
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.width(16.dp))
                                    Icon(
                                        OpenDashIcons.Search, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(21.dp),
                                    )
                                    androidx.compose.material3.TextField(
                                        value = routeState.searchQuery,
                                        onValueChange = { routeViewModel.onSearchQueryChange(it) },
                                        placeholder = {
                                            Text(
                                                "Search new destination",
                                                color = TextLo, fontSize = 15.sp, fontFamily = GeistFamily,
                                            )
                                        },
                                        singleLine = true,
                                        trailingIcon = {
                                            if (routeState.searchQuery.isNotEmpty()) {
                                                Icon(
                                                    OpenDashIcons.X, contentDescription = "Clear", tint = TextMid,
                                                    modifier = Modifier.size(20.dp).clickable { routeViewModel.onSearchQueryChange("") },
                                                )
                                            }
                                        },
                                        colors = searchFieldColors(),
                                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, fontFamily = GeistFamily),
                                        modifier = Modifier.weight(1f).height(52.dp),
                                    )
                                }
                            }
                        }
                        // Search results shown inline
                        SuggestionList(routeState.searchResults) { place ->
                            routeViewModel.chooseSearchResult(place, stopIndex = -1)
                            isSearchingDestination = false
                        }
                    }
                } else {
                    // Active navigation (RTX-style structure, OpenDash look): turn card + "Then"
                    // tab on top; speed box, control column and trip strip at the bottom.
                    val liveDist = dashUi.remainingKm?.let { if (it >= 10) "%.0f km".format(it) else "%.1f km".format(it) } ?: routeState.distanceText
                    val liveDur = dashUi.etaMinutes?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" } ?: routeState.durationText
                    val liveEta = dashUi.etaMinutes?.let {
                        val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.MINUTE, it) }
                        "%02d:%02d".format(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
                    } ?: routeState.etaText
                    Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth()) {
                        val turnM = dashUi.nextTurnM
                        val hasTurn = turnM != null && dashUi.maneuverType != null
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp))
                                .background(InkCard).clickable { onNavigateToDash() }.padding(12.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(60.dp).clip(RoundedCornerShape(18.dp)).background(Lime)) {
                                Icon(maneuverIcon(dashUi.maneuverType), null, tint = Ink, modifier = Modifier.size(32.dp))
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (hasTurn) (if (turnM!! >= 1000) "%.1f km".format(turnM / 1000) else "${(kotlin.math.round(turnM / 10) * 10).toInt()} m")
                                    else "Head out",
                                    color = OnInk, fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont, lineHeight = 32.sp,
                                )
                                Text(dashUi.maneuver.orEmpty().ifBlank { "To " + (dashUi.destinationName ?: routeState.destination?.name ?: "destination") },
                                    color = OnInkMuted, fontSize = 15.sp, fontFamily = AppFont, maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                        dashUi.thenManeuverType?.let { th ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                // Flush with the card's left edge, same fill, tucked up behind the
                                // card's rounded corner so the two read as one shape.
                                modifier = Modifier.zIndex(-1f).offset(y = (-26).dp)
                                    .clip(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp))
                                    .background(InkCard).padding(start = 18.dp, end = 16.dp, top = 26.dp + 9.dp, bottom = 10.dp),
                            ) {
                                Text("Then", color = OnInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                                Spacer(Modifier.width(8.dp))
                                Icon(maneuverIcon(th), null, tint = Lime, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    // Bottom: speed box + control column above the trip strip.
                    Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp).fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.shadow(8.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(InkCard)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text("${dashUi.speedKmh ?: 0}", color = OnInk, fontSize = 32.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont,
                                    lineHeight = 34.sp, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = TNUM))
                                Text("km/h", color = OnInkMuted, fontSize = 12.sp, fontFamily = AppFont)
                            }
                            Spacer(Modifier.weight(1f))
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.shadow(8.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp)).background(InkCard).padding(6.dp),
                            ) {
                                NavCtl(OpenDashIcons.Route, "Route overview", on = navOverview) { navOverview = !navOverview; recenterKey++ }
                                NavCtl(OpenDashIcons.Layers, "Map layers", on = satellite) { satellite = !satellite }
                                NavCtl(OpenDashIcons.Recenter, "Follow me", on = !navOverview) { navOverview = false; recenterKey++ }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp))
                                .background(InkCard).clickable { onNavigateToDash() }.padding(10.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center,
                                modifier = Modifier.size(48.dp).clip(CircleShape).background(InkCardHi)
                                    .clickable { routeViewModel.clear(); dashViewModel.exitNavigation() }) {
                                Icon(OpenDashIcons.X, "End navigation", tint = OnInk, modifier = Modifier.size(20.dp))
                            }
                            listOf("Arrive" to (liveEta ?: "--"), "Distance" to (liveDist ?: "--"), "Time" to (liveDur ?: "--")).forEach { (l, v) ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                                    Text(l, color = OnInkMuted, fontSize = 11.5.sp, fontFamily = AppFont)
                                    Text(v, color = OnInk, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }


            // ── Right-edge floating controls: layers over recenter, above the sheet ──
            if (routeState.searchResults.isEmpty() && !isActiveNavigation) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 16.dp, bottom = when { inRoutePreview -> sheetHeight + 16.dp; idleExplore -> idleHeight + 26.dp; else -> 20.dp }),
                ) {
                    if (isActiveNavigation) {
                        Surface(
                            onClick = { navOverview = !navOverview; recenterKey++ },
                            shape = CircleShape,
                            color = if (navOverview) Ink else MaterialTheme.colorScheme.surface,
                            shadowElevation = 4.dp,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(OpenDashIcons.Route, contentDescription = if (navOverview) "Back to following" else "Route overview",
                                    tint = if (navOverview) OnInk else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                    Surface(
                        onClick = { satellite = !satellite },
                        shape = CircleShape,
                        color = if (satellite) Ink else MaterialTheme.colorScheme.surface,
                        shadowElevation = 4.dp,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                OpenDashIcons.Layers, contentDescription = "Map layers",
                                tint = if (satellite) OnInk else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    if (riderLoc != null) {
                        Surface(
                            onClick = { navOverview = false; recenterKey++ },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 4.dp,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    OpenDashIcons.Recenter, contentDescription = "My location",
                                    tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                    if (com.example.opendash.data.GroupRide.isConfigured) {
                        Surface(
                            onClick = { showGroupRide = true },
                            shape = CircleShape,
                            color = if (groupRideState.active) Ink else MaterialTheme.colorScheme.surface,
                            shadowElevation = 4.dp,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    OpenDashIcons.GroupRide, contentDescription = "Group ride",
                                    tint = if (groupRideState.active) OnInk else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (idleExplore && !hasRoutingKey && !keyCardDismissed) {
                NeedKeyCard(
                    onAddKey = { showKeySheet = true },
                    onShareFromMaps = {
                        runCatching {
                            val i = ctx.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                                ?: android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://maps.google.com"))
                            ctx.startActivity(i)
                        }
                    },
                    onDismiss = { keyCardDismissed = true },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .onGloballyPositioned { idleHeight = with(density) { it.size.height.toDp() } },
                )
            } else if (idleExplore) {
                val displayedSaved = remember(savedList) {
                    savedList.filter { loc -> !java.io.File(ctx.filesDir, "route_${loc.sid}.json").exists() }
                }
                IdleExploreCard(
                    saved = displayedSaved,
                    query = routeState.searchQuery,
                    onQuery = { routeViewModel.onSearchQueryChange(it) },
                    results = routeState.searchResults,
                    searching = routeState.searching,
                    resolving = routeState.isResolving,
                    hasKey = hasRoutingKey,
                    onPick = { focusManager.clearFocus(); routeViewModel.chooseSearchResult(it, stopIndex = -1) },
                    onAddKey = { focusManager.clearFocus(); showKeySheet = true },
                    onBack = onBack,
                    onSaved = { routeViewModel.selectSaved(it) },
                    onEditSaved = { editing = it },
                    // Typing: jump to the top (results get the room above the keyboard).
                    modifier = (if (routeState.searchQuery.isNotEmpty())
                        Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    else Modifier.align(Alignment.BottomCenter).imePadding().navigationBarsPadding())
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .onGloballyPositioned { idleHeight = with(density) { it.size.height.toDp() } },
                )
            }

            if (showKeySheet) ApiKeySheet("mapbox") { showKeySheet = false }

            if (showGroupRide) {
                GroupRideSheet(
                    riderLat = riderLoc?.latitude,
                    riderLng = riderLoc?.longitude,
                    onDismiss = { showGroupRide = false },
                )
            }

            if (!isActiveNavigation && (searchingForStopIndex >= 0 || isSearchingDestination) && !routeState.isRecordingRoute && !routeState.isPreparingRouteRecording) {
                // ── Explore top bar: back button + search pill ──
                Column(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        MapBackButton(onClick = {
                                if (isSearchingDestination) {
                                    isSearchingDestination = false
                                } else if (searchingForStopIndex >= 0) {
                                    val currentStop = routeState.stops.getOrNull(searchingForStopIndex)
                                    if (currentStop != null && currentStop.name.isBlank()) {
                                        routeViewModel.removeStop(searchingForStopIndex)
                                    }
                                    searchingForStopIndex = -1
                                } else if (routeState.isCustomTrail) {
                                    exitPreview()
                                    onNavigateToTrails()
                                } else if (!isActiveNavigation) {
                                    onBack()
                                }
                                // If isActiveNavigation: do nothing, nav stays active
                            })
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 4.dp,
                            modifier = Modifier.weight(1f),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(Modifier.width(16.dp))
                                Icon(
                                    OpenDashIcons.Search, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(21.dp),
                                )
                                androidx.compose.material3.TextField(
                                    value = routeState.searchQuery,
                                    onValueChange = { routeViewModel.onSearchQueryChange(it) },
                                    placeholder = {
                                        Text(
                                            if (routeState.isResolving) "Opening the Maps link…" else "Search a place",
                                            color = TextLo, fontSize = 15.sp, fontFamily = GeistFamily,
                                        )
                                    },
                                    singleLine = true,
                                    trailingIcon = {
                                        if (routeState.searchQuery.isNotEmpty()) {
                                            Icon(
                                                OpenDashIcons.X, contentDescription = "Clear", tint = TextMid,
                                                modifier = Modifier.size(20.dp).clickable { routeViewModel.onSearchQueryChange("") },
                                            )
                                        }
                                    },
                                    colors = searchFieldColors(),
                                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, fontFamily = GeistFamily),
                                    modifier = Modifier.weight(1f).height(52.dp),
                                )
                            }
                        }


                    }
                    // ── Saved destinations (non-trail) shown below search bar ──
                    val displayedSaved = remember(savedList) {
                        savedList.filter { loc ->
                            !java.io.File(ctx.filesDir, "route_${loc.sid}.json").exists()
                        }
                    }
                    if ((isSearchingDestination || searchingForStopIndex >= 0) && displayedSaved.isNotEmpty() &&
                        routeState.searchQuery.isEmpty() && routeState.searchResults.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 4.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(vertical = 4.dp)) {
                                displayedSaved.forEach { loc ->
                                    PlaceRow(
                                        icon = OpenDashIcons.LocationPin,
                                        title = loc.name,
                                        sub = loc.note.ifBlank { "%.4f, %.4f".format(loc.lat, loc.lng) },
                                        onClick = {
                                            if (isSearchingDestination || searchingForStopIndex >= 0) {
                                                val place = com.example.opendash.data.Place(name = loc.name, address = loc.note, lat = loc.lat, lng = loc.lng)
                                                if (isSearchingDestination) {
                                                    routeViewModel.chooseSearchResult(place, stopIndex = -1)
                                                    isSearchingDestination = false
                                                } else {
                                                    routeViewModel.chooseSearchResult(place, stopIndex = searchingForStopIndex)
                                                    searchingForStopIndex = -1
                                                }
                                            } else {
                                                routeViewModel.selectSaved(loc)
                                            }
                                        },
                                        onEdit = { editing = loc },
                                    )
                                }
                            }
                        }
                    }
                    SuggestionList(routeState.searchResults) {
                        if (isSearchingDestination) {
                            routeViewModel.chooseSearchResult(it, stopIndex = -1)
                            isSearchingDestination = false
                        } else {
                            routeViewModel.chooseSearchResult(it, stopIndex = searchingForStopIndex)
                            searchingForStopIndex = -1
                        }
                    }
                    if (routeState.searchQuery.isNotBlank() && !routeState.searching && routeState.searchResults.isEmpty()) {
                        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp,
                            modifier = Modifier.padding(top = 8.dp).fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                Text("No places found", color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                                Text(
                                    if (hasRoutingKey) "Try a different name or zoom out." else "Nearby search needs a Mapbox key.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                                if (!hasRoutingKey) {
                                    Spacer(Modifier.height(12.dp))
                                    LimePill("Add Mapbox key", OpenDashIcons.Plus, onClick = { focusManager.clearFocus(); showKeySheet = true })
                                }
                            }
                        }
                    }
                }
            } else if (!isActiveNavigation && inRoutePreview) {
                // ── Route preview top bar: back + from/to + travel mode ──
                Column(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    // One card: back button inside on the left, from/to rows linked by a dotted rail.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .shadow(6.dp, RoundedCornerShape(24.dp))
                            .clip(RoundedCornerShape(24.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                    ) {
                        RoundIcon(OpenDashIcons.ChevronLeft, "Back") { onBackAction() }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable { onBackAction() }
                            ) {
                                Box(Modifier.size(17.dp), contentAlignment = Alignment.Center) {
                                    // Mini of the map's rider dot: white ring, ink disc, lime centre.
                                    Box(Modifier.size(17.dp).clip(CircleShape).background(Color.White).padding(1.5.dp)
                                        .clip(CircleShape).background(Ink), contentAlignment = Alignment.Center) {
                                        Box(Modifier.size(6.dp).clip(CircleShape).background(Lime))
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Text("Your location", color = TextHi, fontSize = 13.5.sp, fontFamily = GeistFamily)
                            }
                            val waypoints = routeState.stops + listOfNotNull(dest)
                            waypoints.forEachIndexed { idx, wp ->
                                val isStop = idx < routeState.stops.size
                                val displayTitle = if (wp.name.isBlank()) {
                                    if (isStop) "Choose stop…" else "Choose destination…"
                                } else wp.name
                                val isDraggingThis = activeDragIdx == idx
                                // Dotted rail under the icon column, divider under the text.
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(18.dp)) {
                                    Column(Modifier.width(17.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        repeat(3) { Box(Modifier.size(2.5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))) }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    OpenDashDivider(Modifier.weight(1f))
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .offset {
                                            if (isDraggingThis) IntOffset(0, dragOffsetY.roundToInt()) else IntOffset.Zero
                                        }
                                        .background(if (isDraggingThis) Bg1.copy(alpha = 0.8f) else Color.Transparent)
                                ) {
                                    if (isStop) {
                                        Icon(OpenDashIcons.Circle, contentDescription = null, tint = TextLo,
                                            modifier = Modifier.size(14.dp).padding(horizontal = 1.5.dp))
                                    } else {
                                        // Mini of the map's destination pin: ink teardrop, lime centre
                                        // (dark mode: lime teardrop, ink centre, so it shows on the dark card).
                                        val dark = LocalIsDark.current
                                        androidx.compose.foundation.Canvas(Modifier.size(width = 17.dp, height = 20.dp)) {
                                            val r = size.width * 0.42f; val cx = size.width / 2f; val cy = r + 1f
                                            val drop = androidx.compose.ui.graphics.Path().apply {
                                                addOval(androidx.compose.ui.geometry.Rect(cx - r, cy - r, cx + r, cy + r))
                                                moveTo(cx - r * 0.7f, cy + r * 0.7f); lineTo(cx, size.height - 1f); lineTo(cx + r * 0.7f, cy + r * 0.7f); close()
                                            }
                                            drawPath(drop, if (dark) Lime else Ink)
                                            drawCircle(if (dark) Ink else Lime, radius = r * 0.38f, center = androidx.compose.ui.geometry.Offset(cx, cy))
                                        }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        displayTitle,
                                        color = TextHi, fontSize = 13.5.sp,
                                        fontWeight = if (isStop) FontWeight.Normal else FontWeight.Bold,
                                        fontFamily = GeistFamily,
                                        modifier = Modifier.weight(1f).clickable {
                                            if (isStop) {
                                                searchingForStopIndex = idx
                                                isSearchingDestination = false
                                                routeViewModel.onSearchQueryChange(wp.name)
                                            } else {
                                                searchingForStopIndex = -1
                                                isSearchingDestination = true
                                                routeViewModel.onSearchQueryChange(if (wp.name == "Shared location" || wp.name == "Choose destination…") "" else wp.name)
                                            }
                                        },
                                        maxLines = 1
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    if (waypoints.size >= 2) {
                                        val dragThresholdPx = with(density) { 38.dp.toPx() }
                                        Icon(
                                            OpenDashIcons.Reorder,
                                            contentDescription = "Drag to reorder",
                                            tint = TextLo,
                                            modifier = Modifier
                                                .size(20.dp)
                                                .pointerInput(idx, waypoints.size) {
                                                    detectDragGestures(
                                                        onDragStart = {
                                                            dragOffsetY = 0f
                                                            activeDragIdx = idx
                                                        },
                                                        onDragEnd = {
                                                            activeDragIdx = -1
                                                        },
                                                        onDragCancel = {
                                                            activeDragIdx = -1
                                                        },
                                                        onDrag = { change, dragAmount ->
                                                            change.consume()
                                                            if (activeDragIdx == idx) {
                                                                dragOffsetY += dragAmount.y
                                                                if (dragOffsetY > dragThresholdPx && idx < waypoints.size - 1) {
                                                                    routeViewModel.moveWaypoint(idx, idx + 1)
                                                                    activeDragIdx = idx + 1
                                                                    dragOffsetY = 0f
                                                                } else if (dragOffsetY < -dragThresholdPx && idx > 0) {
                                                                    routeViewModel.moveWaypoint(idx, idx - 1)
                                                                    activeDragIdx = idx - 1
                                                                    dragOffsetY = 0f
                                                                }
                                                            }
                                                        }
                                                    )
                                                }
                                        )
                                    }
                                    if (isStop) {
                                        Spacer(Modifier.width(12.dp))
                                        Icon(
                                            OpenDashIcons.X,
                                            contentDescription = "Remove stop",
                                            tint = TextLo,
                                            modifier = Modifier.size(18.dp).clickable { routeViewModel.removeStop(idx) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // ── Bottom sheet: destination, duration, alternatives, Start ──
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onGloballyPositioned { sheetHeight = with(density) { it.size.height.toDp() } }
                        .shadow(12.dp, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp)
                        .padding(top = 8.dp, bottom = 18.dp + navBarDp),
                ) {
                    Box(
                        Modifier
                            .width(36.dp).height(4.dp)
                            .clip(CircleShape).background(Line3)
                            .align(Alignment.CenterHorizontally)
                    )
                    Spacer(Modifier.height(12.dp))

                    // Destination + Car/Bike icon toggles + save (icons only, on the right).
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (routeState.isResolving) "Resolving…" else destName,
                            color = TextHi, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                            fontFamily = AppFont, letterSpacing = (-0.4).sp, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!routeState.isCustomTrail) {
                            TravelModeIcon(
                                OpenDashIcons.Car,
                                selected = routeState.travelMode == Router.TravelMode.CAR,
                                onClick = { routeViewModel.selectTravelMode(Router.TravelMode.CAR) },
                            )
                            Spacer(Modifier.width(6.dp))
                            TravelModeIcon(
                                OpenDashIcons.Motor,
                                selected = routeState.travelMode == Router.TravelMode.BIKE,
                                onClick = { routeViewModel.selectTravelMode(Router.TravelMode.BIKE) },
                            )
                        }
                        if (canStart && !routeState.isCustomTrail) {
                            Spacer(Modifier.width(6.dp))
                            RoundIcon(OpenDashIcons.Save, "Save place") { showSave = true }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Headline: duration big in ink; or why there is no road route yet.
                    when {
                        routeState.routing || routeState.isResolving -> Text(
                            if (routeState.isResolving) "Opening the Maps link…" else "Finding a route…",
                            color = TextMid, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
                        )
                        routeState.routeError != null && !routeState.isCustomTrail -> Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(UrgSoon.copy(alpha = 0.12f)).padding(14.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(OpenDashIcons.Warning, null, tint = UrgSoon, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (routeState.routeError == "no_key") "No road route yet" else "Couldn't get a route",
                                    color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                            }
                            Text(
                                (if (routeState.routeError == "no_key") "Directions need a Mapbox key. " else "Check your connection and try again. ") +
                                    (routeState.distanceText?.let { "It's $it from here." } ?: ""),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = AppFont,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                            if (routeState.routeError == "no_key") {
                                LimePill("Add Mapbox key", OpenDashIcons.Plus, onClick = { showKeySheet = true })
                            } else {
                                PillButton("Try again", Modifier.width(140.dp), dark = true) { routeViewModel.retryRoute() }
                            }
                        }
                        else -> Row(verticalAlignment = Alignment.Bottom) {
                            Text(routeState.durationText ?: "", color = MaterialTheme.colorScheme.onSurface,
                                style = StatStyle.copy(fontSize = 32.sp, lineHeight = 36.sp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                listOfNotNull(routeState.distanceText, routeState.etaText?.let { "arrive $it" }).joinToString(" · "),
                                color = TextMid, fontSize = 14.sp, fontFamily = AppFont, modifier = Modifier.padding(bottom = 5.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    val isAwayFromTrailStart = remember(routeState.isCustomTrail, routeState.trailStart, riderLoc) {
                        if (routeState.isCustomTrail && routeState.trailStart != null && riderLoc != null) {
                            val riderGeo = com.example.opendash.dash.nav.GeoPoint(riderLoc!!.latitude, riderLoc!!.longitude)
                            com.example.opendash.dash.nav.GeoPoint.distMeters(riderGeo, routeState.trailStart!!) > 100.0
                        } else false
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val startLabel = when {
                            sent                   -> "Starting…"
                            routeState.isResolving -> "Opening link…"
                            routeState.routing     -> "Finding route…"
                            isAwayFromTrailStart   -> "Ride to the trail start"
                            else                   -> "Start on dash"
                        }
                        if (!sent && canStart && !routeState.routing) {
                            SwipeToStart(if (isAwayFromTrailStart) startLabel else "Slide to dash", OpenDashIcons.CaretDoubleRight, Modifier.weight(1f)) {
                                routeViewModel.startNavigation(); sent = true
                            }
                        } else {
                            PillButton(startLabel, Modifier.weight(1f), dark = true, enabled = false) {}
                        }
                        if (canStart && !routeState.isCustomTrail) {
                            Spacer(Modifier.width(8.dp))
                            RoundIcon(OpenDashIcons.Plus, "Add a stop") {
                                routeViewModel.addBlankStop()
                                searchingForStopIndex = routeState.stops.size
                                routeViewModel.onSearchQueryChange("")
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        val nextVoice = when (voiceMode) {
                            VoiceMode.OFF   -> VoiceMode.CHIME
                            VoiceMode.CHIME -> VoiceMode.FULL
                            VoiceMode.FULL  -> VoiceMode.OFF
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(40.dp).clip(CircleShape)
                                .background(if (voiceMode == VoiceMode.OFF) MaterialTheme.colorScheme.surfaceContainer else Ink)
                                .clickable { voiceManager.setMode(nextVoice) },
                        ) {
                            Icon(
                                if (voiceMode == VoiceMode.OFF) OpenDashIcons.SpeakerOff else OpenDashIcons.Speaker,
                                contentDescription = "Voice: ${voiceMode.name.lowercase()}",
                                tint = if (voiceMode == VoiceMode.OFF) MaterialTheme.colorScheme.onSurface else OnInk,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (routeState.isRecordingRoute) {
                // Top: ink card, pulsing red dot, distance + elapsed time.
                val distanceMeters = remember(routeState.recordedPoints) {
                    var total = 0.0
                    for (i in 1 until routeState.recordedPoints.size) {
                        val p1 = routeState.recordedPoints[i - 1]; val p2 = routeState.recordedPoints[i]
                        val res = FloatArray(1)
                        android.location.Location.distanceBetween(p1.lat, p1.lng, p2.lat, p2.lng, res)
                        total += res[0]
                    }
                    total
                }
                val startMs = remember { System.currentTimeMillis() }
                var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) { while (true) { nowMs = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
                val secs = ((nowMs - startMs) / 1000).toInt()
                val elapsed = if (secs >= 3600) "%d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60) else "%d:%02d".format(secs / 60, secs % 60)
                val pulse by rememberInfiniteTransition(label = "rec").animateFloat(
                    1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "recDot")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth()
                        .shadow(10.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp))
                        .background(InkCard).padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Box(Modifier.size(12.dp).graphicsLayer { alpha = pulse }.clip(CircleShape).background(Color(0xFFE5341F)))
                    Spacer(Modifier.width(10.dp))
                    Text("Recording trail", color = OnInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        fontFamily = AppFont, modifier = Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        Text("%.2f km".format(distanceMeters / 1000.0), color = OnInk, fontSize = 18.sp,
                            fontWeight = FontWeight.Bold, fontFamily = AppFont)
                        Text(elapsed, color = OnInkMuted, fontSize = 12.5.sp, fontFamily = AppFont)
                    }
                }

                // Bottom: ink "Stop & save" pill with a red stop square.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                        .padding(bottom = 24.dp).clip(CircleShape).inkEdge().background(Ink)
                        .clickable {
                            routeViewModel.stopRecordingRoute()
                            if (routeState.recordedPoints.size >= 2) routeViewModel.saveRecordedRoute(routeState.recordingTrailName)
                            else routeViewModel.clear()
                            onNavigateToTrails()
                        }
                        .padding(start = 8.dp, end = 22.dp, top = 8.dp, bottom = 8.dp),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(40.dp).clip(CircleShape).background(Color(0xFFE5341F))) {
                        Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(Color.White))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("Stop & save", color = OnInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                }
            }

            if (routeState.isPreparingRouteRecording) {
                // Back button at the top left
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    MapBackButton(onClick = { routeViewModel.cancelRecordingPrep(); onNavigateToTrails() })
                }

                // Pre-recording configuration bottom card
                var customTrailName by remember {
                    mutableStateOf("Trail_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date()))
                }

                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onGloballyPositioned { sheetHeight = with(density) { it.size.height.toDp() } }
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .background(Bg1)
                        .imePadding()
                        .padding(horizontal = 18.dp)
                        .padding(top = 16.dp, bottom = 24.dp + navBarDp),
                ) {
                    Box(
                        Modifier
                            .width(36.dp).height(4.dp)
                            .clip(CircleShape).background(Line3)
                            .align(Alignment.CenterHorizontally)
                    )
                    Spacer(Modifier.height(18.dp))

                    androidx.compose.material3.OutlinedTextField(
                        value = customTrailName,
                        onValueChange = { customTrailName = it },
                        label = { Text("Trail name") },
                        singleLine = true,
                        placeholder = { Text("e.g. Secret mountain shortcut") },
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextHi,
                            unfocusedTextColor = TextHi,
                            focusedBorderColor = Gold,
                            unfocusedBorderColor = Line3,
                            focusedLabelColor = Gold,
                            unfocusedLabelColor = TextLo
                        ),
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, fontFamily = GeistFamily),
                        modifier = Modifier.fillMaxWidth()
                    )
                    
                    Spacer(Modifier.height(20.dp))
                    
                    OpenDashBtn(
                        label = "Start Recording",
                        onClick = { routeViewModel.startRecordingRoute(customTrailName) },
                        icon = OpenDashIcons.Target,
                        variant = BtnVariant.Primary,
                        size = BtnSize.Md,
                        enabled = customTrailName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showStartAlert) {
        ConfirmSheet(
            title = "Trail start reached",
            body = "You're at the start of your trail. Have a safe ride.",
            confirm = "Let's go",
            cancel = null,
            onConfirm = { showStartAlert = false },
            onDismiss = { showStartAlert = false },
        )
    }

    if (showSave) SaveLocationDialog(
        defaultName = destName,
        onSave = { name, note -> routeViewModel.saveCurrentDestination(name, note); showSave = false },
        onDismiss = { showSave = false },
    )
    editing?.let { loc ->
        EditLocationDialog(
            loc = loc,
            onSave = { name, note -> routeViewModel.renameSaved(loc, name, note); editing = null },
            onDelete = { routeViewModel.deleteSaved(loc); editing = null },
            onDismiss = { editing = null },
        )
    }
}

/** Google-style place list row: round tonal icon, name, address. */
@OptIn(ExperimentalFoundationApi::class)
/** Shown on idle Navigate until a Mapbox or Google key exists. */
@Composable
private fun NeedKeyCard(onAddKey: () -> Unit, onShareFromMaps: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("Add a map key to search and route", color = MaterialTheme.colorScheme.onSurface, fontSize = 18.sp,
                        fontWeight = FontWeight.Bold, fontFamily = AppFont, lineHeight = 22.sp)
                    Text("Mapbox is free and takes about 2 minutes. Without it, routes fall back to a straight line.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = AppFont,
                        modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.width(8.dp))
                RoundIcon(OpenDashIcons.X, "Not now", onClick = onDismiss)
            }
            Spacer(Modifier.height(14.dp))
            LimePill("Add Mapbox key", OpenDashIcons.Plus, Modifier.fillMaxWidth(), fill = true, onClick = onAddKey)
            Spacer(Modifier.height(8.dp))
            PillButton("Share from Google Maps", Modifier.fillMaxWidth(), dark = false, onClick = onShareFromMaps)
        }
    }
}

/** Idle Navigate: one card at the bottom (thumb reach): back + "Where to?" field, then
 *  saved places, or search results while typing. Rises above the keyboard. */
@Composable
private fun IdleExploreCard(
    saved: List<com.example.opendash.data.SavedLocation>,
    query: String,
    onQuery: (String) -> Unit,
    results: List<com.example.opendash.data.Place>,
    searching: Boolean,
    resolving: Boolean,
    hasKey: Boolean,
    onPick: (com.example.opendash.data.Place) -> Unit,
    onAddKey: () -> Unit,
    onBack: () -> Unit,
    onSaved: (com.example.opendash.data.SavedLocation) -> Unit,
    onEditSaved: (com.example.opendash.data.SavedLocation) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
                RoundIcon(OpenDashIcons.ChevronLeft, "Back", onClick = onBack)
                Spacer(Modifier.width(8.dp))
                androidx.compose.foundation.text.BasicTextField(
                    value = query, onValueChange = onQuery, singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, fontFamily = AppFont, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.onSurface),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp)) {
                            Icon(OpenDashIcons.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.weight(1f)) {
                                if (query.isEmpty()) Text(if (resolving) "Opening the Maps link…" else "Where to?", fontSize = 16.sp,
                                    fontFamily = AppFont, color = MaterialTheme.colorScheme.outline)
                                inner()
                            }
                            if (query.isNotEmpty()) Icon(OpenDashIcons.X, "Clear", tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp).clickable { onQuery("") })
                        }
                    },
                )
            }
            when {
                query.isNotBlank() && results.isNotEmpty() -> Column(Modifier.padding(top = 6.dp).heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    results.forEach { pl -> PlaceRow(icon = OpenDashIcons.LocationPin, title = pl.name, sub = pl.address, onClick = { onPick(pl) }) }
                }
                query.isNotBlank() && !searching -> Column(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp)) {
                    Text(if (hasKey) "No places found. Try another name." else "Search needs a Mapbox key.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont)
                    if (!hasKey) { Spacer(Modifier.height(10.dp)); LimePill("Add Mapbox key", OpenDashIcons.Plus, onClick = onAddKey) }
                }
                query.isNotBlank() -> Text("Searching…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                    fontFamily = AppFont, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                else -> Text("Or share a place from Google Maps.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp, fontFamily = AppFont, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
            }
        }
    }
}

@Composable
private fun PlaceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    sub: String,
    onClick: () -> Unit,
    onEdit: (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onEdit != null)
                    Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = onEdit,
                    )
                else
                    Modifier.clickable(onClick = onClick)
            )
            .padding(horizontal = 16.dp, vertical = 11.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHi, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = GeistFamily, maxLines = 1)
            if (sub.isNotBlank()) {
                Text(sub, color = TextLo, fontSize = 12.5.sp, fontFamily = GeistFamily, maxLines = 1, modifier = Modifier.padding(top = 1.dp))
            }
        }
    }
}

/** Suggestion dropdown under the explore search pill. */
@Composable
private fun SuggestionList(
    results: List<com.example.opendash.data.Place>,
    onPick: (com.example.opendash.data.Place) -> Unit,
) {
    if (results.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp,
        modifier = Modifier
            .padding(top = 8.dp)
            .fillMaxWidth(),
    ) {
        Column(
            Modifier
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
        ) {
            results.forEach { place ->
                PlaceRow(
                    icon = OpenDashIcons.LocationPin,
                    title = place.name,
                    sub = place.address,
                    onClick = { onPick(place) },
                )
            }
        }
    }
}

@Composable
private fun searchFieldColors() = androidx.compose.material3.TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    cursorColor = MaterialTheme.colorScheme.primary,
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
)

/** Icon-only travel mode toggle (Car / Bike) for the destination header row. */
@Composable
private fun TravelModeIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(if (selected) Ink else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (selected) OnInk else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Short duration label for map bubbles, e.g. "11 min" / "1 h 5 m". */
private fun routeDurationShort(totalSeconds: Double): String {
    val mins = (totalSeconds / 60).toInt()
    return if (mins >= 60) "${mins / 60} hr ${mins % 60} min" else "$mins min"
}

@Composable
private fun SaveLocationDialog(defaultName: String, onSave: (String, String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    var note by remember { mutableStateOf("") }
    OSheet(onDismiss) {
        OSheetHead("Save destination", "Shows up in Where to? and on Home", onDismiss)
        Spacer(Modifier.height(16.dp))
        FieldLabel("Name")
        InputBox(name, { name = it.take(40) }, "e.g. Home, Office")
        Spacer(Modifier.height(14.dp))
        FieldLabel("Note")
        InputBox(note, { note = it.take(80) }, "Optional")
        Spacer(Modifier.height(20.dp))
        LimePill("Save place", OpenDashIcons.Save, Modifier.fillMaxWidth(), fill = true) {
            if (name.isNotBlank()) onSave(name.trim(), note.trim())
        }
    }
}

@Composable
internal fun EditLocationDialog(
    loc: com.example.opendash.data.SavedLocation,
    onSave: (String, String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    showNote: Boolean = true
) {
    var name by remember { mutableStateOf(loc.name) }
    var note by remember { mutableStateOf(loc.note) }
    OSheet(onDismiss) {
        OSheetHead(if (showNote) "Edit place" else "Edit trail name", null, onDismiss)
        Spacer(Modifier.height(16.dp))
        FieldLabel("Name")
        InputBox(name, { name = it.take(40) }, "Name")
        if (showNote) {
            Spacer(Modifier.height(14.dp))
            FieldLabel("Note")
            InputBox(note, { note = it.take(80) }, "Optional")
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Delete", Modifier.weight(1f), dark = false, textColor = Color(0xFFD64545), onClick = onDelete)
            PillButton("Save", Modifier.weight(1f), dark = true, enabled = name.isNotBlank()) { onSave(name.trim(), note.trim()) }
        }
    }
}

@Composable
private fun SaveTrailDialog(onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim()) }) {
                Text("Save", color = if (name.isNotBlank()) Gold else TextLo)
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextMid)
            }
        },
        title = { Text("Save custom trail", color = TextHi) },
        text = {
            Column {
                Text("Enter a name for this recorded trail route:", color = TextMid, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Trail name") },
                    singleLine = true,
                    placeholder = { Text("e.g. Secret mountain shortcut") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        containerColor = Surf1,
    )
}

private tailrec fun findActivity(c: android.content.Context): androidx.activity.ComponentActivity =
    if (c is androidx.activity.ComponentActivity) c
    else findActivity((c as android.content.ContextWrapper).baseContext)

internal fun maneuverIcon(t: com.example.opendash.dash.nav.ManeuverType?): androidx.compose.ui.graphics.vector.ImageVector = when (t) {
    com.example.opendash.dash.nav.ManeuverType.TURN_LEFT, com.example.opendash.dash.nav.ManeuverType.SHARP_LEFT -> OpenDashIcons.TurnLeft
    com.example.opendash.dash.nav.ManeuverType.TURN_RIGHT, com.example.opendash.dash.nav.ManeuverType.SHARP_RIGHT -> OpenDashIcons.TurnRight
    com.example.opendash.dash.nav.ManeuverType.SLIGHT_LEFT -> OpenDashIcons.SlightLeft
    com.example.opendash.dash.nav.ManeuverType.SLIGHT_RIGHT -> OpenDashIcons.SlightRight
    com.example.opendash.dash.nav.ManeuverType.UTURN -> OpenDashIcons.UTurn
    com.example.opendash.dash.nav.ManeuverType.ARRIVE -> OpenDashIcons.Flag
    com.example.opendash.dash.nav.ManeuverType.ROUNDABOUT -> OpenDashIcons.Sync
    null -> OpenDashIcons.Navi
    else -> OpenDashIcons.ArrowUp
}

/** Back button over the map: solid white circle, shadow, ink chevron. One look everywhere. */
@Composable
private fun MapBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
        modifier = modifier.size(48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(OpenDashIcons.ChevronLeft, "Back", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun NavCtl(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, on: Boolean, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center,
        modifier = Modifier.size(48.dp).clip(CircleShape).background(if (on) Lime else Color.Transparent).clickable(onClick = onClick)) {
        Icon(icon, desc, tint = if (on) Ink else OnInk, modifier = Modifier.size(21.dp))
    }
}
