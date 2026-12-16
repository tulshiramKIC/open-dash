package com.example.opendash.ui.androidauto

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.Ink
import com.example.opendash.ui.theme.InkCard
import com.example.opendash.ui.theme.InkCardHi
import com.example.opendash.ui.theme.Lime
import com.example.opendash.ui.theme.OnInk
import com.example.opendash.viewmodel.DashViewModel

/** The three screens of the Android Auto mode. */
internal enum class AaTab(val label: String) { HOME("Home"), DASH("Dash"), SETTINGS("Settings") }

/**
 * Android Auto mode as its own app inside OpenDash: own screens (Home, Dash, Settings) under
 * OpenDash's floating dock. From OpenDash it only uses the dash link ([DashViewModel]: Wi-Fi,
 * pairing, auth, RTP), the hero card and the dock's look.
 */
@Composable
fun AndroidAutoApp(dashViewModel: DashViewModel = viewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(AaTab.HOME.ordinal) }
    // While this mode is on screen, Android Auto runs: live preview in the dome, and
    // Android Auto lists OpenDash as a connected head unit. Stops when the app goes away.
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            dashViewModel.startAndroidAutoPreview()
            try { kotlinx.coroutines.awaitCancellation() } finally { dashViewModel.stopAndroidAutoPreview() }
        }
    }
    // Self mode needs OpenDash's visible screen to open Android Auto's startup screen.
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    // First time in Android Auto mode: the same Bike setup checklist (permissions, battery, pairing) as map mode.
    val setupCtx = androidx.compose.ui.platform.LocalContext.current
    var firstSetup by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(!com.example.opendash.ui.screens.BikeSetup.shownOnce(setupCtx) ||
            com.example.opendash.ui.screens.BikeSetup.doneCount(setupCtx, dashViewModel) < com.example.opendash.ui.screens.BikeSetup.TOTAL - 1)
    }
    if (firstSetup) com.example.opendash.ui.screens.BikeSetupSheet(dashViewModel) {
        com.example.opendash.ui.screens.BikeSetup.markShown(setupCtx); firstSetup = false
    }

    androidx.compose.runtime.DisposableEffect(activity) {
        com.example.opendash.aa.AaSelfMode.host = activity
        onDispose { if (com.example.opendash.aa.AaSelfMode.host === activity) com.example.opendash.aa.AaSelfMode.host = null }
    }
    val current = AaTab.entries[tab]
    BackHandler(enabled = current != AaTab.HOME) { tab = AaTab.HOME.ordinal }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Screens end above the floating dock.
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(bottom = 84.dp)) {
            when (current) {
                AaTab.HOME -> AaHomeScreen(dashViewModel, onOpen = { tab = it.ordinal })
                AaTab.DASH -> AaDashScreen(dashViewModel)
                AaTab.SETTINGS -> AaSettingsScreen(dashViewModel)
            }
        }
        // Same fade and floating dock as the OpenDash map mode.
        Box(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter).height(140.dp).background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.45f to MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                    1f to MaterialTheme.colorScheme.background,
                ),
            ),
        )
        AaDock(current, onSelect = { tab = it.ordinal },
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp))
    }
}

/** OpenDash's floating dock: ink pill, round tabs, the open one lime. */
@Composable
private fun AaDock(current: AaTab, onSelect: (AaTab) -> Unit, modifier: Modifier) {
    Row(
        modifier = modifier.clip(CircleShape).background(InkCard).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(21.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AaTab.entries.forEach { t ->
            val active = t == current
            val bg by animateColorAsState(if (active) Lime else InkCardHi, tween(220), label = "aaDockBg")
            val fg by animateColorAsState(if (active) Ink else OnInk, tween(220), label = "aaDockFg")
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(50.dp).clip(CircleShape).background(bg)
                    .clickable { onSelect(t) }.semantics { contentDescription = t.label },
            ) {
                Icon(when (t) {
                    AaTab.HOME -> OpenDashIcons.Home
                    AaTab.DASH -> OpenDashIcons.Motor
                    AaTab.SETTINGS -> OpenDashIcons.Gear
                }, null, tint = fg, modifier = Modifier.size(22.dp))
            }
        }
    }
}
