package com.example.opendash.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.dash.nav.ManeuverType
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.*
import kotlinx.coroutines.delay

/**
 * Floating "now navigating" mini-player, above the dock on every tab except Navigate / Dash
 * view (those already show full guidance). Next turn + street, destination · km · arrival,
 * a progress line, a two-tap Stop. Tap opens the map; swipe down hides it until the next turn.
 */
@Composable
fun NavMiniBar(
    maneuverType: ManeuverType?,
    nextTurnM: Double?,
    instruction: String?,
    destination: String?,
    remainingKm: Double?,
    etaMinutes: Int?,
    totalKm: Double?,
    onOpen: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Swipe-down hides it until the instruction changes (the next turn).
    var hiddenFor by remember { mutableStateOf<String?>(null) }
    if (hiddenFor != null && hiddenFor == (instruction ?: "")) return
    var confirmStop by remember { mutableStateOf(false) }
    LaunchedEffect(confirmStop) { if (confirmStop) { delay(3_000); confirmStop = false } }

    val progress by animateFloatAsState(
        if (totalKm != null && totalKm > 0 && remainingKm != null) (1 - remainingKm / totalKm).toFloat().coerceIn(0f, 1f) else 0f,
        label = "navProgress",
    )
    val turnDist = nextTurnM?.let { if (it >= 1000) "%.1f km".format(it / 1000) else "${(it / 10).toInt() * 10} m" }
    val eta = etaMinutes?.let {
        val c = java.util.Calendar.getInstance().apply { add(java.util.Calendar.MINUTE, it) }
        "%02d:%02d".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
    }
    val km = remainingKm?.let { if (it >= 10) "%.0f km".format(it) else "%.1f km".format(it) }

    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .shadow(14.dp, RoundedCornerShape(28.dp), clip = false)
            .clip(RoundedCornerShape(28.dp))
            .background(InkCard)
            .clickable(onClick = onOpen)
            .pointerInput(instruction) {
                var drag = 0f
                detectVerticalDragGestures(
                    onDragEnd = { if (drag > 60f) hiddenFor = instruction ?: ""; drag = 0f },
                ) { _, dy -> drag += dy }
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 12.dp)) {
            // Next turn: lime tile with the arrow and distance.
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Lime)
                    .padding(horizontal = 10.dp, vertical = 6.dp).widthIn(min = 52.dp)) {
                Icon(maneuverIcon(maneuverType), null, tint = Ink, modifier = Modifier.size(24.dp))
                if (turnDist != null) Text(turnDist, color = Ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont, maxLines = 1)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(instruction?.lineSequence()?.firstOrNull().orEmpty().ifBlank { "Follow the route" },
                    color = OnInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(destination, km, eta?.let { "arrive $it" }).joinToString(" · "),
                    color = OnInkMuted, fontSize = 13.sp, fontFamily = AppFont, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.width(8.dp))
            // Two-tap stop: first tap arms it (red "Stop?"), second within 3 s ends the route.
            Box(contentAlignment = Alignment.Center,
                modifier = Modifier.height(44.dp).widthIn(min = 44.dp).clip(CircleShape)
                    .background(if (confirmStop) androidx.compose.ui.graphics.Color(0xFFE5484D) else InkCardHi)
                    .clickable { if (confirmStop) { confirmStop = false; onStop() } else confirmStop = true }
                    .padding(horizontal = if (confirmStop) 14.dp else 0.dp)) {
                if (confirmStop) Text("Stop?", color = androidx.compose.ui.graphics.Color.White, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                else Icon(OpenDashIcons.X, "Stop navigation", tint = OnInk, modifier = Modifier.size(20.dp))
            }
        }
        // Route progress along the bottom edge.
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(InkCardHi))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(3.dp).background(Lime))
    }
}
