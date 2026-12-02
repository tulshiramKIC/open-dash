package com.example.opendash.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.opendash.data.MaintenanceItem
import com.example.opendash.data.VehicleProfile
import com.example.opendash.data.VehicleStore
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.*
import com.example.opendash.viewmodel.GarageUi
import com.example.opendash.viewmodel.GarageViewModel
import com.example.opendash.viewmodel.MaintRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Garage, same language as Expenses: big title + bike chip, an ink odometer card with a
 * stats row, document tiles coloured by expiry, one white maintenance list sorted by what
 * is due first, and a floating "Log service" lime pill. Every edit is a bottom sheet.
 */

private val dfShort = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
private val dfDoc = SimpleDateFormat("dd-MMM-yyyy", Locale.ENGLISH).apply { isLenient = false }

// ── Parts: icons, urgency, copy ─────────────────────────────────────────────

/** Icon by what the part is, not the stored key (old seeds gave oil filter a fuel pump). */
private fun partIcon(item: MaintenanceItem): ImageVector {
    val n = item.name.lowercase()
    return when {
        "chain" in n -> OpenDashIcons.DriveChain
        "tyre" in n || "tire" in n -> OpenDashIcons.Tire
        "brake" in n -> OpenDashIcons.Disc
        "air filter" in n -> OpenDashIcons.Wind
        "oil filter" in n -> OpenDashIcons.Funnel
        "oil" in n -> OpenDashIcons.Drop
        "coolant" in n -> OpenDashIcons.Thermo
        else -> when (item.iconKey) {
            "chain" -> OpenDashIcons.DriveChain
            "drop" -> OpenDashIcons.Drop
            "thermo" -> OpenDashIcons.Thermo
            "gauge" -> OpenDashIcons.Gauge
            else -> OpenDashIcons.Wrench
        }
    }
}

@Composable
private fun urgency(tone: String): Color = when (tone) {
    "alert" -> UrgDue
    "warn" -> UrgSoon
    else -> MaterialTheme.colorScheme.onSurface
}

private fun statusWord(tone: String) = when (tone) { "alert" -> "Overdue"; "warn" -> "Due soon"; else -> "Good" }

/** "9,675 km left" / "40 km overdue". Km only; the time limit still drives the colour. */
private fun leftText(row: MaintRow): String =
    if (row.remainingKm < 0) "%,d km overdue".format(-row.remainingKm) else "%,d km left".format(row.remainingKm)

private fun usedFraction(row: MaintRow): Float =
    if (row.item.intervalKm <= 0) 0f
    else ((row.item.intervalKm - row.remainingKm).toFloat() / row.item.intervalKm).coerceIn(0f, 1f)

// ── Documents ───────────────────────────────────────────────────────────────

private data class DocState(val value: String, val sub: String, val tone: String)

/** Stored as "dd-MMM-yyyy" or free text ("Not set"). */
private fun docState(raw: String, service: Boolean = false): DocState {
    val t = raw.trim()
    if (t.isBlank() || t.equals("Not set", true)) return DocState("Add date", "Not set yet", "none")
    if (t.equals("expired", true) || t.equals("na", true)) return DocState("Expired", "Renew it", "alert")
    val date = runCatching { dfDoc.parse(t) }.getOrNull() ?: return DocState(t, "", "none")
    val days = kotlin.math.ceil((date.time - System.currentTimeMillis()) / 86_400_000.0).toLong()
    return when {
        days < 0 -> DocState(if (service) "Overdue" else "Expired", "since ${dfShort.format(date)}", "alert")
        days <= 30 -> DocState(if (service) "In $days days" else "$days days left", "${if (service) "on" else "till"} ${dfShort.format(date)}", "warn")
        else -> DocState(if (service) "In ${days / 30} mo" else "Valid", "${if (service) "on" else "till"} ${dfShort.format(date)}", "ok")
    }
}

