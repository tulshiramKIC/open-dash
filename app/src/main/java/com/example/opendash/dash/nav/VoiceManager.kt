package com.example.opendash.dash.nav

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import com.example.opendash.util.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class VoiceMode { OFF, CHIME, FULL }

/**
 * Turn-by-turn voice guidance. We own this layer (CLAUDE.md feature 2), so it's a plain
 * per-trip setting: OFF (silent), CHIME (a beep before each turn), or FULL (spoken
 * directions). Singleton so the RouteScreen toggle and the nav loop in [DashViewModel]
 * share one engine + persisted mode.
 *
 * Announcements run through [maybeAnnounce]: as the rider approaches a maneuver it fires
 * once at a FAR range ("in 400 m, turn left onto X") and once NEAR it ("turn left now"),
 * de-duped per maneuver so it never nags.
 */
class VoiceManager private constructor(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("voice", Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(
        runCatching { VoiceMode.valueOf(prefs.getString(KEY_MODE, VoiceMode.CHIME.name)!!) }
            .getOrDefault(VoiceMode.CHIME)
    )
    val mode = _mode.asStateFlow()

    fun setMode(m: VoiceMode) {
        prefs.edit().putString(KEY_MODE, m.name).apply()
        _mode.value = m
        if (m == VoiceMode.OFF) tts?.stop()
        else if (m == VoiceMode.FULL) ensureTts()  // warm up so the first turn isn't silent
    }

    // ── TTS engine (lazy; created only when FULL is actually used) ──────────────
    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private var tone: ToneGenerator? = null

    // ── Transient ducking focus: music apps lower their volume while a direction
    //    plays and restore it after, Google-Maps style. The intercom's voice stream
    //    is USAGE_VOICE_COMMUNICATION and doesn't duck — a human talking outranks
    //    the robot. ──
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val guidanceAttrs = android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var focusRequest: android.media.AudioFocusRequest? = null
    private val focusTimeout = Runnable { releaseDuckFocus() }

    private fun requestDuckFocus() {
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val req = focusRequest ?: android.media.AudioFocusRequest
                    .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(guidanceAttrs)
                    .build().also { focusRequest = it }
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        }
    }

    private fun releaseDuckFocus() {
        handler.removeCallbacks(focusTimeout)
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION") audioManager.abandonAudioFocus(null)
            }
        }
    }

    private fun ensureTts() {
        if (tts != null) return
        tts = TextToSpeech(app) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.getDefault()
                tts?.setAudioAttributes(guidanceAttrs)
                // Un-duck the moment the utterance actually finishes.
                tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) = releaseDuckFocus()
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = releaseDuckFocus()
                })
            } else DebugLog.w(TAG) { "TextToSpeech init failed: $status" }
        }
    }

    private fun chime() {
        runCatching {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            requestDuckFocus()
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
            handler.postDelayed(focusTimeout, 450)
        }.onFailure { DebugLog.w(TAG) { "chime failed: ${it.message}" } }
    }

    private fun speak(text: String) {
        ensureTts()
        if (ttsReady) {
            requestDuckFocus()
            // Safety net: if the completion callback never fires, un-duck anyway.
            handler.removeCallbacks(focusTimeout)
            handler.postDelayed(focusTimeout, 8_000)
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, text.hashCode().toString())
        } else chime() // engine not ready yet → at least beep
    }

    /** Escalating earcon — [n] short beeps (1 far, 2 mid, 3 imminent). */
    private fun beeps(n: Int) {
        runCatching {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            requestDuckFocus()
            for (i in 0 until n) {
                handler.postDelayed({ runCatching { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 140) } }, i * 200L)
            }
            handler.postDelayed(focusTimeout, n * 200L + 350L)
        }.onFailure { DebugLog.w(TAG) { "beeps failed: ${it.message}" } }
    }

    // ── Announcement scheduling ────────────────────────────────────────────────
    private var lastManeuverKey = -1.0   // cumulativeMeters of the maneuver we're tracking
    private var farDone = false
    private var midDone = false
    private var nearDone = false
    private var arrived = false

    /**
     * Call every nav tick. [maneuver] is the upcoming turn (null = none), [distanceM] the
     * distance to it, [remainingM] distance to the destination. Announces at 500 m, 200 m and
     * "now"; FULL mode speaks, CHIME mode plays 1/2/3 escalating beeps.
     */
    fun maybeAnnounce(maneuver: Maneuver?, distanceM: Double, remainingM: Double) {
        if (_mode.value == VoiceMode.OFF) return

        // Arrival (announced once).
        if (remainingM in 0.0..ARRIVE_M && !arrived) {
            arrived = true
            if (_mode.value == VoiceMode.FULL) speak("You have arrived at your destination") else beeps(3)
            return
        }
        if (remainingM > ARRIVE_M) arrived = false

        if (maneuver == null) return
        // New maneuver → reset the per-turn de-dupe flags.
        if (maneuver.cumulativeMeters != lastManeuverKey) {
            lastManeuverKey = maneuver.cumulativeMeters
            farDone = false; midDone = false; nearDone = false
        }
        val full = _mode.value == VoiceMode.FULL
        when {
            distanceM in 0.0..NEAR_M && !nearDone -> {
                nearDone = true; midDone = true; farDone = true
                if (full) speak("Now, ${turnPhrase(maneuver)}") else beeps(3)
            }
            distanceM in NEAR_M..MID_M && !midDone -> {
                midDone = true; farDone = true
                if (full) speak("In 200 meters, ${turnPhrase(maneuver)}") else beeps(2)
            }
            distanceM in MID_M..FAR_M && !farDone -> {
                farDone = true
                if (full) speak("In ${roundDist(distanceM)}, ${turnPhrase(maneuver)}") else beeps(1)
            }
        }
    }

    /** Reset trip state when nav starts/stops so the next route announces cleanly. */
    fun resetTrip() { lastManeuverKey = -1.0; farDone = false; midDone = false; nearDone = false; arrived = false }

    fun shutdown() {
        releaseDuckFocus()
        handler.removeCallbacksAndMessages(null)
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null; ttsReady = false
        runCatching { tone?.release() }; tone = null
    }

    private fun turnPhrase(m: Maneuver): String = when (m.type) {
        ManeuverType.TURN_LEFT    -> "turn left"
        ManeuverType.TURN_RIGHT   -> "turn right"
        ManeuverType.SLIGHT_LEFT  -> "keep left"
        ManeuverType.SLIGHT_RIGHT -> "keep right"
        ManeuverType.SHARP_LEFT   -> "sharp left"
        ManeuverType.SHARP_RIGHT  -> "sharp right"
        ManeuverType.UTURN        -> "make a U-turn"
        ManeuverType.ROUNDABOUT   -> "enter the roundabout"
        ManeuverType.ARRIVE       -> "you have arrived"
        else                      -> "continue straight"
    }

    private fun roundDist(m: Double): String = when {
        m >= 1000 -> "%.1f kilometers".format(m / 1000.0)
        m >= 500  -> "500 meters"
        m >= 200  -> "200 meters"
        else      -> "${(m / 50).toInt() * 50} meters"
    }

    companion object {
        private const val TAG = "VoiceManager"
        private const val FAR_M = 500.0   // "in 500 m" — 1 beep
        private const val MID_M = 200.0   // "in 200 m" — 2 beeps
        private const val NEAR_M = 50.0   // "now"      — 3 beeps
        private const val ARRIVE_M = 30.0
        private const val KEY_MODE = "mode"

        @Volatile private var instance: VoiceManager? = null
        fun get(context: Context): VoiceManager =
            instance ?: synchronized(this) {
                instance ?: VoiceManager(context).also { instance = it }
            }
    }
}
