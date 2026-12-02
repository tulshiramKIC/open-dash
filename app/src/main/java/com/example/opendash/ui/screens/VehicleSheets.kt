package com.example.opendash.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.data.VehicleProfile
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/*
 * Bike + document sheets for Garage. The bike sheet holds only what the bike IS (photo,
 * model, nickname). PUC, Insurance and Next service each get their own sheet with a
 * status card, a calendar (future dates allowed) and quick presets.
 */

/** Storage format shared with VehicleProfile ("01-Dec-2027"). */
internal val docDateFmt = SimpleDateFormat("dd-MMM-yyyy", Locale.ENGLISH).apply { isLenient = false }
private val prettyDate = SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault())

internal enum class DocKind(val title: String, val sub: String, val icon: ImageVector, val presets: List<Pair<String, Int>>) {
    PUC("PUC", "Pollution certificate valid till", OpenDashIcons.FileText, listOf("+6 months" to 6, "+1 year" to 12)),
    INSURANCE("Insurance", "Policy valid till", OpenDashIcons.ShieldCheck, listOf("+1 year" to 12, "+3 years" to 36)),
}

internal fun DocKind.read(v: VehicleProfile) = when (this) { DocKind.PUC -> v.puc; DocKind.INSURANCE -> v.insurance }
internal fun DocKind.write(v: VehicleProfile, value: String) = when (this) {
    DocKind.PUC -> v.copy(puc = value); DocKind.INSURANCE -> v.copy(insurance = value)
}

/**
 * Km-based periodic service, stored in VehicleProfile.service as "every 5000 km from 325"
 * (keeps the existing String field; "Not set" = no plan).
 */
internal data class ServicePlan(val intervalKm: Int, val lastKm: Int) {
    fun remaining(odo: Int) = lastKm + intervalKm - odo
    fun encode() = "every $intervalKm km from $lastKm"
}

internal fun parseServicePlan(raw: String): ServicePlan? =
    Regex("""^every (\d+) km from (\d+)$""").find(raw.trim())?.destructured?.let { (i, l) ->
        val iv = i.toIntOrNull(); val lk = l.toIntOrNull()
        if (iv != null && iv > 0 && lk != null) ServicePlan(iv, lk) else null
    }

internal fun parseDocDate(raw: String): Calendar? =
    runCatching { docDateFmt.parse(raw.trim()) }.getOrNull()?.let { d -> Calendar.getInstance().apply { time = d } }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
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
private fun VTitle(title: String, sub: String?, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont)
            if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont)
        }
        RoundIcon(OpenDashIcons.X, "Close", onClick = onClose)
    }
}

// ── Bike (add / edit) ───────────────────────────────────────────────────────

