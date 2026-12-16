package com.example.opendash.ui.screens

import kotlinx.coroutines.launch
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.opendash.BuildConfig
import com.example.opendash.data.CurrencySettings
import com.example.opendash.data.DashWallpaperFit
import com.example.opendash.data.DashWallpaperKind
import com.example.opendash.data.DashWallpaperPaths
import com.example.opendash.data.NavSettings
import com.example.opendash.data.OpenDashCurrency
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.*
import com.example.opendash.viewmodel.ConnectionState
import com.example.opendash.viewmodel.DashViewModel

/*
 * Settings in the shared language: big bold title, sentence-case section titles, white
 * cards with quiet icon rows (grey circle, ink icon), app switches and ink segmented
 * controls. Lime only on ink (switch thumb, selected segment text stays white on ink).
 * Anything with more than one field (API keys, currency) opens a sheet.
 */

private enum class MorePage(val title: String) { ROOT("Settings"), HELP("Help"), TERMS("Terms & Conditions"), PRIVACY("Privacy"), LICENSE("License"), USAGE("Usage"), USAGE_MAPBOX("Usage"), LOGS("Logs") }

@Composable
fun SettingsScreen(
    conn: ConnectionState,
    onConnChange: (ConnectionState) -> Unit,
    dashViewModel: DashViewModel,
    onBack: () -> Unit,
    onOpenOfflineMaps: () -> Unit = {},
    onSubPage: (Boolean) -> Unit = {},
) {
    val dashUi by dashViewModel.ui.collectAsState()
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // "Switch automatically" is hidden for now: make sure a slideshow set earlier is off too.
    LaunchedEffect(Unit) { if (dashViewModel.getWallpaperSlideshowInterval() != 0) dashViewModel.setWallpaperSlideshowInterval(0) }
    fun callPermissionGranted(): Boolean = ContextCompat.checkSelfPermission(
        ctx, android.Manifest.permission.ANSWER_PHONE_CALLS,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var mediaAccessGranted by remember { mutableStateOf(com.example.opendash.media.MediaInfoProvider.isAccessGranted(ctx)) }
    val musicAlwaysOn by com.example.opendash.data.NavSettings.musicAlwaysOn.collectAsState()
    val dashTurnCircle by com.example.opendash.data.NavSettings.dashTurnCircle.collectAsState()
    val roadNameOnDash by com.example.opendash.data.NavSettings.roadNameOnDash.collectAsState()
    val googleMaps by com.example.opendash.data.NavSettings.googleMaps.collectAsState()
    val mapMode by com.example.opendash.data.NavSettings.mapMode.collectAsState()
    var showGoogleInfo by remember { mutableStateOf(false) }
    if (showGoogleInfo) OSheet({ showGoogleInfo = false }) {
        OSheetHead("Google maps", "What this is and its limits", { showGoogleInfo = false })
        Spacer(Modifier.height(12.dp))
        listOf(
            "Map images" to "OpenDash shows Google's map pictures straight from its tile server: free, no key. It isn't Google's official API and goes against its terms, so Google could block it at any time.",
            "Backup" to "If Google blocks the map images, the app switches by itself: to Google's official Map Tiles API when you've added a key (billed to your Google account after its free monthly amount), otherwise to OpenFreeMap. It tries the free images again every 30 min.",
            "No offline areas" to "Google maps can't be downloaded in advance. With no signal the app maps switch to OpenFreeMap; offline areas always use OpenFreeMap.",
            "When off" to "App maps use OpenFreeMap (upright names, offline areas). The dash uses OpenStreetMap tiles.",
        ).forEach { (t, d) ->
            Text(t, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
            Text(d, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont, lineHeight = 18.sp,
                modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
        }
    }
    var callAccessGranted by remember { mutableStateOf(callPermissionGranted()) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                mediaAccessGranted = com.example.opendash.media.MediaInfoProvider.isAccessGranted(ctx)
                callAccessGranted = callPermissionGranted()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val callPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { callAccessGranted = it }
    fun openAppSettings() = runCatching {
        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", ctx.packageName, null)))
    }

    val themeMode by OpenDashThemeController.mode.collectAsState()
    val liveTraffic by NavSettings.liveTraffic.collectAsState()
    val customTrailsEnabled by NavSettings.customTrailsEnabled.collectAsState()
    remember(ctx) { CurrencySettings.init(ctx); NavSettings.init(ctx); true }
    val selectedCurrency by CurrencySettings.currency.collectAsState()


    // Wallpaper editing state (crop of a just-picked image, or of the current one)
    var pendingWallpaperUri by remember { mutableStateOf<Uri?>(null) }
    var pendingWallpaperPreview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var cropX by remember { mutableFloatStateOf(0f) }
    var cropY by remember { mutableFloatStateOf(0f) }
    var fitMode by remember { mutableStateOf(DashWallpaperFit.CROP) }
    val wallpaperMultiPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(DashWallpaperPaths.MAX_SLOTS)
    ) { uris ->
        when (uris.size) {
            0 -> Unit
            1 -> {
                val uri = uris.first()
                pendingWallpaperUri = uri; cropX = 0f; cropY = 0f; fitMode = DashWallpaperFit.CROP
                pendingWallpaperPreview = wallpaperPreviewFromUri(ctx, uri)
            }
            else -> { pendingWallpaperUri = null; pendingWallpaperPreview = null; dashViewModel.addWallpapersFromUris(uris) }
        }
    }
    val wallpaperPreview = remember(dashUi.wallpaperPath, dashUi.wallpaperKind) {
        dashUi.wallpaperPath?.let { path ->
            when (dashUi.wallpaperKind) {
                DashWallpaperKind.VIDEO -> wallpaperPreviewFromVideo(path)
                else -> BitmapFactory.decodeFile(path)?.asImageBitmap()
            }
        }
    }

    var page by remember { mutableStateOf(MorePage.ROOT) }
    var keySheet by remember { mutableStateOf<String?>(null) }
    var showCurrency by remember { mutableStateOf(false) }
    BackHandler(enabled = page != MorePage.ROOT) { page = MorePage.ROOT }
    LaunchedEffect(page) { onSubPage(page != MorePage.ROOT) }
    DisposableEffect(Unit) { onDispose { onSubPage(false) } }
    when (page) {
        MorePage.ROOT -> {}
        MorePage.USAGE -> { UsagePage("Google") { page = MorePage.ROOT }; return }
        MorePage.USAGE_MAPBOX -> { UsagePage("Mapbox") { page = MorePage.ROOT }; return }
        MorePage.LOGS -> { LogsPage { page = MorePage.ROOT }; return }
        else -> { MoreInformationPage(page = page, onBack = { page = MorePage.ROOT }); return }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 190.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text("Settings", color = MaterialTheme.colorScheme.onSurface, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                fontFamily = AppFont, letterSpacing = (-0.6).sp, modifier = Modifier.weight(1f))
            RoundIcon(OpenDashIcons.Help, "Help") { page = MorePage.HELP }
        }

        // ── Streaming mode: switch to the separate Android Auto mode (ui/androidauto) ──
        Section("Streaming mode")
        Card {
            val askOnLaunch by com.example.opendash.aa.AaSettings.askOnLaunch.collectAsState()
            Row1(OpenDashIcons.Dash, "Switch to Android Auto", "Android Auto on the dash, in its own mode",
                onClick = { com.example.opendash.aa.AaSettings.setMode(com.example.opendash.aa.StreamMode.ANDROID_AUTO) }) { Chevron() }
            Divider()
            Row1(OpenDashIcons.Layers, "Ask when the app opens",
                if (askOnLaunch) "Choose OpenDash map or Android Auto each time" else "Off: opens the last mode used",
                onClick = { com.example.opendash.aa.AaSettings.setAskOnLaunch(!askOnLaunch) }) {
                OdSwitch(askOnLaunch) { com.example.opendash.aa.AaSettings.setAskOnLaunch(it) }
            }
        }

        // ── On the dash ──
        Section("On the dash")
        var showSetup by remember { mutableStateOf(false) }
        if (showSetup) BikeSetupSheet(dashViewModel) { showSetup = false }
        Card {
            val setupDone = remember(showSetup) { BikeSetup.doneCount(ctx, dashViewModel) }
            Row1(OpenDashIcons.CheckCircle, "Bike setup",
                if (setupDone == BikeSetup.TOTAL) "All set" else "$setupDone of ${BikeSetup.TOTAL} done. Tap to finish",
                onClick = { showSetup = true }) { Chevron() }
            Divider()
            Row1(OpenDashIcons.Bell, "Now playing and callers", if (mediaAccessGranted) "Shown on the dash" else "Needs notification access",
                onClick = { runCatching { ctx.startActivity(com.example.opendash.media.MediaInfoProvider.accessSettingsIntent()) } }) {
                OdSwitch(mediaAccessGranted) {
                    runCatching { ctx.startActivity(com.example.opendash.media.MediaInfoProvider.accessSettingsIntent()) }
                }
            }
            Divider()
            Row1(OpenDashIcons.Route, "Turn arrows on the dash", if (dashTurnCircle) "In the dash's own circle, like the RE app" else "Off",
                onClick = { com.example.opendash.data.NavSettings.setDashTurnCircle(ctx, !dashTurnCircle) }) {
                OdSwitch(dashTurnCircle) { com.example.opendash.data.NavSettings.setDashTurnCircle(ctx, it) }
            }
            Divider()
            Row1(OpenDashIcons.Road, "Arrival time on the dash",
                if (roadNameOnDash) "Band shows arrival time and time left" else "Band shows music controls while navigating",
                onClick = { com.example.opendash.data.NavSettings.setRoadNameOnDash(ctx, !roadNameOnDash) }) {
                OdSwitch(roadNameOnDash) { com.example.opendash.data.NavSettings.setRoadNameOnDash(ctx, it) }
            }
            Divider()
            Row1(OpenDashIcons.Play, "Always show music", if (musicAlwaysOn) "Stays on the dash while playing" else "Shows for 6 s on track change",
                onClick = { com.example.opendash.data.NavSettings.setMusicAlwaysOn(ctx, !musicAlwaysOn) }) {
                OdSwitch(musicAlwaysOn) { com.example.opendash.data.NavSettings.setMusicAlwaysOn(ctx, it) }
            }
            Divider()
            Row1(OpenDashIcons.Phone, "Joystick call control", "Up answers, down rejects. Phone calls only",
                onClick = { if (callAccessGranted) openAppSettings() else callPermissionLauncher.launch(android.Manifest.permission.ANSWER_PHONE_CALLS) }) {
                OdSwitch(callAccessGranted) {
                    if (callAccessGranted) openAppSettings() else callPermissionLauncher.launch(android.Manifest.permission.ANSWER_PHONE_CALLS)
                }
            }
        }

        // ── Maps: pick Google or OpenFreeMap; each tab holds only what belongs to it ──
        Section("Maps")
        val user by com.example.opendash.data.ApiKeys.user.collectAsState()
        val routingPref by com.example.opendash.data.NavSettings.routing.collectAsState()
        val usage by com.example.opendash.data.ApiUsage.counts.collectAsState()
        val oldDash by com.example.opendash.data.NavSettings.oldDashRenderer.collectAsState()
        val hasGoogleKey = user.googleMaps.isNotBlank() || com.example.opendash.data.ApiKeys.hasBuildDefault(com.example.opendash.data.ApiKeys.KEY_GOOGLE)
        val hasMapboxKey = user.mapbox.isNotBlank() || com.example.opendash.data.ApiKeys.hasBuildDefault(com.example.opendash.data.ApiKeys.KEY_MAPBOX)
        val imagesBlocked by com.example.opendash.data.GoogleTiles.imagesBlocked.collectAsState()
        // Locked option tapped: explain what's missing, offer to add the key.
        var needKey by remember { mutableStateOf<Pair<String, String>?>(null) }   // (key sheet, message)
        needKey?.let { (sheet, msg) ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { needKey = null },
                title = { Text("Key needed", fontFamily = AppFont) },
                text = { Text(msg, fontFamily = AppFont) },
                confirmButton = { androidx.compose.material3.TextButton({ needKey = null; keySheet = sheet }) { Text("Add key", fontFamily = AppFont) } },
                dismissButton = { androidx.compose.material3.TextButton({ needKey = null }) { Text("Not now", fontFamily = AppFont) } },
            )
        }
        var showRendererInfo by remember { mutableStateOf(false) }
        if (showRendererInfo) OSheet({ showRendererInfo = false }) {
            OSheetHead("Dash renderer", "New vs old", { showRendererInfo = false })
            Spacer(Modifier.height(12.dp))
            listOf(
                "New (default)" to "Draws the same OpenFreeMap map as the app, on the phone's graphics chip, straight into the dash video. Sharp text and roads, same night look as the app, smooth rotation.",
                "Old" to "Builds the dash map from small OpenStreetMap pictures stitched on the CPU. Blurrier labels and names don't turn with the map, but it's the renderer that has been tested longest on the bike.",
                "When to use old" to "Only as a fallback: if the new renderer makes the phone hot, stutters or shows a blank map on a ride. Reconnect to the dash after switching.",
                "Google tab" to "With Google picked, the dash always uses Google's map pictures, so this switch only exists on the OpenFreeMap tab.",
            ).forEach { (t, d) ->
                Text(t, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                Text(d, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont, lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
            }
        }
        fun keyState(userValue: String, pref: String): Pair<String, Boolean> = when {
            userValue.isNotBlank() -> "Your key" to true
            com.example.opendash.data.ApiKeys.hasBuildDefault(pref) -> "Built-in key" to true
            else -> "Not set" to false
        }
        Card {
            Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp)) {
                Segmented(listOf("OpenFreeMap", "Google"), if (googleMaps) 1 else 0,
                    track = MaterialTheme.colorScheme.surfaceContainerHigh) { com.example.opendash.data.NavSettings.setGoogleMaps(ctx, it == 1) }
            }
            if (googleMaps) {
                Row1(OpenDashIcons.Layers, "Google maps", when {
                    imagesBlocked && hasGoogleKey -> "Map images blocked right now: using official tiles (your key)"
                    imagesBlocked -> "Map images blocked right now: showing OpenFreeMap"
                    hasGoogleKey -> "Free map images. Official tiles only as a backup"
                    else -> "Free map images, no key needed"
                }) {
                    // What the Google map is drawing from right now (switches by itself).
                    KeyStatus(when { imagesBlocked && hasGoogleKey -> "Official tiles"; imagesBlocked -> "OpenFreeMap"; else -> "Map images" },
                        !imagesBlocked)
                    Spacer(Modifier.width(4.dp))
                    InfoDot { showGoogleInfo = true }
                }
                Divider()
                val gg = keyState(user.googleMaps, com.example.opendash.data.ApiKeys.KEY_GOOGLE)
                Row1(OpenDashIcons.Search, "Google Maps key", "Maps, two-wheeler routing, search",
                    onClick = { keySheet = "google" }) { KeyStatus(gg.first, gg.second); Chevron() }
                Divider()
                // Road traffic is Google's own layer on the free images: no key. The key adds
                // refreshing your route's traffic while riding.
                Row1(OpenDashIcons.Broadcast, "Live traffic",
                    if (hasGoogleKey) "Traffic on the roads, and your route's traffic refreshed every 2 min"
                    else "Traffic colours on the roads. Add a key to also refresh your route's traffic") {
                    OdSwitch(liveTraffic) { NavSettings.setLiveTraffic(ctx, it) }
                }
                // Usage only exists once a Google key is added.
                if (hasGoogleKey) {
                    Divider()
                    val total = listOf(com.example.opendash.data.ApiUsage.GOOGLE_TILES, com.example.opendash.data.ApiUsage.GOOGLE_ROUTES,
                        com.example.opendash.data.ApiUsage.GOOGLE_PLACES).sumOf { usage[it] ?: 0 }
                    Row1(OpenDashIcons.Gauge, "Google usage", if (total == 0) "Nothing used this month" else "%,d requests this month".format(total),
                        onClick = { page = MorePage.USAGE }) { Chevron() }
                }
            } else {
                Row1(OpenDashIcons.Layers, "OpenFreeMap", "Free, no key. Sharp vector map on the app and the dash")
                Divider()
                Row1(OpenDashIcons.Download, "Offline maps", "Ride with no signal", onClick = onOpenOfflineMaps) { Chevron() }
                Divider()
                val mb = keyState(user.mapbox, com.example.opendash.data.ApiKeys.KEY_MAPBOX)
                val mbUsed = usage[com.example.opendash.data.ApiUsage.MAPBOX] ?: 0
                Row1(OpenDashIcons.Layers, "Mapbox key", "Routing with stops, search",
                    onClick = { keySheet = "mapbox" }) { KeyStatus(mb.first, mb.second); Chevron() }
                if (hasMapboxKey) {
                    Divider()
                    Row1(OpenDashIcons.Gauge, "Mapbox usage",
                        "%,d / %,d routes this month".format(mbUsed, com.example.opendash.data.ApiUsage.FREE[com.example.opendash.data.ApiUsage.MAPBOX] ?: 0),
                        onClick = { page = MorePage.USAGE_MAPBOX }) { Chevron() }
                }
                Divider()
                Row1(OpenDashIcons.Dash, "Use old dash renderer",
                    if (oldDash) "Dash shows OpenStreetMap pictures. Reconnect to apply"
                    else "Off: dash draws OpenFreeMap on the GPU (new). Reconnect to apply",
                    onClick = { com.example.opendash.data.NavSettings.setOldDashRenderer(ctx, !oldDash) }) {
                    InfoDot { showRendererInfo = true }
                    Spacer(Modifier.width(6.dp))
                    OdSwitch(oldDash) { com.example.opendash.data.NavSettings.setOldDashRenderer(ctx, it) }
                }
            }
            // Shared by both maps: same card as the tabs, set apart by a full-width labelled rule.
            GroupDivider("Both maps")
            Row1(OpenDashIcons.Layers, "Map look", when (mapMode) { 1 -> "Always day"; 2 -> "Always night"; else -> "Night after sunset, day after sunrise" })
            Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                Segmented(listOf("Auto", "Day", "Night"), mapMode,
                    track = MaterialTheme.colorScheme.surfaceContainerHigh) { com.example.opendash.data.NavSettings.setMapMode(ctx, it) }
            }
            Divider()
            Row1(OpenDashIcons.Route, "Routing", when (routingPref) {
                1 -> "Google first"; 3 -> "Mapbox first"
                else -> "Best available"
            } + ". The other takes over if it fails or runs out")
            Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                val routeOpts = listOf(0, 1, 3)   // Auto, Google, Mapbox
                // A provider without its key can't be picked (shown as Auto until the key is added).
                val shown = routingPref.takeIf { (it != 1 || hasGoogleKey) && (it != 3 || hasMapboxKey) } ?: 0
                Segmented(listOf("Auto", "Google", "Mapbox"), routeOpts.indexOf(shown).coerceAtLeast(0),
                    track = MaterialTheme.colorScheme.surfaceContainerHigh,
                    locked = buildSet { if (!hasGoogleKey) add(1); if (!hasMapboxKey) add(2) },
                    onLocked = { i -> needKey = if (i == 1) "google" to "Google routing (with the real two-wheeler profile) needs your own Google Maps key."
                                                else "mapbox" to "Mapbox routing needs your own Mapbox access token." },
                ) { com.example.opendash.data.NavSettings.setRouting(ctx, routeOpts[it]) }
            }
            Divider()
            val stopFree by com.example.opendash.data.ApiUsage.stopAtFree.collectAsState()
            Row1(OpenDashIcons.Gauge, "Stop at free limit",
                if (stopFree) "A paid service pauses once its free monthly amount is used, until the 1st"
                else "Off: services keep going and bill your account past the free amount",
                onClick = { com.example.opendash.data.ApiUsage.setStopAtFree(!stopFree) }) {
                OdSwitch(stopFree) { com.example.opendash.data.ApiUsage.setStopAtFree(it) }
            }
        }

        // ── Group ride server ──
        Section("Group ride")
        Card {
            val sb = keyState(if (user.supabaseUrl.isNotBlank() && user.supabaseAnon.isNotBlank()) "set" else "",
                com.example.opendash.data.ApiKeys.KEY_SUPABASE_URL)
            Row1(OpenDashIcons.GroupRide, "Group ride server", null, onClick = { keySheet = "supabase" }) { KeyStatus(sb.first, sb.second); Chevron() }
        }

        // ── Dash wallpaper ──
        Section("Dash wallpaper")
        Card(padding = 16.dp) {
            Text(
                when {
                    pendingWallpaperPreview != null -> "Adjust how it sits on the dash"
                    dashUi.wallpaperSaving -> "Saving…"
                    dashUi.wallpaperPath == null -> "Shown on the dash while idle. Joystick left/right switches."
                    else -> "Shown while idle. Joystick left/right switches."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = AppFont,
            )
            dashUi.wallpaperError?.let { Text(it, color = UrgDue, fontSize = 12.5.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 8.dp)) }

            if (pendingWallpaperPreview != null) {
                Spacer(Modifier.height(12.dp))
                DashCropPreview(pendingWallpaperPreview!!, cropX, cropY, fitMode, Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Segmented(listOf("Crop", "Fit height", "Fit width"), DashWallpaperFit.entries.indexOf(fitMode),
                    track = MaterialTheme.colorScheme.surfaceContainerHigh) { fitMode = DashWallpaperFit.entries[it] }
                if (fitMode == DashWallpaperFit.CROP) {
                    Spacer(Modifier.height(10.dp))
                    FieldLabel("Left / right")
                    InkSlider(cropX) { cropX = it }
                    FieldLabel("Up / down")
                    InkSlider(cropY) { cropY = it }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Cancel", Modifier.weight(1f), dark = false) { pendingWallpaperUri = null; pendingWallpaperPreview = null }
                    LimePill("Save", OpenDashIcons.Check, Modifier.weight(1f), fill = true) {
                        val uri = pendingWallpaperUri
                        if (uri != null) dashViewModel.setWallpaperFromUri(uri, cropX, cropY, fitMode)
                        else dashViewModel.updateCurrentWallpaperOptions(cropX, cropY, fitMode)
                        pendingWallpaperUri = null; pendingWallpaperPreview = null
                    }
                }
            } else {
                if (wallpaperPreview != null) {
                    Spacer(Modifier.height(12.dp))
                    DashCropPreview(
                        wallpaperPreview, dashUi.wallpaperCropX, dashUi.wallpaperCropY, dashUi.wallpaperFit,
                        Modifier.fillMaxWidth().pointerInput(dashUi.wallpaperGalleryCount) {
                            var dragX = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dragX = 0f },
                                onHorizontalDrag = { _, amount -> dragX += amount },
                                onDragEnd = {
                                    if (dashUi.wallpaperGalleryCount > 1 && kotlin.math.abs(dragX) > 60f)
                                        dashViewModel.cycleWallpaperFromSettings(if (dragX < 0) 1 else -1)
                                },
                            )
                        },
                    )
                }
                // Gallery: round thumbnails + an add slot; the selected one gets edit / remove
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    dashUi.wallpaperGallery.forEachIndexed { i, (path, kind) ->
                        WallThumb(path, kind, selected = i == dashUi.wallpaperGalleryIndex) {
                            val delta = i - dashUi.wallpaperGalleryIndex
                            if (delta != 0) dashViewModel.cycleWallpaperFromSettings(delta)
                        }
                    }
                    if (dashUi.wallpaperGallery.size < DashWallpaperPaths.MAX_SLOTS) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { wallpaperMultiPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                        ) { Icon(OpenDashIcons.Plus, "Add media", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp)) }
                    }
                }
                if (dashUi.wallpaperPath != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallChip(OpenDashIcons.Edit, "Adjust") {
                            pendingWallpaperUri = null; pendingWallpaperPreview = wallpaperPreview
                            cropX = dashUi.wallpaperCropX; cropY = dashUi.wallpaperCropY; fitMode = dashUi.wallpaperFit
                        }
                        SmallChip(OpenDashIcons.Trash, "Remove") { dashViewModel.clearWallpaper() }
                    }
                }
            }
        }

        // ── Navigation ──
        Section("Navigation")
        Card {
            Row1(OpenDashIcons.Route, "Custom trails", "Record rides and import GPX") {
                OdSwitch(customTrailsEnabled) { NavSettings.setCustomTrailsEnabled(ctx, it) }
            }
            Divider()
            val expensesOn by NavSettings.expensesEnabled.collectAsState()
            Row1(OpenDashIcons.Chart, "Expenses", "Fuel log and costs tab") {
                OdSwitch(expensesOn) { NavSettings.setExpensesEnabled(ctx, it) }
            }
            Divider()
            val garageOn by NavSettings.garageEnabled.collectAsState()
            Row1(OpenDashIcons.Motor, "Garage", "Bikes, odometer and maintenance") {
                OdSwitch(garageOn) { NavSettings.setGarageEnabled(ctx, it) }
            }
        }

        // ── App ──
        Section("App")
        Card {
            Row1(OpenDashIcons.Palette, "Theme", themeMode.label)
            Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                Segmented(ThemeMode.entries.map { it.short }, ThemeMode.entries.indexOf(themeMode),
                    track = MaterialTheme.colorScheme.surfaceContainerHigh) { OpenDashThemeController.setMode(ctx, ThemeMode.entries[it]) }
            }
            Divider()
            Row1(OpenDashIcons.Wallet, "Currency", "${selectedCurrency.displayName} (${selectedCurrency.symbol})",
                onClick = { showCurrency = true }) { Chevron() }
            Divider()
            val upd by com.example.opendash.data.AppUpdate.state.collectAsState()
            Row1(OpenDashIcons.Download, "Check for updates",
                when (val u = upd) {
                    is com.example.opendash.data.AppUpdate.State.Available -> "OpenDash ${u.release.version} is available"
                    is com.example.opendash.data.AppUpdate.State.UpToDate -> "Up to date · ${BuildConfig.VERSION_NAME}"
                    is com.example.opendash.data.AppUpdate.State.Downloading -> "Downloading ${(u.progress * 100).toInt()}%"
                    is com.example.opendash.data.AppUpdate.State.Ready -> "Ready to install"
                    else -> "You have ${BuildConfig.VERSION_NAME}"
                },
                onClick = { com.example.opendash.data.AppUpdate.openSheet() }) { Chevron() }
        }

        // Footer
        Spacer(Modifier.height(24.dp))
        Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FooterLink("Terms") { page = MorePage.TERMS }
            Text("·", color = MaterialTheme.colorScheme.outline, fontSize = 13.sp)
            FooterLink("Privacy") { page = MorePage.PRIVACY }
            Text("·", color = MaterialTheme.colorScheme.outline, fontSize = 13.sp)
            FooterLink("License") { page = MorePage.LICENSE }
            Text("·", color = MaterialTheme.colorScheme.outline, fontSize = 13.sp)
            FooterLink("Logs") { page = MorePage.LOGS }
        }
        val footFw by com.example.opendash.data.DashFirmware.reported.collectAsState()
        val footFwManual by com.example.opendash.data.DashFirmware.manual.collectAsState()
        val footDash = footFw.ifBlank { footFwManual }
        Text("OpenDash ${BuildConfig.VERSION_NAME}" + (if (footDash.isNotBlank()) " · Dash $footDash" else ""), color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp, fontFamily = AppFont, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp))
    }

    keySheet?.let { k -> ApiKeySheet(k) { keySheet = null } }
    if (showCurrency) CurrencySheet(selectedCurrency, onPick = { CurrencySettings.select(ctx, it); showCurrency = false }, onDismiss = { showCurrency = false })
}

