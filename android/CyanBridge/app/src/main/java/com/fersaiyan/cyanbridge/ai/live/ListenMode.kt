package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.fersaiyan.cyanbridge.shared.prefs.AssistantPrefs
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 🎧 v11: 지금 Live 세션이 어느 단계인지. 화면 위쪽 작은 배지 하나로 "연결 중인지, 듣고 있는지,
 * 왜 안 되는지"가 바로 보이게 한다(v10 은 아무 표시가 없어 "전혀 안됨"과 "대기 중"을 구별할 수 없었다).
 */
enum class ListenSessionPhase {
    /** 세션이 아직 없다(카드를 눌렀지만 마이크 권한·시작 전). */
    IDLE,

    /** 토큰 요청·WebSocket 연결·재연결 중. */
    CONNECTING,

    /** setupComplete 이후 — 마이크가 Gemini 로 가고 있다. */
    LISTENING,

    /** 세션이 오류로 끝났다(배지에 사유). */
    ERROR,
}

/**
 * 🎧 동시통역 듣기 (v10, 2026-12-17) — 성종님 요청: "영어 세미나, 영어회의, 영어 영화등 외국어를
 * 동시통역으로 이어폰으로 들을수 있게 해줬으면 좋겠어요".
 *
 * 🌐 마주보기 통역([InterpreterMode])과 **완전히 분리된** 일방향 동시통역입니다.
 *
 * - **마이크**: 폰 내장 마이크(`TYPE_BUILTIN_MIC`, `VOICE_RECOGNITION`) 하나만 씁니다. 세미나 강단·
 *   회의실 탁자·영화/TV 스피커 소리를 잡아야 하므로 블루투스 SCO 는 잡지 않습니다.
 * - **출력**: 오직 내 이어폰(블루투스 A2DP / 유선·USB·BLE 헤드셋)으로만 한국어 통역을 냅니다.
 *   이어폰이 없으면 **폰 스피커로 새지 않게 아무것도 재생하지 않고 자막만** 보여 줍니다
 *   (`🔊 스피커 허용`을 직접 켜면 그때만 폰 스피커를 씁니다).
 * - **지연 최소화**: 상대가 정해져 있으므로 v8/v9의 화자 확정 대기 버퍼(2.5초)를 태우지 않고,
 *   Live 가 보낸 번역 오디오를 들어오는 즉시 이어폰으로 내보냅니다.
 * - **자막**: 정방향 패널 — 위에는 지금 원문(외국어)+한국어, 아래에는 지난 문장이 시간순으로 쌓입니다.
 *
 * 상태는 프로세스 공용 객체라 화면과 안경 버튼 서비스가 같은 것을 봅니다.
 *
 * 🎧 v11 (2026-12-18): 머리말의 연결 상태 배지([ListenSessionPhase])와 "다시 시작" 단추를 위해
 * 세션 단계·수신 여부를 상태에 함께 담습니다.
 */
data class ListenUiState(
    val active: Boolean = false,
    /** 듣는 외국어(한국어로 통역해 들을 언어). 기존 통역 언어 목록을 그대로 씁니다. */
    val language: InterpreterLanguage = InterpreterLanguage.ENGLISH,
    /** 🔇 자막만 보기: 통역 소리를 내지 않고 글자만 보여 준다. */
    val muted: Boolean = false,
    /** 이어폰이 붙어 있는지(없으면 자막 전용 배너). */
    val headsetConnected: Boolean = false,
    /** 🔊 스피커 허용: 이어폰이 없을 때만 명시적으로 켜는 폰 스피커 출력(기본 꺼짐). */
    val speakerAllowed: Boolean = false,
    /** 지난 문장들(오래된 것부터). */
    val lines: List<ListenLine> = emptyList(),
    /** 지금 말하는 중인 원문(외국어)과 한국어 통역. */
    val liveForeign: String = "",
    val liveKorean: String = "",
    /** 한 줄 안내(저장 결과 등). */
    val notice: String = "",
    /** 💾 보관함 저장으로 남긴 파일 수(화면 칩에 표시). */
    val savedFiles: Int = 0,
    /** 🎧 v11: Live 세션 연결 단계(머리말 작은 배지). */
    val phase: ListenSessionPhase = ListenSessionPhase.IDLE,
    /** 배지에 함께 보이는 세션 상세(오류 사유·재연결 안내). */
    val phaseDetail: String = "",
    /** v11: 이번 세션에서 모델의 통역 오디오가 도착했는지(아직이면 모델이 말하지 않은 것). */
    val modelSpoke: Boolean = false,
    /** v11: 이번 세션에서 마이크가 받아 적힌 원문이 있었는지(없으면 마이크 소리가 안 닿는 것). */
    val heardSpeech: Boolean = false,
)

