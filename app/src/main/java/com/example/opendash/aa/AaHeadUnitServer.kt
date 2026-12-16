package com.example.opendash.aa

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.ServerSocket

/**
 * Android Auto's head unit server (Android Auto > Developer settings > Start head unit server).
 * Android doesn't let other apps start it, so OpenDash checks whether it is listening and opens
 * Android Auto's settings so the rider can start it there.
 */
object AaHeadUnitServer {
    const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"

    /**
     * True if Android Auto's head unit server is listening on [port]. Checked WITHOUT connecting:
     * a test connection looks like a head unit arriving and leaving, keeps the server busy, and a
     * real session that follows can then go unanswered. Instead OpenDash tries to claim the port;
     * Android refuses while the server listens there.
     */
    fun isListening(port: Int = AaSettings.options.value.husPort): Boolean = runCatching {
        ServerSocket().use {
            it.reuseAddress = false
            it.bind(InetSocketAddress(java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port))
        }
        false
    }.getOrElse { it is java.net.BindException }

    suspend fun isRunning(port: Int = AaSettings.options.value.husPort): Boolean = withContext(Dispatchers.IO) { isListening(port) }

    /** Android Auto's battery use is optimized/restricted: Android then freezes its projection
     *  process between sessions, and the server accepts a connection that nobody answers. */
    fun isBatteryRestricted(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        isAndroidAutoInstalled(context) && pm != null && !pm.isIgnoringBatteryOptimizations(ANDROID_AUTO_PACKAGE)
    }.getOrDefault(false)

    /** Android's app info page for Android Auto (Battery → Unrestricted lives there). */
    fun openAndroidAutoAppInfo(context: Context): Boolean = runCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$ANDROID_AUTO_PACKAGE"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    fun androidAutoVersion(context: Context): String? = runCatching {
        context.packageManager.getPackageInfo(ANDROID_AUTO_PACKAGE, 0).versionName
    }.getOrNull()

    fun isAndroidAutoInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(ANDROID_AUTO_PACKAGE, 0); true }.getOrDefault(false)

    /**
     * Opens Android Auto's own settings screen (where the ⋮ menu has "Start head unit server"),
     * falling back to Android's app-info page for Android Auto, which links to them.
     * Returns false if nothing could be opened.
     */
    fun openAndroidAutoSettings(context: Context): Boolean {
        val candidates = listOf(
            // Android Auto's settings screen (the ⋮ menu there has "Start head unit server").
            Intent().setComponent(ComponentName(ANDROID_AUTO_PACKAGE,
                "com.google.android.projection.gearhead.companion.settings.DefaultSettingsActivity")),
            // Fallback: Android's app info for Android Auto, which links to its settings.
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$ANDROID_AUTO_PACKAGE")),
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }
}
