package com.decouvertes.decoviews.alerts

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import com.decouvertes.decoviews.model.DroneState
import com.decouvertes.decoviews.repository.VideoRepository
import com.decouvertes.decoviews.telemetry.TelemetryRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Speaks flight-critical events so the pilot doesn't have to look away from the video:
 * link lost/restored, armed/disarmed, mode changes, battery thresholds, GPS fix lost,
 * video signal lost, and critical autopilot messages (failsafes, EKF, crash).
 *
 * Each alert is spoken once when the condition changes (no repeated chatter), except
 * "battery critical", which repeats every [CRITICAL_REPEAT_MS] while armed.
 * Urgent alerts interrupt whatever is being spoken.
 */
@Singleton
class VoiceAlerts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val telemetry: TelemetryRepository,
    private val videoRepository: VideoRepository
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    /** Pilot's on/off choice (saved). */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _available = MutableStateFlow(true)
    /** False if the phone has no working text-to-speech engine. */
    val available: StateFlow<Boolean> = _available.asStateFlow()

    // One thread for all watchers: they share the alert state below
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var foreground = true
    private var started = false
    private val utteranceId = AtomicInteger()
    private val pending = mutableListOf<Pair<String, Boolean>>()

    // Alert state (only touched from the collectors below)
    private var heartbeatLost = false
    private var gpsHadFix = false
    private var batteryAnnouncedLevel: Int? = null
    private var lastCriticalBatteryMs = 0L
    private var lastMessageSeenMs = System.currentTimeMillis()
    private val recentMessages = HashMap<String, Long>()
    private var videoHadStream = false
    private var videoLostAnnounced = false

    /** Starts listening to telemetry. Safe to call more than once. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        initTts()
        watchDroneState()
        watchTicker()
        watchMessages()
        watchVideo()
    }

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        if (on) say("Voice alerts on", urgent = true, force = true)
        else tts?.stop()
    }

    /** Called by the activity so video alerts aren't raised when the app is simply in the background. */
    fun setForeground(isForeground: Boolean) {
        foreground = isForeground
        if (!isForeground) videoLostAnnounced = false
    }

    // --- Speech ----------------------------------------------------------------------

    private fun initTts() {
        tts = TextToSpeech(context) { status ->
            if (status != TextToSpeech.SUCCESS) {
                Timber.w("VoiceAlerts: text-to-speech unavailable (status $status)")
                _available.value = false
                return@TextToSpeech
            }
            val engine = tts ?: return@TextToSpeech
            val lang = engine.setLanguage(Locale.US)
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.getDefault())
            }
            engine.setSpeechRate(1.05f)
            // Navigation-guidance usage: lowers music/other audio while speaking
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            ready = true
            synchronized(pending) {
                pending.forEach { (text, urgent) -> speakNow(text, urgent) }
                pending.clear()
            }
        }
    }

    private fun say(text: String, urgent: Boolean = false, force: Boolean = false) {
        if (!force && !_enabled.value) return
        Timber.i("VoiceAlerts: $text")
        if (!ready) {
            synchronized(pending) { if (pending.size < 5) pending += text to urgent }
            return
        }
        speakNow(text, urgent)
    }

    private fun speakNow(text: String, urgent: Boolean) {
        tts?.speak(
            text,
            if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
            null,
            "alert-${utteranceId.incrementAndGet()}"
        )
    }

    // --- Watchers --------------------------------------------------------------------

    private fun watchDroneState() = scope.launch {
        var previous: DroneState? = null
        telemetry.droneState.collect { state ->
            previous?.let { onStateChange(it, state) }
            previous = state
        }
    }

    private fun onStateChange(old: DroneState, new: DroneState) {
        // Link
        if (old.isConnected && !new.isConnected) {
            if (!heartbeatLost) {
                if (old.isArmed) say("Warning. Telemetry link lost", urgent = true)
                else say("Telemetry disconnected")
            }
            heartbeatLost = false
            gpsHadFix = false
            batteryAnnouncedLevel = null
            return
        }
        if (!new.isConnected) return

        // First heartbeat of this connection
        if (!old.hasHeartbeat && new.hasHeartbeat) {
            say("Telemetry connected. ${spokenMode(new.flightMode)} mode." + if (new.isArmed) " Armed." else "")
        } else if (old.hasHeartbeat && new.hasHeartbeat) {
            if (old.isArmed != new.isArmed) {
                say(if (new.isArmed) "Armed" else "Disarmed", urgent = true)
            }
            if (old.flightMode != new.flightMode) {
                val returning = new.flightMode in setOf("RTL", "SMART_RTL", "LAND", "QRTL", "QLAND")
                say("${spokenMode(new.flightMode)} mode", urgent = returning)
            }
        }
        if (!new.hasHeartbeat) return

        // GPS
        val hasFix = new.gpsFixType >= 3
        if (gpsHadFix && !hasFix) {
            say(if (new.isArmed) "Warning. GPS lost" else "GPS lost", urgent = new.isArmed)
        } else if (!gpsHadFix && hasFix) {
            say("GPS fix, ${new.satelliteCount} satellites")
        }
        gpsHadFix = hasFix

        checkBattery(new)
    }

    private fun checkBattery(state: DroneState) {
        val pct = state.batteryRemainingPercent
        if (pct < 0) return
        // A much higher reading means the battery was swapped: start over
        batteryAnnouncedLevel?.let { if (pct >= it + 10) batteryAnnouncedLevel = null }

        val level = BATTERY_LEVELS.filter { pct <= it }.minOrNull() ?: return
        val announced = batteryAnnouncedLevel
        if (announced != null && level >= announced) return
        batteryAnnouncedLevel = level
        when (level) {
            CRITICAL_LEVEL -> {
                lastCriticalBatteryMs = System.currentTimeMillis()
                say("Battery critical. $pct percent. Land now", urgent = true)
            }
            LOW_LEVEL -> say("Battery low. $pct percent", urgent = true)
            else -> say("Battery $pct percent")
        }
    }

    /** Time-based checks: heartbeat timeout and repeating critical battery. */
    private fun watchTicker() = scope.launch {
        while (true) {
            delay(1000)
            val state = telemetry.droneState.value
            val details = telemetry.details.value
            val now = System.currentTimeMillis()

            if (state.isConnected && state.hasHeartbeat && details.lastHeartbeatMs > 0) {
                val age = now - details.lastHeartbeatMs
                if (age > HEARTBEAT_LOST_MS && !heartbeatLost) {
                    heartbeatLost = true
                    say(if (state.isArmed) "Warning. Telemetry lost" else "Telemetry lost", urgent = true)
                } else if (age < HEARTBEAT_OK_MS && heartbeatLost) {
                    heartbeatLost = false
                    say("Telemetry restored")
                }
            }

            val pct = state.batteryRemainingPercent
            if (state.isConnected && state.isArmed && pct in 0..CRITICAL_LEVEL &&
                now - lastCriticalBatteryMs > CRITICAL_REPEAT_MS
            ) {
                lastCriticalBatteryMs = now
                say("Battery critical. $pct percent. Land now", urgent = true)
            }
        }
    }

    /** Speaks critical autopilot messages (failsafes, EKF, crash detection...). */
    private fun watchMessages() = scope.launch {
        telemetry.details.collect { details ->
            val fresh = details.messages.filter { it.timeMs > lastMessageSeenMs }
            if (fresh.isEmpty()) return@collect
            lastMessageSeenMs = fresh.maxOf { it.timeMs }
            val armed = telemetry.droneState.value.isArmed
            val now = System.currentTimeMillis()
            recentMessages.entries.removeAll { now - it.value > MESSAGE_DEDUP_MS }

            fresh.asReversed()
                // MAV_SEVERITY 0-2: emergency, alert, critical. Pre-arm reminders repeat every
                // 30 s on the ground, so they're only spoken while armed.
                .filter { it.severity <= 2 && (armed || !it.text.startsWith("PreArm", ignoreCase = true)) }
                .filter { it.text !in recentMessages }
                .forEach {
                    recentMessages[it.text] = now
                    say(it.text.take(120), urgent = true)
                }
        }
    }

    private fun watchVideo() = scope.launch {
        videoRepository.isStreaming.collect { streaming ->
            if (streaming) {
                if (videoLostAnnounced) say("Video restored")
                videoLostAnnounced = false
                videoHadStream = true
            } else if (videoHadStream && foreground) {
                videoLostAnnounced = true
                say(if (telemetry.droneState.value.isArmed) "Warning. Video signal lost" else "Video signal lost", urgent = true)
            }
        }
    }

    private companion object {
        const val PREFS = "ui_prefs"
        const val KEY_ENABLED = "voice_alerts_enabled"
        const val CRITICAL_LEVEL = 10
        const val LOW_LEVEL = 20
        val BATTERY_LEVELS = listOf(CRITICAL_LEVEL, LOW_LEVEL, 30)
        const val CRITICAL_REPEAT_MS = 30_000L
        const val HEARTBEAT_LOST_MS = 3_500L
        const val HEARTBEAT_OK_MS = 2_000L
        const val MESSAGE_DEDUP_MS = 30_000L

        /** Mode names as they should sound ("RTL" -> "Return to launch"). */
        fun spokenMode(mode: String): String = when (mode) {
            "RTL", "QRTL" -> "Return to launch"
            "SMART_RTL" -> "Smart return"
            "ALT_HOLD" -> "Altitude hold"
            "POSHOLD" -> "Position hold"
            "FBW_A" -> "Fly by wire A"
            "FBW_B" -> "Fly by wire B"
            "UNKNOWN" -> "Unknown"
            else -> mode.replace('_', ' ').lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }
        }
    }
}
