package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import com.fersaiyan.cyanbridge.shared.prefs.AssistantPrefs
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A language pair of the 🌐 마주보기 실시간 통역 모드: Korean on the user's side, this language on the
 * partner's side. [id] is what `start_interpreter_mode` receives and what is stored; [label] is
 * what the Korean UI shows; [nativeName] is what the person across the table reads.
 */
enum class InterpreterLanguage(
    val id: String,
    val label: String,
    val nativeName: String,
    /** BCP-47 tag, for logs and for prompts that name the language to Gemini. */
    val speechTag: String,
) {
    ENGLISH("ENGLISH", "영어", "English", "en-US"),
    JAPANESE("JAPANESE", "일본어", "日本語", "ja-JP"),
    CHINESE("CHINESE", "중국어", "中文", "zh-CN"),
    SPANISH("SPANISH", "스페인어", "Español", "es-ES"),
    VIETNAMESE("VIETNAMESE", "베트남어", "Tiếng Việt", "vi-VN"),
    THAI("THAI", "태국어", "ไทย", "th-TH"),
    ;

    /** "영어 · English", for the chip that names the pair. */
    val displayName: String get() = "$label · $nativeName"

    companion object {
        /**
         * A tool argument, a stored id or what the user said ("english", "영어", "Japanese",
         * "영어로 통역해 줘", "en"): anything unknown keeps [fallback] (the language already chosen).
         */
        fun fromId(raw: String?, fallback: InterpreterLanguage = ENGLISH): InterpreterLanguage {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return fallback
            return values().firstOrNull { it.id.equals(clean, ignoreCase = true) }
                ?: values().firstOrNull { it.label == clean }
                ?: values().firstOrNull { it.nativeName.equals(clean, ignoreCase = true) }
                ?: values().firstOrNull { clean.contains(it.label) }
                ?: values().firstOrNull { it.speechTag.substringBefore('-').equals(clean, ignoreCase = true) }
                ?: fallback
        }
    }
}

/** Which side of the table a translated utterance came from. */
enum class InterpreterSpeaker { ME, PARTNER }

/**
 * 🌐 v6 통역 출력 경로. [AUTO] 는 방향별 분리다 — 내가 말한 한국어의 번역은 상대방이 듣도록
 * **폰 스피커**로, 상대방이 말한 외국어의 번역은 내가 듣도록 **이어폰**(없으면 폰 스피커)으로.
 * 통역 화면의 출력 칩을 누르면 AUTO → SPEAKER_BOTH → HEADSET → AUTO 순서로 바뀐다.
 */
enum class InterpreterOutputRoute(val id: String, val label: String) {
    AUTO("AUTO", "🔊 내 번역 → 폰 스피커"),
    SPEAKER_BOTH("SPEAKER_BOTH", "🔊 모두 폰 스피커"),
    HEADSET("HEADSET", "🎧 모두 이어폰"),
    ;

    fun next(): InterpreterOutputRoute = when (this) {
        AUTO -> SPEAKER_BOTH
        SPEAKER_BOTH -> HEADSET
        HEADSET -> AUTO
    }

