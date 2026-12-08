package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.min

/**
 * 🎙 음성 북마크 & 역산 하이라이트 저장 (#1931).
 *
 * "방금 거 저장" is retrospective: the interesting moment has already passed by the time the user says
 * it. So the microphone's PCM lives in a 30-second ring (~960 KB, 16 kHz mono PCM16LE) beside the
 * existing frame ring, and a bookmark dumps the last half minute instead of starting a recording.
 *
 * Everything lands in `Documents/W630_Memos`:
 * - `북마크_<YYYYMMDD_HHmmss>.wav` — the last ~30 s of what the microphone heard
 * - `북마크_<YYYYMMDD_HHmmss>.jpg` — the newest Live frame, if one is recent enough
 * - `<YYYY-MM-DD_HHmmss>_음성북마크.md` — time, location, a one-line summary and the two files embedded
 *
 * The summary is made on the phone from the user's own `note` and the recent Live transcript, so the
 * bookmark is complete even with no network and no API key, and it never waits on a Gemini call.
 */
object VoiceBookmarkRing {
    /** 16 kHz mono PCM16LE — the same format the interpreter recording keeps. */
    const val SAMPLE_RATE_HZ = 16_000
    const val MAX_SECONDS = 30
    private const val BYTES_PER_MS = SAMPLE_RATE_HZ * 2 / 1_000
    private const val CAPACITY_BYTES = MAX_SECONDS * BYTES_PER_MS

    private val lock = Any()
    private val ring = ByteArray(CAPACITY_BYTES)
    private var writePos = 0
    private var filled = 0
    private var lastPcmAtMs = 0L

    /** Adds one microphone packet (any size); never blocks the capture loop for long. */
    fun offer(pcm: ByteArray, atMs: Long = System.currentTimeMillis()) {
        if (pcm.isEmpty()) return
        synchronized(lock) {
            if (pcm.size >= CAPACITY_BYTES) {
                pcm.copyInto(ring, 0, pcm.size - CAPACITY_BYTES, pcm.size)
                writePos = 0
                filled = CAPACITY_BYTES
                lastPcmAtMs = atMs
                return
            }
            var offset = 0
            while (offset < pcm.size) {
                val chunk = min(pcm.size - offset, CAPACITY_BYTES - writePos)
                pcm.copyInto(ring, writePos, offset, offset + chunk)
                writePos = (writePos + chunk) % CAPACITY_BYTES
                offset += chunk
            }
            filled = min(CAPACITY_BYTES, filled + pcm.size)
            lastPcmAtMs = atMs
        }
    }

    /** The newest [seconds] (up to [MAX_SECONDS]) of PCM, oldest first; empty before any audio. */
    fun recent(seconds: Int = MAX_SECONDS): ByteArray = synchronized(lock) {
        val wanted = min(min(CAPACITY_BYTES, seconds.coerceIn(1, MAX_SECONDS) * BYTES_PER_MS), filled)
        if (wanted <= 0) return ByteArray(0)
        val out = ByteArray(wanted)
        var start = writePos - wanted
        if (start < 0) start += CAPACITY_BYTES
        val first = min(wanted, CAPACITY_BYTES - start)
        ring.copyInto(out, 0, start, start + first)
        if (first < wanted) ring.copyInto(out, first, 0, wanted - first)
        out
    }

    /** How much audio is currently held, in milliseconds. */
    fun availableMs(): Long = synchronized(lock) { filled.toLong() * 1_000L / BYTES_PER_MS }

    /** When the newest packet arrived; 0 when the ring is empty. */
    fun lastPacketAtMs(): Long = synchronized(lock) { lastPcmAtMs }

    /** A complete `.wav` (44-byte header + the newest [seconds] of audio). */
    fun wav(seconds: Int = MAX_SECONDS): ByteArray {
        val pcm = recent(seconds)
        if (pcm.isEmpty()) return ByteArray(0)
        val header = WavHeader.build(pcm.size.toLong(), SAMPLE_RATE_HZ)
        return header + pcm
    }

    fun clear() {
        synchronized(lock) {
            writePos = 0
            filled = 0
            lastPcmAtMs = 0L
        }
    }
}

/** The Markdown body of one bookmark; pure, so its shape can be tested without Android. */
object BookmarkHighlightDocument {
    private val HUMAN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z")
    private val FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val TITLE_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")