/** Service tile: km left in the "Valid" spot, the interval underneath. */
private fun serviceState(raw: String, odo: Int): DocState {
    val p = parseServicePlan(raw) ?: return DocState("Add interval", "Not set yet", "none")
    val left = p.remaining(odo)
    val tone = when { left < 0 -> "alert"; left < p.intervalKm * 0.25 -> "warn"; else -> "ok" }
    val value = if (left < 0) "%,d km over".format(-left) else "%,d km".format(left)
    return DocState(value, "Every %,d km".format(p.intervalKm), tone)
}

// ── Screen ──────────────────────────────────────────────────────────────────

@Composable
fun GarageScreen(
    tab: String,
    onTabChange: (String) -> Unit,
    vm: GarageViewModel = viewModel(),
) {
    val ui by vm.ui.collectAsState()
    val context = LocalContext.current
    val vehicles by VehicleStore.vehicles.collectAsState()
    val activeId by VehicleStore.activeVehicleId.collectAsState()
    val vehicle = remember(vehicles, activeId) { VehicleStore.activeVehicle() }

    var showAdd by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var showOdo by remember { mutableStateOf(false) }
    var showVehicles by remember { mutableStateOf(false) }
    var editVehicle by remember { mutableStateOf<VehicleProfile?>(null) }
    var addVehicle by remember { mutableStateOf(false) }
    var doc by remember { mutableStateOf<DocKind?>(null) }

    // Engine oil is the periodic-service item: logging it moves "Next service" forward
    // by its official interval (12 months on the Himalayan 450).
    // Engine oil is the periodic-service item: logging it restarts the service countdown
    // from the current odometer (keeps the interval the user set).
    fun afterLogged(item: MaintenanceItem, @Suppress("UNUSED_PARAMETER") months: Int?) {
        if (item.name.trim().equals("engine oil", ignoreCase = true)) {
            val v = VehicleStore.activeVehicle()
            parseServicePlan(v.service)?.let { VehicleStore.update(context, v.copy(service = it.copy(lastKm = ui.odometerKm).encode())) }
        }
    }
    var showService by remember { mutableStateOf(false) }
    var part by remember { mutableStateOf<MaintRow?>(null) }

    val parts = remember(ui.maint) { ui.maint.sortedBy { it.remainingKm } }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 190.dp),
        ) {
            // Header: title + active bike (opens the vehicle sheet)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                Text("Garage", color = MaterialTheme.colorScheme.onSurface, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    fontFamily = AppFont, letterSpacing = (-0.6).sp, modifier = Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { showVehicles = true }.padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                ) {
                    BikeAvatar(vehicle, 28.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(shortTitle(vehicle.title), color = MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium, fontFamily = AppFont, maxLines = 1)
                    Spacer(Modifier.width(4.dp))
                    Icon(OpenDashIcons.ChevronDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                }
            }

            // Ink odometer card
            Spacer(Modifier.height(16.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(InkCard).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Odometer", color = OnInkMuted, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                        fontFamily = AppFont, modifier = Modifier.weight(1f))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(36.dp).clip(CircleShape).background(InkCardHi).clickable { showOdo = true },
                    ) { Icon(OpenDashIcons.Edit, "Update odometer", tint = OnInk, modifier = Modifier.size(16.dp)) }
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("%,d".format(ui.odometerKm), color = OnInk, style = StatStyle.copy(fontSize = 44.sp, lineHeight = 48.sp))
                    Spacer(Modifier.width(6.dp))
                    Text("km", color = OnInkMuted, fontSize = 18.sp, fontFamily = AppFont, modifier = Modifier.padding(bottom = 6.dp))
                }
                Spacer(Modifier.height(16.dp))
                val next = parts.firstOrNull()
                val dueCount = parts.count { it.tone != "ok" }
                Row(Modifier.fillMaxWidth()) {
                    InkStat(ui.avgKmplLast5?.let { "%.1f".format(it) } ?: "Not yet", if (ui.avgKmplLast5 != null) "km/l, last 5 fills" else "mileage", Modifier.weight(1f))
                    InkStat(next?.let { if (it.remainingKm < 0) "Overdue" else "%,d km".format(it.remainingKm) } ?: "Nothing",
                        next?.let { "to ${friendlyPart(it.item.name).lowercase()}" } ?: "due", Modifier.weight(1f))
                    InkStat(if (dueCount == 0) "All good" else "$dueCount due", "parts", Modifier.weight(0.8f))
                }
            }

            // Documents
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                DocTile("PUC", OpenDashIcons.FileText, docState(vehicle.puc), Modifier.weight(1f)) { doc = DocKind.PUC }
                DocTile("Insurance", OpenDashIcons.ShieldCheck, docState(vehicle.insurance), Modifier.weight(1f)) { doc = DocKind.INSURANCE }
                DocTile("Service", OpenDashIcons.Wrench, serviceState(vehicle.service, ui.odometerKm), Modifier.weight(1f)) { showService = true }
            }

            // Maintenance
            Spacer(Modifier.height(22.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, bottom = 10.dp)) {
                Text("Maintenance", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    fontFamily = AppFont, modifier = Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clip(CircleShape).clickable { showAdd = true }.padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(OpenDashIcons.Plus, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add part", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium, fontFamily = AppFont)
                }
            }
            if (parts.isEmpty()) {
                Text("No parts tracked yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.5.sp,
                    fontFamily = AppFont, modifier = Modifier.padding(horizontal = 4.dp))
            } else {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp)) {
                    parts.forEach { row -> PartRow(row) { part = row } }
                }
            }
        }

        LimePill("Log service", OpenDashIcons.Check,
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 16.dp, bottom = 92.dp)) { showLog = true }
    }

    // ── Sheets ──
    part?.let { row ->
        PartSheet(
            row = row, odo = ui.odometerKm,
            onLog = { interval ->
                vm.logService(row.item, ui.odometerKm, interval)
                afterLogged(row.item, row.officialSchedule?.intervalMonths)
                part = null
            },
            onDelete = { vm.deleteService(row.item); part = null },
            onDismiss = { part = null },
        )
    }
    if (showLog) LogServiceSheet(parts, ui.odometerKm, onMark = { item ->
        vm.markServiceDone(item, ui.odometerKm)
        afterLogged(item, parts.firstOrNull { it.item.sid == item.sid }?.officialSchedule?.intervalMonths)
    }, onDismiss = { showLog = false })
    if (showOdo) OdometerSheet(ui.odometerKm, onSet = { vm.setOdometer(it); showOdo = false }, onDismiss = { showOdo = false })
    if (showAdd) AddPartSheet(onAdd = { n, ic, iv -> vm.addService(n, ic, iv); showAdd = false }, onDismiss = { showAdd = false })
    if (showVehicles) VehiclesSheet(
        vehicles = vehicles, activeId = activeId,
        onSelect = { VehicleStore.select(context, it.id); showVehicles = false },
        onEdit = { editVehicle = it },
        onAdd = { addVehicle = true },
        onDismiss = { showVehicles = false },
    )
    editVehicle?.let { v ->
        BikeSheet(
            vehicle = v, canDelete = vehicles.size > 1,
            onSave = { VehicleStore.update(context, it); editVehicle = null },
            onDelete = { VehicleStore.delete(context, v.id); editVehicle = null },
            onDismiss = { editVehicle = null },
        )
    }
    if (addVehicle) BikeSheet(
        vehicle = null, canDelete = false,
        onSave = { VehicleStore.add(context, it); addVehicle = false },
        onDelete = {},
        onDismiss = { addVehicle = false },
    )
    if (showService) ServiceSheet(vehicle.service, ui.odometerKm,
        onSave = { value -> VehicleStore.update(context, VehicleStore.activeVehicle().copy(service = value)); showService = false },
        onDismiss = { showService = false })
    doc?.let { k ->
        DocSheet(k, k.read(vehicle),
            onSave = { value -> VehicleStore.update(context, k.write(VehicleStore.activeVehicle(), value)); doc = null },
            onDismiss = { doc = null })
    }
}

