package com.example.opendash.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.aa.AaController
import com.example.opendash.aa.AaLayout
import com.example.opendash.aa.AaLayoutMode
import com.example.opendash.aa.AaOptions
import com.example.opendash.aa.AaSafeShape
import com.example.opendash.aa.AaSettings
import com.example.opendash.aa.DockMode
import com.example.opendash.aa.StreamMode
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.AppFont
import com.example.opendash.viewmodel.DashViewModel

/**
 * Settings → "Streaming mode" (OpenDash map or Android Auto) and, in Android Auto mode, its own
 * options. Kept apart from the legacy dash settings so nothing is shared between the two modes.
 */
@Composable
fun AndroidAutoSettingsSection(dashViewModel: DashViewModel) {
    val ctx = LocalContext.current
    val mode by AaSettings.mode.collectAsState()
    val ask by AaSettings.askOnLaunch.collectAsState()
    val o by AaSettings.options.collectAsState()
    val aaState by dashViewModel.androidAutoState.collectAsState()
    var zoomSheet by remember { mutableStateOf(false) }
    var portSheet by remember { mutableStateOf(false) }

    AaSection("Streaming mode")
    AaCard {
        Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp)) {
            Segmented(listOf("OpenDash map", "Android Auto"), if (mode == StreamMode.ANDROID_AUTO) 1 else 0,
                track = MaterialTheme.colorScheme.surfaceContainerHigh) {
                AaSettings.setMode(if (it == 1) StreamMode.ANDROID_AUTO else StreamMode.LEGACY)
            }
        }
        AaRow(OpenDashIcons.Dash, "Ask when the app opens",
            if (ask) "Choose OpenDash map or Android Auto each time" else "Off: uses the mode picked here",
            onClick = { AaSettings.setAskOnLaunch(!ask) }) { OdSwitch(ask) { AaSettings.setAskOnLaunch(it) } }
    }

    if (mode != StreamMode.ANDROID_AUTO) return

    AaSection("Android Auto on the dash")
    AaCard {
        AaRow(OpenDashIcons.Navi, "Status", statusText(aaState))
        AaDivider()
        AaRow(OpenDashIcons.Layers, "Layout", when (o.layout) {
            AaLayoutMode.DOME -> "Full dome: map edge to edge, controls kept inside the circle"
            AaLayoutMode.CLASSIC -> "Classic: WayFindR's tested crop with a blurred fill"
        })
        Choice(listOf("Full dome", "Classic"), o.layout.ordinal) { i -> AaSettings.update { it.copy(layout = AaLayoutMode.entries[i]) } }

        if (o.layout == AaLayoutMode.DOME) {
            AaDivider()
            val g = o.geometry()
            val ci = g.contentInsets
            AaRow(OpenDashIcons.Layers, "Safe area", "Insets ${ci.top}, ${ci.bottom}, ${ci.left}, ${ci.right} (top, bottom, left, right)")
            Choice(listOf("Wide", "Square"), o.shape.ordinal) { i -> AaSettings.update { it.copy(shape = AaSafeShape.entries[i], safeTop = 0) } }
            AaDivider()
            val railDpi = AaLayout.bottomRailDpi(g)
            val dpis = listOf(110, 140, 160, railDpi)
            AaRow(OpenDashIcons.Gauge, "Density", "${o.dpi} dpi, ${"%.0f".format(AaLayout.widthDp(g))} dp wide. " +
                if (o.dpi >= railDpi) "Bottom rail, bigger cards" else "Lower = more fits, smaller text")
            Choice(listOf("110", "140", "160", "$railDpi rail"), dpis.indexOf(o.dpi).coerceAtLeast(0)) { i ->
                AaSettings.update { it.copy(dpi = dpis[i]) }
            }
        }
        AaDivider()
        AaRow(OpenDashIcons.Motor, "Driver seat", "Must match Android Auto's own driver seat setting")
        Choice(listOf("Left", "Right"), if (o.leftSeat) 0 else 1) { i -> AaSettings.update { it.copy(leftSeat = i == 0) } }
        AaDivider()
        AaRow(OpenDashIcons.Layers, "Theme", "Android Auto's light or dark look")
        Choice(listOf("Auto", "Light", "Dark"), o.theme) { i -> AaSettings.update { it.copy(theme = i) } }
        AaDivider()
        AaRow(OpenDashIcons.Dash, "OpenDash dock", when (o.dock) {
            DockMode.ALWAYS -> "Always at the bottom; space kept free for it"
            DockMode.ON_DEMAND -> "Shows when you press the joystick"
            DockMode.OFF -> "Off: joystick press opens Maps"
        })
        Choice(listOf("Always", "On press", "Off"), o.dock.ordinal) { i -> AaSettings.update { it.copy(dock = DockMode.entries[i]) } }
        AaDivider()
        AaRow(OpenDashIcons.Navi, "Open on connect", "App shown full screen when Android Auto starts")
        val launches = listOf("maps", "media", "none")
        Choice(listOf("Maps", "Music", "Nothing"), launches.indexOf(o.launch).coerceAtLeast(0)) { i ->
            AaSettings.update { it.copy(launch = launches[i]) }
        }
        AaDivider()
        AaRow(OpenDashIcons.Dash, "Clock and battery by OpenDash", "Top of the dome; Android Auto leaves its own out",
            onClick = { AaSettings.update { it.copy(ownStatusStrip = !it.ownStatusStrip) } }) {
            OdSwitch(o.ownStatusStrip) { v -> AaSettings.update { it.copy(ownStatusStrip = v) } }
        }
        AaDivider()
        AaRow(OpenDashIcons.Dash, "Keep joystick alive", "Arrow in the dash's turn circle so the joystick keeps working",
            onClick = { AaSettings.update { it.copy(keepJoystickAlive = !it.keepJoystickAlive) } }) {
            OdSwitch(o.keepJoystickAlive) { v -> AaSettings.update { it.copy(keepJoystickAlive = v) } }
        }
        AaDivider()
        AaRow(OpenDashIcons.Gauge, "Zoom buttons",
            if (o.zoomPoints() != null && (o.zoomIn.isNotBlank() || o.layout == AaLayoutMode.CLASSIC)) "Joystick taps Maps' zoom buttons"
            else "Joystick turns Android Auto's rotary wheel. Tap to set button spots",
            onClick = { zoomSheet = true }) { AaChevron() }
        AaDivider()
        AaRow(OpenDashIcons.Download, "Save Android Auto frame", "Full 800x480 picture, to measure button spots",
            onClick = {
                dashViewModel.captureAndroidAutoFrame { path ->
                    Toast.makeText(ctx, path?.let { "Saved: $it" } ?: "No Android Auto picture yet", Toast.LENGTH_LONG).show()
                }
            }) { AaChevron() }
        AaDivider()
        AaRow(OpenDashIcons.Gauge, "Head unit server port", "${o.husPort}", onClick = { portSheet = true }) { AaChevron() }
        AaDivider()
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Changes apply when Android Auto reconnects", color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.5.sp, fontFamily = AppFont, modifier = Modifier.weight(1f))
            TextButton({ dashViewModel.restartAndroidAuto() }) { Text("Apply now", fontFamily = AppFont) }
        }
    }
    AaSetupSteps()

    if (zoomSheet) OSheet({ zoomSheet = false }) {
        OSheetHead("Zoom buttons", "x,y in Android Auto's 800x480 picture", { zoomSheet = false })
        var zin by remember { mutableStateOf(o.zoomIn) }
        var zout by remember { mutableStateOf(o.zoomOut) }
        Spacer(Modifier.height(12.dp))
        Text("Save an Android Auto frame, open it, and read the centre of Maps' + and − buttons. Leave both blank to zoom with the rotary wheel instead.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont, lineHeight = 18.sp)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(zin, { zin = it }, label = { Text("Zoom in (x,y)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(zout, { zout = it }, label = { Text("Zoom out (x,y)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val valid = (zin.isBlank() && zout.isBlank()) ||
            (AaOptions.parsePoint(zin) != null && AaOptions.parsePoint(zout) != null)
        if (!valid) Text("Use two numbers like 204,313 inside 800x480.", color = MaterialTheme.colorScheme.error,
            fontSize = 12.5.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(12.dp))
        TextButton({ if (valid) { AaSettings.update { it.copy(zoomIn = zin.trim(), zoomOut = zout.trim()) }; zoomSheet = false } }) {
            Text("Save", fontFamily = AppFont)
        }
    }

    if (portSheet) OSheet({ portSheet = false }) {
        OSheetHead("Head unit server port", "Android Auto's default is 5277", { portSheet = false })
        var port by remember { mutableStateOf(o.husPort.toString()) }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Port") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        val p = port.toIntOrNull()
        val valid = p != null && p in 1..65535
        if (!valid) Text("Enter a port from 1 to 65535.", color = MaterialTheme.colorScheme.error,
            fontSize = 12.5.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(12.dp))
        TextButton({ if (valid) { AaSettings.update { it.copy(husPort = p!!) }; portSheet = false } }) { Text("Save", fontFamily = AppFont) }
    }
}

private fun statusText(s: AaController.State?): String = when (s?.status) {
    null -> "Not running. Connect to the dash to start"
    AaController.Status.STARTING, AaController.Status.CONNECTING -> "Connecting to Android Auto…"
    AaController.Status.RUNNING -> "Android Auto is on the dash"
    AaController.Status.WAITING -> "Waiting: start Android Auto's head unit server"
    AaController.Status.STOPPED -> "Stopped"
}

/** One-time phone setup, shown under the Android Auto settings. */
@Composable
private fun AaSetupSteps() {
    AaSection("Phone setup (once)")
    AaCard(padding = 16.dp) {
        listOf(
            "1. Android Auto settings: tap Version ten times to turn on developer mode.",
            "2. Menu (⋮) > Developer settings > Start head unit server. Do this again after the phone restarts.",
            "3. For the new edge-to-edge look, join the Android Auto beta (Android Auto 18.3 or newer, Google Maps 26.41 or newer).",
            "4. Set Android Auto's driver seat to match the seat chosen above.",
        ).forEach {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont,
                lineHeight = 18.sp, modifier = Modifier.padding(vertical = 4.dp))
        }
    }
}

@Composable
private fun Choice(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
        Segmented(options, selected, track = MaterialTheme.colorScheme.surfaceContainerHigh, onSelect = onSelect)
    }
}

@Composable
private fun AaSection(title: String) {
    Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
        modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 10.dp))
}

@Composable
private fun AaCard(padding: androidx.compose.ui.unit.Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(if (padding > 0.dp) padding else 0.dp).padding(vertical = if (padding > 0.dp) 0.dp else 4.dp),
        content = content,
    )
}

@Composable
private fun AaDivider() {
    Box(Modifier.padding(start = 66.dp, end = 16.dp).fillMaxWidth().height(1.dp)
        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)))
}

@Composable
private fun AaChevron() = Icon(OpenDashIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))

@Composable
private fun AaRow(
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
            if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
    }
}
