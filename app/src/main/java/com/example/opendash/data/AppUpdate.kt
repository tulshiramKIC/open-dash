package com.example.opendash.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.opendash.BuildConfig
import com.example.opendash.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * In-app updates from the project's public GitHub Releases (the CI release workflow publishes
 * OpenDash-vX.Y.Z-<abi>.apk). No backend: one unauthenticated GET to the releases API.
 * Downloads the APK for this phone's CPU and hands it to Android's installer.
 */
object AppUpdate {
    private const val TAG = "AppUpdate"
    private const val API = "https://api.github.com/repos/tulshiramKIC/open-dash/releases/latest"
    private const val PREFS = "app_update"
    private const val CHECK_EVERY_MS = 6 * 3600_000L

    data class Release(val version: String, val notes: String, val apkUrl: String, val apkName: String, val sizeBytes: Long)

    sealed class State {
        data object Idle : State()
        data object Checking : State()
        data object UpToDate : State()
        data class Available(val release: Release) : State()
        data class Downloading(val release: Release, val progress: Float) : State()
        data class Ready(val release: Release, val file: File) : State()
        data class Failed(val message: String, val release: Release? = null) : State()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** Show the update sheet (auto check found one, or the rider opened it from Settings). */
    private val _showSheet = MutableStateFlow(false)
    val showSheet: StateFlow<Boolean> = _showSheet
    fun dismiss(ctx: Context, skipThisVersion: Boolean) {
        _showSheet.value = false
        val s = _state.value
        if (skipThisVersion && s is State.Available)
            prefs(ctx).edit().putString("skipped", s.release.version).apply()
    }
    fun openSheet() { _showSheet.value = true }

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Quiet check on app start: release builds only, at most every 6 h, respects "Later". */
    suspend fun autoCheck(ctx: Context) {
        if (BuildConfig.DEBUG) return   // debug builds are signed differently: an update can't install over them
        val p = prefs(ctx)
        if (System.currentTimeMillis() - p.getLong("last_check", 0) < CHECK_EVERY_MS) return
        check(ctx)
        val s = _state.value
        if (s is State.Available && p.getString("skipped", null) != s.release.version) _showSheet.value = true
    }

    /** Manual or automatic check. */
    suspend fun check(ctx: Context) = withContext(Dispatchers.IO) {
        _state.value = State.Checking
        prefs(ctx).edit().putLong("last_check", System.currentTimeMillis()).apply()
        runCatching {
            http.newCall(Request.Builder().url(API).header("Accept", "application/vnd.github+json").build()).execute().use { r ->
                if (!r.isSuccessful) error("GitHub answered ${r.code}")
                val j = JSONObject(r.body?.string().orEmpty())
                val version = j.optString("tag_name").removePrefix("v")
                val assets = j.optJSONArray("assets")
                val apks = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
                    .filter { it.optString("name").endsWith(".apk") }
                // Same variant as installed: universal stays universal, an ABI split stays that split.
                val mine = installedVariant(ctx)
                val pick = apks.firstOrNull { it.optString("name").contains("-$mine.apk") }
                    ?: apks.firstOrNull { it.optString("name").contains("universal") }
                    ?: apks.firstOrNull()
                    ?: error("No APK in the latest release")
                val rel = Release(version, j.optString("body").trim(), pick.optString("browser_download_url"),
                    pick.optString("name"), pick.optLong("size"))
                DebugLog.i(TAG) { "Latest $version (installed ${BuildConfig.VERSION_NAME}) → ${rel.apkName}" }
                _state.value = if (newer(version, BuildConfig.VERSION_NAME)) State.Available(rel) else State.UpToDate
            }
        }.onFailure {
            DebugLog.w(TAG) { "Update check failed: ${it.message}" }
            _state.value = State.Failed("Couldn't check for updates. Are you online?")
        }
    }

    /**
     * Which release APK this install came from: "universal" if the installed APK carries native
     * libraries for more than one CPU type, else that single ABI (e.g. "arm64-v8a"). All
     * variants share one build, so this is read from the APK itself, not BuildConfig.
     */
    fun installedVariant(ctx: Context): String = runCatching {
        val abis = java.util.zip.ZipFile(ctx.applicationInfo.sourceDir).use { z ->
            z.entries().asSequence().map { it.name }.filter { it.startsWith("lib/") }
                .mapNotNull { it.split('/').getOrNull(1) }.toSet()
        }
        when {
            abis.size == 1 -> abis.first()
            else -> "universal"   // several ABIs, or none (pure-Kotlin build) → universal
        }
    }.getOrDefault("universal")

    /** a > b for dotted numeric versions ("3.0.1" > "3.0.0"). */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    suspend fun download(ctx: Context, rel: Release) = withContext(Dispatchers.IO) {
        _state.value = State.Downloading(rel, 0f)
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, rel.apkName)
        runCatching {
            http.newCall(Request.Builder().url(rel.apkUrl).build()).execute().use { r ->
                if (!r.isSuccessful) error("Download failed (${r.code})")
                val body = r.body ?: error("Empty download")
                val total = body.contentLength().takeIf { it > 0 } ?: rel.sizeBytes
                body.byteStream().use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024); var done = 0L; var last = 0L
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            o.write(buf, 0, n); done += n
                            if (total > 0 && done - last > 256 * 1024) {
                                last = done; _state.value = State.Downloading(rel, (done.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
            _state.value = State.Ready(rel, out)
            DebugLog.i(TAG) { "Downloaded ${rel.apkName} (${out.length()} B)" }
        }.onFailure {
            out.delete()
            DebugLog.w(TAG) { "Download failed: ${it.message}" }
            _state.value = State.Failed("Download failed. Check your connection and try again", rel)
        }
    }

    /** Whether Android lets OpenDash install apps (Settings → Install unknown apps). */
    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) runCatching {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Hand the downloaded APK to Android's package installer. */
    fun install(ctx: Context, file: File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { _state.value = State.Failed("Couldn't open the installer: ${it.message}") }
    }
}