/** 한 문장: 들린 외국어 원문과 그 한국어 통역. */
data class ListenLine(
    val foreign: String,
    val korean: String,
)

/**
 * Live 의 전사 조각을 자막 패널의 줄로 모으는 순수 Kotlin 조립기(단위 테스트).
 *
 * 마주보기 통역과 달리 화자 판별이 없습니다: 입력 전사는 언제나 외국어 원문, 출력 전사는 언제나
 * 한국어 통역입니다. 입력만 끝나고 번역이 아직 오지 않은 턴은 들고 있다가, 모델 턴이 끝날 때
 * 두 줄을 한 문장으로 묶습니다.
 */
class ListenTurns(private val maxLines: Int = DEFAULT_MAX_LINES) {
    data class Snapshot(
        /** Finished lines, oldest first. */
        val lines: List<ListenLine>,
        val foreign: String,
        val korean: String,
    )

    private val input = StringBuilder()
    private val output = StringBuilder()
    private val history = ArrayDeque<ListenLine>()

    /** 자막 패널이 그리는 지난 문장 전체(오래된 것부터). */
    @Synchronized
    fun lines(): List<ListenLine> = history.toList()

    /** A fragment of what the microphone heard (the foreign speech). */
    @Synchronized
    fun onInputDelta(text: String) = append(input, text)

    /** A fragment of Gemini's Korean translation. */
    @Synchronized
    fun onOutputDelta(text: String) = append(output, text)

    /**
     * 모델 턴이 끝났다. 원문과 번역이 모두 있는 문장만 남기고, 번역이 아직 오지 않은 턴은 계속
     * 들고 있는다(다음 턴에서 이어 붙임). 남긴 문장을 돌려준다.
     */
    @Synchronized
    fun complete(): ListenLine? {
        val foreign = input.toString().trim()
        val korean = output.toString().trim()
        return when {
            // 박수·배경음만 들려 아무 말도 없던 턴.
            foreign.isEmpty() && korean.isEmpty() -> null
            // 원문만 왔고 번역은 다음 턴에 온다.
            korean.isEmpty() -> null
            else -> {
                val line = ListenLine(foreign = foreign, korean = korean)
                history.addLast(line)
                while (history.size > maxLines) history.removeFirst()
                input.setLength(0)
                output.setLength(0)
                line
            }
        }
    }

    @Synchronized
    fun reset() {
        history.clear()
        input.setLength(0)
        output.setLength(0)
    }

    /** What the panel shows now: past lines and the sentence in progress. */
    @Synchronized
    fun snapshot(): Snapshot = Snapshot(
        lines = history.toList(),
        foreign = input.toString().trim(),
        korean = output.toString().trim(),
    )

    /** Appends one fragment, keeping Korean and Latin text readable without doubling spaces. */
    private fun append(target: StringBuilder, text: String) {
        val piece = text.trim()
        if (piece.isEmpty()) return
        if (target.isNotEmpty() && needsSpace(target.last(), piece.first())) target.append(' ')
        target.append(piece)
    }

