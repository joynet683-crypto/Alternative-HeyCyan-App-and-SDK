package com.fersaiyan.cyanbridge.ai.live

import kotlin.math.abs

/**
 * 🎓 고등학생 1:1 과외 (P15, 2026-12-09) — the two client-side signals that make the mode hands-free.
 *
 * The user asked for this: "영어 같은 경우는 해당 단어나 문장을 펜으로 밑줄 긋고 두번 톡톡 치거나,
 * 동그라미를 치면 자동으로 단어나 해석등 설명해줬으면 좋겠습니다. 학생은 고등학생입니다. 별도
 * 과외모드를 만들어주세요".
 *
 * - [REQUEST_MARK] goes out when the view held still for 1.5 s ([GazeFixDetector.TUTOR_HOLD_MS]) — the
 *   pen stopped right after underlining or circling something (sent by `GeminiLiveVisionController`).
 * - [REQUEST_TAP] goes out when the microphone heard the pen tapped twice ([PenDoubleTapDetector]).
 *
 * Both are plain text turns, so the model looks at the newest frame and explains only what was marked.
 * [MARK_COOLDOWN_MS] stops one mark from being explained twice in a row.
 */
object TutorMarkText {
    /** A held view after a pen mark: explain the underlined or circled word or sentence. */
    const val REQUEST_MARK =
        "[TUTOR_MARK_CHECK] 학생이 펜으로 밑줄을 긋거나 동그라미를 친 뒤 화면이 잠시 멈췄습니다. " +
            "최신 고선명 카메라 프레임에서 방금 표시한 단어나 문장을 찾아 설명하세요. " +
            "영어 단어면 문맥 속 핵심 뜻·발음·품사와 유의어 1개를 10초 내외로, 영어 문장이면 직독직해 끊어 읽기와 " +
            "핵심 구문·전체 해석을 20초 내외로, 수학이면 정답을 바로 말하지 말고 3단계 힌트의 1단계부터 시작하세요. " +
            "이미 설명한 곳은 다시 설명하지 말고, 표시가 보이지 않으면 어떤 단어·문장인지 한 번만 되물으세요."

    /** The pen was tapped twice: explain what it points at. */
    const val REQUEST_TAP =
        "[PEN_DOUBLE_TAP] 펜으로 톡톡 두 번 친 소리가 들렸습니다. 펜 끝이 가리키거나 방금 표시한 단어·문장 하나만 " +
            "찾아 설명하세요. 영어는 뜻·발음·구문과 해석, 수학은 1단계 힌트부터입니다. 방금 설명한 같은 곳은 " +
            "반복하지 말고 짧게 한 문장만 말하세요."

    /** The Live screen's chip while the held view after a pen mark is explained. */
    const val STATUS_MARK = "🎓 펜 표시 감지 · 단어·문장 해설"

    /** The Live screen's chip while a pen double-tap is explained. */
    const val STATUS_TAP = "🎓 펜 톡톡 감지 · 해설 요청"

    /** 🎓 과외: the same mark is explained at most once in this window. */
    const val MARK_COOLDOWN_MS = 6_000L
}

/**
 * A pen tapped twice on the page — the sound the user described ("두번 톡톡") — from the 16 kHz mono
 * PCM the Live session already captures. Pure Kotlin, so the timing is testable with plain
 * timestamps.
 *
 * A tap is a short, sharp energy peak:
 * - one chunk (40 ms) a few times louder than the tracked background level ([minPeakMeanAbs],
 *   [peakRatio]),
 * - a run that ends within [maxPeakChunks] chunks (a rustle or a spoken syllable lasts longer),
 * - and a second such peak [gapMinMs]..[gapMaxMs] after the first (150~600 ms between taps).
 *
 * One double tap returns true once; further taps are ignored for [cooldownMs]. A single tap, a
 * continuous loud noise or speech alone never fires.
 */
class PenDoubleTapDetector(
    private val minPeakMeanAbs: Int = 1_200,
    private val peakRatio: Double = 3.0,
    private val gapMinMs: Long = 150L,
    private val gapMaxMs: Long = 600L,
    private val cooldownMs: Long = 5_000L,
    private val maxPeakChunks: Int = 3,
) {
    private var noiseFloor = -1
    private var inPeak = false
    private var peakChunks = 0
    private var firstPeakMs = 0L
    private var lastFireMs = 0L

    /** The last chunk's mean absolute amplitude, for the debug log and tests. */
    var lastMeanAbs: Int = 0
        private set

    /** New session: background level and timers cleared. */
    fun reset() {
        noiseFloor = -1
        inPeak = false
        peakChunks = 0
        firstPeakMs = 0L
        lastFireMs = 0L
        lastMeanAbs = 0
    }

    private fun threshold(): Int {
        val floor = noiseFloor.coerceAtLeast(0)
        return maxOf(minPeakMeanAbs, (floor * peakRatio).toInt())
    }

    /**
     * Feeds one PCM16-LE chunk captured at [atMs] (epoch millis). True on the chunk that completes a
     * double tap; the caller then sends [TutorMarkText.REQUEST_TAP].
     */
    fun offerPcm16Le(bytes: ByteArray, atMs: Long, length: Int = bytes.size): Boolean {
        val bounded = length.coerceAtMost(bytes.size)
        if (bounded < 2) return false
        val meanAbs = meanAbs(bytes, bounded)
        lastMeanAbs = meanAbs
        val peak = meanAbs >= threshold()
        if (!peak) {
            // Background follows quiet chunks only: a tap never raises the floor it is judged against.
            noiseFloor = when {
                noiseFloor < 0 -> meanAbs
                meanAbs < noiseFloor -> (noiseFloor + meanAbs) / 2
                else -> noiseFloor + maxOf(1, (meanAbs - noiseFloor) / 32)
            }
            inPeak = false
            peakChunks = 0
            return false
        }
        peakChunks++
        if (inPeak) {
            // Still the same sound: a long peak is a rustle or a voice, not a tap.
            if (peakChunks > maxPeakChunks) firstPeakMs = 0L
            return false
        }
        inPeak = true
        if (atMs - lastFireMs < cooldownMs) return false
        val first = firstPeakMs
        if (first > 0L && atMs - first in gapMinMs..gapMaxMs) {
            firstPeakMs = 0L
            lastFireMs = atMs
            return true
        }
        firstPeakMs = atMs
        return false
    }

    private fun meanAbs(bytes: ByteArray, length: Int): Int {
        var sum = 0L
        var samples = 0
        var index = 0
        while (index + 1 < length) {
            val lo = bytes[index].toInt() and 0xff
            val hi = bytes[index + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toInt()
            sum += abs(sample).toLong()
            samples++
            index += 2
        }
        return if (samples == 0) 0 else (sum / samples).toInt()
    }
}
