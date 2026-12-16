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
import androidx.compose.material.icons.rounded.ContentCopy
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
    var showSetup by remember { mutableStateOf(false) }
    if (showSetup) com.example.opendash.ui.screens.BikeSetupSheet(vm) { showSetup = false }

    AaPage("Settings") {
        AaCard {
            // Same checklist as OpenDash map mode: one Fix button per permission / step.
            val setupDone = remember(showSetup) { com.example.opendash.ui.screens.BikeSetup.doneCount(ctx, vm) }
            val total = com.example.opendash.ui.screens.BikeSetup.TOTAL
            AaListRow(Icons.Rounded.TwoWheeler, "Bike setup",
                if (setupDone == total) "All set" else "$setupDone of $total done. Tap to fix",
                onClick = { showSetup = true },
                trailing = { AaStatusDot(if (setupDone == total) AaOk else MaterialTheme.colorScheme.error) })
            AaDivider()
            AaListRow(Icons.Rounded.PhoneAndroid, "Head unit server",
                if (hus) "Running · Android Auto: ${aaText(true, aaState)}" else "Off. Tap to open Android Auto, then ⋮ → Start head unit server",
                onClick = { startHeadUnitServer(ctx) }, trailing = { AaStatusDot(if (hus) AaOk else MaterialTheme.colorScheme.outline) })
            AaDivider()
            AaListRow(Icons.Rounded.TwoWheeler, "Dash", dashText(ui.stage, ui.errorMessage), trailing = {
                AaStatusDot(if (ui.stage == ConnStage.STREAMING) AaOk else MaterialTheme.colorScheme.outline)
            })
        }

        // Only what Android Auto's own settings don't cover. Layout, connection method, seat, theme and the
        // rest are fixed to what works on the dash (see AaSettings.init).
        AaSectionTitle("Picture on the dash")
        AaCard {
            val dpis = listOf(130, 150, 180)
            val capped = o.shape == AaSafeShape.AUTO && o.dpi > AaLayout.AUTO_MAX_DPI
            AaChoice("Text and button size",
                if (capped) "${o.dpi} dpi, Auto shape uses ${AaLayout.AUTO_MAX_DPI} to keep its bottom bar" else "${o.dpi} dpi",
                Icons.Rounded.TextFields,
                listOf("Small", "Medium", "Large"), dpis.indexOf(o.dpi).takeIf { it >= 0 } ?: 1) { i ->
                set { it.copy(dpi = dpis[i]) }; vm.restartAndroidAuto()   // a new size needs a new session
            }
            AaDivider()
            val shapes = listOf(AaSafeShape.WIDE, AaSafeShape.TALL, AaSafeShape.MAP, AaSafeShape.AUTO)
            AaChoice("Shape", when (o.shape) {
                AaSafeShape.WIDE -> "Wide: wider cards, side bar can get cramped"
                AaSafeShape.MAP -> "Map: Maps' turn card off the dash, OpenDash draws the turn"
                AaSafeShape.AUTO -> "Auto: the redesign's own layout, bottom bar with music, edges kept inside the glass"
                else -> "Tall: whole side bar fits, cards a bit narrower"
            }, Icons.Rounded.CropSquare, listOf("Wide", "Tall", "Map", "Auto"), shapes.indexOf(o.shape).takeIf { it >= 0 } ?: 2) { i ->
                set { it.copy(shape = shapes[i], safeTop = 0) }; vm.restartAndroidAuto()
            }
            AaDivider()
            AaListRow(Icons.Rounded.Gamepad, "Keep joystick alive", "Arrow in the dash's turn circle so the joystick keeps working",
                onClick = { set { it.copy(keepJoystickAlive = !it.keepJoystickAlive) } }) {
                Switch(o.keepJoystickAlive, { v -> set { it.copy(keepJoystickAlive = v) } })
            }
        }

        // The connection log, out of sight: one row that copies it, for when something drops.
        val aaLog by vm.androidAutoLog.collectAsState()
        AaCard {
            AaListRow(Icons.Rounded.ContentCopy, "Copy connection log",
                if (aaLog.isEmpty()) "Nothing logged yet" else "Last ${aaLog.size} events, to paste when reporting a drop",
                onClick = {
                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("OpenDash Android Auto log",
                        (listOf("OpenDash ${com.example.opendash.BuildConfig.VERSION_NAME} Android Auto log") + aaLog).joinToString("\n")))
                    Toast.makeText(ctx, "Log copied", Toast.LENGTH_SHORT).show()
                })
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
