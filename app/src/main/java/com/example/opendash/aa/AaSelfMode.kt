package com.example.opendash.aa

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Parcelable
import com.example.opendash.util.DebugLog
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * Android Auto's "self mode": OpenDash listens on 127.0.0.1:[PORT] and asks Android Auto to
 * project to it, so Android Auto connects to OpenDash instead of OpenDash dialling the head unit
 * server. Needs neither Android Auto's developer mode nor its head unit server.
 *
 * The ways to ask (Android Auto's own components and extras) are the ones headunit-revived,
 * open-rider-cfmoto and REau use; this is OpenDash's own implementation of them:
 *  1. WirelessStartupActivity with the host address and port (older Android Auto),
 *  2. the WirelessStartupReceiver broadcast with ip_address / projection_port (16.4+),
 *  3. the WifiBluetoothReceiver START_WIRELESS_PROJECTION broadcast (17.4+).
 * Android only lets the activity start while OpenDash is in the foreground.
 */
object AaSelfMode {
    /** Port OpenDash listens on for Android Auto (the one the other projects use). */
    const val PORT = 5288
    private const val PKG = AaHeadUnitServer.ANDROID_AUTO_PACKAGE
    private const val TAG = "AaSelfMode"

    /** The Android Auto mode's visible screen: Android lets Android Auto's startup screen be
     *  opened from a foreground Activity, not from the app context (set by AndroidAutoApp). */
    @Volatile var host: android.app.Activity? = null

    private var nsd: android.net.nsd.NsdManager? = null
    private var nsdListener: android.net.nsd.NsdManager.RegistrationListener? = null

    /** Opens the listening socket and announces it as an Android Auto wireless service. */
    fun listen(context: Context, log: (String) -> Unit): ServerSocket {
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(PORT))
        }
        runCatching {
            val m = context.applicationContext.getSystemService(android.net.nsd.NsdManager::class.java) ?: return@runCatching
            val l = object : android.net.nsd.NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: android.net.nsd.NsdServiceInfo) { log("Announced the Android Auto wireless service") }
                override fun onRegistrationFailed(info: android.net.nsd.NsdServiceInfo, err: Int) { log("Service announcement failed ($err)") }
                override fun onServiceUnregistered(info: android.net.nsd.NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: android.net.nsd.NsdServiceInfo, err: Int) {}
            }
            m.registerService(android.net.nsd.NsdServiceInfo().apply {
                serviceName = "AAWireless"; serviceType = "_aawireless._tcp"; port = PORT
            }, android.net.nsd.NsdManager.PROTOCOL_DNS_SD, l)
            nsd = m; nsdListener = l
        }
        return server
    }

    /** Closes [server] and withdraws the service announcement. */
    fun close(server: ServerSocket?) {
        runCatching { server?.close() }
        runCatching { nsdListener?.let { nsd?.unregisterService(it) } }
        nsdListener = null; nsd = null
    }

    /** An empty WifiInfo with a placeholder network name, as Android Auto's wireless start expects one. */
    private fun placeholderWifiInfo(): Parcelable? = runCatching {
        val cls = Class.forName("android.net.wifi.WifiInfo")
        val info = cls.getDeclaredConstructor().apply { isAccessible = true }.newInstance() as Parcelable
        runCatching { cls.getDeclaredField("mSSID").apply { isAccessible = true }.set(info, "\"OpenDash\"") }
        info
    }.getOrNull()

    /** Waits up to [timeoutMs] for Android Auto to connect; null if it doesn't. */
    fun accept(server: ServerSocket, timeoutMs: Int): Socket? = try {
        server.soTimeout = timeoutMs
        server.accept()
    } catch (_: SocketTimeoutException) {
        null
    }

    /** Asks Android Auto to connect to 127.0.0.1:[PORT]. Call on the main thread, app in front. */
    fun ask(context: Context, log: (String) -> Unit) {
        val app = context.applicationContext
        val network = (app.getSystemService(ConnectivityManager::class.java)?.activeNetwork as? Parcelable)
        val wifi = placeholderWifiInfo()
        val starter: Context = host ?: app

        // 1) The startup screen; from the visible screen if there is one. If it starts, that is enough.
        val opened = runCatching {
            starter.startActivity(Intent().setClassName(PKG, "com.google.android.apps.auto.wireless.setup.service.impl.WirelessStartupActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("PARAM_HOST_ADDRESS", "127.0.0.1")
                .putExtra("PARAM_SERVICE_PORT", PORT)
                .apply { network?.let { putExtra("PARAM_SERVICE_WIFI_NETWORK", it) } }
                .apply { wifi?.let { putExtra("wifi_info", it) } })
        }
        if (opened.isSuccess) { log("Asked Android Auto to connect (startup screen${if (host != null) ", from OpenDash's screen" else ""})"); return }
        log("Startup screen refused: ${opened.exceptionOrNull()?.javaClass?.simpleName}: ${opened.exceptionOrNull()?.message?.take(120)}")

        // 2) The startup receiver (Android Auto 16.4+).
        runCatching {
            app.sendBroadcast(Intent("com.google.android.apps.auto.wireless.setup.receiver.wirelessstartup.START")
                .setClassName(PKG, "com.google.android.apps.auto.wireless.setup.receiver.WirelessStartupReceiver")
                .putExtra("ip_address", "127.0.0.1")
                .putExtra("projection_port", PORT)
                .apply { network?.let { putExtra("PARAM_SERVICE_WIFI_NETWORK", it) } }
                .apply { wifi?.let { putExtra("wifi_info", it) } }
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
        }.onSuccess { log("Asked Android Auto to connect (startup receiver)") }
            .onFailure { log("Startup receiver refused: ${it.message}") }

        // 3) The wireless projection receiver (Android Auto 17.4+); a placeholder Bluetooth
        //    address is accepted on the first ask.
        runCatching {
            app.sendBroadcast(Intent("com.google.android.projection.gearhead.START_WIRELESS_PROJECTION")
                .setClassName(PKG, "com.google.android.apps.auto.wireless.bluetooth.WifiBluetoothReceiver")
                .putExtra("DEVICE_ADDRESS", "00:11:22:33:44:55")
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
        }.onSuccess { log("Asked Android Auto to connect (wireless projection)") }
            .onFailure { log("Wireless projection receiver refused: ${it.message}") }
    }
}
