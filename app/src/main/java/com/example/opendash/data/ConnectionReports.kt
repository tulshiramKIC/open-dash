package com.example.opendash.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.opendash.BuildConfig
import com.example.opendash.util.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Can't connect" reports to the developer with no backend: the report (phone, versions, failed
 * step, recent log) is copied to the clipboard and a Google Form opens, where the rider pastes it.
 *
 * The card shows after [THRESHOLD] failed attempts in a row within [WINDOW_MS]; a successful
 * connection resets the count. It also opens from Settings → Logs → Send.
 */
object ConnectionReports {
    private const val THRESHOLD = 3
    private const val WINDOW_MS = 10 * 60_000L
    private const val MAX_LOG_CHARS = 40_000   // Sheets cell limit is 50k chars

    /** Developer's Google Form. Blank = fall back to Android's share sheet. */
    const val FORM_URL = "https://forms.gle/hfDYrbPQRyKEUzyc6"

    private val failures = ArrayDeque<Pair<Long, String>>()   // (time, failed step / message)
    @Volatile private var dismissedAt = 0L

    /** Non-null = show the "Having trouble connecting?" card with this last error. */
    private val _prompt = MutableStateFlow<String?>(null)
    val prompt: StateFlow<String?> = _prompt

    fun failed(step: String) {
        val now = System.currentTimeMillis()
        synchronized(failures) {
            failures.addLast(now to step)
            while (failures.isNotEmpty() && now - failures.first().first > WINDOW_MS) failures.removeFirst()
            DebugLog.w("ConnReport") { "Connection failure ${failures.size}/$THRESHOLD: $step" }
            // Don't nag again within the window after the user closed the card.
            if (failures.size >= THRESHOLD && now - dismissedAt > WINDOW_MS) _prompt.value = step
        }
    }

    fun succeeded() {
        synchronized(failures) { failures.clear() }
        _prompt.value = null
    }

    fun dismiss() {
        dismissedAt = System.currentTimeMillis()
        _prompt.value = null
    }

    /** Open the card on demand (Settings footer link). */
    fun openManually() { _prompt.value = lastFailure() ?: "" }

    fun lastFailure(): String? = synchronized(failures) { failures.lastOrNull()?.second }

    /** A plain-language hint for the step that failed. */
    fun hint(step: String): String = when {
        step.contains("no video", true) ->
            "Put the dash in digital mode (the map only shows there). If it already is, turn the bike off and on."
        step.contains("No answer", true) ->
            "The dash didn't answer. Make sure the bike is on, and close the Royal Enfield app: it can hold the dash."
        step.contains("Auth", true) ->
            "The dash refused the login. Check the dash Wi-Fi name in OpenDash matches the RE_ network exactly."
        step.contains("cancel", true) || step.contains("Wi-Fi", true) || step.contains("network", true) ->
            "The phone couldn't join the dash Wi-Fi. Turn Wi-Fi on, pick the RE_ network, and accept Android's prompt."
        step.contains("in use", true) ->
            "Another app is using the dash connection. Close the Royal Enfield app and try again."
        else -> "Try turning the bike off and on, close the Royal Enfield app, then connect again."
    }

    /** Log text safe to send: decrypted bike identity (VIN, serial…) lines are dropped. */
    private fun safeLog(): String {
        val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
        val text = DebugLog.lines()
            .filterNot { it.msg.contains("TELEMETRY 0F") }   // decrypted VIN / serial / part no.
            .joinToString("\n") { "${fmt.format(java.util.Date(it.time))} ${it.level} ${it.tag}: ${it.msg}" }
        return text.takeLast(MAX_LOG_CHARS)
    }

    /** Full report text: summary header + safe log. */
    fun reportText(): String {
        val steps = synchronized(failures) { failures.map { it.second } }
        return buildString {
            append("OpenDash ${BuildConfig.VERSION_NAME} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n")
            append(DashFirmware.summary()).append('\n')
            if (steps.isNotEmpty()) append("Failures: ").append(steps.joinToString(" | ").take(2_000)).append('\n')
            append('\n').append(safeLog())
        }
    }

    /** Copy the report and open the Google Form (or the share sheet if no form is set). */
    fun send(ctx: Context) {
        val text = reportText()
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("OpenDash report", text))
        runCatching {
            if (FORM_URL.isNotBlank()) {
                android.widget.Toast.makeText(ctx, "Log copied. Paste it in the form", android.widget.Toast.LENGTH_LONG).show()
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FORM_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "OpenDash connection report")
                    .putExtra(Intent.EXTRA_TEXT, text), "Send report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        DebugLog.i("ConnReport") { "Report copied, opened ${if (FORM_URL.isNotBlank()) "form" else "share sheet"}" }
    }
}