// ── Building blocks ─────────────────────────────────────────────────────────

@Composable
private fun Section(title: String) {
    Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
        modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 10.dp))
}

@Composable
private fun Card(padding: androidx.compose.ui.unit.Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(if (padding > 0.dp) padding else 0.dp).padding(vertical = if (padding > 0.dp) 0.dp else 4.dp),
        content = content,
    )
}

@Composable
private fun GroupDivider(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 2.dp)) {
        Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            fontFamily = AppFont, modifier = Modifier.padding(horizontal = 10.dp))
        Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
    }
}

@Composable
private fun Divider() {
    Box(Modifier.padding(start = 66.dp, end = 16.dp).fillMaxWidth().height(1.dp)
        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)))
}

/** Quiet row: grey icon circle, title, one short line, trailing control. */
@Composable
private fun Row1(
    icon: ImageVector, title: String, sub: String?,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(38.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
            if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
    }
}

@Composable
private fun Chevron() = Icon(OpenDashIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))

@Composable
private fun KeyStatus(label: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 6.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(if (ok) UrgOk else MaterialTheme.colorScheme.outline))
        Spacer(Modifier.width(5.dp))
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont)
    }
}

@Composable
private fun SmallChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
    }
}

@Composable
private fun FooterLink(label: String, onClick: () -> Unit) {
    Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont,
        modifier = Modifier.clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp))
}

