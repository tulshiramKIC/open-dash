package com.example.opendash.data

import android.content.Context
import com.example.opendash.dash.map.LocationTracker
import com.example.opendash.util.DebugLog
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Group Ride: live location sharing between riders, with nothing self-hosted.
 *
 * Positions are ephemeral Supabase Realtime BROADCAST messages on a channel named by a
 * short ride code — they never touch a database, so there is nothing to store or clean
 * up and the free tier's message quota is the only limit (a 3-rider 3-hour ride uses
 * ~25k of the 2M/month allowance). Riders joining the same code see each other as
 * markers on the Route and Dash maps.
 *
 * Bring-your-own Supabase project: SUPABASE_URL + SUPABASE_ANON_KEY in local.properties.
 * [isConfigured] is false when they're absent and the UI hides the feature.
 */
object GroupRide {
    private const val TAG = "GroupRide"
    private const val PREFS = "group_ride"
    private const val KEY_NAME = "rider_name"
    private const val KEY_LAST_CODE = "last_ride_code"
    private const val KEY_OWNED = "owned_ride_codes"   // rides this phone created = it hosts them
    private const val KEY_DEVICE_ID = "device_id"

    /** No ambiguous chars (0/O, 1/I/L) — the code is read aloud in helmets. */
    private const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private const val CODE_LENGTH = 6

    // Quota grows with riders² (send + everyone's receive); 5 s keeps even frequent
    // rides at a rounding error of the free 2M msgs/month.
    private const val PUBLISH_INTERVAL_MS = 5_000L
    private const val EVENT_POS = "pos"
    private const val EVENT_BYE = "bye"
    private const val EVENT_KICK = "kick"

    /** Peer older than this renders greyed-out ("last seen…"). */
    const val STALE_MS = 20_000L
    /** Peer older than this is dropped from the list entirely. */
    private const val EXPIRE_MS = 2 * 60_000L   // gone riders leave the list after 2 min

    data class Peer(
        val id: String,
        val name: String,
        val lat: Double,
        val lng: Double,
        val bearing: Float,
        val speedKmh: Int,
        val updatedAtMs: Long,
    ) {
        val isStale: Boolean get() = System.currentTimeMillis() - updatedAtMs > STALE_MS
    }

    data class State(
        val active: Boolean = false,
        val connecting: Boolean = false,
        val code: String? = null,
        val riderName: String = "",
        /** Other riders only (self excluded), most recently updated first. */
        val peers: List<Peer> = emptyList(),
        val error: String? = null,
        /** Last ride this phone was in — rides never expire, so it can be rejoined any time. */
        val lastCode: String? = null,
        /** This phone created the ride: it may remove riders. */
        val isOwner: Boolean = false,
    )

    val isConfigured: Boolean
        get() = ApiKeys.supabaseUrl.isNotBlank() && ApiKeys.supabaseAnon.isNotBlank()

    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null
    private var deviceId: String = ""
    private var channel: RealtimeChannel? = null
    private var rideJob: Job? = null
    private var leaveJob: Job? = null   // channel teardown; a rejoin waits for it
    private var tracker: LocationTracker? = null
    private val peersById = LinkedHashMap<String, Peer>()
    @Volatile private var hostId: String? = null              // who created the ride (from their pos "host" flag)
    private val kickedIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun ownsRide(code: String) = prefs()?.getStringSet(KEY_OWNED, emptySet())?.contains(code) == true

