package com.fersaiyan.cyanbridge.ai.live

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 🎓 고등학생 1:1 과외 (P18, 2026-12-10) — the state the phone's Study Panel shows while a Live
 * session runs in the tutor mode.
 *
 * P15 made the mode hands-free (pen underline / double tap → explanation). P18 adds the guided
 * ladder the student can climb on the phone screen or by voice:
 *
 * - hint step `0` 대기 → `1` 방향 힌트 → `2` 핵심 식/구문 → `3` 결정적 힌트 → `4` 정답 공개,
 * - `easyMode` (중위권 눈높이 재설명),
 * - the subject the student is working on (`AUTO` until they pick 영어 or 수학),
 * - the JPEG of the problem frame the session just looked at, so the panel can show what was caught.
 *
 * Both client signals reset the ladder to step 1 with the new problem's frame: `[TUTOR_MARK_CHECK]`
 * (a 1.5 s hold after a pen mark, `GeminiLiveVisionController`) and `[PEN_DOUBLE_TAP]`
 * (`GeminiLiveClient`). The panel's chips move the same ladder, and each move sends the matching
 * client turn so the spoken answer stays in step with the badge.
 */
enum class TutorSubject(val id: String, val label: String, val chipLabel: String) {
    /** Let the tutor decide from the page (English words, sentences or a math problem). */
    AUTO("AUTO", "자동 판별", "자동"),

    /** 영어 단어·구문. */
    ENGLISH("ENGLISH", "영어", "영어"),

    /** 수학 문제·연습장. */
    MATH("MATH", "수학", "수학"),
    ;

    /** The next choice in the panel's one-tap cycle: 자동 → 영어 → 수학 → 자동. */
    fun next(): TutorSubject {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        /** A stored or model-written name, tolerant of `english`/`수학`/`math`. */
        fun fromId(raw: String?): TutorSubject {
            val text = raw?.trim().orEmpty()
            return when {
                text.isBlank() -> AUTO
                text.equals("ENGLISH", ignoreCase = true) || text.contains("영") -> ENGLISH
                text.equals("MATH", ignoreCase = true) || text.contains("수") -> MATH
                else -> AUTO
            }
        }
    }
}

/** Everything the Study Panel draws; [TutorSessionState.state] is the only writer. */
data class TutorSessionUi(
    val hintStep: Int = TutorSessionState.HINT_IDLE,
    val easyMode: Boolean = false,
    val subject: TutorSubject = TutorSubject.AUTO,
    val thumbnailJpeg: ByteArray? = null,
    val thumbnailAtMs: Long = 0L,
    /** Readable text of the marked word/sentence once the app can see one (a short label). */
    val lastTerm: String = "",
) {
    /** `🎓 1:1 과외 · 힌트 2/3`, `… · 정답 공개`, `… · 대기` — plus `· 쉬운 설명 ON`. */
    val badge: String
        get() {
            val ladder = when {
                hintStep <= TutorSessionState.HINT_IDLE -> "대기"
                hintStep >= TutorSessionState.HINT_ANSWER -> "정답 공개"
                else -> "힌트 $hintStep/${TutorSessionState.HINT_LAST}"
            }
            val easy = if (easyMode) " · 🐣 쉬운 설명 ON" else ""
            return "🎓 1:1 과외 · $ladder$easy"
        }

    /** True once a problem frame is in hand, so the thumbnail strip can be drawn. */
    val hasThumbnail: Boolean get() = thumbnailJpeg != null && thumbnailJpeg.isNotEmpty()
}

/**
 * The tutor session's ladder, kept in one process-wide object: the Live screen and the foreground
 * service both feed it (pen signals), and the Study Panel reads it. Not persisted — a new Live
 * session starts at 대기.
 */
object TutorSessionState {
    /** No problem caught yet: the first chip asks for the mark instead of a higher hint. */
    const val HINT_IDLE = 0

    /** 방향 힌트: which condition/concept to use. */
    const val HINT_FIRST = 1

    /** 핵심 식/구문: the shape of the equation or the grammar point, not the answer. */
    const val HINT_SECOND = 2

