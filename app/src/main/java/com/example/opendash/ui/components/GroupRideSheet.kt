package com.example.opendash.ui.components

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.opendash.data.GroupRide
import com.example.opendash.dash.nav.GeoPoint
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.*

/**
 * Group Ride dialog: start a ride (get a shareable 6-char code), join by code, and see
 * who's riding with you (name, speed, distance from you, staleness). Live positions ride
 * over a Supabase Realtime broadcast channel — see [GroupRide] for the transport.
 */
@Composable
fun GroupRideSheet(
    riderLat: Double?,
    riderLng: Double?,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val state by GroupRide.state.collectAsState()
    var nameField by remember(state.riderName) { mutableStateOf(state.riderName) }
    var codeField by remember(state.lastCode) { mutableStateOf("") }

    com.example.opendash.ui.screens.OSheet(onDismiss) {
        com.example.opendash.ui.screens.OSheetHead(
            "Group ride",
            when {
                state.active -> "Live location shared with your group"
                else -> "Ride together and see each other on the map"
            },
            onDismiss,
        )
        Spacer(Modifier.height(16.dp))
        when {
            !GroupRide.isConfigured -> Text(
                "Group rides need a free Supabase project. Add its URL and key in Settings → Map services.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.5.sp, fontFamily = AppFont, lineHeight = 19.sp,
            )

            state.connecting -> Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp)) {
                CircularProgressIndicator(color = Lime, strokeWidth = 2.5.dp, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text("Joining ${state.code}…", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontFamily = AppFont)
            }

            state.active -> ActiveRide(state, riderLat, riderLng) {
                val code = state.code ?: return@ActiveRide
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Join my OpenDash group ride: open the app, tap Group ride and enter code $code")
                }
                ctx.startActivity(Intent.createChooser(send, "Share ride code"))
            }

            else -> {
                // Rides never expire: offer the last one back (your own or one you joined).
                state.lastCode?.let { last ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Ink)
                            .clickable { GroupRide.setRiderName(nameField); GroupRide.joinRide(last) }
                            .padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Rejoin last ride", color = OnInkMuted, fontSize = 12.sp, fontFamily = AppFont)
                            Text(last, color = Lime, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                                fontFamily = GeistMonoFamily, letterSpacing = 4.sp)
                        }
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(44.dp).clip(CircleShape).background(Lime)) {
                            Icon(OpenDashIcons.GroupRide, null, tint = Ink, modifier = Modifier.size(20.dp))
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
                com.example.opendash.ui.screens.FieldLabel("Your name")
                com.example.opendash.ui.screens.InputBox(nameField, { nameField = it.take(20) }, "Shown to other riders")
                Spacer(Modifier.height(16.dp))
                com.example.opendash.ui.screens.LimePill("Start a new ride", OpenDashIcons.GroupRide, Modifier.fillMaxWidth(), fill = true) {
                    GroupRide.setRiderName(nameField); GroupRide.createRide()
                }
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    Text("  or join a ride  ", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont)
                    Box(Modifier.weight(1f).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                }
                Spacer(Modifier.height(14.dp))
                com.example.opendash.ui.screens.FieldLabel("Ride code")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        com.example.opendash.ui.screens.InputBox(codeField, { codeField = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(6) }, "6 letters")
                    }
                    Spacer(Modifier.width(10.dp))
                    com.example.opendash.ui.screens.PillButton("Join", Modifier.width(96.dp).height(52.dp), dark = true,
                        enabled = codeField.length == 6) {
                        GroupRide.setRiderName(nameField); GroupRide.joinRide(codeField)
                    }
                }
                state.error?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, color = Color(0xFFD64545), fontSize = 12.5.sp, fontFamily = AppFont)
                }
            }
        }
    }
}

@Composable
private fun ActiveRide(
    state: GroupRide.State,
    riderLat: Double?,
    riderLng: Double?,
    onShare: () -> Unit,
) {
    var removing by remember { mutableStateOf<GroupRide.Peer?>(null) }
    removing?.let { peer ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${peer.name}?", fontFamily = AppFont) },
            text = { Text("They leave this ride and disappear from everyone's map and dash.", fontFamily = AppFont) },
            confirmButton = { androidx.compose.material3.TextButton({ GroupRide.removeRider(peer.id); removing = null }) {
                Text("Remove", color = Color(0xFFD64545), fontFamily = AppFont) } },
            dismissButton = { androidx.compose.material3.TextButton({ removing = null }) { Text("Cancel", fontFamily = AppFont) } },
        )
    }
    Column(Modifier.fillMaxWidth()) {
        // Code card: ink, big lime mono code, share button.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Ink)
                .padding(start = 18.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (state.isOwner) "Ride code · you host" else "Ride code", color = OnInkMuted, fontSize = 12.sp, fontFamily = AppFont)
                Text(state.code.orEmpty(), color = Lime, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    fontFamily = GeistMonoFamily, letterSpacing = 6.sp)
            }
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp).clip(CircleShape)
                .background(Lime).clickable(onClick = onShare)) {
                Icon(OpenDashIcons.Share, "Share code", tint = Ink, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
        com.example.opendash.ui.screens.FieldLabel(if (state.peers.isEmpty()) "Riders" else "Riders · ${state.peers.size}")
        // Capped + scrolls inside, so "Leave ride" below always stays on screen.
        Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).verticalScroll(rememberScrollState())) {
            if (state.peers.isEmpty()) {
                Text("No one yet. Share the code; riders appear here and on the map.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont,
                    modifier = Modifier.padding(16.dp))
            } else state.peers.forEachIndexed { i, peer ->
                if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp).clip(CircleShape)
                        .background(if (peer.isStale) MaterialTheme.colorScheme.surfaceContainerHighest else Lime)) {
                        Text(peer.name.take(1).uppercase(), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(peer.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium, fontFamily = AppFont)
                        val ago = (System.currentTimeMillis() - peer.updatedAtMs) / 1000
                        Text(
                            when {
                                peer.isStale && ago >= 60 -> "Last seen ${ago / 60} min ago"
                                peer.isStale -> "Last seen ${ago}s ago"
                                else -> "${peer.speedKmh} km/h"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont,
                        )
                    }
                    if (!peer.isStale && riderLat != null && riderLng != null) {
                        val d = GeoPoint.distMeters(GeoPoint(riderLat, riderLng), GeoPoint(peer.lat, peer.lng))
                        Text(if (d >= 1000) "%.1f km".format(d / 1000) else "${d.toInt()} m",
                            color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                    }
                    if (state.isOwner) {
                        Spacer(Modifier.width(6.dp))
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp).clip(CircleShape)
                            .clickable { removing = peer }) {
                            Icon(androidx.compose.material.icons.Icons.Rounded.PersonRemove, "Remove ${peer.name}",
                                tint = Color(0xFFD64545), modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        com.example.opendash.ui.screens.PillButton("Leave ride", Modifier.fillMaxWidth().height(52.dp), dark = false,
            textColor = Color(0xFFD64545)) { GroupRide.leaveRide() }
        Text("Leaving only removes you. The code keeps working, so you can rejoin any time.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = AppFont,
            modifier = Modifier.padding(top = 8.dp, start = 4.dp))
    }
}
