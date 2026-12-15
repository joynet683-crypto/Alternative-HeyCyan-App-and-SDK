package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the Live session is told when 🧭 길안내 starts and while it runs. The text is plain and
 * short on purpose: the model reads it as a user turn, combines it with the camera frames it is
 * already receiving, and answers in one spoken sentence.
 */
object NavigationPrompt {
    fun opening(destination: String?, fix: LiveLocationFix?): String = buildString {
        append("[시스템 지시 · 🧭 길안내 모드 시작] 사용자가 길 안내를 요청했습니다. ")
        if (!destination.isNullOrBlank()) {
            append("목적지: ")
            append(destination.trim())
            append(". ")
        } else {
            append("목적지는 사용자가 말하면 그때 받아 적으십시오. ")
        }
        fix?.let {
            append("현재 위치: ")
            append(it.describe())
            append(". ")
        }
        append("지금부터 GPS 위치·바라보는 방향과 카메라 화면(횡단보도, 표지판, 가게 간판, 계단, 차량)을 함께 보며 ")
        append("다음 10~20미터에서 할 행동을 한 문장으로만 안내하십시오. ")
        append("위험물이나 지나치는 목적지가 보이면 먼저 짧게 알리고, 확실하지 않을 때는 지어내지 말고 ")
        append("주변에서 확인할 것을 한 가지만 물으십시오. ")
        append("이 지시 자체에는 답하지 말고, 다음 위치 업데이트나 사용자 발화부터 안내하십시오.")
    }

    fun update(fix: LiveLocationFix, voiceGuided: Boolean = false): String = buildString {
        append("[GPS 위치 업데이트] ")
        append(fix.describe())
        append(". 시각 ")
        append(TIME.format(LocalDateTime.now()))
        if (voiceGuided) {
            // 🧭 귀로 듣는 길안내 (P19) 가 회전을 직접 읽고 있으므로, 세션은 침묵을 유지한다.
            append(". 지금은 앱의 단계별 음성 안내가 나가고 있습니다. 이 업데이트에는 답하지 말고, ")
            append("사용자가 길을 물을 때만 이 경로를 기준으로 한 문장으로 답하십시오. ")
            append("차나 사람이 다가오는 등 위험이 보이면 안내보다 먼저 짧게 알리십시오.")
            return@buildString
        }
        append(". 지금 카메라 화면과 이 위치·방향을 함께 판단해, 다음 행동을 한 문장(40~50자)으로 안내하십시오. ")
        append("경로를 벗어났거나 방향이 반대면 한 문장으로 바로잡아 주고, 위험이 보이면 안내보다 먼저 알리십시오. ")
        append("새로 볼 것이 없으면 짧게 침묵하십시오.")
    }

    fun stopped(): String =
        "[시스템 지시 · 🧭 길안내 모드 종료] 길안내를 마쳤습니다. 이제부터는 평소처럼 묻는 말에 2문장 이내로 답하십시오. " +
            "이 지시에는 답하지 마십시오."

    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.KOREA)
}

/** What a Live session says about its navigation when Gemini asks. */
data class NavigationUiState(
    val active: Boolean = false,
    val destination: String = "",
    /** The one-line chip: "📍 사남면 · 북동쪽". */
    val line: String = "",
    val fix: LiveLocationFix? = null,
    /** How the user travels; 대중교통 has no free step route and only uses the map app. */
    val mode: NavTravelMode = NavTravelMode.TRANSIT,
)

/**
 * 🧭 길안내's live half: the GPS/compass tracker, the periodic position turns sent into the running
 * Gemini Live session, and the one-line status the screen shows.
 *
 * It belongs to the running session (like [InterpreterMode]): [start] when a destination is asked
 * for, [stop] when the session ends, so a later session never keeps tracking the user in the
 * background.
 */
object NavigationMode {
    private val _state = MutableStateFlow(NavigationUiState())
    val state: StateFlow<NavigationUiState> = _state.asStateFlow()

    private var tracker: LiveLocationTracker? = null
    private var sendText: ((String) -> Unit)? = null
    private var lastSentAtMs = 0L
    private var lastSentFix: LiveLocationFix? = null

    fun isActive(): Boolean = _state.value.active