private fun shortTitle(t: String) = t.removePrefix("Royal Enfield ").ifBlank { t }

private fun friendlyPart(name: String) = when (name.trim().lowercase()) {
    "drive chain", "chain sprocket", "rear wheel drive chain" -> "Lube chain"
    "engine oil" -> "Change oil"
    else -> name
}

@Composable
private fun BikeAvatar(v: VehicleProfile, size: androidx.compose.ui.unit.Dp) {
    val img = remember(v.profileIcon) {
        if (v.profileIcon != "default") runCatching { BitmapFactory.decodeFile(v.profileIcon)?.asImageBitmap() }.getOrNull() else null
    }
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        if (img != null) Image(img, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Image(painterResource(getBikeDefaultDrawable(v.title)), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun InkStat(value: String, label: String, modifier: Modifier) {
    Column(modifier) {
        Text(value, color = OnInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont, maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = TextStyle(fontFeatureSettings = TNUM))
        Text(label, color = OnInkMuted, fontSize = 11.5.sp, fontFamily = AppFont, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DocTile(label: String, icon: ImageVector, s: DocState, modifier: Modifier, onClick: () -> Unit) {
    val dot = when (s.tone) { "alert" -> UrgDue; "warn" -> UrgSoon; "ok" -> UrgOk; else -> MaterialTheme.colorScheme.outline }
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                fontFamily = AppFont, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.tone == "none") Icon(OpenDashIcons.Plus, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(13.dp))
            else Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(5.dp))
            Text(s.value, color = if (s.tone == "alert") UrgDue else MaterialTheme.colorScheme.onSurface, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold, fontFamily = AppFont, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (s.sub.isNotBlank()) {
            Text(s.sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontFamily = AppFont,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun PartRow(row: MaintRow, onClick: () -> Unit) {
    val c = urgency(row.tone)
    val flagged = row.tone != "ok"
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(38.dp).clip(CircleShape)
                    .background(if (flagged) c.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh),
            ) { Icon(partIcon(row.item), null, tint = if (flagged) c else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(19.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.item.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    fontFamily = AppFont, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(leftText(row), color = if (flagged) c else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp,
                    fontFamily = AppFont, maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.padding(start = 50.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(usedFraction(row).coerceAtLeast(0.02f)).clip(CircleShape).background(c))
        }
    }
}

// ── Sheet shell ─────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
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
private fun SheetTitle(title: String, sub: String? = null, onClose: () -> Unit, extra: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont)
            if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont)
        }
        extra?.invoke()
        if (extra != null) Spacer(Modifier.width(8.dp))
        RoundIcon(OpenDashIcons.X, "Close", onClick = onClose)
    }
}

// ── Part detail ─────────────────────────────────────────────────────────────

@Composable
private fun PartSheet(row: MaintRow, odo: Int, onLog: (Int) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var interval by remember(row.item.sid) { mutableStateOf(row.item.intervalKm.toString()) }
    var confirm by remember { mutableStateOf(false) }
    val iv = interval.toIntOrNull()
    val c = urgency(row.tone)
    GSheet(onDismiss) {
        SheetTitle(row.item.name, statusWord(row.tone), onDismiss) {
            RoundIcon(OpenDashIcons.Trash, "Remove part") { confirm = true }
        }

        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(InkCard).padding(20.dp)) {
            Text(if (row.remainingKm < 0) "Overdue by" else "Left until ${row.officialSchedule?.action?.verb?.lowercase() ?: "service"}",
                color = OnInkMuted, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
            Row(verticalAlignment = Alignment.Bottom) {
                Text("%,d".format(kotlin.math.abs(row.remainingKm)), color = if (row.tone == "ok") OnInk else c,
                    style = StatStyle.copy(fontSize = 44.sp, lineHeight = 48.sp))
                Spacer(Modifier.width(6.dp))
                Text("km", color = OnInkMuted, fontSize = 18.sp, fontFamily = AppFont, modifier = Modifier.padding(bottom = 6.dp))
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(InkCardHi)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(usedFraction(row).coerceAtLeast(0.02f)).clip(CircleShape)
                    .background(if (row.tone == "ok") Lime else c))
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                InkStat("%,d km".format((odo - row.item.lastDoneOdoKm).coerceAtLeast(0)), "ridden since", Modifier.weight(1f))
                InkStat("%,d km".format(row.item.intervalKm), "interval", Modifier.weight(1f))
                row.remainingDays?.let { InkStat(if (it < 0) "Passed" else "$it", "days left", Modifier.weight(0.8f)) }
            }
        }

        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 6.dp)) {
            QuietRow(OpenDashIcons.History, "Last done ${dfShort.format(Date(row.item.lastDoneDateMs))} at %,d km".format(row.item.lastDoneOdoKm))
            row.officialSchedule?.let { QuietRow(OpenDashIcons.FileText, it.guidance) }
        }

        Spacer(Modifier.height(14.dp))
        FieldLabel(row.officialSchedule?.action?.intervalLabel ?: "Interval (km)")
        InputBox(interval, { interval = it.filter(Char::isDigit).take(6) }, "e.g. 500", KeyboardType.Number)

        Spacer(Modifier.height(18.dp))
        if (!confirm) {
            LimePill("Mark done at %,d km".format(odo), OpenDashIcons.Check, Modifier.fillMaxWidth(), fill = true) {
                iv?.takeIf { it > 0 }?.let(onLog)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Keep", Modifier.weight(1f), dark = false) { confirm = false }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.weight(1f).clip(CircleShape).background(UrgDue).clickable(onClick = onDelete).padding(vertical = 14.dp),
                ) { Text("Stop tracking", color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont) }
            }
        }
    }
}

@Composable
private fun QuietRow(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 1.dp).size(17.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp, lineHeight = 19.sp, fontFamily = AppFont)
    }
}

