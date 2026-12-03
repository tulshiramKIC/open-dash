package com.example.opendash.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.opendash.dash.DashCompanion
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.AppFont
import com.example.opendash.viewmodel.DashViewModel

/** Everything a smooth, hands-off connection needs, as one tick list. */
object BikeSetup {
    fun notificationsOk(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    fun locationOk(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun batteryOk(ctx: Context) =
        (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

    fun doneCount(ctx: Context, vm: DashViewModel) =
        listOf(notificationsOk(ctx), locationOk(ctx), batteryOk(ctx), vm.isCompanionPaired).count { it }
    const val TOTAL = 4

    private const val PREFS = "bike_setup"
    fun shownOnce(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("shown", false)
    fun markShown(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("shown", true).apply()
}

@Composable
fun BikeSetupSheet(vm: DashViewModel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    // Re-check everything whenever we come back from a system screen.
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    var pairError by remember { mutableStateOf<String?>(null) }
    var autoOn by remember { mutableStateOf(vm.autoConnectEnabled) }

    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val pairLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        DashCompanion.result(r.data)?.let { (ssid, bssid) -> vm.onCompanionPaired(ssid, bssid); pairError = null }
            ?: run { if (r.resultCode != android.app.Activity.RESULT_CANCELED) pairError = "Pairing didn't finish. Try again" }
        tick++
    }

    @Suppress("UNUSED_EXPRESSION") tick   // read so the checks below recompute on resume
    val notif = BikeSetup.notificationsOk(ctx)
    val loc = BikeSetup.locationOk(ctx)
    val batt = BikeSetup.batteryOk(ctx)
    val paired = vm.isCompanionPaired

    OSheet(onDismiss) {
        OSheetHead("Bike setup", "${listOf(notif, loc, batt, paired).count { it }} of ${BikeSetup.TOTAL} done", onDismiss)
        Text("Do this once so OpenDash connects by itself and keeps the dash running with the screen off.",
            color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, lineHeight = 20.sp, fontFamily = AppFont,
            modifier = Modifier.padding(top = 10.dp, bottom = 12.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(vertical = 4.dp)) {
            SetupItem(OpenDashIcons.Bell, "Notifications", "Shows the ride status while the screen is off", notif) {
                if (Build.VERSION.SDK_INT >= 33) perms.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            SetupItem(OpenDashIcons.Pin, "Location", "For the map and turn-by-turn", loc) {
                perms.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            SetupItem(OpenDashIcons.Zap, "Don't stop in the background",
                "Stops battery saver from cutting the dash mid-ride", batt) {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
                }.onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
            }
            SetupItem(OpenDashIcons.Wifi, "Pair with your dash",
                if (DashCompanion.supported(ctx)) "Bike on, then pick the RE_ network. No more Wi-Fi prompts"
                else "Not supported on this phone", paired) {
                DashCompanion.pair(ctx, "RE_",
                    onChooser = { pairLauncher.launch(IntentSenderRequest.Builder(it).build()) },
                    onError = { pairError = it })
            }
        }
        pairError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 8.dp))
        }
        if (paired) {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Connect automatically", color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                    Text("When you switch the bike on", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont)
                }
                OdSwitch(autoOn) { autoOn = it; vm.setAutoConnect(it) }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun SetupItem(icon: ImageVector, title: String, sub: String, done: Boolean, onFix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(enabled = !done, onClick = onFix).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
            Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, lineHeight = 17.sp, fontFamily = AppFont)
        }
        Spacer(Modifier.width(8.dp))
        if (done) Icon(OpenDashIcons.CheckCircle, "Done", tint = Color(0xFF2E9E5B), modifier = Modifier.size(24.dp))
        else Text("Fix", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            fontFamily = AppFont, modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 12.dp, vertical = 6.dp))
    }
}
