package com.fersaiyan.cyanbridge.ai.live

/**
 * 🌐 v8: 통역 번역 오디오의 **화자 확정 대기 버퍼**.
 *
 * Gemini Live 는 번역 음성(`audio/pcm`)을 `inputTranscription`/`outputTranscription` 보다 먼저
 * 보낸다. 화자(ME/PARTNER)는 입력 전사의 문자로 정해지므로 첫 오디오 덩어리 시점에는 아직 모르는
 * 경우가 많다. v7 까지는 그 덩어리를 무조건 폰 스피커로 내보냈기 때문에, **상대가 영어로 말했을 때
 * 그 한국어 번역마저 폰 스피커로 새어 나왔다**(성종님 v7 실기 제보: "외국어(영어)로 말하는 것이
 * 이어폰으로 안 들리고 휴대폰 스피커로 바로 나옴").
 *
 * 그래서 화자가 정해지기 전의 덩어리는 잠깐(최대 [maxHoldMs]) 여기에 모아 두었다가,
 *   - 화자가 ME/PARTNER 로 **확정되는 즉시**(`Reason.SPEAKER_RESOLVED`), 또는
 *   - [maxHoldMs] 가 지나거나(안전 폴백, `Reason.TIMEOUT`) 바이트 상한을 넘으면,
 *   - 턴이 끝나는데 아직 화자를 모르면(`Reason.TURN_COMPLETE`)
 * 들어온 순서 그대로 한꺼번에 내보낸다.
 *
 * 🌐 v9: 안전 상한을 **600ms → 2.5초**로 늘렸다. v8 실기에서 상대 영어의 한국어 번역이 여전히 폰 스피커로
 * 새어 나왔는데(성종님 v8 제보: "이어폰으로 안들리고 바로 폰 스피커로 들림"), 화면 자막은 정상이었다 —
 * 즉 화자 판별은 맞게 되지만 Live 의 `inputTranscription`/`outputTranscription` 이 번역 오디오 시작보다
 * 0.7~1.5초 늦게 도착하는 발화가 흔해, 600ms 폴백이 먼저 터져 `engageSpeakerphone()` 이 켜지고 있었다.
 * 정상 발화에서는 전사가 오는 즉시(`SPEAKER_RESOLVED`) flush 되므로 2.5초를 다 기다리지 않는다 —
 * 늘어난 상한은 "끝내 화자를 모르는" 발화(잡음·짧은 감탄사)에서만 쓰인다.
 *
 * 스레드 안전한 순수 Kotlin(Android 타입 없음)이라 단위 테스트로 검증한다
 * (`app/src/test/.../InterpreterAudioHoldTest.kt`). 실제 재생은 [GeminiLiveAudioIo] 가 한다.
 */