    companion object {
        /** 회의·세미나 한 편(1~2시간)의 자막을 넉넉히 담는 줄 수. 넘치면 오래된 줄부터 버린다. */
        const val DEFAULT_MAX_LINES = 600

        /** No space before these (they attach to the previous word in both Korean and Latin text). */
        private const val NO_SPACE_BEFORE = ",.!?，。！？、:;)]}’”…%"

        private fun needsSpace(last: Char, next: Char): Boolean =
            !last.isWhitespace() && !next.isWhitespace() && NO_SPACE_BEFORE.indexOf(next) < 0
    }
}

/** The physical output one translation chunk goes to in 🎧 동시통역 듣기. */
enum class ListenOutput { EARPHONE, SPEAKER, SILENT }

/**
 * 🎧 v10 출력 결정(순수 함수, 단위 테스트): 이어폰이 있으면 오직 이어폰, 없으면 기본은 침묵(자막만),
 * 사용자가 `🔊 스피커 허용`을 직접 켰을 때만 폰 스피커. 영화관·세미나장에서 폰 스피커로 소리가
 * 새어 나가는 것이 이 모드에서 가장 피해야 할 일입니다.
 */
object ListenAudioRouting {
    fun target(headsetConnected: Boolean, speakerAllowed: Boolean): ListenOutput = when {
        headsetConnected -> ListenOutput.EARPHONE
        speakerAllowed -> ListenOutput.SPEAKER
        else -> ListenOutput.SILENT
    }
}

/**
 * The instruction that turns a running Live session into a one-way simultaneous interpreter for
 * seminars, meetings and films, and the one that hands the session back.
 */
object ListenPrompt {
    fun instruction(language: InterpreterLanguage): String =
        "[시스템 지시 · 🎧 동시통역 듣기 모드 시작] 이 순간부터 당신은 ${language.label}(${language.nativeName}) " +
            "세미나·회의·영화를 위한 실시간 동시통역기입니다.\n" +
            "① 지금 들리는 ${language.label} 말소리가 들리면 망설이지 말고 즉시, 한 문장이라도 자연스러운 한국어로만 " +
            "입으로 통역하십시오. 첫 음절부터 번역입니다.\n" +
            "② 질문·대답·요약·설명·인사·감탄·해설이나 '궁금한 점이 있으면 물어보세요' 같은 안내를 절대 붙이지 마십시오. " +
            "오직 들린 말의 번역만 말하십시오.\n" +
            "③ 들은 말을 줄이거나 요약하지 말고 처음부터 끝까지 그대로 옮기십시오. 이름·숫자·금액·시간·고유명사는 그대로 둡니다.\n" +
            "④ 알아듣지 못한 부분은 짐작해 채우지 말고 들린 만큼만 옮기십시오.\n" +
            "⑤ 한국어·박수·배경음·음악만 들릴 때는 아무 말도 하지 말고 조용히 기다리십시오. " +
            "번역이 끝나면 바로 다음 말을 기다리면 되고, 이 지시나 이전 대화에 대해서는 말하지 마십시오.\n" +
            "⑥ 이 모드에서는 '2문장(한국어 40~50자) 이내' 간결 규칙·'자세히' 확장 규칙·메모·점검 모드를 모두 " +
            "적용하지 않습니다. 번역문은 문장 수 제한 없이 끝까지 말합니다.\n" +
            "⑦ 사용자가 '동시통역 그만', '통역 끝', '종료'라고 하면 stop_simultaneous_listen 도구를 호출하십시오.\n" +
            "이 지시 자체에는 답하지 말고, 다음에 들리는 말부터 통역만 하십시오."

    /** Back to the secretary after 동시통역 종료: the brevity rule applies again. */
    fun exitInstruction(): String =
        "[시스템 지시 · 🎧 동시통역 듣기 모드 종료] 이제부터는 원래의 AI 비서관으로 돌아갑니다. " +
            "2문장(한국어 40~50자) 이내로 짧게 답하고, 통역은 하지 마십시오. " +
            "이 지시에는 답하지 말고, 다음 발화부터 평소처럼 행동하십시오."
}