    /**
     * Starts tracking and tells the session it is navigating. False when location permission is
     * missing: the map app can still be opened, and the caller asks for the permission.
     *
     * 🧭 음성 길안내 (P19) starts with the same fix: [VoiceNavGuide] fetches the turn-by-turn route in the
     * background and speaks the maneuvers as the user moves; when there is no route (대중교통, an
     * unknown place) the map app's own guidance stands alone.
     */
    fun start(
        context: Context,
        destination: String?,
        mode: NavTravelMode = NavTravelMode.TRANSIT,
        onText: (String) -> Unit,
    ): Boolean {
        val appContext = context.applicationContext
        stop(notifySession = false)
        val newTracker = LiveLocationTracker(appContext) { fix -> onFix(appContext, fix) }
        if (!newTracker.start()) {
            newTracker.stop()
            return false
        }
        tracker = newTracker
        sendText = onText
        lastSentAtMs = 0L
        lastSentFix = null
        val fix = newTracker.lastFix ?: LiveLocationTracker.lastKnown(appContext)
        _state.value = NavigationUiState(
            active = true,
            destination = destination?.trim().orEmpty(),
            line = chipLine(fix),
            fix = fix,
            mode = mode,
        )
        onText(NavigationPrompt.opening(destination, fix))
        VoiceNavGuide.start(appContext, destination?.trim().orEmpty(), mode, fix, onText)
        return true
    }

    /** Ends 🧭 길안내 and hands the session back to ordinary conversation. */
    fun stop(notifySession: Boolean = true) {
        val wasActive = _state.value.active
        tracker?.stop()
        tracker = null
        lastSentFix = null
        lastSentAtMs = 0L
        _state.value = NavigationUiState()
        VoiceNavGuide.stop()
        if (wasActive && notifySession) sendText?.invoke(NavigationPrompt.stopped())
        sendText = null
    }

    /** 레시피·질문 while navigating keeps the same session send path. */
    fun sendToSession(text: String) {
        sendText?.invoke(text)
    }

    private fun onFix(context: Context, fix: LiveLocationFix) {
        val previous = lastSentFix
        _state.value = _state.value.copy(fix = fix, line = chipLine(fix))
        // 🧭 귀로 듣는 길안내: every fix moves the turn-by-turn guide too (it speaks on its own).
        VoiceNavGuide.onFix(fix)
        val now = System.currentTimeMillis()
        val moved = LiveLocationTracker.metersBetween(previous, fix)
        // A turn every 12 s when the user is actually moving, and a heartbeat every 30 s when
        // standing still (a mall, a platform): enough to keep Gemini anchored, cheap on tokens.
        val due = when {
            previous == null -> true
            now - lastSentAtMs >= STILL_INTERVAL_MS -> true
            now - lastSentAtMs >= MOVE_INTERVAL_MS && moved >= MOVE_DISTANCE_M -> true
            else -> false
        }
        if (!due) return
        lastSentAtMs = now
        lastSentFix = fix
        sendText?.invoke(NavigationPrompt.update(fix, voiceGuided = VoiceNavGuide.state.value.ready))
    }

    private fun chipLine(fix: LiveLocationFix?): String {
        val place = fix?.address?.takeIf { it.isNotBlank() }
            ?: fix?.let { String.format(Locale.US, "%.4f, %.4f", it.latitude, it.longitude) }
            ?: "위치 확인 중"
        val heading = fix?.headingDeg?.let { LiveLocationTracker.compassLabel(it) + "쪽" }
        return if (heading != null) "$place · $heading" else place
    }

    /**
     * The `get_current_location` answer: live fix while navigating, otherwise the system's last known
     * one. Null when location permission is missing.
     */
    fun currentFix(context: Context): LiveLocationFix? =
        _state.value.fix ?: tracker?.lastFix ?: LiveLocationTracker.lastKnown(context)

    fun locationReport(context: Context): String? = currentFix(context)?.describe()

    fun accuracyLabel(fix: LiveLocationFix?): String =
        fix?.let { "±${it.accuracyM.roundToInt()}m" }.orEmpty()

    /** 오전/오후 independent season line, for the recipe prompt and the chip. */
    fun seasonOf(date: LocalDate = LocalDate.now()): String = when (date.monthValue) {
        3, 4, 5 -> "봄"
        6, 7, 8 -> "여름"
        9, 10, 11 -> "가을"
        else -> "겨울"
    }

    private const val MOVE_INTERVAL_MS = 12_000L
    private const val STILL_INTERVAL_MS = 30_000L
    private const val MOVE_DISTANCE_M = 10.0
}

/**
 * How a Live session answers 🧭 길안내 tools: the phone screen asks for the location permission
 * itself (it is the only one that can), the glasses-button service has no UI and says so. Returned
 * strings are the values the tool response carries.
 */
interface NavigationBridge {
    /** "started" when GPS turns began, "needs_permission" when the user must allow location, else "failed". */
    fun startGpsGuidance(destination: String?, mode: NavTravelMode): String

    fun stopGpsGuidance()
}

/**
 * The Live screen on top of the app, if any. A voice tool can arrive while the session runs from the
 * glasses button; then there is no screen to ask for a permission, and [host] is null.
 */
object LiveNavigationControl {
    @Volatile
    var host: NavigationBridge? = null
}