class InterpreterAudioHold(
    /** 화자를 기다리는 최대 시간. 지나면 지금까지 아는 방향(폴백)으로 내보낸다. */
    val maxHoldMs: Long = DEFAULT_MAX_HOLD_MS,
    /** 안전 상한: 이만큼 쌓이면 시간을 더 기다리지 않고 바로 내보낸다(2.5초분 ≈ 120KB 의 2배). */
    val maxHoldBytes: Int = DEFAULT_MAX_HOLD_BYTES,
) {
    /** 대기 버퍼를 비운 이유(로그·단위 테스트용). */
    enum class Reason {
        /** 화자가 ME/PARTNER 로 확정되어 확정된 방향으로 내보냈다. */
        SPEAKER_RESOLVED,

        /** 최대 대기 시간이 지나 지금까지 아는 방향(폴백)으로 내보냈다. */
        TIMEOUT,

        /** 모델 턴이 끝났는데 아직 화자를 몰라 폴백 방향으로 내보냈다. */
        TURN_COMPLETE,

        /** 서버 인터럽트로 버퍼를 폐기했다. */
        INTERRUPTED,

        /** 세션/재생 중지로 폐기했다. */
        STOPPED,

        /** 통역 모드 종료로 폐기했다. */
        DEACTIVATED,
        ;

        /** 버퍼를 재생하지 않고 버린 이유인지(폐기). */
        val discards: Boolean get() = this == INTERRUPTED || this == STOPPED || this == DEACTIVATED
    }

    /** [drain] 이 돌려주는 것: 모아 둔 덩어리(들어온 순서)와 비운 이유. */
    class Drained(val chunks: List<ByteArray>, val reason: Reason) {
        val byteCount: Int get() = chunks.sumOf { it.size }
    }

    private val lock = Any()
    private val chunks = ArrayList<ByteArray>()
    private var firstChunkAtMs = 0L
    private var heldBytes = 0

    /** 지금 덩어리를 붙잡고 있는지. */
    val holding: Boolean get() = synchronized(lock) { chunks.isNotEmpty() }

    /** 붙잡고 있는 덩어리의 총 바이트. */
    val heldByteCount: Int get() = synchronized(lock) { heldBytes }

    /** 첫 덩어리를 붙잡은 시각(모으고 있지 않으면 0). */
    val startedAtMs: Long get() = synchronized(lock) { firstChunkAtMs }

    /** 붙잡고 있는 덩어리 수. */
    val chunkCount: Int get() = synchronized(lock) { chunks.size }

    /**
     * 한 덩어리를 버퍼에 넣는다. 첫 덩어리면 대기 시작 시각([nowMs])을 기록한다.
     * 빈 덩어리는 넣지 않고 false 를 돌려준다(부르는 쪽이 그대로 재생 경로로 가면 된다).
     */
    fun hold(chunk: ByteArray, nowMs: Long): Boolean = synchronized(lock) {
        if (chunk.isEmpty()) return false
        if (chunks.isEmpty()) firstChunkAtMs = nowMs
        chunks.add(chunk)
        heldBytes += chunk.size
        true
    }

    /** 남은 대기 시간(ms). 모으고 있지 않으면 0. */
    fun waitMs(nowMs: Long): Long = synchronized(lock) {
        if (chunks.isEmpty()) return 0L
        (firstChunkAtMs + maxHoldMs - nowMs).coerceAtLeast(0L)
    }

    /** 대기 시간이 지났거나 바이트 상한에 닿았는지(안전 폴백으로 내보낼 때). */
    fun expired(nowMs: Long): Boolean = synchronized(lock) {
        if (chunks.isEmpty()) return false
        nowMs - firstChunkAtMs >= maxHoldMs || heldBytes >= maxHoldBytes
    }

    /** 모아 둔 덩어리를 들어온 순서대로 꺼내고 버퍼를 비운다. 비어 있으면 null(할 일 없음). */
    fun drain(reason: Reason): Drained? = synchronized(lock) {
        if (chunks.isEmpty()) return null
        val drained = Drained(chunks.toList(), reason)
        chunks.clear()
        heldBytes = 0
        firstChunkAtMs = 0L
        drained
    }

    /** 남은 덩어리를 재생하지 않고 버린다(로그없이 정리). */
    fun clear() {
        synchronized(lock) {
            chunks.clear()
            heldBytes = 0
            firstChunkAtMs = 0L
        }
    }

    companion object {
        /**
         * 화자를 기다리는 최대 시간 — 넘으면 폴백으로 내보낸다.
         * 🌐 v9: Live 의 전사가 번역 오디오보다 0.7~1.5초 늦게 오는 경우가 흔해 600ms → 2.5초로 늘렸다.
         */
        const val DEFAULT_MAX_HOLD_MS = 2_500L

        /** 24kHz PCM16 모노 2.5초 ≈ 120KB. 2배 여유(약 5초분)를 둔 안전 상한. */
        const val DEFAULT_MAX_HOLD_BYTES = 240 * 1024
    }
}
