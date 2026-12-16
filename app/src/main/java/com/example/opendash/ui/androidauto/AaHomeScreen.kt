package com.example.opendash.ui.androidauto

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.rounded.TwoWheeler
import androidx.compose.material3.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.opendash.aa.AaController
import com.example.opendash.data.VehicleStore
import com.example.opendash.ui.screens.HeroCard
import com.example.opendash.ui.theme.AppFont
import com.example.opendash.ui.theme.Ink
import com.example.opendash.viewmodel.ConnStage
import com.example.opendash.viewmodel.ConnectionState
import com.example.opendash.viewmodel.DashViewModel
import com.example.opendash.viewmodel.GarageViewModel

/**
 * Home of the Android Auto mode: OpenDash's bike hero card on its own, filling the screen,
 * with the same pills and Connect dash button, plus an Android Auto (head unit server) pill.
 */
@Composable
internal fun AaHomeScreen(vm: DashViewModel, onOpen: (AaTab) -> Unit, garageViewModel: GarageViewModel = viewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsState()
    val aaState by vm.androidAutoState.collectAsState()
    val garage by garageViewModel.ui.collectAsState()
    val garageOn by com.example.opendash.data.NavSettings.garageEnabled.collectAsState()
    val vehicles by VehicleStore.vehicles.collectAsState()
    val activeId by VehicleStore.activeVehicleId.collectAsState()
    val vehicle = remember(vehicles, activeId) { VehicleStore.activeVehicle() }
    val hus = rememberHusRunning()
    val connect = rememberDashConnect(vm)

    val conn = when (ui.stage) {
        ConnStage.STREAMING -> ConnectionState.Connected
        ConnStage.WIFI, ConnStage.AUTH -> ConnectionState.Searching
        else -> ConnectionState.Offline
    }
    val pulse = rememberInfiniteTransition(label = "aaPulse")
    val pulseAlpha by pulse.animateFloat(1f, 0.3f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "aaPulseAlpha")

    Box(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 12.dp)) {
        HeroCard(
            title = vehicle.title,
            profileIcon = vehicle.profileIcon,
            conn = conn,
            odometerKm = 0,   // no km pill in Android Auto mode
            pulseAlpha = pulseAlpha,
            onConnect = {
                when (conn) {
                    ConnectionState.Connected, ConnectionState.Searching -> onOpen(AaTab.DASH)
                    ConnectionState.Offline -> { if (!hus && needsServer()) startHeadUnitServer(context); connect() }
                }
            },
            modifier = Modifier.fillMaxSize(),
            tall = true,
        ) {
            // Android Auto's status: bottom-left, level with Connect dash (the km pill is gone).
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 190.dp, bottom = 14.dp),   // same bottom as Connect dash
            ) {
                AaPill(
                    label = aaText(hus, aaState),
                    dot = when {
                        aaState?.status == AaController.Status.RUNNING -> AaOk
                        hus -> AaBusy
                        else -> Color(0xFF8A8A90)
                    },
                    onClick = if (hus || !needsServer()) null else ({ startHeadUnitServer(context) }),
                    modifier = Modifier,
                )
                if (!hus && needsServer()) StartServerChip { startHeadUnitServer(context) }
            }
            ui.pendingPairingSsid?.let { ssid ->
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = 128.dp).fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.92f)).padding(14.dp),
                ) {
                    Text("Pair with this dash?", color = Ink, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                    Text(ssid, color = Ink.copy(alpha = 0.6f), fontSize = 13.sp, fontFamily = AppFont)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        OutlinedButton(onClick = { vm.rejectDiscoveredDash() }) { Text("Cancel") }
                        Button(onClick = { vm.confirmDiscoveredDash() }) { Text("Pair") }
                    }
                }
            }
        }
    }
}

/** Ink chip with a lime arrow, like the hero card's Connect dash button, smaller. */
@Composable
private fun StartServerChip(onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clip(CircleShape).background(Ink).clickable(onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Text("Start server", color = com.example.opendash.ui.theme.OnInk, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
        Spacer(Modifier.width(8.dp))
        Box(contentAlignment = Alignment.Center,
            modifier = Modifier.size(22.dp).clip(CircleShape).background(com.example.opendash.ui.theme.Lime)) {
            androidx.compose.material3.Icon(com.example.opendash.ui.OpenDashIcons.CaretDoubleRight, null,
                tint = Ink, modifier = Modifier.size(12.dp))
        }
    }
}

/** White pill matching the hero card's dash status pill. */
@Composable
private fun AaPill(label: String, dot: Color, onClick: (() -> Unit)?, modifier: Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.85f))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .height(48.dp)
            .padding(horizontal = 16.dp),
    ) {
        // Android Auto shown as a bike (this is a bike app) + one-line status; no dot. Longer words get a smaller
        // size so "Connecting" never wraps or runs into Connect dash.
        Icon(androidx.compose.material.icons.Icons.Rounded.TwoWheeler, "Android Auto", tint = Ink,
            modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = Ink, fontSize = if (label.length > 9) 12.sp else 14.sp, fontWeight = FontWeight.SemiBold,
            fontFamily = AppFont, maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
