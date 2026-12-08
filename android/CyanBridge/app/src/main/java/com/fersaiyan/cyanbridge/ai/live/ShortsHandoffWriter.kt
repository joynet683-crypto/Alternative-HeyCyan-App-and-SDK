package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * `trigger_shorts_pipeline` (and the 🎬 buttons) used to leave a folder of JPEG frames and a script
 * draft for a "second-stage editor" that never existed. It now produces the real thing through
 * [ShortsPipeline]: an MP4 with the Korean subtitles burned in, a `.srt`, a `.md` and a thumbnail.
 */
object ShortsHandoffDocument {
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun slug(title: String): String {
        val folded = title.trim().lowercase().map { ch ->
            if (ch.isLetterOrDigit()) ch else '-'
        }.joinToString("")
        val collapsed = folded.split('-').filter { it.isNotBlank() }.joinToString("-")
        return collapsed.take(MAX_SLUG_CHARS).trim('-').ifBlank { "clip" }
    }

    fun folderName(atMs: Long, title: String, zone: ZoneId = ZoneId.systemDefault()): String =
        "${STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))}_${slug(title)}"

    fun createdAt(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        ISO.format(Instant.ofEpochMilli(atMs).atZone(zone))

    private const val MAX_SLUG_CHARS = 24
}

/** One `trigger_shorts_pipeline` call, answered with what was really written to the phone. */
class ShortsHandoffWriter(private val context: Context) {

    data class Queued(
        val folderPath: String,
        val handoffPath: String,
        val scriptPath: String,
        val frameCount: Int,
        val mp4Path: String = "",
        val mp4Label: String = "",
        val srtPath: String = "",
        val subtitleCount: Int = 0,
        val title: String = "",
        val ok: Boolean = true,
        val message: String = "",
    )

    suspend fun write(
        title: String,
        highlightSummary: String,
        durationSec: Int,
        mood: String = "",
    ): Queued {
        val outcome = ShortsPipeline.build(
            context = context,
            title = title,
            summary = highlightSummary,
            durationSec = durationSec,
            mood = ShortsMood.fromIdOrNull(mood),
        )
        val folderPath = if (outcome.folderName.isBlank()) {
            ""
        } else {
            "Documents/${W630DocumentStore.SHORTS_FOLDER}/${outcome.folderName}"
        }
        val mp4Label = if (outcome.folderName.isBlank()) {
            ""
        } else {
            "Movies/${W630DocumentStore.SHORTS_FOLDER}/${outcome.folderName}/${outcome.folderName}.mp4"
        }
        return Queued(
            folderPath = folderPath,
            handoffPath = outcome.mp4Path,
            scriptPath = outcome.scriptPath,
            frameCount = outcome.frameCount,
            mp4Path = outcome.mp4Path,
            mp4Label = mp4Label,
            srtPath = outcome.srtPath,
            subtitleCount = outcome.subtitleCount,
            title = outcome.title,
            ok = outcome.ok,
            message = outcome.message,
        )
    }
}
