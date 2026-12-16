package com.example.opendash.ui.androidauto

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Dock
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.TwoWheeler
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.opendash.aa.AaLayout
import com.example.opendash.aa.AaLayoutMode
import com.example.opendash.aa.AaOptions
import com.example.opendash.aa.AaSafeShape
import com.example.opendash.aa.AaSettings
import com.example.opendash.aa.DockMode
import com.example.opendash.aa.StreamMode
import com.example.opendash.viewmodel.ConnStage
import com.example.opendash.viewmodel.DashViewModel

/** Settings of the Android Auto mode only. Changes apply when Android Auto reconnects. */
@Composable
internal fun AaSettingsScreen(vm: DashViewModel) {
    val ctx = LocalContext.current
    val o by AaSettings.options.collectAsState()
    val ask by AaSettings.askOnLaunch.collectAsState()
    val ui by vm.ui.collectAsState()
    val aaState by vm.androidAutoState.collectAsState()
    val hus = rememberHusRunning()
    var zoomDialog by remember { mutableStateOf(false) }
    var portDialog by remember { mutableStateOf(false) }
    fun set(change: (AaOptions) -> AaOptions) = AaSettings.update(change)

    AaPage("Settings") {
        AaCard {
            AaListRow(Icons.Rounded.PhoneAndroid, "Head unit server",
                if (hus) "Running · Android Auto: ${aaText(true, aaState)}" else "Off. Tap to open Android Auto, then ⋮ → Start head unit server",
                onClick = { startHeadUnitServer(ctx) }, trailing = { AaStatusDot(if (hus) AaOk else MaterialTheme.colorScheme.outline) })
            AaDivider()
            AaListRow(Icons.Rounded.TwoWheeler, "Dash", dashText(ui.stage, ui.errorMessage), trailing = {
                AaStatusDot(if (ui.stage == ConnStage.STREAMING) AaOk else MaterialTheme.colorScheme.outline)
            })
        }

        AaSectionTitle("Connection")
        AaCard {
            val methods = listOf("auto", "self", "server")
            AaChoice("Connect to Android Auto", when (o.connection) {
                "self" -> "Self mode: Android Auto connects to OpenDash (Android Auto 17.3 and older only)"
                "server" -> "Head unit server: needs Android Auto's developer mode and its server started"
                else -> "Automatic: head unit server on Android Auto 17.4+ (wakes Android Auto first), self mode on older"
            }, Icons.Rounded.Lan, listOf("Automatic", "Self mode", "Server"), methods.indexOf(o.connection).coerceAtLeast(0)) { i ->
                set { it.copy(connection = methods[i]) }; vm.restartAndroidAuto()
            }
        }

        AaSectionTitle("Picture on the dash")
        AaCard {
            AaChoice("Layout", when (o.layout) {
                AaLayoutMode.DOME -> "Map edge to edge, controls kept inside the circle"
                AaLayoutMode.CLASSIC -> "WayFindR's tested crop with a blurred fill"
            }, Icons.Rounded.Crop, listOf("Full dome", "Classic"), o.layout.ordinal) { i -> set { it.copy(layout = AaLayoutMode.entries[i]) } }
            if (o.layout == AaLayoutMode.DOME) {
                AaDivider()
                val ci = o.geometry().contentInsets
                AaChoice("Safe area", "Insets ${ci.top} · ${ci.bottom} · ${ci.left} · ${ci.right} (top, bottom, left, right)",
                    Icons.Rounded.CropSquare, listOf("Wide", "Square"), o.shape.ordinal) { i -> set { it.copy(shape = AaSafeShape.entries[i], safeTop = 0) } }
                AaDivider()
                val g = o.geometry()
                val rail = AaLayout.bottomRailDpi(g)
                val dpis = listOf(110, 140, 160, rail)
                AaChoice("Text and button size", "${o.dpi} dpi · ${"%.0f".format(AaLayout.widthDp(g))} dp wide" +
                    if (o.dpi >= rail) " · bottom bar" else "", Icons.Rounded.TextFields,
                    listOf("Small", "Medium", "Large", "Bottom bar"), dpis.indexOf(o.dpi).coerceAtLeast(0)) { i -> set { it.copy(dpi = dpis[i]) } }
            }
            AaDivider()
            AaChoice("Driver seat", "Match Android Auto's own driver seat setting", Icons.Rounded.TwoWheeler,
                listOf("Left", "Right"), if (o.leftSeat) 0 else 1) { i -> set { it.copy(leftSeat = i == 0) } }
            AaDivider()
            AaChoice("Android Auto look", null, Icons.Rounded.Contrast, listOf("Auto", "Light", "Dark"), o.theme) { i -> set { it.copy(theme = i) } }
        }

        AaSectionTitle("On top of Android Auto")
        AaCard {
            AaChoice("Shortcuts bar", when (o.dock) {
                DockMode.ALWAYS -> "Maps, music, phone and voice, always at the bottom"
                DockMode.ON_DEMAND -> "Shows when you press the joystick"
                DockMode.OFF -> "Off: pressing the joystick opens Maps"
            }, Icons.Rounded.Dock, listOf("Always", "On press", "Off"), o.dock.ordinal) { i -> set { it.copy(dock = DockMode.entries[i]) } }
            AaDivider()
            AaListRow(Icons.Rounded.AccessTime, "Clock", "Small clock at the top of the dome, drawn by OpenDash",
                onClick = { set { it.copy(ownStatusStrip = !it.ownStatusStrip) } }) {
                Switch(o.ownStatusStrip, { v -> set { it.copy(ownStatusStrip = v) } })
            }
            AaDivider()
            val launches = listOf("maps", "media", "none")
            AaChoice("Open on connect", "Shown full screen when Android Auto starts", Icons.Rounded.OpenInNew,
                listOf("Maps", "Music", "Nothing"), launches.indexOf(o.launch).coerceAtLeast(0)) { i -> set { it.copy(launch = launches[i]) } }
        }

        AaSectionTitle("Joystick")
        AaCard {
            AaListRow(Icons.Rounded.Gamepad, "Keep joystick alive", "Arrow in the dash's turn circle so the joystick keeps working",
                onClick = { set { it.copy(keepJoystickAlive = !it.keepJoystickAlive) } }) {
                Switch(o.keepJoystickAlive, { v -> set { it.copy(keepJoystickAlive = v) } })
            }
            AaDivider()
            AaListRow(Icons.Rounded.ZoomIn, "Zoom",
                if (o.zoomIn.isNotBlank()) "Taps Maps' zoom buttons at ${o.zoomIn} / ${o.zoomOut}"
                else if (o.layout == AaLayoutMode.CLASSIC) "Taps Maps' zoom buttons (measured spots)"
                else "Turns Android Auto's rotary wheel. Tap to set button spots instead",
                onClick = { zoomDialog = true })
        }

        AaSectionTitle("Advanced")
        AaCard {
            AaListRow(Icons.Rounded.CameraAlt, "Save Android Auto frame", "The full 800x480 picture, to measure button spots", onClick = {
                vm.captureAndroidAutoFrame { p -> Toast.makeText(ctx, p?.let { "Saved: $it" } ?: "No Android Auto picture yet", Toast.LENGTH_LONG).show() }
            })
            AaDivider()
            AaListRow(Icons.Rounded.Lan, "Head unit server port", "${o.husPort}", onClick = { portDialog = true })
            AaDivider()
            AaListRow(Icons.Rounded.TwoWheeler, "Apply changes now", "Restarts Android Auto on the dash", onClick = { vm.restartAndroidAuto() })
        }

        AaSectionTitle("Mode")
        AaCard {
            AaListRow(Icons.Rounded.QuestionMark, "Ask when the app opens",
                if (ask) "Choose OpenDash map or Android Auto each time" else "Off: opens the last mode used",
                onClick = { AaSettings.setAskOnLaunch(!ask) }) { Switch(ask, { AaSettings.setAskOnLaunch(it) }) }
            AaDivider()
            AaListRow(Icons.Rounded.Map, "Switch to OpenDash map", "OpenDash's own map, routes and garage", onClick = {
                AaSettings.setMode(StreamMode.LEGACY)
            })
        }

        AaSectionTitle("Phone setup (once)")
        AaCard {
            Column(Modifier.padding(16.dp)) {
                listOf(
                    "1. Android Auto settings: tap Version ten times to turn on developer mode.",
                    "2. ⋮ → Developer settings → Start head unit server. Again after each phone restart.",
                    "3. For the edge-to-edge look, join the Android Auto beta (18.3+, Google Maps 26.41+).",
                    "4. Set Android Auto's driver seat to the seat chosen above.",
                ).forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)) }
            }
        }
    }

    if (zoomDialog) {
        var zin by remember { mutableStateOf(o.zoomIn) }
        var zout by remember { mutableStateOf(o.zoomOut) }
        val valid = (zin.isBlank() && zout.isBlank()) || (AaOptions.parsePoint(zin) != null && AaOptions.parsePoint(zout) != null)
        AlertDialog(
            onDismissRequest = { zoomDialog = false },
            title = { Text("Zoom button spots") },
            text = {
                Column {
                    Text("x,y in Android Auto's 800x480 picture (use Save Android Auto frame). Leave both blank to zoom with the rotary wheel.",
                        style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(zin, { zin = it }, label = { Text("Zoom in") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(zout, { zout = it }, label = { Text("Zoom out") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (!valid) Text("Use two numbers like 204,313 inside 800x480.", color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = { TextButton({ if (valid) { set { it.copy(zoomIn = zin.trim(), zoomOut = zout.trim()) }; zoomDialog = false } }) { Text("Save") } },
            dismissButton = { TextButton({ zoomDialog = false }) { Text("Cancel") } },
        )
    }

    if (portDialog) {
        var port by remember { mutableStateOf(o.husPort.toString()) }
        val p = port.toIntOrNull()
        val valid = p != null && p in 1..65535
        AlertDialog(
            onDismissRequest = { portDialog = false },
            title = { Text("Head unit server port") },
            text = {
                Column {
                    OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Port (default 5277)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (!valid) Text("Enter a port from 1 to 65535.", color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = { TextButton({ if (valid) { set { it.copy(husPort = p!!) }; portDialog = false } }) { Text("Save") } },
            dismissButton = { TextButton({ portDialog = false }) { Text("Cancel") } },
        )
    }
}