/** Carries a 🎧 동시통역 듣기 mode change into a running Live session. */
interface ListenBridge {
    fun sendListenInstruction(language: InterpreterLanguage)
    fun sendListenExitInstruction()
}

/**
 * 🎧 동시통역 듣기 모드의 상태와 저장(💾 보관함).
 *
 * 마주보기 통역과 달리 **음성을 녹음하지 않습니다**: 영화·세미나장에서 남의 말을 소리째 파일로
 * 남기는 일은 피하고, 화면에 쌓인 원문+한국어 자막만 `.md` 로 보관합니다.
 */
object ListenMode {
    private const val TAG = "ListenMode"

    /** 자막 저장 파일이 들어가는 메모 하위 폴더. 보관함 개수에 그대로 잡힙니다. */
    const val NOTE_FOLDER = "W630_Memos/동시통역노트"

    private val _state = MutableStateFlow(ListenUiState())
    val state: StateFlow<ListenUiState> = _state.asStateFlow()

    private val turns = ListenTurns()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var active = false

    /** 통역 세션이 시작된 시각(저장 파일 이름·머리말). */
    @Volatile
    private var startedAtMs = 0L

    /** 이번 세션에서 마지막으로 저장한 줄 수(종료 시 중복 저장 방지). */
    @Volatile
    private var savedLines = 0

    /** 🔇 자막만 보기. [GeminiLiveAudioIo] 가 번역 덩어리마다 읽는다. */
    @Volatile
    var mutedOutput: Boolean = false
        private set

    /** 🔊 스피커 허용(이어폰 없을 때만). [GeminiLiveAudioIo] 가 읽는다. */
    @Volatile
    var speakerAllowedOutput: Boolean = false
        private set

    /** 모드가 켜지고 꺼질 때 마이크·출력 경로를 다시 잡게 하는 훅(살아 있는 Live 세션이 등록). */
    @Volatile
    var audioRouteListener: (() -> Unit)? = null

    fun isActive(): Boolean = active

    fun lines(): List<ListenLine> = turns.lines()

    fun language(context: Context): InterpreterLanguage = runCatching {
        InterpreterLanguage.fromId(AssistantPrefs.Listen.language[context.applicationContext])
    }.getOrDefault(InterpreterLanguage.ENGLISH)

    fun muted(context: Context): Boolean = runCatching {
        AssistantPrefs.Listen.muted[context.applicationContext]
    }.getOrDefault(false)

    fun speakerAllowed(context: Context): Boolean = runCatching {
        AssistantPrefs.Listen.speakerAllowed[context.applicationContext]
    }.getOrDefault(false)

    /** Enters the mode; the subtitle panel appears at once and 🌐 마주보기 통역은 함께 닫는다. */
    fun activate(context: Context) = activate(context, language(context))

    fun activate(context: Context, language: InterpreterLanguage) {
        if (InterpreterMode.isActive()) InterpreterMode.deactivate(context)
        setLanguage(context, language)
        active = true
        mutedOutput = muted(context)
        speakerAllowedOutput = speakerAllowed(context)
        turns.reset()
        startedAtMs = System.currentTimeMillis()
        savedLines = 0
        publish(
            active = true,
            notice = "",
            savedFiles = 0,
            phase = ListenSessionPhase.IDLE,
            phaseDetail = "",
            modelSpoke = false,
            heardSpeech = false,
        )
        refreshHeadset(context)
        notifyAudioRoute()
        Log.i(TAG, "동시통역 듣기 시작 language=${language.id} muted=$mutedOutput speaker=$speakerAllowedOutput")
    }

