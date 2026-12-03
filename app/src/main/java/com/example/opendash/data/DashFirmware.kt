package com.example.opendash.data

import android.content.Context
import android.content.SharedPreferences
import com.example.opendash.util.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Dash firmware identity. The dash never states its firmware in the protocol, so we keep:
 *  - [manual]: what the rider reads off the dash menu (e.g. "11.63"),
 *  - [fingerprint]: an automatic handshake fingerprint (RSA key size + the message types the
 *    dash sends after connecting). Same fingerprint ≈ same protocol behaviour, so logs from
 *    other bikes can be grouped by it even when nobody typed a version.
 */
object DashFirmware {
    private const val PREFS = "dash_firmware"
    private var prefs: SharedPreferences? = null

    private val _manual = MutableStateFlow("")
    val manual: StateFlow<String> = _manual
    private val _reported = MutableStateFlow("")
    /** Version the dash itself reported (0B 02 reply), e.g. "11.63". Empty until it answers once. */
    val reported: StateFlow<String> = _reported
    @Volatile var reportedThisSession = false

    private val _fingerprint = MutableStateFlow("")
    val fingerprint: StateFlow<String> = _fingerprint

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        _manual.value = p.getString("manual", "").orEmpty()
        _fingerprint.value = p.getString("fingerprint", "").orEmpty()
        _reported.value = p.getString("reported", "").orEmpty()
    }

    fun setManual(v: String) {
        val t = v.trim().take(20)
        _manual.value = t
        prefs?.edit()?.putString("manual", t)?.apply()
    }

    fun reported(v: String) {
        reportedThisSession = true
        if (v != _reported.value) DebugLog.i("DashFirmware") { "Dash reports firmware $v" }
        _reported.value = v
        prefs?.edit()?.putString("reported", v)?.apply()
    }

    /** What to show: the dash's own answer first, else what the rider typed. */
    fun display(): String = _reported.value.ifBlank { _manual.value }

    /** Called by the dash session ~15 s after it is ready. */
    fun record(fp: String) {
        if (fp != _fingerprint.value) DebugLog.i("DashFirmware") { "New handshake fingerprint ${shortId(fp)}: $fp" }
        _fingerprint.value = fp
        prefs?.edit()?.putString("fingerprint", fp)?.apply()
    }

    /** Short, comparable id for a fingerprint, e.g. "FP-3A9C". */
    fun shortId(fp: String = _fingerprint.value): String {
        if (fp.isBlank()) return ""
        val crc = java.util.zip.CRC32().apply { update(fp.toByteArray()) }.value
        return "FP-%04X".format(crc and 0xFFFF)
    }

    /** One line for logs / bug reports. */
    fun summary(): String {
        val m = (if (_reported.value.isNotBlank()) "${_reported.value} (from dash)" else _manual.value.ifBlank { "not set" })
        val fp = _fingerprint.value
        return "Dash firmware: $m · " + (if (fp.isBlank()) "fingerprint: not connected yet" else "${shortId(fp)} ($fp)")
    }
}