    /** 결정적 힌트: the last step before the answer. */
    const val HINT_LAST = 3

    /** 정답·해설 공개. */
    const val HINT_ANSWER = 4

    /** A frame older than this no longer shows the problem being asked about. */
    private const val THUMBNAIL_MAX_AGE_MS = 30_000L

    /** The panel preview never needs more than this many pixels on its long edge. */
    private const val THUMBNAIL_MAX_EDGE = 720

    private val _state = MutableStateFlow(TutorSessionUi())

    /** The panel's state; Compose collects it with `collectAsState()`. */
    val state: StateFlow<TutorSessionUi> = _state.asStateFlow()

    /**
     * A new problem was caught (pen mark held 1.5 s, pen double tap, or the 🎓 button): the ladder
     * returns to 방향 힌트 and the panel shows the frame the tutor is looking at. When no fresh frame
     * is available the previous thumbnail stays, so the panel never flickers empty.
     */
    fun onNewProblem(atMs: Long = System.currentTimeMillis()): TutorSessionUi {
        val frame = GeminiLiveFrameArchive.shared.latest()
        val fresh = frame?.takeIf {
            val age = atMs - it.capturedAtMs
            age >= 0L && age <= THUMBNAIL_MAX_AGE_MS
        }
        val current = _state.value
        val next = current.copy(
            hintStep = HINT_FIRST,
            thumbnailJpeg = fresh?.jpeg ?: current.thumbnailJpeg,
            thumbnailAtMs = fresh?.capturedAtMs ?: current.thumbnailAtMs,
        )
        _state.value = next
        return next
    }

    /**
     * `[💡 힌트 더]`: one rung up (1 → 2 → 3), stopping at the 결정적 힌트. Returns the step the next
     * request should ask for; a session with no problem yet starts at 1.
     */
    fun nextHint(): Int {
        val current = _state.value
        val step = when {
            current.hintStep >= HINT_ANSWER -> HINT_ANSWER
            current.hintStep < HINT_FIRST -> HINT_FIRST
            current.hintStep >= HINT_LAST -> HINT_LAST
            else -> current.hintStep + 1
        }
        _state.value = current.copy(hintStep = step)
        return step
    }

    /** `[✅ 정답 보기]`: the ladder jumps to 정답 공개 and stays there until a new problem arrives. */
    fun showAnswer(): Int {
        _state.value = _state.value.copy(hintStep = HINT_ANSWER)
        return HINT_ANSWER
    }

    /** `[🐣 쉬운 말로]`: true when the easy explanation was switched on, false when switched off. */
    fun toggleEasyMode(): Boolean {
        val next = !_state.value.easyMode
        _state.value = _state.value.copy(easyMode = next)
        return next
    }

    fun setEasyMode(on: Boolean) {
        _state.value = _state.value.copy(easyMode = on)
    }

    /** The subject chip: 자동 → 영어 → 수학 → 자동. */
    fun cycleSubject(): TutorSubject {
        val next = _state.value.subject.next()
        _state.value = _state.value.copy(subject = next)
        return next
    }

    /** A short label of what was caught, under the preview (`이차방정식 3번`, `regard`). */
    fun setLastTerm(term: String) {
        val clean = term.trim().take(40)
        if (clean.isNotEmpty()) _state.value = _state.value.copy(lastTerm = clean)
    }

    /** A finished explanation was saved: the badge's ladder goes back to 대기 for the next problem. */
    fun onSaved() {
        _state.value = _state.value.copy(hintStep = HINT_IDLE)
    }

    /** New session or leaving the mode: nothing caught, ladder at 대기, easy explanation off. */
    fun reset() {
        _state.value = TutorSessionUi()
    }

    /** The preview bitmap at panel size, or null while there is no frame. Call off the main thread. */
    fun thumbnailBitmap(jpeg: ByteArray? = _state.value.thumbnailJpeg): Bitmap? {
        if (jpeg == null || jpeg.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds) }
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest > 0 && longest / (sample * 2) >= THUMBNAIL_MAX_EDGE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) }.getOrNull()
    }
}
