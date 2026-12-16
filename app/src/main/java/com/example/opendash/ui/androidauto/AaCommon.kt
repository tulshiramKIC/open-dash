package com.example.opendash.ui.androidauto

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.opendash.aa.AaController
import com.example.opendash.aa.AaHeadUnitServer
import com.example.opendash.viewmodel.ConnStage
import com.example.opendash.viewmodel.DashViewModel
import kotlinx.coroutines.delay

/** Head unit server listening? Re-checked every 2 s while the screen is visible. */
@Composable
internal fun rememberHusRunning(): Boolean {
    var running by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { running = AaHeadUnitServer.isRunning(); delay(2_000) }
        }
    }
    return running
}

/** Connect to the dash, asking first for the permissions the dash Wi-Fi link needs. */
@Composable
internal fun rememberDashConnect(vm: DashViewModel): () -> Unit {
    val context = LocalContext.current
    val essential = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.NEARBY_WIFI_DEVICES)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }.toTypedArray()
    }
    val requested = remember {
        buildList {
            addAll(essential)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (essential.all { r[it] == true }) vm.connect()
    }
    return {
        val ok = essential.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        if (ok) vm.connect() else launcher.launch(requested)
    }
}

/** Opens Android Auto's settings (Android can't let other apps start the server itself). */
internal fun startHeadUnitServer(context: Context) {
    if (!AaHeadUnitServer.isAndroidAutoInstalled(context)) {
        Toast.makeText(context, "Android Auto isn't installed on this phone", Toast.LENGTH_LONG).show()
        return
    }
    if (AaHeadUnitServer.openAndroidAutoSettings(context)) {
        Toast.makeText(context, "Tap ⋮ (top right) → Start head unit server, then come back", Toast.LENGTH_LONG).show()
    }
}

internal fun dashText(stage: ConnStage, error: String?): String = when (stage) {
    ConnStage.STREAMING -> "Connected"
    ConnStage.WIFI, ConnStage.AUTH -> "Connecting"
    ConnStage.ERROR -> error ?: "Couldn't connect"
    ConnStage.OFFLINE -> "Off"
}

/** The head unit server is required only when the rider forces that connection method. */
internal fun needsServer(): Boolean = com.example.opendash.aa.AaSettings.options.value.connection == "server"

internal fun aaText(husRunning: Boolean, s: AaController.State?): String = when (s?.status) {
    AaController.Status.RUNNING -> "Connected"
    AaController.Status.CONNECTING, AaController.Status.STARTING -> "Connecting"
    AaController.Status.WAITING -> when {
        !husRunning && needsServer() -> "Server off"
        s.message == "server silent" -> "Not answering"
        s.message == "no call-in" -> "Waiting for Android Auto"
        else -> "Retrying"
    }
    else -> if (husRunning || !needsServer()) "Ready" else "Server off"
}

/** Shown when the server accepts the connection but never answers. */
internal const val AA_SILENT_HINT =
    "Android Auto's head unit server isn't answering. In Android Auto: ⋮ → Stop head unit server, then Start head unit server again. OpenDash reconnects by itself."

/** Shown when the server answers but Android Auto won't stay connected to OpenDash. */
internal const val AA_BUSY_HINT =
    "Android Auto takes one head unit at a time. Turn off REau or any other head unit app, then OpenDash connects by itself."
