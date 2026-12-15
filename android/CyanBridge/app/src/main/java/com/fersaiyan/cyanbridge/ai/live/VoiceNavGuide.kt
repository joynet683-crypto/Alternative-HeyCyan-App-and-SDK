package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.util.Log
import com.fersaiyan.cyanbridge.audio.TtsSpeaker
import com.fersaiyan.cyanbridge.shared.prefs.PrefsFile
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 🧭 귀로 듣는 길안내: whether the phone speaks the turns, and while a route runs. */
private object NavVoicePrefs : PrefsFile("w630_nav_voice") {
    /** Hands-free turn-by-turn speech through the phone speaker / Bluetooth headset. */
    val enabled = boolean("enabled", true)
}

/** What the 🧭 panel and the Live screen's chip show while a route runs. */
data class NavGuideUi(
    val preparing: Boolean = false,
    val ready: Boolean = false,
    val destination: String = "",
    val summary: String = "",
    val instruction: String = "",
    val road: String = "",
    val arrow: String = "",
    val distanceToTurnM: Int = 0,
    val remainingM: Int = 0,
    val arrived: Boolean = false,
    val voiceEnabled: Boolean = true,
    val source: String = "",
    val error: String = "",
) {
    /** `↱ 80m 뒤 우회전 · 1.2킬로미터 남음`, `🏁 목적지 부근` — the one-line chip. */
    val chip: String
        get() = when {
            arrived -> "🏁 목적지 부근"
            ready && instruction.isNotBlank() ->
                "$arrow ${distanceToTurnM}m 뒤 $instruction · ${NavInstructionText.distanceLabel(remainingM.toDouble())} 남음"
            preparing -> "🧭 경로 받는 중…"
            error.isNotBlank() -> "🧭 $error"
            else -> ""
        }

    /** `우회전 · 유천길`, for the panel's detail line. */
    val turnLabel: String get() = if (road.isBlank()) instruction else "$instruction · $road"
}

/**
 * 🧭 음성 길안내 (P19, 2026-12-15) — the route that [TurnByTurnRouter] fetched, followed with the live
 * GPS fix and read aloud: `약 80미터 앞에서 우회전입니다`, `곧 좌회전입니다`, `목적지 부근에 도착했습니다`.
 *
 * It is a process-wide object like [NavigationMode]: one navigation at a time, started when the user
 * names a destination (by voice tool or the screen's button) and stopped when the session or the
 * guidance ends. Speech goes through the phone's own text-to-speech (the same engine the app already
 * uses), with the navigation audio usage so it mixes with music and a Bluetooth headset.
 *
 * When the route cannot be fetched (대중교통, no such place, no network) nothing is spoken and the map
 * app's own guidance stays in charge — [chip] says so.
 */
object VoiceNavGuide {
    private const val TAG = "VoiceNavGuide"

    /** Announce at these distances before each maneuver, far to near. */
    private val BANDS = intArrayOf(400, 180, 60, 15)

    /** Reaching this close to the maneuver counts as having taken it. */
    private const val ADVANCE_M = 12.0

    /** Two announcements never arrive closer together than this. */
    private const val MIN_GAP_MS = 4_000L

    /** Walking away from the maneuver by this much (after having been closer) steps back one turn. */
    private const val DRIFT_M = 70.0

    /** Arriving is announced once, inside this radius of the destination. */
    private const val ARRIVE_M = 30.0

    private val NAV_AUDIO: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val _state = MutableStateFlow(NavGuideUi())
    val state: StateFlow<NavGuideUi> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val utteranceIds = AtomicInteger(1)

    @Volatile
    private var route: NavRoute? = null

    @Volatile
    private var appContext: Context? = null

    private var speaker: TtsSpeaker? = null
    private var loadJob: Job? = null
    private var onText: ((String) -> Unit)? = null
    private var targetIndex = 0
    private var announcedBand = Int.MAX_VALUE
    private var minDistance = Double.MAX_VALUE
    private var lastSpeakAtMs = 0L
    private var lastStepBackAtMs = 0L

    fun isVoiceEnabled(context: Context): Boolean =
        runCatching { NavVoicePrefs.enabled[context.applicationContext] }.getOrDefault(true)

    fun setVoiceEnabled(context: Context, enabled: Boolean) {
        runCatching { NavVoicePrefs.enabled[context.applicationContext] = enabled }
        _state.value = _state.value.copy(voiceEnabled = enabled)
        if (!enabled) speaker?.stop()
    }

