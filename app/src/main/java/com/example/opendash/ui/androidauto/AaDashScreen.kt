package com.example.opendash.ui.androidauto

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.opendash.aa.AaController
import com.example.opendash.viewmodel.ConnStage
import com.example.opendash.viewmodel.DashViewModel

/** Share of the round dash covered by the 526x300 video (the rest is the cluster's own UI). */
private const val VIDEO_BAND = 0.58f

/** Dash view of the Android Auto mode: the exact frame sent to the dash, state, joystick help. */
@Composable
internal fun AaDashScreen(vm: DashViewModel) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsState()
    val aaState by vm.androidAutoState.collectAsState()
    val frame by vm.previewFrame.collectAsState()
    val aaLog by vm.androidAutoLog.collectAsState()
    val hus = rememberHusRunning()
    val connect = rememberDashConnect(vm)
    val dashOn = ui.stage == ConnStage.STREAMING
    val dashBusy = ui.stage == ConnStage.WIFI || ui.stage == ConnStage.AUTH

    // Open the screen → try to connect once (turn off with the button).
    var tried by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!tried && (ui.stage == ConnStage.OFFLINE || ui.stage == ConnStage.ERROR)) { tried = true; connect() }
    }

    AaPage("Dash", trailing = {
        val running = dashOn || dashBusy
        Button(
            onClick = { if (running) vm.disconnect() else connect() },
            colors = if (running) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                     else ButtonDefaults.buttonColors(containerColor = AaAccent),
        ) { Text(if (running) "Turn off" else "Turn on") }
    }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape).background(Color(0xFF07090A))
                .border(6.dp, Color(0xFF16191C), CircleShape),
        ) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(VIDEO_BAND).align(Alignment.TopCenter)) {
                // Live Android Auto picture as the dash gets it, even before the dash connects.
                val f = frame
                if (f != null && aaState != null) Image(f.asImageBitmap(), "What the dash shows", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                else Text("Starting Android Auto…", color = Color(0xFF9AA3AD),
                    modifier = Modifier.align(Alignment.Center))
            }
            ui.speedKmh?.let {
                Text("$it km/h", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 56.dp))
            }
        }

        Spacer(Modifier.height(16.dp))
        AaCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Line("Dash", dashText(ui.stage, ui.errorMessage), if (dashOn) AaOk else if (dashBusy) AaBusy else null)
                Line("Head unit server", if (hus) "Running" else if (needsServer()) "Off" else "Off (self mode used)", if (hus) AaOk else null)
                Line("Android Auto", aaText(hus, aaState), if (aaState?.status == AaController.Status.RUNNING) AaOk else null)
                ui.lastButton?.let { Line("Joystick", it, null) }
                // Only after the server went silent, and only as a tip: on many phones Android Auto
                // is a core app with no battery setting.
                val restricted = androidx.compose.runtime.remember(aaState, hus) {
                    aaState?.message == "server silent" && com.example.opendash.aa.AaHeadUnitServer.isBatteryRestricted(context)
                }
                if (restricted) {
                    Text("Tip: Android may be pausing Android Auto. If its app info has a Battery option, set it to Unrestricted (some phones don't show one for Android Auto).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp))
                    FilledTonalButton(onClick = {
                        com.example.opendash.aa.AaHeadUnitServer.openAndroidAutoAppInfo(context)
                        android.widget.Toast.makeText(context, "Battery → Unrestricted", android.widget.Toast.LENGTH_LONG).show()
                    }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Open Android Auto app info") }
                }
                if (hus && aaState?.status == AaController.Status.WAITING) Text(
                    if (aaState?.message == "server silent") AA_SILENT_HINT else AA_BUSY_HINT,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp))
                if (!hus && needsServer()) FilledTonalButton(onClick = { startHeadUnitServer(context) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Icon(Icons.Rounded.PhoneAndroid, null); Spacer(Modifier.width(8.dp)); Text("Start head unit server")
                }
            }
        }

        AaSectionTitle("Connection log")
        AaCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                if (aaLog.isEmpty()) Text("Nothing yet. Android Auto starts when this mode is open.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                aaLog.takeLast(14).forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 1.dp))
                }
                if (aaLog.isNotEmpty()) Row(Modifier.padding(top = 6.dp)) {
                    androidx.compose.material3.TextButton(onClick = {
                        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("OpenDash Android Auto log",
                            (listOf("OpenDash ${com.example.opendash.BuildConfig.VERSION_NAME} Android Auto log") + aaLog).joinToString("\n")))
                        android.widget.Toast.makeText(context, "Log copied", android.widget.Toast.LENGTH_SHORT).show()
                    }) { Text("Copy log") }
                    androidx.compose.material3.TextButton(onClick = { vm.restartAndroidAuto() }) { Text("Retry now") }
                }
            }
        }

        AaSectionTitle("Joystick")
        AaCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                listOf(
                    "Up / Down" to "Zoom the map in / out",
                    "Press" to "Open the shortcuts bar",
                    "Left / Right" to "Move along the shortcuts bar",
                    "Press again" to "Open Maps, Music, Play/pause, Phone or Voice",
                ).forEach { (k, v) ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(k, fontWeight = FontWeight.Medium)
                        Text(v, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

/** Label keeps its width; a long value (an error, say) wraps under it instead of squeezing it. */
@Composable
private fun Line(label: String, value: String, dot: Color?) {
    val long = value.length > 28
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            if (dot != null) { AaStatusDot(dot); Spacer(Modifier.width(8.dp)) }
            Text(label, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            Spacer(Modifier.width(12.dp))
            if (!long) Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
        }
        if (long) Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 2.dp, start = if (dot != null) 16.dp else 0.dp))
    }
}
