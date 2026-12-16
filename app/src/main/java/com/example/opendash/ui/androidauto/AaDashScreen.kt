package com.example.opendash.ui.androidauto

import androidx.compose.foundation.Image
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.TwoWheeler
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
    val hus = rememberHusRunning()
    val connect = rememberDashConnect(vm)
    val dashOn = ui.stage == ConnStage.STREAMING
    val dashBusy = ui.stage == ConnStage.WIFI || ui.stage == ConnStage.AUTH

    // No auto-connect on opening this tab: it asked Android to join the bike's Wi-Fi every time (Wi-Fi screen
    // when the bike is off). Turn on connects; a paired bike still connects by itself when it is switched on.

    AaPage("Dash", trailing = {
        val running = dashOn || dashBusy
        // OpenDash's own pill (as on Home's "Connect dash"): label + lime circle; the circle goes red to turn off.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { if (running) vm.disconnect() else connect() }
                .padding(start = 18.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
        ) {
            Text(
                // The state, not the action: "Streaming" while the dash shows Android Auto. The red ✕ beside it
                // is the off switch.
                when { dashOn -> "Streaming"; dashBusy -> "Connecting"; else -> "Turn on" },
                color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                fontFamily = com.example.opendash.ui.theme.AppFont,
            )
            Spacer(Modifier.width(12.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(38.dp).clip(CircleShape)
                    .background(if (running) MaterialTheme.colorScheme.error else com.example.opendash.ui.theme.Lime),
            ) {
                Icon(
                    if (running) com.example.opendash.ui.OpenDashIcons.X else com.example.opendash.ui.OpenDashIcons.Power,
                    null, tint = if (running) MaterialTheme.colorScheme.onError else com.example.opendash.ui.theme.Ink,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape).background(Color(0xFF07090A))
                .border(6.dp, Color(0xFF16191C), CircleShape),
        ) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(VIDEO_BAND).align(Alignment.TopCenter)) {
                // Live Android Auto picture as the dash gets it, even before the dash connects.
                val f = frame
                val live = aaState?.status == AaController.Status.RUNNING
                if (f != null && live) Image(f.asImageBitmap(), "What the dash shows",
                    Modifier.fillMaxSize().aaTouch(vm), contentScale = ContentScale.FillBounds)
                else AaConnecting(Modifier.align(Alignment.Center), onRetry = { vm.retryAndroidAuto() })
            }
            // The bike's own band under the video (drawn by the dash, not by us): shown so the phone
            // view matches the real dome — the music strip, then the gear/speed pill.
            BikeBand(vm, ui.speedKmh, Modifier.align(Alignment.TopCenter))
        }

        Spacer(Modifier.height(16.dp))
        // Three status tiles: what is connected at a glance.
        val aaOn = aaState?.status == AaController.Status.RUNNING
        val aaBusy = aaState?.status == AaController.Status.CONNECTING || aaState?.status == AaController.Status.STARTING
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            StatusTile(Icons.Rounded.TwoWheeler, "Dash",
                when { dashOn -> "Streaming"; dashBusy -> "Connecting"; ui.stage == ConnStage.ERROR -> "Not found"; else -> "Off" },
                when { dashOn -> TileState.OK; dashBusy -> TileState.BUSY; else -> TileState.OFF }, Modifier.weight(1f))
            StatusTile(Icons.Rounded.Dns, "Server",
                if (hus) "Running" else "Off",
                if (hus) TileState.OK else TileState.OFF, Modifier.weight(1f))
            StatusTile(Icons.Rounded.PhoneAndroid, "Android Auto",
                if (aaOn) "Connected" else aaText(hus, aaState),
                when { aaOn -> TileState.OK; aaBusy -> TileState.BUSY; else -> TileState.OFF }, Modifier.weight(1f))
        }
        // The dash's error in full (the tile only says "Not found"), on one quiet line.
        if (!dashOn && !dashBusy) ui.errorMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp))
        }
        // Tips and actions only when there is something to do.
        val needHelp = (hus && aaState?.status == AaController.Status.WAITING) || (!hus && needsServer()) || ui.lastButton != null
        if (needHelp) {
            Spacer(Modifier.height(10.dp))
            AaCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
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
        }

        AaSectionTitle("Joystick")
        AaCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                listOf(
                    "Up / Down" to "Zoom the map in / out",
                    "Left / Right" to "Previous / next track",
                    "Press" to "Menu mode: the joystick moves through Android Auto, press selects (8 s idle: back to the map)",
                    "Incoming call" to "Press answers, Left declines or hangs up",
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


/**
 * Sends the finger on the preview to Android Auto as touches: the preview is the dash's 526x300 frame,
 * stretched to this box, so a point scales straight back to dash pixels. Moves are sent at most every
 * ~30 ms so a drag pans the map without flooding the input channel.
 */
private fun Modifier.aaTouch(vm: DashViewModel): Modifier = pointerInput(vm) {
    fun dx(px: Float) = (px / size.width * 526f).coerceIn(0f, 525f)
    fun dy(py: Float) = (py / size.height * 300f).coerceIn(0f, 299f)
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        var last = down.position
        vm.touchAndroidAuto(0, dx(last.x), dy(last.y))
        var lastSent = System.currentTimeMillis()
        while (true) {
            val ev = awaitPointerEvent()
            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
            last = c.position
            c.consume()
            if (!c.pressed) break
            val now = System.currentTimeMillis()
            if (now - lastSent >= 30) { vm.touchAndroidAuto(2, dx(last.x), dy(last.y)); lastSent = now }
        }
        vm.touchAndroidAuto(1, dx(last.x), dy(last.y))
    }
}