    /**
     * Starts one navigation: the route is fetched in the background and the summary is spoken as soon
     * as it is in hand. [onSessionText] receives the silent turn that tells the Live session which
     * route is being followed (null when no session is running).
     */
    fun start(
        context: Context,
        destination: String,
        mode: NavTravelMode,
        origin: LiveLocationFix?,
        onSessionText: ((String) -> Unit)? = null,
    ) {
        stop()
        val appContext = context.applicationContext
        this.appContext = appContext
        onText = onSessionText
        val voice = isVoiceEnabled(appContext)
        val place = destination.trim()
        if (mode == NavTravelMode.TRANSIT) {
            _state.value = NavGuideUi(
                destination = place,
                voiceEnabled = voice,
                error = "대중교통은 지도 앱에서 안내합니다",
            )
            return
        }
        if (place.isEmpty()) return
        _state.value = NavGuideUi(preparing = true, destination = place, voiceEnabled = voice)
        loadJob = scope.launch {
            val fetched = TurnByTurnRouter.route(appContext, place, origin, mode)
            if (fetched == null) {
                Log.i(TAG, "No turn-by-turn route for '$place' (${mode.id})")
                onSessionText?.invoke(
                    "[시스템 지시 · 🧭 길안내] '$place'의 단계별 경로를 받지 못했습니다. 지도 앱 안내만 사용합니다. " +
                        "이 지시에는 답하지 말고, 카메라 화면과 GPS로 다음 행동을 안내하십시오.",
                )
                _state.value = NavGuideUi(
                    destination = place,
                    voiceEnabled = voice,
                    error = "지도 앱으로 안내합니다",
                )
                return@launch
            }
            route = fetched
            targetIndex = 0
            announcedBand = Int.MAX_VALUE
            minDistance = Double.MAX_VALUE
            lastStepBackAtMs = 0L
            _state.value = NavGuideUi(
                ready = true,
                destination = place,
                summary = fetched.summary,
                instruction = fetched.maneuvers.firstOrNull()?.instruction.orEmpty(),
                road = fetched.maneuvers.firstOrNull()?.road.orEmpty(),
                arrow = fetched.maneuvers.firstOrNull()?.arrow.orEmpty(),
                distanceToTurnM = fetched.maneuvers.firstOrNull()?.distanceToM?.toInt() ?: 0,
                remainingM = fetched.totalDistanceM.toInt(),
                voiceEnabled = voice,
                source = fetched.source,
            )
            speak("${NavInstructionText.start(fetched)} ${firstTurnSentence(fetched)}")
            onSessionText?.invoke(fetched.promptLine())
        }
    }

    /** One GPS fix: the spoken turns and the chip's distance to the next maneuver. */
    fun onFix(fix: LiveLocationFix) {
        val route = route ?: return
        if (_state.value.arrived) return
        val maneuvers = route.maneuvers
        if (maneuvers.isEmpty()) return
        val now = System.currentTimeMillis()
        // The destination itself is the last resort: nothing left to turn at.
        val target = maneuvers.getOrNull(targetIndex)
        if (target == null) {
            checkArrival(fix, route, now)
            return
        }
        val distance = LiveLocationTracker.metersBetween(fix.latitude, fix.longitude, target.lat, target.lng)
        if (distance <= ADVANCE_M) {
            advance(route)
            return
        }
        // Passed a turn and came back (a wrong street), or a GPS jump: step back one maneuver once.
        if (targetIndex > 0 && distance > minDistance + DRIFT_M && now - lastStepBackAtMs > 8_000L) {
            targetIndex -= 1
            announcedBand = Int.MAX_VALUE
            minDistance = Double.MAX_VALUE
            lastStepBackAtMs = now
        }
        minDistance = min(minDistance, distance)
        val remaining = remainingFrom(targetIndex, distance)
        val due = BANDS.firstOrNull { distance <= it && it < announcedBand }
        if (due != null && now - lastSpeakAtMs >= MIN_GAP_MS) {
            announcedBand = due
            speak(
                if (due <= 20) "곧 ${target.instruction}입니다.${if (target.road.isBlank()) "" else " ${target.road} 방향입니다."}"
                else NavInstructionText.spoken(due, target.instruction, target.road),
            )
        }
        _state.value = _state.value.copy(
            instruction = target.instruction,
            road = target.road,
            arrow = target.arrow,
            distanceToTurnM = distance.toInt(),
            remainingM = remaining.toInt(),
        )
    }