    companion object {
        /** A stored id anything unknown keeps [AUTO] (the v6 default). */
        fun fromId(raw: String?): InterpreterOutputRoute =
            values().firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/** The physical output a translation chunk goes to. */
enum class InterpreterOutputDevice { SPEAKER, EARPHONE }

/**
 * Which output one reply chunk should use. Pure Kotlin so the interpreter's routing is unit tested.
 *
 * Live's first audio chunk can arrive before (or without) the input transcription that names the
 * speaker, so every case that is not certainly the partner's translation goes to the **phone
 * speaker**: that is what the person across the table must hear, and it is also the safe default
 * while nothing is known yet. Only a confirmed [InterpreterSpeaker.PARTNER] moves back to the
 * earphone, and only while an earphone is connected.
 */
object InterpreterOutputRouting {
    /**
     * 🌐 v8: 이 덩어리를 **잠깐 붙잡아** 화자 확정을 기다려야 하는지.
     *
     * 방향별 분리([InterpreterOutputRoute.AUTO]) + 이어폰 연결 상태에서 화자를 아직 모를 때만 참이다.
     * 그때 그냥 내보내면 폰 스피커(ME 기본값)로 나가는데, 상대가 영어로 말한 경우라면 그 한국어
     * 번역이 이어폰이 아니라 폰 스피커로 새어 나온다(성종님 v7 실기 제보). 화자가 확정되는 즉시
     * [GeminiLiveAudioIo] 가 모아 둔 덩어리를 확정된 방향으로 내보낸다.
     *
     * '모두 폰 스피커'·'모두 이어폰'은 화자와 무관하게 방향이 정해져 있으니 기다리지 않는다.
     */
    fun waitsForSpeaker(
        route: InterpreterOutputRoute,
        speaker: InterpreterSpeaker?,
        headsetConnected: Boolean,
    ): Boolean = route == InterpreterOutputRoute.AUTO && headsetConnected && speaker == null

    fun device(
        route: InterpreterOutputRoute,
        speaker: InterpreterSpeaker?,
        headsetConnected: Boolean,
    ): InterpreterOutputDevice = when (route) {
        InterpreterOutputRoute.HEADSET -> if (headsetConnected) InterpreterOutputDevice.EARPHONE else InterpreterOutputDevice.SPEAKER
        InterpreterOutputRoute.SPEAKER_BOTH -> InterpreterOutputDevice.SPEAKER
        InterpreterOutputRoute.AUTO -> when {
            !headsetConnected -> InterpreterOutputDevice.SPEAKER
            speaker == InterpreterSpeaker.PARTNER -> InterpreterOutputDevice.EARPHONE
            else -> InterpreterOutputDevice.SPEAKER
        }
    }
}

/** One exchanged utterance: the Korean line and the partner-language line of the same turn. */
data class InterpreterTurn(
    val korean: String,
    val foreign: String,
    val speaker: InterpreterSpeaker,
)

/** Everything the split screen draws; owned by [InterpreterMode]. */
data class InterpreterUiState(
    val active: Boolean = false,
    val language: InterpreterLanguage = InterpreterLanguage.ENGLISH,
    /** true = the partner pane is rotated 180°, so the person across the table reads it upright. */
    val partnerRotated: Boolean = true,
    val phoneMicFirst: Boolean = true,
    val quiet: Boolean = false,
    /** 🌐 v6 출력 경로(화면 칩): 내 번역 → 폰 스피커, 상대 번역 → 이어폰. */
    val output: InterpreterOutputRoute = InterpreterOutputRoute.AUTO,
    /** 이어폰(블루투스·유선)이 붙어 있는지. 있으면 상대 번역이 이어폰으로 간다. */
    val headsetConnected: Boolean = false,
    /** Finished turns, oldest first (at most [InterpreterTurns.DEFAULT_MAX_TURNS]). */
    val turns: List<InterpreterTurn> = emptyList(),
    /** The turn being spoken now, Korean side and partner side. */
    val liveKorean: String = "",
    val liveForeign: String = "",
    /** True while 🎙 녹음·기록 중: the microphone audio and every turn are being saved. */
    val recording: Boolean = false,
    /** When the saved session started, for the ● 녹음·기록 중 clock. */
    val recordingStartedAtMs: Long = 0L,
    /** One line about the last save ("통역 기록 저장: …"), shown under the controls. */
    val notice: String = "",
)

/**
 * Assembles Gemini Live's transcription deltas into the two panes of the interpreter screen.
 *
 * Live sends `inputTranscription` (what the microphone heard) and `outputTranscription` (what
 * Gemini is saying) as fragments of the same exchange. Which side of the table spoke is read from
 * the script of the input: Hangul means the user spoke Korean, anything else is the partner. The
 * Korean line and the partner-language line of one exchange are then both known, whichever side
 * started it. Pure Kotlin, no Android types, so it is unit tested.
 */
class InterpreterTurns(private val maxTurns: Int = DEFAULT_MAX_TURNS) {
    data class Snapshot(
        /** Finished exchanges, oldest first. */
        val turns: List<InterpreterTurn>,
        val korean: String,
        val foreign: String,
        /** Who is speaking in the exchange in progress, when it can be told. */
        val speaker: InterpreterSpeaker? = null,
    )

    private val input = StringBuilder()
    private val output = StringBuilder()
    private val history = ArrayDeque<InterpreterTurn>()

    /** A fragment of what the microphone heard. */
    @Synchronized
    fun onInputDelta(text: String) = append(input, text)

    /** A fragment of what Gemini is saying (the translation). */
    @Synchronized
    fun onOutputDelta(text: String) = append(output, text)

    /**
     * One of Gemini's turn completions. Live ends the user's turn first and the model's turn after it,
     * so an input-only turn is kept and archived together with the translation that follows; a remark
     * Gemini made without hearing anything (its own confirmation) is dropped.
     *
     * Returns the exchange this call completed, or null while the translation is still coming — the
     * recorder saves every returned turn, including the ones the screen has already scrolled past.
     */
    @Synchronized
    fun complete(): InterpreterTurn? {
        val snapshot = current()
        val heard = input.isNotEmpty()
        val spoken = output.isNotEmpty()
        return when {
            snapshot.korean.isBlank() && snapshot.foreign.isBlank() -> {
                clearLive()
                null
            }
            // The user (or the partner) finished speaking; Gemini's translation is still coming.
            heard && !spoken -> null
            // Gemini spoke without an exchange (e.g. "통역을 시작합니다"): not a translation pair.
            !heard && spoken -> {
                clearLive()
                null
            }
            else -> {
                val speaker = snapshot.speaker ?: InterpreterSpeaker.ME
                val turn = InterpreterTurn(snapshot.korean, snapshot.foreign, speaker)
                history.addLast(turn)
                while (history.size > maxTurns) history.removeFirst()
                clearLive()
                turn
            }
        }
    }

    @Synchronized
    fun reset() {
        history.clear()
        clearLive()
    }

    /** What the screen shows now: the finished history and the exchange in progress. */
    @Synchronized
    fun snapshot(): Snapshot {
        val current = current()
        return Snapshot(
            turns = history.toList(),
            korean = current.korean,
            foreign = current.foreign,
            speaker = current.speaker,
        )
    }

    private data class Live(
        val korean: String,
        val foreign: String,
        val speaker: InterpreterSpeaker?,
    )

    private fun current(): Live {
        val heard = input.toString().trim()
        val spoken = output.toString().trim()
        val speaker = when {
            heard.isNotEmpty() -> if (InterpreterScript.looksKorean(heard)) InterpreterSpeaker.ME else InterpreterSpeaker.PARTNER
            spoken.isEmpty() -> null
            // Nothing heard (e.g. a very late input transcript): the script of the reply decides.
            InterpreterScript.looksKorean(spoken) -> InterpreterSpeaker.PARTNER
            else -> InterpreterSpeaker.ME
        }
        return when (speaker) {
            InterpreterSpeaker.ME -> Live(korean = heard, foreign = spoken, speaker = speaker)
            InterpreterSpeaker.PARTNER -> Live(korean = spoken, foreign = heard, speaker = speaker)
            null -> Live(korean = "", foreign = "", speaker = null)
        }
    }

    private fun clearLive() {
        input.setLength(0)
        output.setLength(0)
    }

    /** Appends one fragment, keeping Korean and Latin text readable without doubling spaces. */
    private fun append(target: StringBuilder, text: String) {
        val piece = text.trim()
        if (piece.isEmpty()) return
        if (target.isNotEmpty() && needsSpace(target.last(), piece.first())) target.append(' ')
        target.append(piece)
    }

    companion object {
        const val DEFAULT_MAX_TURNS = 4

        /** No space before these (they attach to the previous word in both Korean and Latin text). */
        private const val NO_SPACE_BEFORE = ",.!?，。！？、:;)]}’”…%"

        private fun needsSpace(last: Char, next: Char): Boolean =
            !last.isWhitespace() && !next.isWhitespace() && NO_SPACE_BEFORE.indexOf(next) < 0
    }
}

/** Script helpers shared by the interpreter screen and its tests. */
object InterpreterScript {
    /** True when [text] is mostly Hangul, i.e. the microphone heard the Korean-speaking user. */
    fun looksKorean(text: String): Boolean {
        var hangul = 0
        var letters = 0
        for (char in text) {
            when {
                char in '가'..'힣' || char in 'ᄀ'..'ᇿ' || char in 'ㄱ'..'ㅣ' -> {
                    hangul++
                    letters++
                }
                char.isLetter() -> letters++
            }
        }
        if (hangul == 0) return false
        return letters == 0 || hangul * 100 / letters >= HANGUL_SHARE_PERCENT
    }

    /** A language is mostly Hangul when at least this share of its letters is Hangul. */
    private const val HANGUL_SHARE_PERCENT = 20
}

/**
 * The instruction that turns a running Gemini Live session into a strict bidirectional
 * interpreter, and the one that hands the session back to the secretary. Sent as a
 * `clientContent` turn when the mode starts mid-session, and appended to the setup's system
 * instruction when a session begins while the mode is on.
 */
object InterpreterPrompt {
    fun instruction(language: InterpreterLanguage): String =
        "[시스템 지시 · 🌐 마주보기 실시간 통역 모드 시작] 지금부터 당신은 한국어와 ${language.label}(${language.nativeName}) " +
            "사이를 옮기는 충실한 양방향 통역사입니다. " +
            "사용자가 한국어로 말하면 ${language.label}로, 상대방이 ${language.label}로 말하면 한국어로 즉시 통역해 " +
            "소리로 읽어 주십시오.\n" +
            "1. 통역만 하십시오. 인사, 설명, 요약, 감상, 되묻는 말, 사과를 덧붙이지 마십시오.\n" +
            "2. 생략하거나 줄이지 말고, 들은 말을 처음부터 끝까지 자연스럽고 정확하게 옮기십시오.\n" +
            "3. 화자가 바뀌면 통역 방향도 곧바로 바뀝니다. 두 사람이 번갈아 말해도 방향을 헷갈리지 마십시오.\n" +
            "4. 숫자·이름·금액·시간·주소는 그대로 옮기고, 알아듣지 못한 부분은 짐작하지 말고 들은 대로 두십시오.\n" +
            "5. 이 모드에서는 앞서 정한 '2문장(한국어 40~50자) 이내' 간결 규칙, '자세히' 확장 규칙, 메모·쇼츠·점검 모드 " +
            "규칙을 모두 적용하지 않습니다. 통역문은 문장 수 제한 없이 끝까지 말하십시오.\n" +
            "6. 사용자가 '통역 그만', '통역 끝', '통역 종료'라고 하면 stop_interpreter_mode 도구를 호출하십시오.\n" +
            "이 지시 자체에는 답하지 말고, 다음에 들리는 말부터 통역만 하십시오."

    /** Back to the secretary after 통역 종료: the brevity rule applies again. */
    fun exitInstruction(): String =
        "[시스템 지시 · 🌐 마주보기 실시간 통역 모드 종료] 이제부터는 원래의 AI 비서관으로 돌아갑니다. " +
            "2문장(한국어 40~50자) 이내로 짧게 답하고, 통역은 하지 마십시오. " +
            "이 지시에는 답하지 말고, 다음 발화부터 평소처럼 행동하십시오."
}

/**
 * Lets a Live session (the phone screen or the glasses-button service) carry a mode change into
 * Gemini: the instruction goes as a `clientContent` turn right after the tool response.
 */
interface InterpreterBridge {
    fun sendInterpreterInstruction(language: InterpreterLanguage)
    fun sendInterpreterExitInstruction()
}

/**
 * 🌐 마주보기 실시간 통역 모드: the language pair, the three toggles, and the two-pane transcript.
 *
 * The mode belongs to the running Live session ([isActive] is memory only), so a session that ends
 * does not leave the next one in interpreter mode; the language and the toggles are stored, so the
 * next session opens with the user's choices. Both the Live screen and the glasses-button service
 * read this object, and the screen draws it from [state].
 */
object InterpreterMode {
    private val _state = MutableStateFlow(InterpreterUiState())
    val state: StateFlow<InterpreterUiState> = _state.asStateFlow()

    private val turns = InterpreterTurns()

    @Volatile
    private var active = false

    /** Read by GeminiLiveAudioIo for every reply chunk; set from the quiet toggle. */
    @Volatile
    var quietOutput: Boolean = false
        private set

    /** Read by GeminiLiveAudioIo when it opens the microphone; set from the mic toggle. */
    @Volatile
    var phoneMicFirstOutput: Boolean = true
        private set

    /** 🌐 v6 출력 경로. [GeminiLiveAudioIo] 가 번역 덩어리마다 읽는다. */
    @Volatile
    var outputRouteOutput: InterpreterOutputRoute = InterpreterOutputRoute.AUTO
        private set

    /**
     * 지금 나가는 번역의 화자. 입력 전사의 문자(한글/외국어)로 정해지고, 번역 오디오가 이 값에 따라
     * 폰 스피커·이어폰으로 나뉜다. 아직 모르면 null 이고 그때는 폰 스피커가 기본이다.
     */
    @Volatile
    var outputSpeakerOutput: InterpreterSpeaker? = null
        private set

    /**
     * 통역 시작·종료를 오디오 경로에 알린다. 마이크를 새 경로(폰 마이크 ↔ 이어폰)로 다시 열게 하는
     * 훅이며, 살아 있는 Live 세션(GeminiLiveClient)이 등록한다.
     */
    @Volatile
    var audioRouteListener: (() -> Unit)? = null

    /**
     * 🌐 v8: 화자 확정 대기 버퍼를 다루는 오디오 훅. 화자가 확정되면 모아 둔 번역 오디오를 즉시
     * 내보내고, 턴이 끝나거나 통역이 꺼지면 남은 버퍼를 폴백 재생/폐기하게 한다.
     * 살아 있는 Live 세션([GeminiLiveClient] → [GeminiLiveAudioIo])이 등록한다.
     */
    interface InterpreterAudioHooks {
        /** 입력 전사로 화자가 ME/PARTNER 로 확정되는 순간(대기 중인 오디오를 지체 없이 재생). */
        fun onSpeakerResolved(speaker: InterpreterSpeaker)

        /** 모델 턴이 끝났다. 아직 화자를 몰라 버퍼가 남아 있으면 [fallbackSpeaker](없으면 폰 스피커)로 내보낸다. */
        fun onTurnComplete(fallbackSpeaker: InterpreterSpeaker?)

        /** 통역 모드가 꺼졌다: 남은 대기 버퍼를 재생하지 않고 비운다. */
        fun onDeactivated()
    }

    /** 🌐 v8 화자 확정 대기 버퍼 훅(살아 있는 Live 세션이 등록·해제한다). */
    @Volatile
    var audioHoldListener: InterpreterAudioHooks? = null

    fun isActive(): Boolean = active

    /** The language chip the user last chose (stored; ENGLISH before the first choice). */
    fun language(context: Context): InterpreterLanguage = runCatching {
        InterpreterLanguage.fromId(AssistantPrefs.Interpreter.language[context.applicationContext])
    }.getOrDefault(InterpreterLanguage.ENGLISH)

    fun partnerRotated(context: Context): Boolean = runCatching {
        AssistantPrefs.Interpreter.partnerRotated[context.applicationContext]
    }.getOrDefault(true)

    fun phoneMicFirst(context: Context): Boolean = runCatching {
        AssistantPrefs.Interpreter.phoneMicFirst[context.applicationContext]
    }.getOrDefault(true)

    fun quiet(context: Context): Boolean = runCatching {
        AssistantPrefs.Interpreter.quiet[context.applicationContext]
    }.getOrDefault(false)

    /** 🌐 출력 경로(저장된 값; AUTO 가 기본). */
    fun output(context: Context): InterpreterOutputRoute = runCatching {
        InterpreterOutputRoute.fromId(AssistantPrefs.Interpreter.output[context.applicationContext])
    }.getOrDefault(InterpreterOutputRoute.AUTO)

    /** Enters the mode (voice command or the 🌐 button); the split screen appears at once. */
    fun activate(context: Context) = activate(context, language(context))

    fun activate(context: Context, language: InterpreterLanguage) {
        // 🎧 v10: 마주보기 통역과 동시통역 듣기는 같은 Live 세션에서 함께 켜지지 않는다.
        if (ListenMode.isActive()) ListenMode.deactivate(context)
        // 언어 칩을 바꾸면 이 함수가 다시 불립니다: 그때는 녹음을 끊지 않고 언어만 갱신합니다.
        val wasActive = active
        setLanguage(context, language)
        active = true
        quietOutput = quiet(context)
        phoneMicFirstOutput = phoneMicFirst(context)
        outputRouteOutput = output(context)
        outputSpeakerOutput = null
        turns.reset()
        // 🎙 저장은 필요할 때만: 저장을 켜지 않았으면 녹음(.wav)도 기록(.md)도 만들지 않는다.
        val recording = if (wasActive) _state.value.recording else autoSave(context)
        if (wasActive) {
            if (recording) InterpreterRecording.updateLanguage(language)
        } else if (recording) {
            // 저장이 켜져 있으면 통역이 시작되는 순간부터 음성과 대화를 저장한다(끝나면 .wav·.md 로 남는다).
            InterpreterRecording.start(context, language)
        }
        publish(
            active = true,
            output = outputRouteOutput,
            recording = recording,
            // 지난 통역의 저장 안내가 새 통역 화면에 남지 않게 비운다.
            notice = "",
            recordingStartedAtMs = when {
                !recording -> 0L
                wasActive -> _state.value.recordingStartedAtMs
                else -> System.currentTimeMillis()
            },
        )
        // 통역은 폰 마이크·폰 스피커를 함께 쓴다: 마이크를 새 경로로 다시 연다.
        notifyAudioRoute()
    }

    /** 🎙 통역 저장 설정(기본 꺼짐): 통역을 시작할 때부터 녹음·기록할지. */
    fun autoSave(context: Context): Boolean = runCatching {
        AssistantPrefs.Interpreter.autoSave[context.applicationContext]
    }.getOrDefault(false)

    /** 통역 화면을 열기 전에 고르는 설정: 다음 통역부터 음성·대화를 저장할지. */
    fun setAutoSavePref(context: Context, enabled: Boolean) {
        runCatching { AssistantPrefs.Interpreter.autoSave[context.applicationContext] = enabled }
    }

    /** 🎙 저장 칩: 통역 중에 바로 켜고 끈다. 고른 값은 다음 통역에도 기억된다. */
    fun toggleRecording(context: Context) = setRecordingEnabled(context, !_state.value.recording)

    /**
     * 🎙 저장: 통역 중에 켜면 지금부터 음성·기록을 남기고, 도중에 끄면 그때까지의 기록을 저장하고 멈춘다.
     */
    fun setRecordingEnabled(context: Context, enabled: Boolean) {
        setAutoSavePref(context, enabled)
        if (!active) {
            // 통역 화면 밖에서 바꾼 경우: 다음 통역을 위한 설정만 남긴다.
            publish(recording = false, recordingStartedAtMs = 0L)
            return
        }
        val wasRecording = _state.value.recording
        when {
            enabled && !wasRecording -> {
                InterpreterRecording.start(context, language(context))
                publish(
                    recording = true,
                    recordingStartedAtMs = System.currentTimeMillis(),
                    notice = "🎙 녹음·기록을 시작합니다. 통역을 마치면 W630_Memos 에 저장됩니다.",
                )
            }
            !enabled && wasRecording -> {
                val snapshot = turns.snapshot()
                InterpreterRecording.finish(context, snapshot.korean, snapshot.foreign, snapshot.speaker)
                publish(
                    recording = false,
                    recordingStartedAtMs = 0L,
                    notice = "🎙 녹음·기록을 마쳤습니다. 지금까지의 음성·대화를 저장했습니다.",
                )
            }
        }
    }

    fun deactivate(context: Context) {
        // 화면이 지운 마지막 교환까지 기록에 남기도록 스냅샷을 먼저 떠 둔다.
        val snapshot = turns.snapshot()
        active = false
        outputSpeakerOutput = null
        // 🌐 v8: 아직 화자를 몰라 모아 둔 번역 오디오는 다음 통역으로 넘기지 않고 버린다.
        runCatching { audioHoldListener?.onDeactivated() }
        turns.reset()
        publish(active = false, recording = false, recordingStartedAtMs = 0L, notice = "")
        InterpreterRecording.finish(context, snapshot.korean, snapshot.foreign, snapshot.speaker)
        // 통역이 끝나면 통신(이어폰) 라우트와 이어폰 마이크로 돌아간다.
        notifyAudioRoute()
    }

    /** 📝 요약 저장: 세션을 끝내지 않고 지금까지의 기록·음성·요약을 Documents/W630_Memos 에 남긴다. */
    fun saveSummary(context: Context) {
        if (!active) return
        if (!_state.value.recording) {
            // 저장을 켜지 않고 통역했다면 남길 음성이 없다: 저장할 것이 있다면 턴을 안내한다.
            notice("먼저 '🎙 저장'을 켜면 녹음과 기록이 저장됩니다")
            return
        }
        InterpreterRecording.saveNow(context)
    }

    /** 저장 결과 한 줄(녹음·기록·요약). 통역 화면 아래에 그대로 보인다. */
    fun notice(text: String) {
        _state.value = _state.value.copy(notice = text)
    }

    fun setLanguage(context: Context, language: InterpreterLanguage) {
        runCatching { AssistantPrefs.Interpreter.language[context.applicationContext] = language.id }
        publish(language = language)
    }

    fun setPartnerRotated(context: Context, rotated: Boolean) {
        runCatching { AssistantPrefs.Interpreter.partnerRotated[context.applicationContext] = rotated }
        publish(partnerRotated = rotated)
    }

    fun togglePartnerRotation(context: Context) = setPartnerRotated(context, !_state.value.partnerRotated)

    fun setPhoneMicFirst(context: Context, first: Boolean) {
        runCatching { AssistantPrefs.Interpreter.phoneMicFirst[context.applicationContext] = first }
        phoneMicFirstOutput = first
        publish(phoneMicFirst = first)
    }

    fun setQuiet(context: Context, quiet: Boolean) {
        runCatching { AssistantPrefs.Interpreter.quiet[context.applicationContext] = quiet }
        quietOutput = quiet
        publish(quiet = quiet)
    }

    /** 🌐 출력 경로 칩: 내 번역은 상대에게(폰 스피커) / 상대 번역은 나에게(이어폰). */
    fun setOutput(context: Context, route: InterpreterOutputRoute) {
        runCatching { AssistantPrefs.Interpreter.output[context.applicationContext] = route.id }
        outputRouteOutput = route
        publish(output = route)
    }

    /** 출력 칩을 눌렀을 때: AUTO → 모두 폰 스피커 → 모두 이어폰 → AUTO. */
    fun toggleOutput(context: Context) = setOutput(context, _state.value.output.next())

    /** [GeminiLiveAudioIo] 가 이어폰 연결 상태를 화면 칩에 알린다(바뀔 때만 상태를 갱신). */
    fun setHeadsetConnected(connected: Boolean) {
        if (_state.value.headsetConnected == connected) return
        _state.value = _state.value.copy(headsetConnected = connected)
    }

    private fun notifyAudioRoute() {
        runCatching { audioRouteListener?.invoke() }
    }

    /** One transcription fragment from Live; ignored unless the mode is on. */
    fun onTranscript(input: Boolean, text: String) {
        if (!active || text.isBlank()) return
        if (input) turns.onInputDelta(text) else turns.onOutputDelta(text)
        val snapshot = turns.snapshot()
        // 이번 교환의 화자가 정해지면 그 방향으로 오디오를 보낸다(모르면 폰 스피커 유지).
        val resolved = snapshot.speaker
        if (resolved != null) {
            val changed = outputSpeakerOutput != resolved
            outputSpeakerOutput = resolved
            // 🌐 v8: 화자가 확정되는 순간, 화자를 기다리며 모아 둔 번역 오디오를 확정된 방향으로
            // (상대 번역 → 이어폰) 지체 없이 내보낸다.
            if (changed) runCatching { audioHoldListener?.onSpeakerResolved(resolved) }
        }
        publishTranscript(snapshot)
    }

    /** Gemini finished speaking its translation. */
    fun onTurnComplete() {
        if (!active) return
        // 🌐 v8: 아직 화자가 확정되지 않아 모아 둔 번역 오디오가 있으면, 지금까지의 화자
        // (모르면 폰 스피커)로 내보낸 뒤 이번 턴을 정리한다.
        runCatching { audioHoldListener?.onTurnComplete(turns.snapshot().speaker ?: outputSpeakerOutput) }
        val completed = turns.complete()
        if (completed != null) {
            InterpreterRecording.onTurn(completed)
            // 번역이 끝났다: 다음 발화의 입력 전사가 화자를 다시 정할 때까지 기본(폰 스피커)으로 둔다.
            outputSpeakerOutput = null
        }
        publishTranscript()
    }

    fun resetTranscript() {
        turns.reset()
        publishTranscript()
    }

    /** The system-instruction tail for a session that starts while the mode is on. */
    fun sessionInstruction(context: Context): String =
        if (active) InterpreterPrompt.instruction(language(context)) else ""

    /** Restores the stored choices into the state shown before a session starts. */
    fun refreshFromStore(context: Context) {
        quietOutput = quiet(context)
        phoneMicFirstOutput = phoneMicFirst(context)
        outputRouteOutput = output(context)
        publish(
            language = language(context),
            partnerRotated = partnerRotated(context),
            phoneMicFirst = phoneMicFirst(context),
            quiet = quiet(context),
            output = outputRouteOutput,
        )
    }

    private fun publishTranscript(snapshot: InterpreterTurns.Snapshot = turns.snapshot()) {
        _state.value = _state.value.copy(
            turns = snapshot.turns,
            liveKorean = snapshot.korean,
            liveForeign = snapshot.foreign,
        )
    }

    private fun publish(
        active: Boolean = _state.value.active,
        language: InterpreterLanguage = _state.value.language,
        partnerRotated: Boolean = _state.value.partnerRotated,
        phoneMicFirst: Boolean = _state.value.phoneMicFirst,
        quiet: Boolean = _state.value.quiet,
        output: InterpreterOutputRoute = _state.value.output,
        recording: Boolean = _state.value.recording,
        recordingStartedAtMs: Long = _state.value.recordingStartedAtMs,
        notice: String = _state.value.notice,
    ) {
        _state.value = _state.value.copy(
            active = active,
            language = language,
            partnerRotated = partnerRotated,
            phoneMicFirst = phoneMicFirst,
            quiet = quiet,
            output = output,
            recording = recording,
            recordingStartedAtMs = recordingStartedAtMs,
            notice = notice,
        )
    }
}
