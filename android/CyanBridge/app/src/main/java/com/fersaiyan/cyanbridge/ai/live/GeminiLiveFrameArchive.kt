package com.fersaiyan.cyanbridge.ai.live

/**
 * In-memory ring buffer of the JPEG frames this Live session actually sent to Gemini, at the gated
 * rate (about 4 s while idle, 1 FPS while the user speaks). Two readers use it:
 *
 * - `save_memory_log` attaches the newest frame to the Markdown memo (`W630_Memos/`).
 * - `trigger_shorts_pipeline` copies the last [MAX_AGE_MS] of frames into the handoff package
 *   (`W630_ShortsQueue/`), standing in for the hardware video ring buffer until the W630 glasses
 *   stream can be recorded (see W630_GEMINI_PLAN.md).
 *
 * Bounded by both count and age; frames are small (768 px, JPEG q72), so the buffer stays at a few
 * megabytes. One instance per process ([shared]) because both the Live screen and the foreground
 * service build their own client.
 */
class GeminiLiveFrameArchive(
    private val capacity: Int = MAX_FRAMES,
    private val maxAgeMs: Long = MAX_AGE_MS,
) {
    data class Entry(val jpeg: ByteArray, val capturedAtMs: Long)

    private val lock = Any()
    private val entries = ArrayDeque<Entry>()

    /** Keeps one frame that was sent (or captured for) Gemini. */
    fun offer(jpeg: ByteArray, atMs: Long = System.currentTimeMillis()) {
        if (jpeg.isEmpty()) return
        synchronized(lock) {
            entries.addLast(Entry(jpeg, atMs))
            while (entries.size > capacity) entries.removeFirst()
            val floor = atMs - maxAgeMs
            while (entries.isNotEmpty() && entries.first().capturedAtMs < floor) entries.removeFirst()
        }
    }

    /** The newest frame, or null before the first one. */
    fun latest(): Entry? = synchronized(lock) { entries.lastOrNull() }

    /** Frames newer than [withinMs] (oldest first), for a shorts package. */
    fun recent(withinMs: Long = maxAgeMs, nowMs: Long = System.currentTimeMillis()): List<Entry> {
        val floor = nowMs - withinMs
        return synchronized(lock) { entries.filter { it.capturedAtMs >= floor } }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    fun clear() = synchronized(lock) { entries.clear() }

    companion object {
        /** 60 s at 1 FPS is the densest the gate ever produces; keep that much at most. */
        const val MAX_FRAMES = 60
        const val MAX_AGE_MS = 60_000L

        val shared = GeminiLiveFrameArchive()
    }
}