@Composable
internal fun BikeSheet(
    vehicle: VehicleProfile?,          // null = add
    canDelete: Boolean,
    onSave: (VehicleProfile) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val base = vehicle ?: VehicleProfile(id = "", title = "", nickname = "", puc = "Not set", insurance = "Not set", service = "Not set")
    val presetMatch = PREDEFINED_VEHICLES.firstOrNull { it.equals(base.title, true) || it.endsWith(base.title, true) && base.title.isNotBlank() }
    var model by remember { mutableStateOf(presetMatch ?: if (base.title.isBlank()) PREDEFINED_VEHICLES.first() else "Custom") }
    var custom by remember { mutableStateOf(if (presetMatch == null) base.title else "") }
    var nickname by remember { mutableStateOf(base.nickname.takeUnless { it == "Default vehicle" } ?: "") }
    var photo by remember { mutableStateOf(base.profileIcon) }
    var open by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val id = base.id.ifBlank { java.util.UUID.randomUUID().toString() }
            val dest = java.io.File(context.filesDir, "profile_${id}_${System.currentTimeMillis()}.jpg")
            if (copyUriToInternalStorage(context, uri, dest)) photo = dest.absolutePath
        }
    }
    val title = if (model == "Custom") custom.trim() else model
    val img = remember(photo) { if (photo != "default") runCatching { BitmapFactory.decodeFile(photo)?.asImageBitmap() }.getOrNull() else null }

    VSheet(onDismiss) {
        VTitle(if (vehicle == null) "Add a bike" else "Edit bike", null, onDismiss)

        // Photo: big, tappable
        Spacer(Modifier.height(18.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(112.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            ) {
                if (img != null) Image(img, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Image(painterResource(getBikeDefaultDrawable(title)), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Box(
                Modifier.offset(x = 40.dp, y = 40.dp).size(34.dp).clip(CircleShape).background(Ink)
                    .border(2.dp, MaterialTheme.colorScheme.surfaceContainerLow, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(OpenDashIcons.Edit, "Change photo", tint = OnInk, modifier = Modifier.size(15.dp)) }
        }

        // Model: custom dropdown
        Spacer(Modifier.height(18.dp))
        FieldLabel("Model")
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { open = !open }.padding(horizontal = 14.dp, vertical = 14.dp),
        ) {
            Text(if (model == "Custom") "Other bike" else model.removePrefix("Royal Enfield "), color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont, modifier = Modifier.weight(1f))
            Icon(OpenDashIcons.ChevronDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
        AnimatedVisibility(open) {
            Column(
                Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(vertical = 4.dp),
            ) {
                (PREDEFINED_VEHICLES + "Custom").forEach { m ->
                    val on = m == model
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { model = m; open = false }.padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(if (m == "Custom") "Other bike" else m.removePrefix("Royal Enfield "), color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, fontFamily = AppFont,
                            modifier = Modifier.weight(1f))
                        if (on) Icon(OpenDashIcons.Check, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        if (model == "Custom") {
            Spacer(Modifier.height(14.dp))
            FieldLabel("Bike name")
            InputBox(custom, { custom = it.take(40) }, "e.g. Royal Enfield Scram 440")
        }

        Spacer(Modifier.height(14.dp))
        FieldLabel("Nickname")
        InputBox(nickname, { nickname = it.take(30) }, "Optional, e.g. Kaza")

        Spacer(Modifier.height(22.dp))
        if (!confirm) {
            if (title.isNotBlank()) {
                LimePill(if (vehicle == null) "Add bike" else "Save", OpenDashIcons.Check, Modifier.fillMaxWidth(), fill = true) {
                    onSave(base.copy(title = title, nickname = nickname.trim(), profileIcon = photo))
                }
            } else PillButton("Save", Modifier.fillMaxWidth(), dark = true, enabled = false) {}
            if (vehicle != null && canDelete) {
                Text("Remove this bike", color = UrgDue, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).clip(CircleShape)
                        .clickable { confirm = true }.padding(horizontal = 12.dp, vertical = 10.dp))
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Keep", Modifier.weight(1f), dark = false) { confirm = false }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.weight(1f).clip(CircleShape).background(UrgDue).clickable(onClick = onDelete).padding(vertical = 14.dp),
                ) { Text("Remove bike", color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont) }
            }
        }
    }
}

// ── Document (PUC / Insurance / Next service) ───────────────────────────────

@Composable
internal fun DocSheet(kind: DocKind, raw: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var date by remember { mutableStateOf(parseDocDate(raw)) }
    var showCal by remember { mutableStateOf(false) }
    val days = date?.let { kotlin.math.ceil((it.timeInMillis - System.currentTimeMillis()) / 86_400_000.0).toLong() }

    VSheet(onDismiss) {
        VTitle(kind.title, kind.sub, onDismiss)

        // Status card
        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(InkCard).padding(20.dp)) {
            val (label, big, unit, color) = when {
                days == null -> listOf("No date set", "Add", "a date", OnInk)
                days < 0 -> listOf("Expired", "${-days}", if (-days == 1L) "day ago" else "days ago", UrgDue)
                days <= 30 -> listOf("Expires in", "$days", if (days == 1L) "day" else "days", UrgSoon)
                else -> listOf("Valid for", "$days", "days", OnInk)
            }
            Text(label as String, color = OnInkMuted, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(big as String, color = color as Color, style = StatStyle.copy(fontSize = 44.sp, lineHeight = 48.sp))
                Spacer(Modifier.width(8.dp))
                Text(unit as String, color = OnInkMuted, fontSize = 18.sp, fontFamily = AppFont, modifier = Modifier.padding(bottom = 6.dp))
            }
            date?.let {
                Text(prettyDate.format(it.time), color = OnInkMuted, fontSize = 13.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 4.dp))
            }
        }

        // Date picker + presets
        Spacer(Modifier.height(16.dp))
        FieldLabel("Date")
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { showCal = true }.padding(horizontal = 14.dp, vertical = 14.dp),
        ) {
            Icon(OpenDashIcons.Cal, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(date?.let { prettyDate.format(it.time) } ?: "Pick a date", fontSize = 15.sp, fontFamily = AppFont,
                color = if (date == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Icon(OpenDashIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            kind.presets.forEach { (label, months) ->
                Text("$label from today", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont,
                    modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { date = Calendar.getInstance().apply { add(Calendar.MONTH, months) } }
                        .padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }

        Spacer(Modifier.height(22.dp))
        if (date != null) LimePill("Save", OpenDashIcons.Check, Modifier.fillMaxWidth(), fill = true) { onSave(docDateFmt.format(date!!.time)) }
        else PillButton("Save", Modifier.fillMaxWidth(), dark = true, enabled = false) {}
        if (parseDocDate(raw) != null) {
            Text("Clear date", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).clip(CircleShape)
                    .clickable { onSave("Not set") }.padding(horizontal = 12.dp, vertical = 10.dp))
        }
    }

    if (showCal) CalendarDialog(date ?: Calendar.getInstance(), onPick = { date = it; showCal = false },
        onDismiss = { showCal = false }, allowFuture = true)
}

// ── Service (km based) ──────────────────────────────────────────────────────

@Composable
internal fun ServiceSheet(raw: String, odometerKm: Int, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val plan = remember(raw) { parseServicePlan(raw) }
    var interval by remember { mutableStateOf(plan?.intervalKm?.toString() ?: "") }
    var last by remember { mutableStateOf((plan?.lastKm ?: odometerKm).toString()) }
    val iv = interval.toIntOrNull()?.takeIf { it > 0 }
    val lk = last.toIntOrNull()
    val left = if (iv != null && lk != null) lk + iv - odometerKm else null

    VSheet(onDismiss) {
        VTitle("Service", "Periodic service by distance", onDismiss)

        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(InkCard).padding(20.dp)) {
            Text(when { left == null -> "Set an interval"; left < 0 -> "Overdue by"; else -> "Next service in" },
                color = OnInkMuted, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
            Row(verticalAlignment = Alignment.Bottom) {
                val warn = left != null && iv != null && left >= 0 && left < iv * 0.25
                Text(left?.let { "%,d".format(kotlin.math.abs(it)) } ?: "No plan",
                    color = when { left == null -> OnInk; left < 0 -> UrgDue; warn -> UrgSoon; else -> OnInk },
                    style = StatStyle.copy(fontSize = 44.sp, lineHeight = 48.sp))
                if (left != null) {
                    Spacer(Modifier.width(8.dp))
                    Text("km", color = OnInkMuted, fontSize = 18.sp, fontFamily = AppFont, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            Text("Odometer now %,d km".format(odometerKm), color = OnInkMuted, fontSize = 13.sp, fontFamily = AppFont,
                modifier = Modifier.padding(top = 4.dp))
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                FieldLabel("Service every (km)")
                InputBox(interval, { interval = it.filter(Char::isDigit).take(6) }, "e.g. 10000", androidx.compose.ui.text.input.KeyboardType.Number)
            }
            Column(Modifier.weight(1f)) {
                FieldLabel("Last service at (km)")
                InputBox(last, { last = it.filter(Char::isDigit).take(7) }, "%d".format(odometerKm), androidx.compose.ui.text.input.KeyboardType.Number)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(5000, 10000).forEach { km ->
                Text("Every %,d km".format(km), color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    fontFamily = AppFont, modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { interval = km.toString() }.padding(horizontal = 12.dp, vertical = 8.dp))
            }
            Text("Done today", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                fontFamily = AppFont, modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { last = odometerKm.toString() }.padding(horizontal = 12.dp, vertical = 8.dp))
        }

        Spacer(Modifier.height(22.dp))
        if (iv != null && lk != null) LimePill("Save", OpenDashIcons.Check, Modifier.fillMaxWidth(), fill = true) { onSave(ServicePlan(iv, lk).encode()) }
        else PillButton("Save", Modifier.fillMaxWidth(), dark = true, enabled = false) {}
        if (plan != null) {
            Text("Clear service plan", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).clip(CircleShape)
                    .clickable { onSave("Not set") }.padding(horizontal = 12.dp, vertical = 10.dp))
        }
    }
}