    fun fileStamp(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        FILE_STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun titleStamp(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        TITLE_STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun audioFileName(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "북마크_${fileStamp(atMs, zone)}.wav"

    fun imageFileName(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "북마크_${fileStamp(atMs, zone)}.jpg"

    fun markdownFileName(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "${titleStamp(atMs, zone)}_음성북마크.md"

    /**
     * One or two Korean sentences for the summary: the user's own note when Gemini passed one,
     * otherwise the tail of what they actually said (the transcript arrives live, so no API call).
     */
    fun summary(note: String, transcript: String, seconds: Int): String {
        val cleanNote = note.trim()
        if (cleanNote.isNotEmpty()) return cleanNote.take(300)
        val speech = transcript.trim().replace('\n', ' ')
        if (speech.isNotEmpty()) return "방금 하신 말: …${speech.takeLast(160)}"
        return "말소리 ${seconds}초와 그 순간의 시야를 북마크로 남겼습니다."
    }

    fun build(
        summary: String,
        note: String,
        transcript: String,
        modelReply: String,
        audioName: String,
        imageName: String?,
        location: String?,
        seconds: Int,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val title = "음성 북마크 " + titleStamp(atMs, zone)
        return buildString {
            appendLine("---")
            appendLine("title: \"$title\"")
            appendLine("created: ${HUMAN.format(Instant.ofEpochMilli(atMs).atZone(zone))}")
            appendLine("category: \"voice_bookmark\"")
            location?.takeIf { it.isNotBlank() }?.let { place ->
                appendLine("location: \"" + place.replace('"', '\'') + "\"")
            }
            appendLine("audio: \"$audioName\"")
            imageName?.takeIf { it.isNotBlank() }?.let { appendLine("image: \"$it\"") }
            appendLine("source: \"W630 AI 비서관 (Gemini Live)\"")
            appendLine("---")
            appendLine()
            appendLine("# $title")
            appendLine()
            appendLine("## 요약")
            appendLine(summary.trim())
            appendLine()
            appendLine("## 방금 ${seconds}초 기록")
            appendLine("- 음성: `$audioName` (16 kHz 모노, 약 ${seconds}초)")
            if (!imageName.isNullOrBlank()) appendLine("- 시야: `$imageName`")
            if (!imageName.isNullOrBlank()) {
                appendLine()
                appendLine("![[$imageName]]")
            }
            appendLine()
            if (note.isNotBlank()) {
                appendLine("## 사용자가 남긴 말")
                appendLine("> " + note.trim().lineSequence().joinToString("\n> "))
                appendLine()
            }
            if (transcript.isNotBlank()) {
                appendLine("## 최근 발화")
                appendLine("> " + transcript.trim().lineSequence().joinToString("\n> "))
                appendLine()
            }
            if (modelReply.isNotBlank()) {
                appendLine("## 비서관 응답")
                appendLine("> " + modelReply.trim().lineSequence().joinToString("\n> "))
                appendLine()
            }
            appendLine("## 위치·시각")
            appendLine("- 시각: ${HUMAN.format(Instant.ofEpochMilli(atMs).atZone(zone))}")
            appendLine("- 위치: " + (location?.takeIf { it.isNotBlank() } ?: "위치 정보 없음"))
            appendLine()
            appendLine("---")
            appendLine("_W630 AI 비서관이 \"방금 거 저장\" 요청에 맞춰 마이크 링 버퍼에서 되돌려 저장했습니다. 음성은 같은 폴더의 .wav 입니다._")
        }
    }
}

/** Writes one "방금 거 저장" bookmark; returns what actually landed on the phone. */
class BookmarkHighlightSaver(private val context: Context) {

    data class Saved(
        val markdownPath: String,
        val audioName: String,
        val imageName: String?,
        val seconds: Int,
        val summary: String,
        val location: String?,
    )

    suspend fun save(note: String = "", atMs: Long = System.currentTimeMillis()): Saved {
        val appContext = context.applicationContext
        val zone = ZoneId.systemDefault()
        val store = W630DocumentStore(appContext)
        val audio = VoiceBookmarkRing.wav(VoiceBookmarkRing.MAX_SECONDS)
        val seconds = (VoiceBookmarkRing.availableMs() / 1_000L).toInt().coerceIn(0, VoiceBookmarkRing.MAX_SECONDS)
        val audioName = BookmarkHighlightDocument.audioFileName(atMs, zone)
        if (audio.isNotEmpty()) {
            runCatching {
                store.write(W630Folder.MEMOS, audioName, "audio/wav", audio)
            }.onFailure { error -> Log.w(TAG, "Bookmark audio not stored: ${error.javaClass.simpleName}") }
        }
        val imageName = runCatching { writeSnapshot(store, atMs, zone) }.getOrNull()
        val location = currentLocation(appContext)
        val transcript = AssistantTranscriptMemory.recentUserSpeech()
        val summary = BookmarkHighlightDocument.summary(note, transcript, seconds)
        val markdown = BookmarkHighlightDocument.build(
            summary = summary,
            note = note,
            transcript = transcript,
            modelReply = AssistantTranscriptMemory.recentModelSpeech(),
            audioName = if (audio.isNotEmpty()) audioName else "(음성 없음)",
            imageName = imageName,
            location = location,
            seconds = seconds,
            atMs = atMs,
            zone = zone,
        )
        val markdownPath = store.write(
            folder = W630Folder.MEMOS,
            displayName = BookmarkHighlightDocument.markdownFileName(atMs, zone),
            mimeType = "text/markdown",
            bytes = markdown.toByteArray(Charsets.UTF_8),
        )
        AssistantSecretary.recordMemoSaved(appContext, markdownPath)
        Log.i(TAG, "Voice bookmark saved audio=$audioName seconds=$seconds image=${imageName != null}")
        return Saved(
            markdownPath = markdownPath,
            audioName = if (audio.isNotEmpty()) audioName else "",
            imageName = imageName,
            seconds = seconds,
            summary = summary,
            location = location,
        )
    }

    /** The newest Live frame, when it still shows the moment the user is bookmarking. */
    private fun writeSnapshot(store: W630DocumentStore, atMs: Long, zone: ZoneId): String? {
        val frame = GeminiLiveFrameArchive.shared.latest() ?: return null
        if (atMs - frame.capturedAtMs > SNAPSHOT_MAX_AGE_MS || frame.jpeg.isEmpty()) return null
        val name = BookmarkHighlightDocument.imageFileName(atMs, zone)
        store.write(W630Folder.MEMOS, name, "image/jpeg", frame.jpeg)
        return name
    }

    /** 🧭 길안내가 돌고 있으면 그 위치·방향, 아니면 마지막으로 알려진 위치·주소. */
    private fun currentLocation(context: Context): String? {
        val fix = runCatching { NavigationMode.currentFix(context) }.getOrNull()
        if (fix != null) return fix.describe()
        return runCatching { AssistantLocation.snapshot(context) }.getOrNull()
    }

    private companion object {
        const val TAG = "BookmarkHighlight"
        /** An older frame no longer shows what was bookmarked. */
        const val SNAPSHOT_MAX_AGE_MS = 15_000L
    }
}
