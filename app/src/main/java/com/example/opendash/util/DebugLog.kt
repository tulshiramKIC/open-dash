package com.example.opendash.util

import android.util.Log
import com.example.opendash.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App log. Debug builds also print to logcat. Every build keeps the last lines in memory
 * (info and above; debug lines only in debug builds) for Settings → Logs, so riders can
 * copy/share a log with a bug report. Keys/tokens are masked before they're stored.
 */
object DebugLog {
    data class Line(val time: Long, val level: Char, val tag: String, val msg: String)

    private const val MAX = 1500
    private val buf = ArrayDeque<Line>()
    private val _version = MutableStateFlow(0)
    val version = _version.asStateFlow()

    private val SECRET = Regex("(AIza[0-9A-Za-z_-]{20,}|pk\\.[A-Za-z0-9._-]{20,}|sk\\.[A-Za-z0-9._-]{20,}|eyJ[A-Za-z0-9._-]{20,}|(?<=[?&](key|access_token|session)=)[^&\\s]+)")

    private fun keep(level: Char, tag: String, msg: String) {
        synchronized(buf) {
            buf.addLast(Line(System.currentTimeMillis(), level, tag, SECRET.replace(msg, "***")))
            while (buf.size > MAX) buf.removeFirst()
        }
        _version.value++
    }

    fun lines(): List<Line> = synchronized(buf) { buf.toList() }
    fun clear() { synchronized(buf) { buf.clear() }; _version.value++ }

    fun d(tag: String, message: () -> String) {
        if (BuildConfig.DEBUG) runCatching { val m = message(); Log.d(tag, m); keep('D', tag, m) }
    }

    fun i(tag: String, message: () -> String) {
        runCatching { val m = message(); if (BuildConfig.DEBUG) Log.i(tag, m); keep('I', tag, m) }
    }

    fun w(tag: String, message: () -> String) {
        runCatching { val m = message(); if (BuildConfig.DEBUG) Log.w(tag, m); keep('W', tag, m) }
    }

    fun e(tag: String, message: () -> String, error: Throwable? = null) {
        runCatching {
            val m = message()
            if (BuildConfig.DEBUG) { if (error == null) Log.e(tag, m) else Log.e(tag, m, error) }
            keep('E', tag, if (error == null) m else "$m: ${error.javaClass.simpleName}: ${error.message}")
        }
    }
}