    /**
     * Leaves the mode. 화면에 쌓인 자막이 있는데 아직 저장하지 않았다면 보관함에 남기고 닫는다
     * (사용자가 저장 버튼을 누르기 전에 나가도 회의 기록을 잃지 않게).
     */
    fun deactivate(context: Context) {
        if (!active) return
        active = false
        val live = turns.snapshot()
        val lines = turns.lines() + if (live.foreign.isNotBlank() || live.korean.isNotBlank()) {
            listOf(ListenLine(live.foreign, live.korean))
        } else {
            emptyList()
        }
        turns.reset()
        publish(
            active = false,
            lines = emptyList(),
            liveForeign = "",
            liveKorean = "",
            notice = "",
            phase = ListenSessionPhase.IDLE,
            phaseDetail = "",
            modelSpoke = false,
            heardSpeech = false,
        )
        if (lines.size > savedLines) save(context, lines, autoSaved = true)
        notifyAudioRoute()
        Log.i(TAG, "동시통역 듣기 종료 lines=${lines.size}")
    }

    /** 💾 보관함 저장: 지금까지 쌓인 원문+한국어 전문을 메모 폴더에 `.md` 로 남긴다. */
    fun saveNow(context: Context) {
        if (!active) return
        val lines = turns.lines()
        if (lines.isEmpty()) {
            notice("저장할 자막이 아직 없습니다")
            return
        }
        save(context, lines, autoSaved = false)
    }

    private fun save(context: Context, lines: List<ListenLine>, autoSaved: Boolean) {
        if (lines.isEmpty()) return
        val app = context.applicationContext
        val savedAt = System.currentTimeMillis()
        val beganAt = if (startedAtMs > 0L) startedAtMs else savedAt
        val name = "동시통역_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(beganAt))
        val body = ListenTranscript.markdown(
            language = language(app),
            startedAtMs = beganAt,
            endedAtMs = savedAt,
            lines = lines,
        )
        val printedLines = lines.size
        scope.launch {
            runCatching {
                W630DocumentStore(app).write(
                    folder = NOTE_FOLDER,
                    displayName = "$name.md",
                    mimeType = "text/markdown",
                    bytes = body.toByteArray(Charsets.UTF_8),
                )
            }.onSuccess { path ->
                savedLines = maxOf(savedLines, printedLines)
                val prefix = if (autoSaved) "💾 자동 저장: " else "💾 보관함에 저장: "
                notice("$prefix$path (${printedLines}문장)")
                toast(app, "$prefix$path")
                publish(savedFiles = _state.value.savedFiles + 1)
                Log.i(TAG, "동시통역 자막 저장 $path lines=$printedLines auto=$autoSaved")
            }.onFailure { error ->
                notice("저장하지 못했습니다: ${error.message ?: "알 수 없는 오류"}")
                toast(app, "동시통역 자막을 저장하지 못했습니다: ${error.message ?: "알 수 없는 오류"}")
                Log.w(TAG, "동시통역 자막 저장 실패: ${error.javaClass.simpleName} ${error.message}")
            }
        }
    }

    /** 📋 전체 복사에 쓰는 전문: 원문과 한국어를 한 줄씩 번갈아. */
    fun fullText(context: Context): String = buildString {
        append("🎧 동시통역 듣기 · ${language(context).label} → 한국어\n")
        val live = turns.snapshot()
        val all = turns.lines() + if (live.foreign.isNotBlank() || live.korean.isNotBlank()) {
            listOf(ListenLine(live.foreign, live.korean))
        } else {
            emptyList()
        }
        all.forEachIndexed { index, line ->
            if (index > 0) append('\n')
            if (line.foreign.isNotBlank()) append(line.foreign).append('\n')
            if (line.korean.isNotBlank()) append(line.korean).append('\n')
        }
    }

    fun setLanguage(context: Context, language: InterpreterLanguage) {
        runCatching { AssistantPrefs.Listen.language[context.applicationContext] = language.id }
        publish(language = language)
    }

    /** 🔇 자막만 보기: 소리는 내지 않고 글자만(지난 줄은 그대로). */
    fun setMuted(context: Context, muted: Boolean) {
        runCatching { AssistantPrefs.Listen.muted[context.applicationContext] = muted }
        mutedOutput = muted
        publish(muted = muted)
    }

    fun toggleMuted(context: Context) = setMuted(context, !_state.value.muted)

