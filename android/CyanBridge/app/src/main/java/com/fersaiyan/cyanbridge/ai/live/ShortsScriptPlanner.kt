package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import com.fersaiyan.cyanbridge.ai.direct.DirectGeminiClient

/**
 * Writes the Korean Shorts script with the user's own Gemini key: a click-worthy title, hashtags and
 * timed subtitles that match the scenes actually sampled. When there is no usable answer (no key,
 * no network, a malformed reply) the default draft still gives a watchable clip, so the MP4 is never
 * blocked by the AI step.
 */
object ShortsScriptPlanner {

    private const val TAG = "ShortsScriptPlanner"
    private const val MAX_IMAGES = 8

    suspend fun plan(
        context: Context,
        frames: List<ByteArray>,
        title: String,
        summary: String,
        durationSec: Int,
        mood: ShortsMood? = null,
    ): ShortsScript {
        val seconds = durationSec.coerceIn(ShortsVideoRenderer.MIN_SEC, ShortsVideoRenderer.MAX_SEC)
        val fallbackTitle = title.trim().ifBlank { "W630 하이라이트" }
        val usable = frames.filter { it.isNotEmpty() }.take(MAX_IMAGES)
        if (usable.isEmpty()) {
            return ShortsScript.fallback(fallbackTitle, summary, seconds, note = "장면이 없어 기본 대본으로 만들었습니다.")
        }
        if (!GeminiDirectPrefs.isActive(context)) {
            return ShortsScript.fallback(
                fallbackTitle,
                summary,
                seconds,
                note = "Gemini 키가 꺼져 있어 기본 대본으로 만들었습니다. 키를 연결하면 장면에 맞는 제목·자막을 AI가 씁니다.",
            )
        }
        val answer = runCatching {
            DirectGeminiClient.analyze(
                context = context,
                prompt = prompt(seconds, usable.size, summary, mood),
                images = usable,
                systemInstruction = SYSTEM,
                maxOutputTokens = 1400,
            )
        }.getOrElse { error ->
            Log.w(TAG, "Gemini call threw: ${error.javaClass.simpleName}")
            Result.failure(error)
        }
        val raw = answer.getOrNull()
        val script = raw?.let { ShortsScript.parse(it, seconds * 1000L, fallbackTitle) }
        if (script != null) {
            Log.i(TAG, "Gemini script ok: title=${script.title} lines=${script.subtitles.size}")
            return script
        }
        val reason = answer.exceptionOrNull()?.message?.take(120).orEmpty().ifBlank { "응답 형식을 읽지 못했습니다." }
        Log.w(TAG, "Gemini script unavailable: $reason")
        return ShortsScript.fallback(
            fallbackTitle,
            summary,
            seconds,
            note = "AI 자막을 받지 못해 기본 대본을 썼습니다($reason).",
        )
    }

    private fun prompt(durationSec: Int, frameCount: Int, summary: String, mood: ShortsMood?): String = buildString {
        appendLine("아래 사진 ${frameCount}장은 스마트 안경(W630)이 방금 담은 장면을 처음부터 끝까지 순서대로 고른 것입니다.")
        appendLine("이 장면들로 만드는 세로 쇼츠(길이 ${durationSec}초)의 한국어 제목과 자막을 지어 주세요.")
        if (mood != null) {
            appendLine("나레이션 톤(${mood.label}): ${mood.tone}")
        }
        if (summary.isNotBlank()) {
            appendLine("사용자가 남긴 맥락: ${summary.take(400)}")
        }
        appendLine()
        appendLine("아래 형식의 JSON 객체 하나만 출력하세요. 설명, 인사, 코드블록 표시는 쓰지 마세요.")
        appendLine("""{"title":"제목","hashtags":["#태그","#태그"],"subtitles":[{"start":0.0,"end":2.4,"text":"자막"}]}""")
        appendLine()
        appendLine("규칙:")
        appendLine("- title: 한국어 24자 이내, 무엇이 보이는지 한눈에 알리고 눌러 보고 싶게.")
        appendLine("- hashtags: 한국어/영어 태그 3~5개, 각각 #로 시작.")
        appendLine("- subtitles: start/end는 초 단위 숫자. 0초부터 ${durationSec}초까지 빈틈없이 이어지게.")
        appendLine("- 자막 한 줄은 공백 포함 20자 이내. 화면 아래에 크게 새겨지므로 짧고 또렷하게.")
        appendLine("- 사진에 실제로 보이는 것만 말하세요. 보이지 없는 내용을 지어내지 마세요.")
        appendLine("- 모두 한국어. 마침표는 쓰지 않아도 됩니다.")
    }

    private const val SYSTEM =
        "You write Korean vertical short-form video subtitles. You answer with one JSON object and " +
            "nothing else: no prose, no markdown fences. Only describe what the images actually show."
}
