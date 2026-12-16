package com.example.opendash.ui.androidauto

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TwoWheeler
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.opendash.viewmodel.DashViewModel

/** The three screens of the Android Auto mode. */
internal enum class AaTab(val label: String) { HOME("Home"), DASH("Dash"), SETTINGS("Settings") }

/**
 * Android Auto mode as its own app inside OpenDash: own screens (Home, Dash, Settings), own
 * bottom bar, plain Material 3. From OpenDash it only uses the dash link ([DashViewModel]:
 * Wi-Fi, pairing, auth, RTP), which both modes need.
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
    val current = AaTab.entries[tab]
    BackHandler(enabled = current != AaTab.HOME) { tab = AaTab.HOME.ordinal }

    Scaffold(
        bottomBar = {
            NavigationBar {
                AaTab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = t == current,
                        onClick = { tab = t.ordinal },
                        icon = {
                            Icon(when (t) {
                                AaTab.HOME -> Icons.Rounded.Home
                                AaTab.DASH -> Icons.Rounded.TwoWheeler
                                AaTab.SETTINGS -> Icons.Rounded.Settings
                            }, null)
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (current) {
                AaTab.HOME -> AaHomeScreen(dashViewModel, onOpen = { tab = it.ordinal })
                AaTab.DASH -> AaDashScreen(dashViewModel)
                AaTab.SETTINGS -> AaSettingsScreen(dashViewModel)
            }
        }
    }
}