/** A stand-in for the dash's own music strip and speed pill, below the 526x300 video. */
@Composable
private fun BikeBand(vm: DashViewModel, speedKmh: Int?, modifier: Modifier) {
    val playing by vm.nowPlaying.collectAsState()
    Column(modifier.fillMaxSize()) {
        Spacer(Modifier.fillMaxHeight(VIDEO_BAND))
        Row(
            Modifier.fillMaxWidth().fillMaxHeight(0.26f).background(Color(0xFF8A7F45)).padding(horizontal = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(playing?.title ?: "No music", color = Color.White, maxLines = 1,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("\u23EE   ${if (playing?.isPlaying == true) "\u23F8" else "\u25B6"}   \u23ED", color = Color.White,
                style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            Text("ODO", color = Color(0xFF9AA3AD), style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.width(24.dp))
            Row(
                Modifier.border(2.dp, Color(0xFF8A7F45), CircleShape).padding(horizontal = 18.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${speedKmh ?: 0}", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(4.dp))
                Text("km/h", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}


/**
 * Connecting: three dots that rise in turn and the word "Connecting", nothing else. Only if it is still not
 * connected after 25 s does a one-line hint appear under it.
 */
@Composable
private fun AaConnecting(modifier: Modifier, onRetry: () -> Unit) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "aaConnecting")
    val phase by t.animateFloat(0f, 3f, androidx.compose.animation.core.infiniteRepeatable(
        androidx.compose.animation.core.tween(1200, easing = androidx.compose.animation.core.LinearEasing)), label = "dots")
    var slow by remember { mutableStateOf(false) }
    var round by remember { mutableStateOf(0) }   // Retry starts the 25 s wait again
    LaunchedEffect(round) { slow = false; kotlinx.coroutines.delay(25_000); slow = true }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom,
            modifier = Modifier.height(28.dp)) {
            repeat(3) { i ->
                // Each dot rises for a third of the cycle, one after another.
                val d = ((phase - i + 3f) % 3f)
                val lift = if (d < 1f) kotlin.math.sin(d * Math.PI).toFloat() else 0f
                Box(Modifier.padding(bottom = (lift * 12).dp).size(10.dp).clip(CircleShape)
                    .background(com.example.opendash.ui.theme.Lime.copy(alpha = 0.45f + 0.55f * lift)))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Connecting", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (slow) {
            Text("Taking longer than usual: check Android Auto's head unit server is on",
                color = Color(0xFF9AA3AD), style = MaterialTheme.typography.bodySmall,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp, start = 40.dp, end = 40.dp))
            Text("Retry", color = com.example.opendash.ui.theme.Ink, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 10.dp).clip(CircleShape).background(com.example.opendash.ui.theme.Lime)
                    .clickable { round++; onRetry() }.padding(horizontal = 18.dp, vertical = 8.dp))
        }
    }
}

private enum class TileState { OK, BUSY, OFF }

/** One status tile: icon in a state-coloured circle, the name, and a short state. */
@Composable
private fun StatusTile(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, state: String,
                       st: TileState, modifier: Modifier) {
    val tint = when (st) { TileState.OK -> AaOk; TileState.BUSY -> AaBusy; TileState.OFF -> Color(0xFF6B7178) }
    Column(
        modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 12.dp, vertical = 14.dp),
    ) {
        Box(contentAlignment = Alignment.Center,
            modifier = Modifier.size(40.dp).clip(CircleShape).background(tint.copy(alpha = 0.18f))) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, softWrap = false)
        Text(state, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2, lineHeight = 18.sp)
    }
}
