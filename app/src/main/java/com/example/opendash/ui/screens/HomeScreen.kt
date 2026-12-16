package com.example.opendash.ui.screens

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.opendash.dash.nav.GeoPoint
import com.example.opendash.data.VehicleStore
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.components.*
import com.example.opendash.ui.theme.*
import com.example.opendash.viewmodel.ConnectionState
import com.example.opendash.viewmodel.DashViewModel
import com.example.opendash.viewmodel.GarageViewModel
import com.example.opendash.viewmodel.MaintRow
import com.example.opendash.viewmodel.RidesViewModel
import com.example.opendash.viewmodel.RouteViewModel

/**
 * Home: hero bike card (photo, name, dash status, connect, odometer), a black live bar
 * while navigating or recording, the next due maintenance item as a big number with a
 * progress bar, four quick actions, then saved places and recent rides when they exist.
 *
 * Lime rule: lime is a fill on ink (dark card, live bar) or next to an ink edge, never
 * alone on the light background.
 */
@Composable
fun HomeScreen(
    conn: ConnectionState,
    onNavigate: (String) -> Unit,
    onStopNavigation: () -> Unit = {},
    routeViewModel: RouteViewModel = viewModel(),
    dashViewModel: DashViewModel = viewModel(),
    ridesViewModel: RidesViewModel = viewModel(),
    garageViewModel: GarageViewModel = viewModel(),
) {
    val context = LocalContext.current
    val savedAll by routeViewModel.saved.collectAsState()
    // Exclude custom trail entries (those with a recorded route JSON on disk)
    val saved = remember(savedAll) {
        savedAll.filter { loc -> !java.io.File(context.filesDir, "route_${loc.sid}.json").exists() }
    }
    val rides by ridesViewModel.rides.collectAsState()
    val garage by garageViewModel.ui.collectAsState()
    val routeState by routeViewModel.state.collectAsState()
    val dashUi by dashViewModel.ui.collectAsState()
    var editingLoc by remember { mutableStateOf<com.example.opendash.data.SavedLocation?>(null) }
    var showGroupRide by remember { mutableStateOf(false) }

    val vehicles by VehicleStore.vehicles.collectAsState()
    val activeVehicleId by VehicleStore.activeVehicleId.collectAsState()
    val activeVehicle = remember(vehicles, activeVehicleId) { VehicleStore.activeVehicle() }

    val pulse = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by pulse.animateFloat(
        1f, 0.3f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulseAlpha",
    )

    val chainRow = garage.maint.firstOrNull { it.item.iconKey == "chain" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 190.dp),
    ) {
        val garageOn by com.example.opendash.data.NavSettings.garageEnabled.collectAsState()
        val expensesOn by com.example.opendash.data.NavSettings.expensesEnabled.collectAsState()
        HeroCard(
            title = activeVehicle.title,
            profileIcon = activeVehicle.profileIcon,
            conn = conn,
            odometerKm = if (garageOn) garage.odometerKm else 0,   // 0 hides the odometer capsule
            pulseAlpha = pulseAlpha,
            onConnect = {
                onNavigate("dash")   // Dash view auto-connects; it opens Wi-Fi settings only if Wi-Fi is off
            },
        )

        // ── Live bar: recording (navigation lives in the floating NavMiniBar above the dock) ──
        if (routeState.isRecordingRoute) {
            Spacer(Modifier.height(12.dp))
            val km = remember(routeState.recordedPoints.size) { trackKm(routeState.recordedPoints) }
            LiveBar(
                icon = OpenDashIcons.Record,
                iconTint = UrgDue.copy(alpha = pulseAlpha),
                title = "Recording trail",
                sub = "%.1f km so far".format(km),
                action = "Open",
                onAction = { onNavigate("route") },
                onClick = { onNavigate("route") },
            )
        }

        // ── Due soon: two compact tiles ──
        val dueSoon = garage.maint.sortedBy { it.remainingKm }.take(2)
        if (garageOn && dueSoon.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                dueSoon.forEach { DueTile(it, Modifier.weight(1f)) { onNavigate("garage") } }
                if (dueSoon.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        // ── Quick actions ──
        Spacer(Modifier.height(20.dp))
        SectionTitle("Quick actions")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            val ride by com.example.opendash.data.GroupRide.state.collectAsState()
            QuickAction(OpenDashIcons.GroupRide, if (ride.active) "Riding · ${ride.peers.size + 1}" else "Group ride",
                Modifier.weight(1f), active = ride.active) { showGroupRide = true }
            val recording = routeState.isRecordingRoute
            QuickAction(OpenDashIcons.Record, if (recording) "Recording" else "Record", Modifier.weight(1f),
                active = recording, liveDot = recording) { onNavigate(if (recording) "route" else "record") }
            if (expensesOn) QuickAction(OpenDashIcons.Fuel, "Log fuel", Modifier.weight(1f)) { onNavigate("expenses") }
            if (garageOn) QuickAction(OpenDashIcons.DriveChain, "Lube chain", Modifier.weight(1f)) {
                if (chainRow != null) {
                    garageViewModel.markServiceDone(chainRow.item, garage.odometerKm)
                    Toast.makeText(
                        context,
                        "Chain lube logged at %,d km".format(garage.odometerKm),
                        Toast.LENGTH_SHORT,
                    ).show()
                } else onNavigate("garage")
            }
        }

        // ── Saved places ──
        if (saved.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            SectionTitle("Saved places")
            OpenDashCard(modifier = Modifier.fillMaxWidth(), padding = 6.dp) {
                saved.forEachIndexed { i, loc ->
                    if (i > 0) OpenDashDivider(Modifier.padding(horizontal = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Box(Modifier.weight(1f)) {
                            OpenDashRow(
                                loc.name, icon = OpenDashIcons.LocationPin,
                                sub = loc.note.ifBlank { "%.4f, %.4f".format(loc.lat, loc.lng) },
                                chevron = false,
                                onClick = { routeViewModel.returnHome = true; routeViewModel.selectSaved(loc); onNavigate("route") },
                            )
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { editingLoc = loc }
                                .padding(8.dp),
                        ) {
                            Icon(
                                OpenDashIcons.Edit,
                                contentDescription = "Edit ${loc.name}",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                }
            }
        }

        // ── Recent rides ──
        if (rides.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            SectionTitle("Recent rides", action = "View all", onAction = { onNavigate("rides") })
            OpenDashCard(modifier = Modifier.fillMaxWidth(), padding = 6.dp) {
                rides.take(3).forEachIndexed { i, ride ->
                    if (i > 0) OpenDashDivider(Modifier.padding(horizontal = 4.dp))
                    OpenDashRow(
                        "%.1f km".format(ride.distanceKm),
                        icon = OpenDashIcons.Road,
                        sub = formatRideDate(ride.startMs),
                        right = formatRideDuration(ride.durationSec),
                        onClick = { onNavigate("rides") },
                    )
                }
            }
        }

        run {
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { onNavigate("route") }
                    .padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            ) {
                Icon(OpenDashIcons.Plus, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Save a place", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp,
                    fontWeight = FontWeight.Medium, fontFamily = AppFont,
                )
            } }
        }
    }

    if (showGroupRide) {
        val last = remember { lastKnownLocation(context) }
        GroupRideSheet(
            riderLat = last?.latitude,
            riderLng = last?.longitude,
            onDismiss = { showGroupRide = false },
        )
    }

    editingLoc?.let { loc ->
        EditLocationDialog(
            loc = loc,
            onSave = { name, note -> routeViewModel.renameSaved(loc, name, note); editingLoc = null },
            onDelete = { routeViewModel.deleteSaved(loc); editingLoc = null },
            onDismiss = { editingLoc = null },
        )
    }
}

// ── Hero ────────────────────────────────────────────────────────────────────

/** Also the whole Home of the Android Auto mode (ui/androidauto), stretched to the full screen. */
@Composable
internal fun HeroCard(
    title: String,
    profileIcon: String,
    conn: ConnectionState,
    odometerKm: Int,
    pulseAlpha: Float,
    onConnect: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth().height(300.dp),
    /** Tall card (Android Auto mode's full-screen Home): the bundled photo keeps its shape,
     *  centred, and fades into the card instead of being cropped to the card's height. */
    tall: Boolean = false,
    /** Extra content drawn on the card (Android Auto mode adds its own status). */
    extra: @Composable BoxScope.() -> Unit = {},
) {
    val (brand, model) = remember(title) { getBrandAndModel(title) }
    val customImg = remember(profileIcon) {
        if (profileIcon != "default") {
            runCatching { BitmapFactory.decodeFile(profileIcon)?.asImageBitmap() }.getOrNull()
        } else null
    }
    val defaultDrawable = remember(title) { getBikeDefaultDrawable(title) }
    // Bundled photos are light studio shots: ink text reads on them. A user photo can be
    // anything, so it gets a dark scrim and light text.
    val onPhoto = if (customImg == null) Ink else OnInk
    val onPhotoMuted = if (customImg == null) Ink.copy(alpha = 0.6f) else OnInkMuted

    Box(
        modifier
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xFFDCDCDC)),
    ) {
        if (customImg != null) {
            Image(customImg, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.45f to Color.Transparent,
                        0.7f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.6f),
                    )
                )
            )
        } else {
            val photo = painterResource(defaultDrawable)
            if (tall) {
                // Full photo width, centred; its top and bottom edges fade into the card.
                val ratio = photo.intrinsicSize.let { if (it.height > 0f) it.width / it.height else 1.5f }
                Image(
                    photo, null,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .aspectRatio(ratio)
                        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                Brush.verticalGradient(
                                    0f to Color.Transparent, 0.18f to Color.Black,
                                    0.82f to Color.Black, 1f to Color.Transparent,
                                ),
                                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                            )
                        },
                )
            } else {
                // Photo fills the card; bike sits right-of-centre, cropped low.
                Image(
                    photo, null,
                    contentScale = ContentScale.Crop,
                    alignment = BiasAlignment(0.6f, 0.4f),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Outlined model watermark over the studio backdrop, bleeding off the left edge.
            // Sized so the whole word fits the card width.
            val word = model.ifBlank { title }.substringBefore(' ')
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                val baseStyle = TextStyle(
                    fontFamily = AppFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 100.sp,
                    letterSpacing = (-2).sp,
                )
                val fitted = remember(word, maxWidth) {
                    val w = measurer.measure(word, baseStyle).size.width.toFloat()
                    val avail = with(density) { maxWidth.toPx() }
                    val size = (100f * avail / w.coerceAtLeast(1f)).coerceAtMost(140f)
                    baseStyle.copy(fontSize = size.sp, letterSpacing = (-size * 0.02f).sp)
                }
                Text(
                    word,
                    style = fitted.copy(drawStyle = Stroke(width = 3f), color = Ink.copy(alpha = 0.12f)),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.align(Alignment.Center).offset(y = 8.dp),
                )
            }
        }

        // Top: name + dash status
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxWidth().padding(20.dp),
        ) {
            Column(Modifier.weight(1f)) {
                if (brand.isNotEmpty()) {
                    Text(brand, color = onPhotoMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
                }
                Text(
                    model.ifBlank { title },
                    color = onPhoto,
                    fontSize = 28.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = AppFont,
                    letterSpacing = (-0.5).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            DashStatusPill(conn, pulseAlpha)
        }

        // Bottom: odometer (info, left) + connect (action, right: thumb reach, lime at the edge)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp),
        ) {
            if (odometerKm > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.85f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(OpenDashIcons.Gauge, null, tint = Ink, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "%,d km".format(odometerKm),
                        color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        fontFamily = AppFont, style = TextStyle(fontFeatureSettings = TNUM),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Ink)
                    .clickable(onClick = onConnect)
                    .padding(start = 18.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
            ) {
                Text(
                    when (conn) {
                        ConnectionState.Connected -> "Dash view"
                        ConnectionState.Searching -> "Connecting"
                        ConnectionState.Offline -> "Connect dash"
                    },
                    color = OnInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
                )
                Spacer(Modifier.width(12.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(38.dp).clip(CircleShape).background(Lime),
                ) {
                    Icon(
                        if (conn == ConnectionState.Connected) OpenDashIcons.Dash else OpenDashIcons.CaretDoubleRight,
                        null, tint = Ink, modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        extra()
    }
}

@Composable
internal fun DashStatusPill(conn: ConnectionState, pulseAlpha: Float) {
    val (label, dot) = when (conn) {
        ConnectionState.Connected -> "Streaming" to UrgOk
        ConnectionState.Searching -> "Connecting" to UrgSoon
        ConnectionState.Offline -> "Dash offline" to Color(0xFF8A8A90)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.85f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Box(
            Modifier.size(7.dp).clip(CircleShape)
                .background(dot.copy(alpha = if (conn == ConnectionState.Offline) 1f else pulseAlpha))
        )
        Spacer(Modifier.width(6.dp))
        Text(label, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
    }
}

// ── Live bar ────────────────────────────────────────────────────────────────

@Composable
private fun LiveBar(
    icon: ImageVector,
    title: String,
    sub: String,
    action: String,
    onAction: () -> Unit,
    onClick: () -> Unit,
    iconTint: Color = OnInk,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(InkCard)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(42.dp).clip(CircleShape).background(InkCardHi),
        ) { Icon(icon, null, tint = iconTint, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = OnInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = OnInkMuted, fontSize = 12.5.sp, fontFamily = AppFont,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            action,
            color = Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
            modifier = Modifier
                .clip(CircleShape)
                .background(Lime)
                .clickable(onClick = onAction)
                .padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

// ── Next due ────────────────────────────────────────────────────────────────

/** Compact due tile: icon, friendly name, km left, thin bar coloured by urgency.
 *  Fine = ink/onSurface bar (lime would wash out on the light card). */
@Composable
private fun DueTile(row: MaintRow, modifier: Modifier, onClick: () -> Unit) {
    val overdue = row.remainingKm < 0
    val used = (1f - row.remainingKm.toFloat() / row.item.intervalKm.coerceAtLeast(1)).coerceIn(0f, 1f)
    val barColor = when (row.tone) {
        "alert" -> UrgDue
        "warn" -> UrgSoon
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(dueIcon(row.item.iconKey), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                friendlyDueName(row.item.name),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium, fontFamily = AppFont,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (overdue) "%,d km over".format(-row.remainingKm) else "%,d km".format(row.remainingKm),
            color = if (overdue) UrgDue else MaterialTheme.colorScheme.onSurface,
            fontSize = 20.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
            style = TextStyle(fontFeatureSettings = TNUM),
        )
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(used.coerceAtLeast(0.03f))
                    .clip(CircleShape).background(barColor),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            lastDoneCaption(row),
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp, fontFamily = AppFont,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** "Lubed at 325 km", "Changed at 0 km"... or real copy when nothing was logged. */
private fun lastDoneCaption(row: MaintRow): String {
    val odo = row.item.lastDoneOdoKm
    if (odo <= 0 && row.item.lastDoneDateMs <= 0L) return "Not logged yet"
    // Seeded items count from the factory; "Changed at 0 km" would read like a bug.
    if (odo <= 0) return "Since new"
    val verb = when (row.item.name.trim().lowercase()) {
        "drive chain", "chain sprocket", "rear wheel drive chain" -> "Lubed"
        "engine oil", "oil filter", "engine oil filter", "air filter", "air filter element" -> "Changed"
        else -> "Done"
    }
    return "$verb at %,d km".format(odo)
}

private fun friendlyDueName(name: String): String = when (name.trim().lowercase()) {
    "drive chain", "chain sprocket", "rear wheel drive chain" -> "Chain lube"
    "engine oil" -> "Oil change"
    else -> name
}

private fun dueIcon(key: String): ImageVector = when (key) {
    "chain" -> OpenDashIcons.DriveChain
    "drop" -> OpenDashIcons.Drop
    "gauge" -> OpenDashIcons.Gauge
    "thermo" -> OpenDashIcons.Thermo
    "fuel" -> OpenDashIcons.Fuel
    else -> OpenDashIcons.Wrench
}

// ── Quick actions ───────────────────────────────────────────────────────────

@Composable
private fun QuickAction(
    icon: ImageVector, label: String, modifier: Modifier,
    active: Boolean = false, liveDot: Boolean = false, onClick: () -> Unit,
) {
    // Active (group ride on / recording): lime tile with ink content, like the app's lime pills.
    val pulse by rememberInfiniteTransition(label = "qa").animateFloat(
        1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "qaDot")
    Box(modifier) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (active) Lime else MaterialTheme.colorScheme.surfaceContainer)
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp),
        ) {
            Icon(icon, null, tint = if (active) Ink else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(6.dp))
            Text(
                label, color = if (active) Ink else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, fontFamily = AppFont, maxLines = 1,
            )
        }
        if (liveDot) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(8.dp)
            .graphicsLayer { alpha = pulse }.clip(CircleShape).background(Color(0xFFE5341F)))
    }
}

// ── Helpers ─────────────────────────────────────────────────────────────────

@Composable
private fun SectionTitle(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp, start = 4.dp, end = 2.dp),
    ) {
        Text(
            title, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold, fontFamily = AppFont, modifier = Modifier.weight(1f),
        )
        if (action != null && onAction != null) {
            Text(
                action, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium, fontFamily = AppFont,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

private fun openWifiPanel(context: android.content.Context) {
    runCatching {
        val wifi = context.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
        if (wifi != null && !wifi.isWifiEnabled) {
            @Suppress("DEPRECATION")
            wifi.isWifiEnabled = true
        }
    }
    runCatching {
        val action = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q)
            "android.settings.panel.action.WIFI" else android.provider.Settings.ACTION_WIFI_SETTINGS
        context.startActivity(android.content.Intent(action))
    }.onFailure {
        runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)) }
    }
}

/** Best last-known fix without waiting for GPS; null if no permission or no fix yet. */
@android.annotation.SuppressLint("MissingPermission")
private fun lastKnownLocation(context: android.content.Context): android.location.Location? {
    val granted = androidx.core.content.ContextCompat.checkSelfPermission(
        context, android.Manifest.permission.ACCESS_FINE_LOCATION,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    if (!granted) return null
    val lm = context.getSystemService(android.content.Context.LOCATION_SERVICE) as? android.location.LocationManager
        ?: return null
    return runCatching {
        lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
    }.getOrNull()
}

/** Length of a recorded track in km (haversine over consecutive points). */
private fun trackKm(points: List<GeoPoint>): Double {
    var m = 0.0
    for (i in 1 until points.size) {
        val a = points[i - 1]; val b = points[i]
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = kotlin.math.sin(dLat / 2).let { it * it } +
            kotlin.math.cos(Math.toRadians(a.lat)) * kotlin.math.cos(Math.toRadians(b.lat)) *
            kotlin.math.sin(dLng / 2).let { it * it }
        m += 2 * 6_371_000.0 * kotlin.math.asin(kotlin.math.sqrt(h))
    }
    return m / 1000.0
}

private fun formatRideDate(timeMs: Long): String =
    java.text.SimpleDateFormat("d MMM yyyy, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(timeMs))

private fun formatRideDuration(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
}

/** Brand line + model line for the hero. Titles usually carry only the model
 *  ("Himalayan 450"), so unknown-prefix titles are matched against known model names
 *  to infer the brand; the full title stays on the model line. */
private fun getBrandAndModel(title: String): Pair<String, String> {
    val lower = title.lowercase()
    val brandPrefixes = listOf(
        "royal enfield", "ktm", "suzuki", "hero", "tvs", "bmw",
        "honda", "yezdi", "triumph", "yamaha", "bajaj", "kawasaki",
    )
    brandPrefixes.firstOrNull { lower.startsWith(it) }?.let { prefix ->
        val brand = if (prefix == "royal enfield") "Royal Enfield" else title.take(prefix.length)
        val model = title.substring(prefix.length).trim()
        return brand to model.ifBlank { title }
    }
    // Same model vocabulary as getBikeDefaultDrawable.
    val brandByModel = listOf(
        "himalayan" to "Royal Enfield", "bullet" to "Royal Enfield",
        "classic" to "Royal Enfield", "hunter" to "Royal Enfield",
        "meteor" to "Royal Enfield", "guerrilla" to "Royal Enfield",
        "interceptor" to "Royal Enfield", "continental gt" to "Royal Enfield",
        "shotgun" to "Royal Enfield",
        "duke" to "KTM", "adventure" to "KTM",
        "v-strom" to "Suzuki", "xstorm" to "Suzuki",
        "xpulse" to "Hero",
        "rtx" to "TVS", "apache" to "TVS",
        "g 310" to "BMW", "f 450" to "BMW",
        "cb350" to "Honda", "hness" to "Honda", "h'ness" to "Honda", "hiness" to "Honda",
        "scrambler" to "Triumph", "speed 400" to "Triumph",
        "dominar" to "Bajaj", "pulsar" to "Bajaj",
    )
    val brand = brandByModel.firstOrNull { (model, _) -> lower.contains(model) }?.second
    return (brand ?: "") to title
}
