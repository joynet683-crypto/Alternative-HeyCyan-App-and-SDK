package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Answers the AI 비서관 function calls that are not a conversation concern:
 *
 * - `save_memory_log` → [MemoryLogWriter] (`Documents/W630_Memos`)
 * - `trigger_shorts_pipeline` → [ShortsPipeline] (`Movies/W630_Shorts` MP4 + `Documents/W630_Shorts` `.srt`/`.md`)
 * - `set_assistant_mode` → [AssistantSecretary] (the mode is applied at once)
 * - `start_interpreter_mode` / `stop_interpreter_mode` → [InterpreterMode] ([interpreter] carries the
 *   change into the running session)
 *
 * Both the Live screen and the Live foreground service share this, so a memo behaves the same in a
 * phone-only session and one running from the glasses button. Work runs on an IO scope and the
 * `toolResponse` is sent when it is done — Gemini's sentence ("기록했습니다") waits for the real result,
 * not a guess.
 */
class AssistantToolRunner(context: Context, private val interpreter: InterpreterBridge? = null) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Handles [name] when it is one of [names]; false leaves the call to the caller. [respond]
     * receives the JSON body for the Gemini Live `toolResponse`.
     */
    fun handle(name: String, args: JSONObject, respond: (JSONObject) -> Unit): Boolean {
        when (name) {
            GeminiLiveTools.SAVE_MEMORY_LOG -> {
                scope.launch { respond(saveMemo(args)) }
                return true
            }
            GeminiLiveTools.TRIGGER_SHORTS -> {
                scope.launch { respond(queueShorts(args)) }
                return true
            }
            GeminiLiveTools.SET_ASSISTANT_MODE -> {
                respond(switchMode(args))
                return true
            }
            GeminiLiveTools.START_INTERPRETER -> {
                val language = startInterpreter(args)
                // toolResponse first, then the mode instruction as a client turn (the session applies it).
                respond(interpreterStarted(language))
                interpreter?.sendInterpreterInstruction(language)
                return true
            }
            GeminiLiveTools.STOP_INTERPRETER -> {
                InterpreterMode.deactivate(appContext)
                respond(interpreterStopped())
                interpreter?.sendInterpreterExitInstruction()
                return true
            }
        }
        return false
    }

    fun close() {
        scope.cancel()
    }

    private suspend fun saveMemo(args: JSONObject): JSONObject {
        val summary = args.optString(GeminiLiveTools.MEMO_SUMMARY).trim()
        val keyPoints = stringList(args.opt(GeminiLiveTools.MEMO_KEY_POINTS))
        if (summary.isBlank() && keyPoints.isEmpty()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "저장할 내용이 비어 있습니다. 무엇을 메모할지 한 문장으로 물어보세요.")
        }
        AssistantFeedback.working(appContext)
        return runCatching {
            val saved = MemoryLogWriter(appContext).save(
                summary = summary,
                keyPoints = keyPoints,
                category = args.optString(GeminiLiveTools.MEMO_CATEGORY),
                userIntent = args.optString(GeminiLiveTools.MEMO_USER_INTENT),
            )
            AssistantSecretary.recordMemoSaved(appContext, saved.markdownPath)
            AssistantFeedback.memoStored(appContext)
            JSONObject()
                .put("result", "saved")
                .put("message", "기록했습니다.")
                .put("path", saved.markdownPath)
                .put("image_attached", saved.imageName != null)
        }.getOrElse { error ->
            Log.w(TAG, "save_memory_log failed: ${error.javaClass.simpleName}")
            JSONObject()
                .put("result", "error")
                .put("message", "메모를 저장하지 못했습니다. 저장 폴더 권한을 확인하세요.")
        }
    }

    private suspend fun queueShorts(args: JSONObject): JSONObject {
        val title = args.optString(GeminiLiveTools.SHORTS_TITLE).trim().ifBlank { "W630 하이라이트" }
        val summary = args.optString(GeminiLiveTools.SHORTS_SUMMARY).trim()
        val duration = args.optInt(GeminiLiveTools.SHORTS_DURATION_SEC, DEFAULT_SHORTS_SEC).coerceIn(5, 30)
        AssistantFeedback.working(appContext)
        return runCatching {
            val made = ShortsHandoffWriter(appContext).write(
                title = title,
                highlightSummary = summary,
                durationSec = duration,
            )
            if (!made.ok) {
                return@runCatching JSONObject()
                    .put("result", "error")
                    .put("message", made.message.ifBlank { "쇼츠를 만들지 못했습니다." })
            }
            AssistantSecretary.recordShortsQueued(appContext, made.folderPath)
            AssistantFeedback.memoStored(appContext)
            JSONObject()
                .put("result", "saved")
                .put("message", "쇼츠를 만들어 저장했습니다. ${made.subtitleCount}줄 자막을 화면에 새겼습니다.")
                .put("title", made.title)
                .put("path", made.folderPath)
                .put("video", made.mp4Label)
                .put("subtitles", made.subtitleCount)
                .put("frames", made.frameCount)
                .put(
                    "note",
                    if (made.frameCount == 0) "최근 시야 장면이 없어 샘플 장면으로 만들었습니다."
                    else "최근 시야 ${made.frameCount}장으로 ${duration}초 세로 영상을 만들었습니다. 갤러리의 W630_Shorts 폴더에서 재생됩니다.",
                )
        }.getOrElse { error ->
            Log.w(TAG, "trigger_shorts_pipeline failed: ${error.javaClass.simpleName}")
            JSONObject()
                .put("result", "error")
                .put("message", "쇼츠를 만들지 못했습니다.")
        }
    }

    /** Applies the mode at once; the spoken confirmation is Gemini's own one-line reply. */
    private fun switchMode(args: JSONObject): JSONObject {
        val mode = AssistantMode.fromId(args.optString(GeminiLiveTools.ASSISTANT_MODE_ARG))
        AssistantSecretary.setMode(appContext, mode)
        AssistantSecretary.setEnabled(appContext, true)
        AssistantFeedback.modeChanged(appContext)
        return JSONObject()
            .put("result", "mode_changed")
            .put("mode", mode.id)
            .put("label", mode.label)
            .put("message", "${mode.label}로 전환되었습니다. 사용자에게 '${mode.label}로 전환합니다'라고 한 문장만 말하세요.")
    }

    /**
     * Enters the interpreter mode: the split screen appears as [InterpreterMode.state] changes and the
     * session is told (by the bridge) to translate from now on. An unnamed language keeps the stored one.
     */
    private fun startInterpreter(args: JSONObject): InterpreterLanguage {
        val language = InterpreterLanguage.fromId(
            args.optString(GeminiLiveTools.INTERPRETER_LANGUAGE_ARG),
            fallback = InterpreterMode.language(appContext),
        )
        InterpreterMode.activate(appContext, language)
        AssistantFeedback.modeChanged(appContext)
        return language
    }

    private fun interpreterStarted(language: InterpreterLanguage): JSONObject = JSONObject()
        .put("result", "interpreter_started")
        .put("target_language", language.id)
        .put(
            "message",
            "화면을 마주보기 통역(한국어 ↔ ${language.label})으로 전환했습니다. 인사나 설명 없이 조용히, " +
                "다음 발화부터 통역만 하십시오.",
        )

    private fun interpreterStopped(): JSONObject = JSONObject()
        .put("result", "interpreter_stopped")
        .put("message", "통역을 마쳤습니다. 이제부터는 평소처럼 짧게 답하십시오.")

    /** Accepts an array of strings, or one string with line breaks or commas between points. */
    private fun stringList(value: Any?): List<String> = when (value) {
        is JSONArray -> (0 until value.length()).mapNotNull { index ->
            value.optString(index).trim().takeIf { it.isNotBlank() }
        }
        is String -> value.split('\n', ',', ';', '·')
            .map { it.trim().trimStart('-', '*', '•').trim() }
            .filter { it.isNotBlank() }
        else -> emptyList()
    }.take(MAX_KEY_POINTS)

    private companion object {
        const val TAG = "AssistantToolRunner"
        const val DEFAULT_SHORTS_SEC = 30
        const val MAX_KEY_POINTS = 12
    }
}