    // Rebuilt when the keys change (Settings → API Keys), so no app restart is needed.
    private var cachedClient: io.github.jan.supabase.SupabaseClient? = null
    private var cachedClientKeys: Pair<String, String>? = null
    private val client: io.github.jan.supabase.SupabaseClient
        get() {
            val keys = ApiKeys.supabaseUrl to ApiKeys.supabaseAnon
            cachedClient?.let { if (cachedClientKeys == keys) return it }
            return createSupabaseClient(supabaseUrl = keys.first, supabaseKey = keys.second) {
                install(Realtime)
            }.also { cachedClient = it; cachedClientKeys = keys }
        }

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        deviceId = prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_DEVICE_ID, it).apply()
        }
        _state.value = _state.value.copy(
            riderName = prefs.getString(KEY_NAME, "") ?: "",
            lastCode = prefs.getString(KEY_LAST_CODE, null),
        )
    }

    fun setRiderName(name: String) {
        val trimmed = name.trim().take(20)
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY_NAME, trimmed)?.apply()
        _state.value = _state.value.copy(riderName = trimmed)
    }

    fun createRide(): String {
        val code = (1..CODE_LENGTH).map { CODE_ALPHABET.random() }.joinToString("")
        prefs()?.let { p -> p.edit().putStringSet(KEY_OWNED, (p.getStringSet(KEY_OWNED, emptySet()) ?: emptySet()) + code).apply() }
        joinRide(code)
        return code
    }

    fun joinRide(rawCode: String) {
        val code = rawCode.trim().uppercase()
        if (code.length != CODE_LENGTH || code.any { it !in CODE_ALPHABET }) {
            _state.value = _state.value.copy(error = "Invalid ride code")
            return
        }
        if (!isConfigured) {
            _state.value = _state.value.copy(error = "Supabase keys not configured")
            return
        }
        leaveRide()   // at most one ride at a time
        _state.value = _state.value.copy(connecting = true, code = code, error = null, lastCode = code, isOwner = ownsRide(code))
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putString(KEY_LAST_CODE, code)?.apply()
        val previousTeardown = leaveJob

        rideJob = scope.launch {
            try {
                previousTeardown?.join()   // old channel fully removed before re-subscribing (same code)
                val ch = client.channel("ride-$code")
                channel = ch

                // Collector must be registered before subscribe() or early messages drop.
                launch {
                    ch.broadcastFlow<JsonObject>(event = EVENT_POS).collect { onPos(it) }
                }
                launch {
                    ch.broadcastFlow<JsonObject>(event = EVENT_BYE).collect { onBye(it) }
                }
                launch {
                    ch.broadcastFlow<JsonObject>(event = EVENT_KICK).collect { onKick(it) }
                }

                ch.subscribe(blockUntilSubscribed = true)
                _state.value = _state.value.copy(active = true, connecting = false)
                DebugLog.i(TAG) { "joined ride $code as $deviceId" }
                // Keep publishing with the screen off / app backgrounded (foreground
                // service + wakelock, shared with dash streaming and trail recording).
                appContext?.let {
                    com.example.opendash.dash.DashKeepAliveService.start(
                        it, com.example.opendash.dash.DashKeepAliveService.REASON_RIDE
                    )
                }

                val t = LocationTracker(requireNotNull(appContext)).also { tracker = it }
                t.start()
                while (isActive) {
                    publishPosition(ch, t)
                    prunePeers()
                    delay(PUBLISH_INTERVAL_MS)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e   // left / switched ride on purpose — not an error, and don't touch the new ride's state
            } catch (e: Exception) {
                DebugLog.w(TAG) { "ride failed: ${e.message}" }
                appContext?.let {
                    com.example.opendash.dash.DashKeepAliveService.stop(
                        it, com.example.opendash.dash.DashKeepAliveService.REASON_RIDE
                    )
                }
                _state.value = _state.value.copy(
                    active = false, connecting = false,
                    error = e.message ?: "Connection failed",
                )
            }
        }
    }

    fun leaveRide() {
        val ch = channel
        rideJob?.cancel(); rideJob = null
        tracker?.stop(); tracker = null
        appContext?.let {
            com.example.opendash.dash.DashKeepAliveService.stop(
                it, com.example.opendash.dash.DashKeepAliveService.REASON_RIDE
            )
        }
        channel = null
        peersById.clear(); kickedIds.clear(); hostId = null
        if (ch != null) {
            // Only this phone leaves: others stay in the channel; the code keeps working.
            leaveJob = scope.launch {
                runCatching {
                    ch.broadcast(EVENT_BYE, buildJsonObject { put("id", deviceId) })
                    client.realtime.removeChannel(ch)
                }
            }
        }
        _state.value = _state.value.copy(active = false, connecting = false, code = null, peers = emptyList(), isOwner = false)
    }

    private suspend fun publishPosition(ch: RealtimeChannel, t: LocationTracker) {
        val loc = t.location.value ?: return
        val name = _state.value.riderName.ifBlank { "Rider" }
        runCatching {
            ch.broadcast(
                EVENT_POS,
                buildJsonObject {
                    put("id", deviceId)
                    put("n", name)
                    put("host", _state.value.isOwner)
                    put("lat", loc.latitude)
                    put("lng", loc.longitude)
                    put("brg", if (loc.hasBearing()) loc.bearing else 0f)
                    put("spd", (loc.speed * 3.6f).toInt())
                    put("t", System.currentTimeMillis())
                },
            )
        }.onFailure { DebugLog.w(TAG) { "broadcast failed: ${it.message}" } }
    }

    private fun onPos(msg: JsonObject) {
        runCatching {
            val id = msg["id"]?.jsonPrimitive?.content ?: return
            if (id == deviceId || id in kickedIds) return
            if (msg["host"]?.jsonPrimitive?.content == "true") hostId = id
            val peer = Peer(
                id = id,
                name = msg["n"]?.jsonPrimitive?.content ?: "Rider",
                lat = msg["lat"]?.jsonPrimitive?.double ?: return,
                lng = msg["lng"]?.jsonPrimitive?.double ?: return,
                bearing = msg["brg"]?.jsonPrimitive?.float ?: 0f,
                speedKmh = msg["spd"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                // Local receive time, not sender time — phones' clocks disagree.
                updatedAtMs = System.currentTimeMillis(),
            )
            synchronized(peersById) { peersById[id] = peer }
            pushPeers()
        }.onFailure { DebugLog.w(TAG) { "bad pos payload: ${it.message}" } }
    }

    private fun onBye(msg: JsonObject) {
        val id = msg["id"]?.jsonPrimitive?.content ?: return
        synchronized(peersById) { peersById.remove(id) }
        pushPeers()
    }

    /** Owner only: remove a rider. Their phone leaves the ride; everyone else hides them. */
    fun removeRider(id: String) {
        val ch = channel ?: return
        if (!_state.value.isOwner) return
        kickedIds += id
        synchronized(peersById) { peersById.remove(id) }
        pushPeers()
        scope.launch {
            runCatching { ch.broadcast(EVENT_KICK, buildJsonObject { put("id", id); put("by", deviceId) }) }
                .onFailure { DebugLog.w(TAG) { "kick failed: ${it.message}" } }
        }
    }

    private fun onKick(msg: JsonObject) {
        val id = msg["id"]?.jsonPrimitive?.content ?: return
        val by = msg["by"]?.jsonPrimitive?.content ?: return
        if (by != hostId) return   // only the ride's host can remove riders
        if (id == deviceId) {
            scope.launch {
                leaveRide()
                prefs()?.edit()?.remove(KEY_LAST_CODE)?.apply()
                _state.value = _state.value.copy(lastCode = null, error = "The ride host removed you from the ride")
            }
            return
        }
        kickedIds += id
        synchronized(peersById) { peersById.remove(id) }
        pushPeers()
    }

    private fun prunePeers() {
        val cutoff = System.currentTimeMillis() - EXPIRE_MS
        synchronized(peersById) {
            peersById.entries.removeAll { it.value.updatedAtMs < cutoff }
        }
        pushPeers()
    }

    private fun pushPeers() {
        val list = synchronized(peersById) { peersById.values.sortedByDescending { it.updatedAtMs } }
        _state.value = _state.value.copy(peers = list)
    }
}