    /** 🔊 스피커 허용: 이어폰이 없을 때만 폰 스피커로 통역을 내보낸다(기본 꺼짐). */
    fun setSpeakerAllowed(context: Context, allowed: Boolean) {
        runCatching { AssistantPrefs.Listen.speakerAllowed[context.applicationContext] = allowed }
        speakerAllowedOutput = allowed
        publish(speakerAllowed = allowed)
    }

    fun toggleSpeakerAllowed(context: Context) = setSpeakerAllowed(context, !_state.value.speakerAllowed)

    /** [GeminiLiveAudioIo] 가 이어폰 연결 상태를 화면 배너·칩에 알린다(바뀔 때만). */
    fun setHeadsetConnected(connected: Boolean) {
        if (_state.value.headsetConnected == connected) return
        _state.value = _state.value.copy(headsetConnected = connected)
    }

    /**
     * 첫 통역 덩어리가 오기 전에도 배너가 맞게 뜨도록 지금 연결된 출력 장치를 한 번 읽는다.
     * A2DP·유선·USB·BLE 헤드셋이 있으면 "이어폰으로 듣는 중", 없으면 자막 전용 배너다.
     */
    fun refreshHeadset(context: Context) {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val outputs = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrDefault(emptyArray<AudioDeviceInfo>())
        setHeadsetConnected(outputs.any { it.type in HEADSET_TYPES })
    }

    /** One transcription fragment from Live; ignored unless the mode is on. */
    fun onTranscript(input: Boolean, text: String) {
        if (!active || text.isBlank()) return
        if (input) turns.onInputDelta(text) else turns.onOutputDelta(text)
        val snapshot = turns.snapshot()
        publish(
            lines = snapshot.lines,
            liveForeign = snapshot.foreign,
            liveKorean = snapshot.korean,
            heardSpeech = _state.value.heardSpeech || input,
        )
    }

    /**
     * 🎧 v11: Live 세션의 연결 단계를 배지에 그대로 옮긴다(화면·안경 서비스가 같은 함수를 부른다).
     * "화면은 열렸는데 아무 일도 없다"를 "연결 중 / 듣는 중 / 오류: …"로 구별할 수 있게 한다.
     */
    fun onLiveState(state: GeminiLiveState, detail: String) {
        if (!active) return
        val phase = when (state) {
            GeminiLiveState.REQUESTING_TOKEN, GeminiLiveState.CONNECTING, GeminiLiveState.RECONNECTING ->
                ListenSessionPhase.CONNECTING
            GeminiLiveState.LISTENING -> ListenSessionPhase.LISTENING
            GeminiLiveState.ERROR -> ListenSessionPhase.ERROR
            GeminiLiveState.IDLE, GeminiLiveState.STOPPED -> ListenSessionPhase.IDLE
        }
        val detailText = detail.trim().takeIf { it.isNotEmpty() && it.length < 120 }.orEmpty()
        if (_state.value.phase == phase && _state.value.phaseDetail == detailText) return
        _state.value = _state.value.copy(phase = phase, phaseDetail = detailText)
        Log.i(TAG, "동시통역 세션 ${state.name} → ${phase.name} $detailText")
    }

    /**
     * 🎧 v11: 모델이 보낸 통역 오디오 한 덩어리가 도착했다. 소리·자막이 모두 멈춘 상황에서
     * "모델은 말하고 있는데 이어폰 경로가 없다"와 "모델도 말하지 않는다"를 구별하는 표지다.
     */
    fun onAudioChunk(bytes: Int) {
        if (!active || bytes <= 0) return
        if (_state.value.modelSpoke) return
        _state.value = _state.value.copy(modelSpoke = true)
    }

    /** Gemini finished a translation: the sentence moves into the scrolling list. */
    fun onTurnComplete() {
        if (!active) return
        val completed = turns.complete()
        val snapshot = turns.snapshot()
        publish(lines = snapshot.lines, liveForeign = snapshot.foreign, liveKorean = snapshot.korean)
        if (completed != null) Log.i(TAG, "동시통역 문장 lines=${snapshot.lines.size} chars=${completed.korean.length}")
    }

