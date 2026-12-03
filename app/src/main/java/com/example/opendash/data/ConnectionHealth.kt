package com.example.opendash.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Plain-language problems with the dash link that the rider can fix (or that we are fixing),
 * shown as a persistent banner while they last. Each issue has a key so independent checks
 * (dash mode, video watchdog, battery saver…) can set and clear their own without clobbering.
 */
object ConnectionHealth {
    data class Issue(val key: String, val title: String, val detail: String)

    private val issues = LinkedHashMap<String, Issue>()
    private val _current = MutableStateFlow<Issue?>(null)
    /** The most recent active issue, or null when everything is fine. */
    val current: StateFlow<Issue?> = _current

    fun set(key: String, title: String, detail: String) = synchronized(issues) {
        issues.remove(key); issues[key] = Issue(key, title, detail); publish()
    }

    fun clear(key: String) = synchronized(issues) { if (issues.remove(key) != null) publish() }

    fun clearAll() = synchronized(issues) { issues.clear(); publish() }

    private fun publish() { _current.value = issues.values.lastOrNull() }

    const val ANALOG = "analog"
    const val NO_VIDEO = "no_video"
}