@Composable
private fun InkSlider(value: Float, onChange: (Float) -> Unit) {
    Slider(
        value = value, onValueChange = onChange, valueRange = -1f..1f,
        colors = SliderDefaults.colors(
            thumbColor = Ink, activeTrackColor = Ink,
            inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ),
    )
}

@Composable
private fun WallThumb(path: String, kind: DashWallpaperKind, selected: Boolean, onClick: () -> Unit) {
    val img = remember(path) {
        if (kind == DashWallpaperKind.VIDEO) wallpaperPreviewFromVideo(path)
        else runCatching {
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
        }.getOrNull()
    }
    Box(
        Modifier.size(52.dp).clip(CircleShape)
            .then(if (selected) Modifier.border(2.5.dp, Ink, CircleShape) else Modifier)
            .padding(if (selected) 4.dp else 0.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick),
    ) {
        if (img != null) Image(img, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

// ── Sheets ──────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = null,
        sheetGesturesEnabled = false,
    ) {
        CompositionLocalProvider(LocalOverscrollFactory provides null) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp).padding(top = 18.dp, bottom = 16.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun SheetHead(title: String, sub: String?, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont)
            if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont)
        }
        RoundIcon(OpenDashIcons.X, "Close", onClick = onClose)
    }
}

@Composable
private fun CurrencySheet(selected: OpenDashCurrency, onPick: (OpenDashCurrency) -> Unit, onDismiss: () -> Unit) {
    SSheet(onDismiss) {
        SheetHead("Currency", "Used for expenses and fuel", onDismiss)
        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp)) {
            OpenDashCurrency.entries.forEach { c ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onPick(c) }.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(c.symbol, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                        fontFamily = AppFont, modifier = Modifier.width(40.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.displayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontFamily = AppFont)
                        Text(c.code, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = AppFont)
                    }
                    if (c == selected) Icon(OpenDashIcons.Check, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** One sheet per provider: what it's for, numbered steps, console link, field(s), Save. */
@Composable
internal fun ApiKeySheet(kind: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val user by com.example.opendash.data.ApiKeys.user.collectAsState()
    var google by remember { mutableStateOf(user.googleMaps) }
    var mapbox by remember { mutableStateOf(user.mapbox) }
    var supaUrl by remember { mutableStateOf(user.supabaseUrl) }
    var supaKey by remember { mutableStateOf(user.supabaseAnon) }
    var checkMsg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    data class Info(val title: String, val tag: String, val why: String, val steps: List<String>, val url: String)
    val info = when (kind) {
        "google" -> Info("Google Maps", "Optional",
            "Official Google maps, true two-wheeler routing and better place search. Billed to your own Google account after its free monthly amount.",
            listOf("Create a project at console.cloud.google.com", "Enable Map Tiles API, Routes API and Places API (New)",
                "Credentials, then Create credentials, then API key", "Paste the key below"),
            "https://console.cloud.google.com/apis/credentials")
        "supabase" -> Info("Group ride server", "Optional",
            "Shares live location with friends on a group ride. Everyone in the group can use the same two values.",
            listOf("Create a free project at supabase.com", "Project Settings, then API",
                "Copy the Project URL and the anon public key", "Paste both below"),
            "https://supabase.com/dashboard")
        else -> Info("Mapbox", "Recommended",
            "Turns on routing and place search. Without this (or a Google key) routes fall back to a straight line.",
            listOf("Create a free account at account.mapbox.com", "Open Tokens and copy the Default public token (starts with pk.)",
                "Paste it below"),
            "https://account.mapbox.com/access-tokens/")
    }

    SSheet(onDismiss) {
        SheetHead(info.title, null, onDismiss)
        Spacer(Modifier.height(10.dp))
        Text(info.tag, color = if (info.tag == "Recommended") Ink else MaterialTheme.colorScheme.onSurface, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
            modifier = Modifier.clip(CircleShape).background(if (info.tag == "Recommended") Lime else MaterialTheme.colorScheme.surfaceContainerHigh)
                .then(if (info.tag == "Recommended") Modifier.border(1.dp, Ink, CircleShape) else Modifier)
                .padding(horizontal = 10.dp, vertical = 5.dp))
        Text(info.why, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, lineHeight = 20.sp, fontFamily = AppFont,
            modifier = Modifier.padding(top = 10.dp))

        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 6.dp)) {
            info.steps.forEachIndexed { i, step ->
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(24.dp).clip(CircleShape).background(Ink)) {
                        Text("${i + 1}", color = OnInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(step, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp, lineHeight = 19.sp, fontFamily = AppFont,
                        modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        SmallChipRow(OpenDashIcons.Share, "Open console") {
            runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(info.url))) }
        }

        Spacer(Modifier.height(14.dp))
        when (kind) {
            "google" -> { FieldLabel("API key"); InputBox(google, { google = it.trim(); checkMsg = null }, "AIza…") }
            "supabase" -> {
                FieldLabel("Project URL"); InputBox(supaUrl, { supaUrl = it.trim() }, "https://…supabase.co")
                Spacer(Modifier.height(12.dp))
                FieldLabel("Anon public key"); InputBox(supaKey, { supaKey = it.trim() }, "eyJ…")
            }
            else -> { FieldLabel("Access token"); InputBox(mapbox, { mapbox = it.trim() }, "pk.…") }
        }

        if (kind == "google") {
            val k = google
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
                SmallChip(OpenDashIcons.Check, if (checking) "Checking…" else "Check key") {
                    if (k.isBlank() || checking) return@SmallChip
                    checking = true
                    scope.launch {
                        val err = com.example.opendash.data.GoogleTiles.check(k)
                        checkMsg = (err ?: "Key works") to (err == null); checking = false
                    }
                }
                checkMsg?.let { (m, ok) ->
                    Spacer(Modifier.width(10.dp))
                    Text(m, color = if (ok) Color(0xFF2E7D32) else Color(0xFFD64545), fontSize = 13.sp, fontFamily = AppFont)
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        LimePill("Save", OpenDashIcons.Check, Modifier.fillMaxWidth(), fill = true) {
            com.example.opendash.data.ApiKeys.save(com.example.opendash.data.ApiKeys.Values(google, mapbox, supaUrl, supaKey))
            android.widget.Toast.makeText(ctx, "${info.title} saved", android.widget.Toast.LENGTH_SHORT).show()
            onDismiss()
        }
    }
}

@Composable
private fun SmallChipRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(Modifier.padding(top = 10.dp)) { SmallChip(icon, label, onClick) }
}

// ── Help / Terms / License ──────────────────────────────────────────────────

@Composable
private fun MoreInformationPage(page: MorePage, onBack: () -> Unit) {
    // Help is steps; Terms / License stay short paragraphs.
    val help = listOf(
        Triple(OpenDashIcons.Wifi, "Connect to the Tripper Dash", listOf(
            "Turn the bike on and open Home → Connect dash",
            "Pick the RE_ Wi-Fi network and confirm its name",
            "Mobile data keeps working: the dash Wi-Fi is used only for the dash",
            "If the link drops, OpenDash reconnects on its own")),
        Triple(OpenDashIcons.Navi, "Navigate", listOf(
            "Share a place from Google Maps, or search in Navigate",
            "Pick Car or Bike, check the route and alternatives, then Send to dash",
            "Lock the phone. The dash keeps showing the map with the screen off",
            "Routes are saved when planned, so riding works without internet")),
        Triple(OpenDashIcons.Layers, "Maps", listOf(
            "OpenFreeMap is the default. Download areas in Offline maps for no-signal rides",
            "Google maps show free map images; with your key, official tiles take over only if the images are blocked",
            "No internet: the dash falls back to OpenFreeMap and offline areas",
            "Usage pages show your key use. Stop at free limit pauses a key before it costs money")),
        Triple(OpenDashIcons.Gauge, "Joystick on the map", listOf(
            "Up / down: zoom in / out",
            "Press: recenter on your position",
            "Left or right: switch to music mode (a badge shows on the dash)")),
        Triple(OpenDashIcons.Play, "Joystick in music mode", listOf(
            "Up / down: volume",
            "Press: play / pause",
            "Left / right: previous / next track",
            "Goes back to map mode by itself after a few seconds idle")),
        Triple(OpenDashIcons.Phone, "Calls", listOf(
            "Incoming calls show the caller on the dash ring",
            "Joystick up: answer. Down: reject, or end an active call",
            "Other joystick moves are paused during a call",
            "Needs Joystick call control on, plus phone permission")),
        Triple(OpenDashIcons.Dash, "When idle", listOf(
            "No route: the dash shows your wallpaper",
            "Joystick left / right switches wallpaper")),
        Triple(OpenDashIcons.Bell, "Media and callers", listOf(
            "Allow notification access for now playing and caller names",
            "Turn on Always show music to keep it on the dash while playing")),
    )
    val paras = when (page) {
        MorePage.TERMS -> listOf(
            "Independent project" to "OpenDash is independent and community built. The Tripper protocol is unofficial and reverse engineered.",
            "Ride responsibly" to "Set things up before you ride. Don't use the phone while moving, and follow local laws and road conditions.",
            "No warranty" to "Provided without warranty. Compatibility varies by phone, dash firmware and connected apps.",
        )
        MorePage.PRIVACY -> listOf(
            "Stored on this phone" to "Bikes, maintenance, expenses, fuel, rides, trails and saved places live in a local database on the phone.",
            "Sync, only if you sign in" to "When Firebase sync is set up and you sign in, a copy of that data goes to your own Firebase account so another phone can restore it. Without sign in nothing is uploaded.",
            "Maps and search" to "Place searches and the start and end of a route are sent to Google Maps or Mapbox, whichever key you set, to get results and directions. Map tiles come from OpenFreeMap.",
            "Group ride, only while on" to "When you start or join a group ride, your live location is shared with that group through the group ride server you configured. It stops when you leave the ride.",
            "Notifications and calls" to "Now playing and caller names are read on the phone only to show them on the dash. They are not saved or sent anywhere.",
            "No tracking" to "No ads, no analytics, no crash reporting. OpenDash has no server of its own.",
        )
        MorePage.LICENSE -> listOf(
            "OpenDash" to "Distributed under the license included with the source repository.",
            "Open source parts" to "Kotlin, Jetpack Compose, MapLibre, OpenFreeMap, AndroidX, Phosphor Icons, Instrument Sans and other libraries under their own licenses.",
            "Source" to "github.com/subtlesayak/open-dash",
        )
        else -> emptyList()
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState())
            .statusBarsPadding().padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 190.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(OpenDashIcons.ChevronLeft, "Back", onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Text(page.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                fontFamily = AppFont, letterSpacing = (-0.5).sp)
        }
        Spacer(Modifier.height(16.dp))
        if (page == MorePage.HELP) {
            help.forEach { (icon, title, steps) ->
                Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                    }
                    Spacer(Modifier.height(8.dp))
                    steps.forEachIndexed { i, s ->
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 6.dp)) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(22.dp).clip(CircleShape).background(Ink)) {
                                Text("${i + 1}", color = OnInk, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(s, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, lineHeight = 19.sp, fontFamily = AppFont,
                                modifier = Modifier.padding(top = 1.dp))
                        }
                    }
                }
            }
        } else {
            paras.forEach { (title, body) ->
                Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp)) {
                    Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                    Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 19.sp, fontFamily = AppFont,
                        modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

private fun wallpaperPreviewFromUri(
    context: android.content.Context,
    uri: Uri,
): androidx.compose.ui.graphics.ImageBitmap? {
    val mime = context.contentResolver.getType(uri).orEmpty()
    return if (mime.startsWith("video/")) {
        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?.asImageBitmap()
            } finally {
                retriever.release()
            }
        }.getOrNull()
    } else {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }.asImageBitmap()
            }.getOrNull()
        } else {
            context.contentResolver.openInputStream(uri).use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }
    }
}