// ── Log service ─────────────────────────────────────────────────────────────

@Composable
private fun LogServiceSheet(rows: List<MaintRow>, odo: Int, onMark: (MaintenanceItem) -> Unit, onDismiss: () -> Unit) {
    val done = remember { mutableStateListOf<String>() }
    GSheet(onDismiss) {
        SheetTitle("Log service", "Marks a part done at %,d km".format(odo), onDismiss)
        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp)) {
            rows.forEach { row ->
                val isDone = row.item.sid in done
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp)) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Icon(partIcon(row.item), null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(row.item.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
                        Text(if (isDone) "Logged" else leftText(row), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = AppFont)
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.clip(CircleShape).background(if (isDone) Lime else Ink)
                            .clickable(enabled = !isDone) { onMark(row.item); done += row.item.sid }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        if (isDone) Icon(OpenDashIcons.Check, "Logged", tint = Ink, modifier = Modifier.size(16.dp))
                        else Text("Done", color = OnInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                    }
                }
            }
        }
    }
}

// ── Odometer ────────────────────────────────────────────────────────────────

@Composable
private fun OdometerSheet(current: Int, onSet: (Int) -> Unit, onDismiss: () -> Unit) {
    // Starts empty: the current reading is only a grey placeholder. " km" is drawn as part
    // of the typed text (suffix transformation), so it turns ink together with the digits.
    var v by remember { mutableStateOf("") }
    val n = v.toIntOrNull()
    val big = StatStyle.copy(fontSize = 48.sp, lineHeight = 52.sp, textAlign = TextAlign.Center)
    val kmSuffix = remember {
        androidx.compose.ui.text.input.VisualTransformation { text ->
            if (text.isEmpty()) androidx.compose.ui.text.input.TransformedText(text, androidx.compose.ui.text.input.OffsetMapping.Identity)
            else androidx.compose.ui.text.input.TransformedText(
                androidx.compose.ui.text.AnnotatedString(text.text + " km"),
                object : androidx.compose.ui.text.input.OffsetMapping {
                    override fun originalToTransformed(offset: Int) = offset
                    override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(text.length)
                },
            )
        }
    }
    GSheet(onDismiss) {
        SheetTitle("Update odometer", "Read it off the dash", onDismiss)
        Spacer(Modifier.height(18.dp))
        FieldLabel("New reading")
        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(250); focus.requestFocus() }
        BasicTextField(
            value = v,
            onValueChange = { s -> v = s.filter(Char::isDigit).take(7) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            visualTransformation = kmSuffix,
            textStyle = big.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            decorationBox = { inner ->
                // Visible field: grey box like every other input, so it reads as "type here".
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (v.isEmpty()) Text("%,d km".format(current), style = big, color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.fillMaxWidth())
                    inner()
                }
            },
        )
        Text("Currently %,d km".format(current), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        if (n != null && n < current) {
            Text("Lower than the current %,d km".format(current), color = UrgSoon, fontSize = 12.5.sp, fontFamily = AppFont,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        Spacer(Modifier.height(24.dp))
        if (n != null) LimePill("Save", OpenDashIcons.Check, Modifier.fillMaxWidth(), fill = true) { onSet(n) }
        else PillButton("Save", Modifier.fillMaxWidth(), dark = true, enabled = false) {}
    }
}

// ── Add part ────────────────────────────────────────────────────────────────

@Composable
private fun AddPartSheet(onAdd: (String, String, Int) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var interval by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf("wrench") }
    val iv = interval.toIntOrNull()
    val icons = listOf("wrench" to OpenDashIcons.Wrench, "chain" to OpenDashIcons.DriveChain, "drop" to OpenDashIcons.Drop,
        "thermo" to OpenDashIcons.Thermo, "gauge" to OpenDashIcons.Gauge)
    GSheet(onDismiss) {
        SheetTitle("Add part", "Track a part or a check", onDismiss)
        Spacer(Modifier.height(16.dp))
        FieldLabel("Name")
        InputBox(name, { name = it.take(40) }, "e.g. Coolant")
        Spacer(Modifier.height(14.dp))
        FieldLabel("Every (km)")
        InputBox(interval, { interval = it.filter(Char::isDigit).take(6) }, "e.g. 5000", KeyboardType.Number)
        Spacer(Modifier.height(14.dp))
        FieldLabel("Icon")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            icons.forEach { (key, ic) ->
                val on = key == icon
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(44.dp).clip(CircleShape)
                        .background(if (on) Ink else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { icon = key },
                ) { Icon(ic, null, tint = if (on) OnInk else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(19.dp)) }
            }
        }
        Spacer(Modifier.height(22.dp))
        val ok = name.isNotBlank() && iv != null && iv > 0
        if (ok) LimePill("Add part", OpenDashIcons.Plus, Modifier.fillMaxWidth(), fill = true) { onAdd(name.trim(), icon, iv!!) }
        else PillButton("Add part", Modifier.fillMaxWidth(), dark = true, enabled = false) {}
    }
}