    /** Ends the navigation: no more speech, no more GPS turns, the chip disappears. */
    fun stop() {
        loadJob?.cancel()
        loadJob = null
        route = null
        onText = null
        targetIndex = 0
        announcedBand = Int.MAX_VALUE
        minDistance = Double.MAX_VALUE
        runCatching { speaker?.stop() }
        val voice = appContext?.let { isVoiceEnabled(it) } ?: true
        _state.value = NavGuideUi(voiceEnabled = voice)
    }

    /** Releases the speech engine when a session ends for good. */
    fun release() {
        stop()
        runCatching { speaker?.shutdown() }
        speaker = null
        appContext = null
    }

    private fun advance(route: NavRoute) {
        targetIndex += 1
        announcedBand = Int.MAX_VALUE
        minDistance = Double.MAX_VALUE
        val next = route.maneuvers.getOrNull(targetIndex)
        if (next == null) {
            // The last maneuver was just taken: the destination is next.
            _state.value = _state.value.copy(arrived = true, remainingM = 0, distanceToTurnM = 0)
            speak(NavInstructionText.ARRIVED)
            onText?.invoke(
                "[시스템 지시 · 🧭 길안내] 목적지 부근에 도착했습니다. 안내를 마칩니다. 이 지시에는 답하지 마십시오.",
            )
            this.route = null
            return
        }
        _state.value = _state.value.copy(
            instruction = next.instruction,
            road = next.road,
            arrow = next.arrow,
            distanceToTurnM = next.distanceToM.toInt(),
            remainingM = next.remainingM.toInt(),
        )
    }

    private fun checkArrival(fix: LiveLocationFix, route: NavRoute, now: Long) {
        val distance = LiveLocationTracker.metersBetween(
            fix.latitude,
            fix.longitude,
            route.destination.lat,
            route.destination.lng,
        )
        _state.value = _state.value.copy(remainingM = distance.toInt())
        if (distance <= ARRIVE_M && !_state.value.arrived) {
            _state.value = _state.value.copy(arrived = true, distanceToTurnM = 0)
            speak(NavInstructionText.ARRIVED)
            onText?.invoke(
                "[시스템 지시 · 🧭 길안내] 목적지 부근에 도착했습니다. 안내를 마칩니다. 이 지시에는 답하지 마십시오.",
            )
            this.route = null
            Log.i(TAG, "Arrived at '${route.query}' (${now})")
        }
    }

    /** The route left behind the current maneuver: the manoeuvre's own remaining plus the leg in progress. */
    private fun remainingFrom(index: Int, distanceToTarget: Double): Double {
        val route = route ?: return distanceToTarget
        val target = route.maneuvers.getOrNull(index) ?: return distanceToTarget
        return (target.remainingM - target.distanceToM + distanceToTarget).coerceAtLeast(distanceToTarget)
    }

    /** `300미터 앞에서 우회전입니다` for the first turn, so guidance starts with something useful. */
    private fun firstTurnSentence(route: NavRoute): String {
        val first = route.maneuvers.firstOrNull() ?: return ""
        return NavInstructionText.spoken(
            distanceM = first.distanceToM.toInt().coerceAtMost(500),
            instruction = first.instruction,
            road = first.road,
        )
    }

    private fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val context = appContext ?: return
        if (!isVoiceEnabled(context) || !_state.value.voiceEnabled) return
        val tts = speaker ?: createSpeaker(context).also { speaker = it }
        lastSpeakAtMs = System.currentTimeMillis()
        val utterance = "nav-${utteranceIds.getAndIncrement()}"
        tts.whenReady { engine ->
            runCatching { engine.speak(clean, utterance, TextToSpeech.QUEUE_FLUSH) }
        }
    }

    private fun createSpeaker(context: Context): TtsSpeaker = TtsSpeaker(
        context = context.applicationContext,
        tag = TAG,
        onInit = { engine, ok ->
            if (ok) {
                engine.setLanguage(Locale.KOREAN)
                engine.setSpeechRate(1.0f)
                engine.setAudioAttributes(NAV_AUDIO)
            } else {
                Log.i(TAG, "Navigation speech engine unavailable")
            }
        },
    )
}
