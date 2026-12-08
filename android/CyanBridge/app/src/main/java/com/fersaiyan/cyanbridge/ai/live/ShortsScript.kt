package com.fersaiyan.cyanbridge.ai.live

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** One timed Korean subtitle line: burned into the clip and written to the `.srt` file. */
data class ShortsSubtitle(val startMs: Long, val endMs: Long, val text: String)

/**
 * The script of one Shorts clip: title, hashtags and the timed Korean subtitles Gemini wrote from the
 * sampled frames (or the sensible default when there is no key, no network or an unreadable answer).
 *
 * Pure Kotlin on purpose — the JSON parsing, the `.srt` formatting and the default draft are unit
 * tested (`ShortsScriptTest`) without Android.
 */
data class ShortsScript(
    val title: String,
    val hashtags: List<String>,
    val subtitles: List<ShortsSubtitle>,
    /** "gemini" when AI wrote it, "fallback" when the default draft stood in. */
    val source: String,
    val note: String = "",
) {

    /** A clean `.srt` any player or editor reads: numbering, `HH:MM:SS,mmm` and a blank line. */
    fun srt(): String = buildString {
        subtitles.forEachIndexed { index, line ->
            append(index + 1)
            append('\n')
            append(stamp(line.startMs))
            append(" --> ")
            append(stamp(line.endMs))
            append('\n')
            append(line.text.trim())
            append('\n')
            append('\n')
        }
    }

    /** The `.md` summary: what was made, the hashtags, the timed subtitles and the frames used. */
    fun markdown(
        createdAt: String,
        durationSec: Int,
        frameOffsetsMs: List<Long>,
        frameSource: String,
        mp4Name: String,
        moodLabel: String = "",
    ): String = buildString {
        appendLine("# ${title.ifBlank { "W630 하이라이트" }}")
        appendLine()
        appendLine("- 만든 시각: $createdAt")
        appendLine("- 길이: ${durationSec}초 · 세로 9:16 (720×1280) · 자막 화면에 새김")
        if (moodLabel.isNotBlank()) appendLine("- 나레이션 톤: $moodLabel")
        appendLine("- 영상: `$mp4Name` (Movies/W630_Shorts)")
        appendLine("- 자막 파일: `subtitles.srt` (같은 폴더)")
        appendLine("- 장면 출처: $frameSource")
        appendLine("- 자막 출처: ${if (source == "gemini") "Gemini AI 자동 생성" else "기본 대본(오프라인·키 없음)"}")
        if (note.isNotBlank()) appendLine("- 참고: $note")
        appendLine()
        appendLine("## 해시태그")
        appendLine(hashtags.joinToString(" ").ifBlank { "#W630 #AI안경" })
        appendLine()
        appendLine("## 자막 (초)")
        subtitles.forEach { line ->
            appendLine("- ${"%.1f".format(Locale.US, line.startMs / 1000.0)}–${"%.1f".format(Locale.US, line.endMs / 1000.0)}초: ${line.text}")
        }
        appendLine()
        if (frameOffsetsMs.isNotEmpty()) {
            appendLine("## 장면 목록")
            frameOffsetsMs.forEachIndexed { index, offset ->
                appendLine("- 장면 ${index + 1}: ${"%.1f".format(Locale.US, offset / 1000.0)}초 지점")
            }
        }
        appendLine()
        appendLine("## 올리는 법")
        appendLine("1. 갤러리/내 파일에서 영상을 열어 그대로 재생되는지 확인합니다(자막이 화면에 새겨져 있습니다).")
        appendLine("2. 유튜브 쇼츠·릴스·틱톡에 올릴 때 위 제목과 해시태그를 그대로 쓰면 됩니다.")
        appendLine("3. 자막 글자를 고치고 싶으면 `subtitles.srt`를 편집해 편집 앱에서 다시 입히면 됩니다.")
    }

    /** The machine-readable record of the same clip (`shorts.json`). */
    fun json(
        createdAt: String,
        durationSec: Int,
        folderName: String,
        mp4Name: String,
        frameOffsetsMs: List<Long>,
        frameSource: String,
        mood: String = "",
    ): String {
        val lines = JSONArray()
        subtitles.forEach { line ->
            lines.put(
                JSONObject()
                    .put("start_ms", line.startMs)
                    .put("end_ms", line.endMs)
                    .put("text", line.text),
            )
        }
        val tags = JSONArray()
        hashtags.forEach { tags.put(it) }
        val frames = JSONArray()
        frameOffsetsMs.forEachIndexed { index, offset ->
            frames.put(JSONObject().put("index", index + 1).put("offset_ms", offset))
        }
        return JSONObject()
            .put("schema", "w630.shorts.v1")
            .put("title", title)
            .put("hashtags", tags)
            .put("duration_sec", durationSec)
            .put("created_at", createdAt)
            .put("folder", folderName)
            .put("video_file", mp4Name)
            .put("video_rel_path", "Movies/W630_Shorts/$folderName/$mp4Name")
            .put("subtitle_file", "subtitles.srt")
            .put("script_source", source)
            .put("frame_source", frameSource)
            .put("mood", mood)
            .put("width", ShortsVideoRenderer.WIDTH)
            .put("height", ShortsVideoRenderer.HEIGHT)
            .put("fps", ShortsVideoRenderer.FPS)
            .put("subtitles", lines)
            .put("frames", frames)
            .put("note", note)
            .toString(2)
    }

    companion object {
        /** `00:00:03,250` — the `.srt` clock. */
        fun stamp(ms: Long): String {
            val clamped = ms.coerceAtLeast(0L)
            val totalSeconds = clamped / 1000L
            val millis = clamped % 1000L
            val seconds = totalSeconds % 60L
            val minutes = (totalSeconds / 60L) % 60L
            val hours = totalSeconds / 3600L
            return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
        }

        /**
         * Reads Gemini's answer. Fenced code blocks, a leading sentence and a `json` label are
         * tolerated because a model writes them often; null means "unusable, use the default draft".
         */
        fun parse(raw: String, totalMs: Long, fallbackTitle: String): ShortsScript? {
            val json = extractObject(raw) ?: return null
            val title = json.optString("title").trim().ifBlank { fallbackTitle }
            val hashtags = strings(json.optJSONArray("hashtags") ?: json.optJSONArray("tags"))
            val entries = json.optJSONArray("subtitles")
                ?: json.optJSONArray("captions")
                ?: json.optJSONArray("lines")
                ?: return null
            val parsed = mutableListOf<ShortsSubtitle>()
            for (index in 0 until entries.length()) {
                val item = entries.optJSONObject(index) ?: continue
                val text = item.optString("text").trim()
                    .ifBlank { item.optString("caption").trim() }
                    .ifBlank { item.optString("subtitle").trim() }
                if (text.isBlank()) continue
                val startMs = (seconds(item, "start", "start_sec", "startSec", "from") * 1000.0).toLong()
                val endMs = (seconds(item, "end", "end_sec", "endSec", "to") * 1000.0).toLong()
                parsed += ShortsSubtitle(startMs.coerceAtLeast(0L), endMs, text.take(60))
            }
            val normalized = normalize(parsed, totalMs)
            if (normalized.isEmpty()) return null
            return ShortsScript(
                title = title.take(60),
                hashtags = hashtags.ifEmpty { DEFAULT_TAGS },
                subtitles = normalized,
                source = "gemini",
            )
        }

        /**
         * A draft that always works: the summary's sentences spread over the clip, or a fixed three
         * line caption when nothing was said. The clip is still made, just without AI wording.
         */
        fun fallback(
            title: String,
            summary: String,
            durationSec: Int,
            note: String = "",
        ): ShortsScript {
            val totalMs = durationSec.coerceIn(ShortsVideoRenderer.MIN_SEC, ShortsVideoRenderer.MAX_SEC) * 1000L
            val sentences = summary
                .split('\n', '.', '!', '?', '。', '·')
                .map { it.trim().trim('-', '*', '•', '.', '!', '?').trim() }
                .filter { it.length >= 2 }
                .take(4)
            val texts = sentences.ifEmpty {
                listOf(
                    "W630 AI 안경으로 담은 순간",
                    "필요한 순간을 바로 기록했습니다",
                    "영상과 자막은 휴대전화에 저장됩니다",
                )
            }
            val each = (totalMs / texts.size).coerceAtLeast(1_000L)
            val subtitles = texts.mapIndexed { index, text ->
                val start = (index * each).coerceAtMost((totalMs - 800L).coerceAtLeast(0L))
                val end = ((index + 1) * each).coerceAtMost(totalMs).coerceAtLeast(start + 800L)
                ShortsSubtitle(start, end, text.take(38))
            }
            return ShortsScript(
                title = title.trim().ifBlank { "W630 하이라이트" }.take(60),
                hashtags = DEFAULT_TAGS,
                subtitles = subtitles,
                source = "fallback",
                note = note,
            )
        }

        /** Sorted, gap-free, inside `0..totalMs`, each line long enough to read. */
        fun normalize(lines: List<ShortsSubtitle>, totalMs: Long): List<ShortsSubtitle> {
            if (lines.isEmpty()) return emptyList()
            val sorted = lines.filter { it.text.isNotBlank() }.sortedBy { it.startMs }
            val out = mutableListOf<ShortsSubtitle>()
            sorted.forEach { line ->
                val start = line.startMs.coerceIn(0L, (totalMs - MIN_LINE_MS).coerceAtLeast(0L))
                val end = if (line.endMs > start) line.endMs else start + MIN_LINE_MS
                val clampedEnd = end.coerceIn(start + MIN_LINE_MS, totalMs)
                val previous = out.lastOrNull()
                val fixedStart = if (previous != null && start < previous.endMs) previous.endMs else start
                if (fixedStart >= totalMs) return@forEach
                out += ShortsSubtitle(fixedStart, clampedEnd.coerceAtLeast(fixedStart + MIN_LINE_MS).coerceAtMost(totalMs), line.text)
            }
            return out.filter { it.endMs > it.startMs }
        }

        private val DEFAULT_TAGS = listOf("#W630", "#AI안경", "#제미나이", "#Shorts")

        private const val MIN_LINE_MS = 700L

        private fun strings(array: JSONArray?): List<String> {
            if (array == null) return emptyList()
            val out = mutableListOf<String>()
            for (index in 0 until array.length()) {
                val value = array.optString(index).trim()
                if (value.isBlank()) continue
                out += if (value.startsWith("#")) value else "#$value"
            }
            return out.take(6)
        }

        private fun seconds(item: JSONObject, vararg keys: String): Double {
            for (key in keys) {
                if (!item.has(key)) continue
                when (val raw = item.opt(key)) {
                    is Number -> return raw.toDouble()
                    is String -> {
                        val text = raw.trim().removeSuffix("s").removeSuffix("초").trim()
                        text.toDoubleOrNull()?.let { return it }
                        clockSeconds(text)?.let { return it }
                    }
                }
            }
            return -1.0
        }

        /** `00:03`, `0:03.5` or `00:00:03,250` as seconds. */
        private fun clockSeconds(text: String): Double? {
            val parts = text.replace(',', '.').split(':')
            if (parts.isEmpty() || parts.size > 3) return null
            var seconds = 0.0
            var scale = 1.0
            for (index in parts.indices.reversed()) {
                val value = parts[index].toDoubleOrNull() ?: return null
                seconds += value * scale
                scale *= 60.0
            }
            return seconds
        }

        private fun extractObject(raw: String): JSONObject? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
        }
    }
}