// ── Vehicles ────────────────────────────────────────────────────────────────

@Composable
private fun VehiclesSheet(
    vehicles: List<VehicleProfile>, activeId: String,
    onSelect: (VehicleProfile) -> Unit, onEdit: (VehicleProfile) -> Unit, onAdd: () -> Unit, onDismiss: () -> Unit,
) {
    GSheet(onDismiss) {
        SheetTitle("Your bikes", null, onDismiss)
        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp)) {
            vehicles.sortedByDescending { it.id == activeId }.forEach { v ->
                val active = v.id == activeId
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onSelect(v) }.padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    BikeAvatar(v, 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(shortTitle(v.title), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp,
                            fontWeight = FontWeight.Medium, fontFamily = AppFont)
                        val sub = v.nickname.takeIf { it.isNotBlank() && it != "Default vehicle" } ?: if (active) "Riding now" else "Tap to switch"
                        Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont)
                    }
                    if (active) {
                        Text("Active", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
                            modifier = Modifier.clip(CircleShape).background(Lime).padding(horizontal = 10.dp, vertical = 5.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    RoundIcon(OpenDashIcons.Edit, "Edit") { onEdit(v) }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        LimePill("Add a bike", OpenDashIcons.Plus, Modifier.fillMaxWidth(), fill = true, onClick = onAdd)
    }
}