    fun resetTranscript() {
        turns.reset()
        publish(lines = emptyList(), liveForeign = "", liveKorean = "")
    }

    /** The system-instruction tail for a session that starts while the mode is on. */
    fun sessionInstruction(context: Context): String =
        if (active) ListenPrompt.instruction(language(context)) else ""

    /** 저장된 선택(언어·자막만·스피커 허용)을 화면 상태에 반영한다. */
    fun refreshFromStore(context: Context) {
        mutedOutput = muted(context)
        speakerAllowedOutput = speakerAllowed(context)
        publish(
            language = language(context),
            muted = mutedOutput,
            speakerAllowed = speakerAllowedOutput,
        )
        refreshHeadset(context)
    }

    /** 이어폰으로 칠 수 있는 출력 장치 — A2DP·유선·USB·BLE 헤드셋. */
    private val HEADSET_TYPES: Set<Int> = buildSet {
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        add(AudioDeviceInfo.TYPE_USB_HEADSET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(AudioDeviceInfo.TYPE_BLE_HEADSET)
            add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }
    }

    /** 저장 결과 한 줄(패널 아래에 그대로 보인다). */
    fun notice(text: String) {
        _state.value = _state.value.copy(notice = text)
    }

    private fun notifyAudioRoute() {
        runCatching { audioRouteListener?.invoke() }
    }

    private fun toast(context: Context, message: String) {
        mainHandler.post { runCatching { Toast.makeText(context, message, Toast.LENGTH_LONG).show() } }
    }

    private fun publish(
        active: Boolean = _state.value.active,
        language: InterpreterLanguage = _state.value.language,
        muted: Boolean = _state.value.muted,
        speakerAllowed: Boolean = _state.value.speakerAllowed,
        lines: List<ListenLine> = _state.value.lines,
        liveForeign: String = _state.value.liveForeign,
        liveKorean: String = _state.value.liveKorean,
        notice: String = _state.value.notice,
        savedFiles: Int = _state.value.savedFiles,
        phase: ListenSessionPhase = _state.value.phase,
        phaseDetail: String = _state.value.phaseDetail,
        modelSpoke: Boolean = _state.value.modelSpoke,
        heardSpeech: Boolean = _state.value.heardSpeech,
    ) {
        _state.value = _state.value.copy(
            active = active,
            language = language,
            muted = muted,
            speakerAllowed = speakerAllowed,
            lines = lines,
            liveForeign = liveForeign,
            liveKorean = liveKorean,
            notice = notice,
            savedFiles = savedFiles,
            phase = phase,
            phaseDetail = phaseDetail,
            modelSpoke = modelSpoke,
            heardSpeech = heardSpeech,
        )
    }
}

/** 💾 보관함 저장 파일의 머리말·본문(순수 함수, 단위 테스트). */
object ListenTranscript {
    fun markdown(
        language: InterpreterLanguage,
        startedAtMs: Long,
        endedAtMs: Long,
        lines: List<ListenLine>,
    ): String = buildString {
        append("# 🎧 동시통역 듣기 · ${language.label} → 한국어\n\n")
        append("- 시작: ").append(stamp(startedAtMs)).append('\n')
        append("- 종료: ").append(stamp(endedAtMs)).append('\n')
        val minutes = ((endedAtMs - startedAtMs).coerceAtLeast(0) / 60_000L)
        append("- 길이: ").append(minutes).append("분 · ").append(lines.size).append("문장\n")
        append("- 방식: 폰 마이크로 들은 ").append(language.label).append("를 이어폰으로 한국어 동시통역(원문+번역 기록)\n\n")
        append("---\n\n")
        lines.forEach { line ->
            if (line.foreign.isNotBlank()) append("**").append(line.foreign.trim()).append("**\n\n")
            if (line.korean.isNotBlank()) append(line.korean.trim()).append("\n\n")
        }
    }

    private fun stamp(atMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(atMs))
}