private fun wallpaperPreviewFromVideo(path: String): androidx.compose.ui.graphics.ImageBitmap? =
    runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST)
                ?.asImageBitmap()
        } finally {
            retriever.release()
        }
    }.getOrNull()

@Composable
private fun DashCropPreview(
    image: androidx.compose.ui.graphics.ImageBitmap,
    horizontalBias: Float,
    verticalBias: Float,
    fit: DashWallpaperFit,
    modifier: Modifier = Modifier,
    showGuide: Boolean = true,
) {
    val guideColor = Ink
    Canvas(
        modifier = modifier
            .aspectRatio(526f / 300f)
            .clip(RoundedCornerShape(20.dp))
            .background(InkCard),
    ) {
        if (fit == DashWallpaperFit.CROP) {
            val srcRatio = image.width.toFloat() / image.height.toFloat()
            val dstRatio = size.width / size.height
            val (srcOffset, srcSize) = if (srcRatio > dstRatio) {
                val cropW = (image.height * dstRatio).toInt().coerceAtLeast(1)
                val extra = (image.width - cropW).coerceAtLeast(0)
                val left = ((extra / 2f) + (extra / 2f) * horizontalBias.coerceIn(-1f, 1f)).toInt()
                IntOffset(left, 0) to IntSize(cropW, image.height)
            } else {
                val cropH = (image.width / dstRatio).toInt().coerceAtLeast(1)
                val extra = (image.height - cropH).coerceAtLeast(0)
                val top = ((extra / 2f) + (extra / 2f) * verticalBias.coerceIn(-1f, 1f)).toInt()
                IntOffset(0, top) to IntSize(image.width, cropH)
            }
            drawImage(
                image = image,
                srcOffset = srcOffset,
                srcSize = srcSize,
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            )
        } else {
            val scale = if (fit == DashWallpaperFit.FIT_HEIGHT) {
                size.height / image.height.toFloat()
            } else {
                size.width / image.width.toFloat()
            }
            val drawW = (image.width * scale).toInt().coerceAtLeast(1)
            val drawH = (image.height * scale).toInt().coerceAtLeast(1)
            val left = ((size.width.toInt() - drawW) / 2)
            val top = ((size.height.toInt() - drawH) / 2)
            drawImage(
                image = image,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(image.width, image.height),
                dstOffset = IntOffset(left, top),
                dstSize = IntSize(drawW, drawH),
            )
        }
        // Show it the way the dash does: only the visible dome keeps the image, the rest is
        // the dash's dark bezel. Same geometry as the old guide line, so crop maths is unchanged.
        if (showGuide) drawDashMask()
    }
}

