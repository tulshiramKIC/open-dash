package com.example.opendash.dash

import android.companion.AssociationRequest
import android.companion.CompanionDeviceManager
import android.companion.WifiDeviceFilter
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.wifi.ScanResult
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.example.opendash.util.DebugLog
import java.util.regex.Pattern

/**
 * One-time pairing of the dash as an Android *companion device* (Wi-Fi). Once associated,
 * a WifiNetworkSpecifier naming the dash's exact SSID + BSSID is approved by the system
 * without the "Connect to RE_…?" prompt, and the app gets background run/data allowances.
 * Android 8.0+ (associate), auto-approval on Android 10+.
 */
object DashCompanion {
    private const val TAG = "DashCompanion"

    fun supported(ctx: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            ctx.packageManager.hasSystemFeature("android.software.companion_device_setup")

    @Suppress("DEPRECATION")
    fun isPaired(ctx: Context): Boolean {
        if (!supported(ctx)) return false
        val cdm = ctx.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= 33) cdm.myAssociations.isNotEmpty() else cdm.associations.isNotEmpty()
        }.getOrDefault(false)
    }

    /** Ask the system to show its "pair with RE_…" chooser. [onChooser] gets the IntentSender
     *  to launch for result; [onError] a short reason. */
    fun pair(ctx: Context, prefix: String, onChooser: (IntentSender) -> Unit, onError: (String) -> Unit) {
        if (!supported(ctx)) { onError("Pairing isn't supported on this phone"); return }
        val cdm = ctx.getSystemService(CompanionDeviceManager::class.java) ?: run { onError("Pairing unavailable"); return }
        val filter = WifiDeviceFilter.Builder()
            .setNamePattern(Pattern.compile("^" + Pattern.quote(prefix) + ".*"))
            .build()
        val request = AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(false).build()
        val cb = object : CompanionDeviceManager.Callback() {
            @Deprecated("API < 33")
            override fun onDeviceFound(chooserLauncher: IntentSender) = onChooser(chooserLauncher)
            override fun onAssociationPending(intentSender: IntentSender) = onChooser(intentSender)
            override fun onFailure(error: CharSequence?) {
                DebugLog.w(TAG) { "Pairing failed: $error" }
                onError(error?.toString() ?: "Dash not found. Is the bike on?")
            }
        }
        runCatching { cdm.associate(request, cb, Handler(Looper.getMainLooper())) }
            .onFailure { onError(it.message ?: "Pairing failed") }
    }

    /** Pull (ssid, bssid) out of the chooser's result intent. */
    @Suppress("DEPRECATION")
    fun result(data: Intent?): Pair<String, String>? {
        val scan: ScanResult? = data?.let {
            if (Build.VERSION.SDK_INT >= 33) it.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE, ScanResult::class.java)
            else it.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE)
        }
        val ssid = scan?.SSID?.trim('"').orEmpty()
        val bssid = scan?.BSSID.orEmpty()
        DebugLog.i(TAG) { "Paired: ssid=${if (ssid.isBlank()) "?" else ssid.take(3) + "…"} bssid=${if (bssid.isBlank()) "?" else "set"}" }
        return if (ssid.isBlank()) null else ssid to bssid
    }
}
