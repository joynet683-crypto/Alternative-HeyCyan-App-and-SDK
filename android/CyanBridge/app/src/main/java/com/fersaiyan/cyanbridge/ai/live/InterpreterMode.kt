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
    /** Finished turns, oldest first (at most [InterpreterTurns.DEFAULT_MAX_TURNS]). */
    val turns: List<InterpreterTurn> = emptyList(),
    /** The turn being spoken now, Korean side and partner side. */
    val liveKorean: String = "",
    val liveForeign: String = "",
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
     */
    @Synchronized
    fun complete() {
        val snapshot = current()
        val heard = input.isNotEmpty()
        val spoken = output.isNotEmpty()
        when {
            snapshot.korean.isBlank() && snapshot.foreign.isBlank() -> clearLive()
            // The user (or the partner) finished speaking; Gemini's translation is still coming.
            heard && !spoken -> return
            // Gemini spoke without an exchange (e.g. "통역을 시작합니다"): not a translation pair.
            !heard && spoken -> clearLive()
            else -> {
                val speaker = snapshot.speaker ?: InterpreterSpeaker.ME
                history.addLast(InterpreterTurn(snapshot.korean, snapshot.foreign, speaker))
                while (history.size > maxTurns) history.removeFirst()
                clearLive()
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

    /** Enters the mode (voice command or the 🌐 button); the split screen appears at once. */
    fun activate(context: Context) = activate(context, language(context))

    fun activate(context: Context, language: InterpreterLanguage) {
        setLanguage(context, language)
        active = true
        quietOutput = quiet(context)
        phoneMicFirstOutput = phoneMicFirst(context)
        turns.reset()
        publish(active = true)
    }

    fun deactivate(context: Context) {
        active = false
        turns.reset()
        publish(active = false)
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

    /** One transcription fragment from Live; ignored unless the mode is on. */
    fun onTranscript(input: Boolean, text: String) {
        if (!active || text.isBlank()) return
        if (input) turns.onInputDelta(text) else turns.onOutputDelta(text)
        publishTranscript()
    }

    /** Gemini finished speaking its translation. */
    fun onTurnComplete() {
        if (!active) return
        turns.complete()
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
        publish(
            language = language(context),
            partnerRotated = partnerRotated(context),
            phoneMicFirst = phoneMicFirst(context),
            quiet = quiet(context),
        )
    }

    private fun publishTranscript() {
        val snapshot = turns.snapshot()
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
    ) {
        _state.value = _state.value.copy(
            active = active,
            language = language,
            partnerRotated = partnerRotated,
            phoneMicFirst = phoneMicFirst,
            quiet = quiet,
        )
    }
}