private fun DashWallpaperFit.label(): String = when (this) {
    DashWallpaperFit.CROP -> "Crop"
    DashWallpaperFit.FIT_HEIGHT -> "Fit height"
    DashWallpaperFit.FIT_WIDTH -> "Fit width"
}

private fun String.toWallpaperFit(): DashWallpaperFit = when (this) {
    "Fit height" -> DashWallpaperFit.FIT_HEIGHT
    "Fit width" -> DashWallpaperFit.FIT_WIDTH
    else -> DashWallpaperFit.CROP
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDashMask() {
    val l = size.width * 0.02f
    val r = size.width * 0.98f
    val oval = androidx.compose.ui.geometry.Rect(l, 0f, r, size.height * 1.78f)
    val dome = androidx.compose.ui.graphics.Path().apply {
        arcTo(oval, 180f, 180f, forceMoveTo = true)
        lineTo(r, size.height); lineTo(l, size.height); close()
    }
    val outside = androidx.compose.ui.graphics.Path().apply {
        fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
        addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
        addPath(dome)
    }
    drawPath(outside, InkCard)
    drawPath(dome, OnInk.copy(alpha = 0.25f), style = Stroke(width = 1.dp.toPx()))
}

@Suppress("unused")
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDashVisibilityGuide(
    accent: androidx.compose.ui.graphics.Color,
) {
    val visibleRect = androidx.compose.ui.geometry.Rect(
        left = size.width * 0.02f,
        top = 0f,
        right = size.width * 0.98f,
        bottom = size.height * 1.78f,
    )
    drawArc(
        color = accent.copy(alpha = 0.95f),
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(visibleRect.left, visibleRect.top),
        size = Size(visibleRect.width, visibleRect.height),
        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawLine(
        color = accent.copy(alpha = 0.7f),
        start = Offset(size.width * 0.02f, size.height - 1f),
        end = Offset(size.width * 0.98f, size.height - 1f),
        strokeWidth = 2.dp.toPx(),
    )
}

