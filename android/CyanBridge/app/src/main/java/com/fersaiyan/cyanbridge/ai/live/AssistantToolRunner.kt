package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Answers the AI 비서관 function calls that are not a conversation concern:
 *
 * - `save_memory_log` → [MemoryLogWriter] (`Documents/W630_Memos`)
 * - `trigger_shorts_pipeline` → [ShortsPipeline] (`Movies/W630_Shorts` MP4 + `Documents/W630_Shorts` `.srt`/`.md`)
 * - `save_study_solution` → [StudySolutionSaver] (`Documents/W630_Memos/StudyNotes/<수학|영어>/<날짜>.md`)
 * - `save_tutor_note` → [TutorNoteSaver] (`Documents/W630_Memos/TutorNotes/<영어|수학>/<날짜>.md`)
 * - `save_meeting_summary` → [MeetingSummarySaver] (`Documents/W630_Memos/MeetingNotes/<날짜>.md`)
 * - `save_speaking_note` → [SpeakingNoteSaver] (`Documents/W630_Memos/SpeakingNotes/<날짜>.md`)
 * - `search_my_notes` → [PersonalMemory] (the notes already stored on the phone)
 * - `set_assistant_mode` → [AssistantSecretary] (the mode is applied at once, and [onModeSwitched]
 *   carries the new mode's rules into the running session)
 * - `start_interpreter_mode` / `stop_interpreter_mode` → [InterpreterMode] ([interpreter] carries the
 *   change into the running session)
 * - `start_simultaneous_listen` / `stop_simultaneous_listen` → [ListenMode] ([listen] carries the
 *   change into the running session)
 * - `navigate_to_place` / `get_current_location` / `stop_navigation` → [NavigationHelper] (the map
 *   app) and [NavigationMode] (live GPS·compass turns, through [navigation])
 *
 * Both the Live screen and the Live foreground service share this, so a memo behaves the same in a
 * phone-only session and one running from the glasses button. Work runs on an IO scope and the
 * `toolResponse` is sent when it is done — Gemini's sentence ("기록했습니다") waits for the real result,
 * not a guess.
 */
class AssistantToolRunner(
    context: Context,
    private val interpreter: InterpreterBridge? = null,
    /** 🎧 v10 동시통역 듣기: the mode change reaches the running session through this. */
    private val listen: ListenBridge? = null,
    private val navigation: NavigationBridge? = null,
    /** Tells the running Live session that the mode changed, so its rules apply to the next turn. */
    private val onModeSwitched: ((AssistantMode) -> Unit)? = null,
) {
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
            GeminiLiveTools.SAVE_VOICE_BOOKMARK -> {
                scope.launch { respond(saveVoiceBookmark(args)) }
                return true
            }
            GeminiLiveTools.SAVE_STUDY_SOLUTION -> {
                scope.launch { respond(saveStudySolution(args)) }
                return true
            }
            GeminiLiveTools.SAVE_TUTOR_NOTE -> {
                scope.launch { respond(saveTutorNote(args)) }
                return true
            }
            GeminiLiveTools.SAVE_MEETING_SUMMARY -> {
                scope.launch { respond(saveMeetingSummary(args)) }
                return true
            }
            GeminiLiveTools.COPY_TO_CLIPBOARD -> {
                scope.launch { respond(copyToClipboard(args)) }
                return true
            }
            GeminiLiveTools.SHOW_ORDER_CARD -> {
                respond(showOrderCard(args))
                return true
            }
            GeminiLiveTools.SAVE_EXAM_SCAN -> {
                scope.launch { respond(saveExamScan(args)) }
                return true
            }
            GeminiLiveTools.SAVE_SPEAKING_NOTE -> {
                scope.launch { respond(saveSpeakingNote(args)) }
                return true
            }
            GeminiLiveTools.SEARCH_MY_NOTES -> {
                scope.launch { respond(searchMyNotes(args)) }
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
            GeminiLiveTools.START_LISTEN -> {
                val language = startListen(args)
                respond(listenStarted(language))
                listen?.sendListenInstruction(language)
                return true
            }
            GeminiLiveTools.STOP_LISTEN -> {
                ListenMode.deactivate(appContext)
                respond(listenStopped())
                listen?.sendListenExitInstruction()
                return true
            }
            GeminiLiveTools.NAVIGATE_TO_PLACE -> {
                // On the main thread: the screen may have to raise the location permission dialog.
                scope.launch { respond(withContext(Dispatchers.Main) { openNavigation(args) }) }
                return true
            }
            GeminiLiveTools.GET_CURRENT_LOCATION -> {
                respond(currentLocation())
                return true
            }
            GeminiLiveTools.STOP_NAVIGATION -> {
                // The answer goes first, then the closing instruction turn (as the interpreter does).
                respond(
                    JSONObject()
                        .put("result", "navigation_stopped")
                        .put("message", "길안내를 마쳤습니다. 이제부터는 평소처럼 짧게 답하십시오."),
                )
                if (navigation != null) navigation.stopGpsGuidance() else NavigationMode.stop()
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
        // 📖 초서는 calm(에세이), 🌿 동행자는 cinematic(다큐) — 없으면 지금까지의 기본 톤.
        val mood = args.optString(GeminiLiveTools.SHORTS_MOOD)
        AssistantFeedback.working(appContext)
        return runCatching {
            val made = ShortsHandoffWriter(appContext).write(
                title = title,
                highlightSummary = summary,
                durationSec = duration,
                mood = mood,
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

    /**
     * 🎙 "방금 거 저장": the last 30 seconds of microphone audio, the newest frame, the location and the
     * time become one bookmark. The confirmation is Gemini's single line, as the prompt asks.
     */
    private suspend fun saveVoiceBookmark(args: JSONObject): JSONObject {
        val note = args.optString(GeminiLiveTools.BOOKMARK_NOTE_ARG).trim()
        AssistantFeedback.working(appContext)
        return runCatching {
            val saved = BookmarkHighlightSaver(appContext).save(note)
            AssistantFeedback.memoStored(appContext)
            JSONObject()
                .put("result", "saved")
                .put("message", "방금 30초 기록과 스냅샷을 북마크에 저장했습니다.")
                .put("path", saved.markdownPath)
                .put("audio", saved.audioName)
                .put("image", saved.imageName ?: "")
                .put("seconds", saved.seconds)
                .put("location", saved.location ?: "")
                .put("summary", saved.summary)
        }.getOrElse { error ->
            Log.w(TAG, "save_voice_bookmark failed: ${error.javaClass.simpleName}")
            JSONObject()
                .put("result", "error")
                .put("message", "북마크를 저장하지 못했습니다. 저장 폴더 권한을 확인하라고 한 문장으로 알리십시오.")
        }
    }

    /**
     * 📚 수학·영어 문제 풀이: the problem's solution goes into the subject's day note, and the tool
     * response carries the real path so Gemini can say the note was saved.
     */
    private suspend fun saveStudySolution(args: JSONObject): JSONObject {
        val summary = args.optString(GeminiLiveTools.STUDY_PROBLEM_SUMMARY_ARG).trim()
        val intent = args.optString(GeminiLiveTools.STUDY_QUESTION_INTENT_ARG).trim()
        val focus = args.optString(GeminiLiveTools.STUDY_THINKING_FOCUS_ARG).trim()
        val mustNotMiss = args.optString(GeminiLiveTools.STUDY_MUST_NOT_MISS_ARG).trim()
        val steps = args.optString(GeminiLiveTools.STUDY_SOLUTION_STEPS_ARG).trim()
        val takeaways = args.optString(GeminiLiveTools.STUDY_KEY_TAKEAWAYS_ARG).trim()
        val answer = args.optString(GeminiLiveTools.STUDY_ANSWER_ARG).trim()
        if (summary.isBlank() || steps.isBlank()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "문제 요약과 풀이 단계가 비어 있습니다. 저장하지 말고 \"화면이 흐리거나 문제가 보이지 않습니다. " +
                    "조금 더 가까이 비춰주세요.\"라고 짧게 안내하십시오.")
        }
        AssistantFeedback.working(appContext)
        return runCatching {
            val saved = StudySolutionSaver(appContext).save(
                subject = args.optString(GeminiLiveTools.STUDY_SUBJECT_ARG),
                problemSummary = summary,
                questionIntent = intent,
                thinkingFocus = focus,
                mustNotMiss = mustNotMiss,
                solutionSteps = steps,
                keyTakeaways = takeaways,
                answer = answer,
            )
            AssistantFeedback.memoStored(appContext)
            JSONObject()
                .put("ok", true)
                .put("result", "saved")
                .put("path", saved.markdownPath)
                .put("subject", saved.subject)
                .put("date", saved.date)
                .put("image_attached", saved.imageName != null)
                // The three learner-facing sections the model may have left out are filled in the note
                // with a marker, so Gemini is told when it still owes the user an explanation.
                .put("missing_sections", missingStudySections(intent, focus, mustNotMiss))
                .put("message", "풀이를 과목별 날짜 노트에 저장했습니다. 사용자에게 같은 말을 한 문장만 하십시오.")
        }.getOrElse { error ->
            Log.w(TAG, "save_study_solution failed: ${error.javaClass.simpleName}")
            JSONObject()
                .put("ok", false)
                .put("result", "error")
                .put("message", "풀이를 저장하지 못했습니다. 저장 폴더 권한을 확인하라고 한 문장으로 알리고 대화를 계속하십시오.")
        }
    }

    /** Which of the three middle-tier sections arrived empty, so the reply can note it. */
    private fun missingStudySections(intent: String, focus: String, mustNotMiss: String): String =
        listOf(
            "question_intent" to intent,
            "thinking_focus" to focus,
            "must_not_miss" to mustNotMiss,
        ).filter { it.second.isBlank() }.joinToString(",") { it.first }

    /**
     * 🎓 고등학생 1:1 과외: the explained word, sentence or correction goes into the subject's day
     * note, and the tool response carries the real path so the tutor can say it was saved.
     */
    private suspend fun saveTutorNote(args: JSONObject): JSONObject {
        val term = args.optString(GeminiLiveTools.TUTOR_TERM_ARG).trim()
        val content = args.optString(GeminiLiveTools.TUTOR_CONTENT_ARG).trim()
        if (content.isBlank()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "저장할 설명이 비어 있습니다. 저장하지 말고 방금 설명을 한 번 더 요약해 주세요.")
        }
        AssistantFeedback.working(appContext)
        return runCatching {
            val saved = TutorNoteSaver(appContext).save(
                subject = args.optString(GeminiLiveTools.TUTOR_SUBJECT_ARG),
                kind = args.optString(GeminiLiveTools.TUTOR_KIND_ARG),
                term = term,
                content = content,
                pronunciation = args.optString(GeminiLiveTools.TUTOR_PRONUNCIATION_ARG).trim(),
                meaning = args.optString(GeminiLiveTools.TUTOR_MEANING_ARG).trim(),
                unit = args.optString(GeminiLiveTools.TUTOR_UNIT_ARG).trim(),
                mistakeTag = args.optString(GeminiLiveTools.TUTOR_MISTAKE_TAG_ARG).trim(),
                answer = args.optString(GeminiLiveTools.TUTOR_ANSWER_ARG).trim(),
            )
            TutorSessionState.setLastTerm(term)
            TutorSessionState.onSaved()
            AssistantSecretary.recordMemoSaved(appContext, saved.markdownPath)
            AssistantFeedback.memoStored(appContext)
            JSONObject()
                .put("ok", true)
                .put("result", "saved")
                .put("path", saved.markdownPath)
                .put("subject", saved.subject)
                .put("kind", saved.kind)
                .put("date", saved.date)
                .put("image_attached", saved.imageName != null)
                .put("notebook", "🎓 과외 노트에 기록: 오답 태그·단원·정답 분리 저장, 복습 주기 +3/+7/+14일")
                .put("message", "과외 노트에 저장했습니다. 학생에게 '과외 노트에 저장했어.'라고 한 문장만 하십시오.")
        }.getOrElse { error ->
            Log.w(TAG, "save_tutor_note failed: ${error.javaClass.simpleName}")
            JSONObject()
                .put("ok", false)
                .put("result", "error")
                .put("message", "과외 노트를 저장하지 못했습니다. 저장 폴더 권한을 확인하라고 한 문장으로 알리고 설명을 계속하십시오.")
        }
    }

    /** Applies the mode at once; the spoken confirmation is Gemini's own one-line reply. */    private fun switchMode(args: JSONObject): JSONObject {
        val mode = AssistantMode.fromId(args.optString(GeminiLiveTools.ASSISTANT_MODE_ARG))
        AssistantSecretary.setMode(appContext, mode)
        AssistantSecretary.setEnabled(appContext, true)
        AssistantFeedback.modeChanged(appContext)
        // A running session was set up with the previous mode's instruction: hand it the new rules now.
        onModeSwitched?.invoke(mode)
        return JSONObject()
            .put("result", "mode_changed")
            .put("mode", mode.id)
            .put("label", mode.label)
            .put("message", "${mode.label}로 전환되었습니다. 사용자에게 '${mode.label}로 전환합니다'라고 한 문장만 말하세요.")
    }

    /**
     * 📝 회의·칠판 요약: the structured summary becomes a day note and the Live screen's 📝 panel
     * immediately holds the text its 📤 공유 / 📋 복사 buttons send.
     */
    private suspend fun saveMeetingSummary(args: JSONObject): JSONObject {
        val title = args.optString(GeminiLiveTools.MEETING_TITLE_ARG).trim()
        val summary = args.optString(GeminiLiveTools.MEETING_SUMMARY_ARG).trim()
        val agenda = stringList(args.opt(GeminiLiveTools.MEETING_AGENDA_ARG))
        val decisions = stringList(args.opt(GeminiLiveTools.MEETING_DECISIONS_ARG))
        val actions = stringList(args.opt(GeminiLiveTools.MEETING_ACTIONS_ARG))
        val followUps = stringList(args.opt(GeminiLiveTools.MEETING_FOLLOW_UPS_ARG))
        if (title.isBlank() && summary.isBlank() && agenda.isEmpty() && decisions.isEmpty() && actions.isEmpty()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "칩할 내용이 비어 있습니다. 저장하지 말고 \"화면이 흐려 글씨를 읽기 어렵습니다. 조금 더 가까이 비춰 주세요.\"라고 안내하십시오.")
        }
        AssistantFeedback.working(appContext)
        return runCatching {
            val body = MeetingSummaryBody(
                kind = MeetingKind.fromId(args.optString(GeminiLiveTools.MEETING_KIND_ARG)),
                title = title,
                summary = summary,
                agenda = agenda,
                decisions = decisions,
                actionItems = actions,
                followUps = followUps,
                participants = args.optString(GeminiLiveTools.MEETING_PARTICIPANTS_ARG).trim(),
            )
            val saved = MeetingSummarySaver(appContext).save(body)
            MeetingSummaryState.onSaved(
                MeetingSummaryUi(
                    title = saved.title,
                    kind = body.kind,
                    path = saved.markdownPath,
                    markdown = saved.markdown,
                    plainText = saved.plainText,
                    atMs = System.currentTimeMillis(),
                    saved = true,
                ),
            )
            AssistantSecretary.recordMemoSaved(appContext, saved.markdownPath)
            AssistantFeedback.memoStored(appContext)
            JSONObject()
                .put("ok", true)
                .put("result", "saved")
                .put("path", saved.markdownPath)
                .put("title", saved.title)
                .put("date", saved.date)
                .put("image_attached", saved.imageName != null)
                .put("agenda_count", agenda.size)
                .put("decision_count", decisions.size)
                .put("action_count", actions.size)
                .put("share", "화면 아래 📤 공유 버튼으로 삼성 노트·카카오톡·클립보드에 바로 보낼 수 있습니다.")
                .put("message", "회의 노트에 저장했습니다. 사용자에게 '회의 노트에 정리했습니다.'라고 한 문장만 하십시오.")
        }.getOrElse { error ->
            Log.w(TAG, "save_meeting_summary failed: ${error.javaClass.simpleName}")
            JSONObject()
                .put("ok", false)
                .put("result", "error")
                .put("message", "회의 노트를 저장하지 못했습니다. 한 문장으로 알리고 대화를 계속하십시오.")
        }
    }

    /**
     * 📋 텍스트·표 복사 (v5): the cleaned text/table goes on the clipboard (and into W630_Memos when the
     * user asked for a copy to keep), and the answer carries what was copied for the spoken confirmation.
     */
    private suspend fun copyToClipboard(args: JSONObject): JSONObject {
        val text = args.optString(GeminiLiveTools.COPY_TEXT_ARG)
        if (text.isBlank()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "복사할 텍스트가 비어 있습니다. 방금 정리한 내용을 text로 담아 다시 호출하세요.")
        }
        val title = args.optString(GeminiLiveTools.COPY_TITLE_ARG).trim().ifBlank { "텍스트" }
        val copied = ClipboardCopy.copy(appContext, text, title)
        if (copied <= 0) {
            return JSONObject()
                .put("result", "error")
                .put("message", "클립보드에 넣지 못했습니다. 한 문장으로 알리고 다시 시도하세요.")
        }
        AssistantFeedback.memoStored(appContext)
        val wantSave = args.optBoolean(GeminiLiveTools.COPY_SAVE_ARG, false)
        val savedPath = if (wantSave) {
            withContext(Dispatchers.IO) {
                runCatching {
                    MemoryLogWriter(appContext).save(
                        summary = "$title 복사",
                        keyPoints = text.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.take(MAX_KEY_POINTS).toList(),
                        category = "text_copy",
                        userIntent = "화면에서 읽은 글자를 복사해 보관",
                    ).markdownPath
                }.getOrElse { error ->
                    Log.w(TAG, "copied text could not be stored: ${error.javaClass.simpleName}")
                    ""
                }
            }
        } else {
            ""
        }
        if (savedPath.isNotBlank()) AssistantSecretary.recordMemoSaved(appContext, savedPath)
        return JSONObject()
            .put("result", "copied")
            .put("characters", copied)
            .put("title", title)
            .put("saved_path", savedPath)
            .put(
                "message",
                if (savedPath.isNotBlank()) {
                    "클립보드에 복사하고 W630 메모에도 저장했습니다. 사용자에게 \"클립보드에 복사했어요. W630 메모에도 저장했어요.\"라고 한 문장만 말하세요."
                } else {
                    "클립보드에 복사했습니다. 사용자에게 \"클립보드에 복사했어요. 원하는 곳에 붙여넣으세요.\"라고 한 문장만 말하세요."
                },
            )
    }

    /**
     * 🍽️ 해외 메뉴판·주문 (v5): the big order card the staff reads, plus the same sentence spoken by the
     * session (the tool answer tells the model to read it out). Nothing is stored.
     */
    private fun showOrderCard(args: JSONObject): JSONObject {
        val orderText = args.optString(GeminiLiveTools.ORDER_TEXT_ARG).trim()
        if (orderText.isBlank()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "주문 문장이 비어 있습니다. 무엇을 몇 개 주문할지 한 문장으로 되물으세요.")
        }
        val order = MenuOrderUi(
            language = args.optString(GeminiLiveTools.ORDER_LANGUAGE_ARG).trim(),
            orderText = orderText,
            reading = args.optString(GeminiLiveTools.ORDER_READING_ARG).trim(),
            korean = args.optString(GeminiLiveTools.ORDER_KOREAN_ARG).trim(),
            items = args.optString(GeminiLiveTools.ORDER_ITEMS_ARG).trim(),
            allergyNote = args.optString(GeminiLiveTools.ORDER_ALLERGY_ARG).trim(),
        )
        MenuOrderState.show(order)
        AssistantFeedback.modeChanged(appContext)
        return JSONObject()
            .put("result", "shown")
            .put("language", order.language)
            .put("message", "주문 카드를 화면에 크게 띄웠습니다. 이제 order_text를 그 언어로 또박또박 읽어 주고, " +
                "\"이대로 보여 주시면 돼요\"라고 한 문장만 덧붙이십시오.")
    }

    /**
     * 📄 시험지 통째 스캔 (v5): only the wrong/checked problems of the page go into the day's exam note
     * and the 🎓 과외 노트, which the 🧪 5문항 모의고사 and the 📻 5분 복습 라디오 read.
     */
    private suspend fun saveExamScan(args: JSONObject): JSONObject {
        val subject = args.optString(GeminiLiveTools.EXAM_SUBJECT_ARG).trim()
        val title = args.optString(GeminiLiveTools.EXAM_TITLE_ARG).trim()
        val problems = parseExamProblems(args.opt(GeminiLiveTools.EXAM_PROBLEMS_ARG))
        if (problems.isEmpty()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "틀린 문제를 찾지 못했습니다. 저장하지 말고 \"틀린 문제가 잘 안 보여요. 조금 더 가까이 비춰 주세요.\"라고 한 문장 안내하십시오.")
        }
        AssistantFeedback.working(appContext)
        return runCatching {
            val saved = ExamScanSaver(appContext).save(subject = subject, title = title, problems = problems)
            AssistantSecretary.recordMemoSaved(appContext, saved.markdownPath)
            AssistantFeedback.memoStored(appContext)
            JSONObject()
                .put("ok", true)
                .put("result", "saved")
                .put("path", saved.markdownPath)
                .put("subject", saved.subject)
                .put("date", saved.date)
                .put("problem_count", saved.problems)
                .put("notebook", "🎓 과외 노트에 오답으로 쌓였습니다. 🧪 5문항 모의고사 PDF와 📻 5분 복습 라디오가 이 오답을 읽습니다.")
                .put("message", "틀린 문제 ${saved.problems}개를 오답 노트에 저장했습니다. 한 문장만 알리십시오.")
        }.getOrElse { error ->
            Log.w(TAG, "save_exam_scan failed: ${error.javaClass.simpleName}")
            JSONObject()
                .put("ok", false)
                .put("result", "error")
                .put("message", "시험 오답을 저장하지 못했습니다. 한 문장으로 알리고 대화를 계속하십시오.")
        }
    }

    /** The `problems` array of `save_exam_scan`, tolerating one object or a JSON string. */
    private fun parseExamProblems(value: Any?): List<ExamProblem> {
        val items: List<JSONObject> = when (value) {
            is JSONArray -> (0 until value.length()).mapNotNull { index -> value.optJSONObject(index) }
            is JSONObject -> listOf(value)
            is String -> runCatching { JSONArray(value) }.getOrNull()
                ?.let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it) } }
                .orEmpty()
            else -> emptyList()
        }
        return items.mapNotNull { item ->
            val number = item.optString(GeminiLiveTools.EXAM_NUMBER_ARG).trim()
            val summary = item.optString(GeminiLiveTools.EXAM_SUMMARY_ARG).trim()
            if (number.isBlank() && summary.isBlank()) return@mapNotNull null
            ExamProblem(
                number = number.ifBlank { "?" },
                summary = summary,
                myAnswer = item.optString(GeminiLiveTools.EXAM_MY_ANSWER_ARG).trim(),
                answer = item.optString(GeminiLiveTools.EXAM_ANSWER_ARG).trim(),
                reason = item.optString(GeminiLiveTools.EXAM_REASON_ARG).trim(),
                solution = item.optString(GeminiLiveTools.EXAM_SOLUTION_ARG).trim(),
                unit = item.optString(GeminiLiveTools.EXAM_UNIT_ARG).trim(),
            )
        }.take(MAX_EXAM_PROBLEMS)
    }

    /**
     * 🎙️ 영어·면접 스피킹 코치 (v5): one correction or interview feedback line becomes a section in
     * the day's speaking note, and the response carries the real path so the coach says it was saved.
     */
    private suspend fun saveSpeakingNote(args: JSONObject): JSONObject {
        val phrase = args.optString(GeminiLiveTools.SPEAKING_PHRASE_ARG).trim()
        val better = args.optString(GeminiLiveTools.SPEAKING_BETTER_ARG).trim()
        if (better.isBlank() && phrase.isBlank()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "저장할 표현이 비어 있습니다. 방금 교정한 표현을 먼저 한 번 더 짚어 주세요.")
        }
        AssistantFeedback.working(appContext)
        return runCatching {
            val saved = SpeakingNoteSaver(appContext).save(
                kind = args.optString(GeminiLiveTools.SPEAKING_KIND_ARG),
                phrase = phrase,
                better = better,
                tip = args.optString(GeminiLiveTools.SPEAKING_TIP_ARG).trim(),
                example = args.optString(GeminiLiveTools.SPEAKING_EXAMPLE_ARG).trim(),
            )
            AssistantSecretary.recordMemoSaved(appContext, saved.markdownPath)
            AssistantFeedback.memoStored(appContext)
            JSONObject()
                .put("ok", true)
                .put("result", "saved")
                .put("path", saved.markdownPath)
                .put("kind", saved.kind)
                .put("date", saved.date)
                .put("message", "스피킹 노트에 저장했습니다. 사용자에게 '스피킹 노트에 저장했어요.'라고 한 문장만 하십시오.")
        }.getOrElse { error ->
            Log.w(TAG, "save_speaking_note failed: ${error.javaClass.simpleName}")
            JSONObject()
                .put("ok", false)
                .put("result", "error")
                .put("message", "스피킹 노트를 저장하지 못했습니다. 한 문장으로 알리고 대화를 계속하십시오.")
        }
    }

    /** 🧠 개인 기억: the real notes that answer [query], with their dates and paths. */
    private suspend fun searchMyNotes(args: JSONObject): JSONObject {
        val query = args.optString(GeminiLiveTools.MEMORY_QUERY_ARG).trim()
        if (query.isBlank()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "무엇을 찾는지 한 단어로 물어보십시오.")
        }
        if (!PersonalMemory.isEnabled(appContext)) {
            return JSONObject()
                .put("result", "disabled")
                .put("message", "개인 기억이 꺼져 있습니다. 기록을 보지 않으므로 \"기억 기능이 꺼져 있습니다\"라고 안내하십시오.")
        }
        return runCatching {
            val hits = PersonalMemory.search(appContext, query, PersonalMemory.maxSnippets(appContext))
            val items = JSONArray()
            hits.forEach { hit ->
                val note = hit.note
                items.put(
                    JSONObject()
                        .put("title", note.title)
                        .put("category", note.category)
                        .put("date", note.dateLabel)
                        .put("path", note.pathLabel)
                        .put("excerpt", hit.excerpt),
                )
            }
            val message = if (hits.isEmpty()) {
                "'$query'에 해당하는 기록이 없습니다. 없다고 한 문장으로 답하고, 기억에 없는 내용을 지어내지 마십시오."
            } else {
                "'$query' 기록 ${hits.size}건입니다. 가장 최근·관련 있는 것부터 날짜를 밝혀 1~2문장으로 답하십시오. " +
                    "기록에 없는 내용은 덧붙이지 마십시오."
            }
            JSONObject()
                .put("result", if (hits.isEmpty()) "not_found" else "found")
                .put("query", query)
                .put("items", items)
                .put("message", message)
        }.getOrElse { error ->
            Log.w(TAG, "search_my_notes failed: ${error.javaClass.simpleName}")
            JSONObject()
                .put("result", "error")
                .put("message", "기록을 읽지 못했습니다. 한 문장으로 알리고 대화를 계속하십시오.")
        }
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

    /**
     * 🎧 동시통역 듣기: the subtitle panel appears as [ListenMode.state] changes and the session is told
     * (by the bridge) to translate into Korean only from now on. An unnamed language keeps the stored one.
     */
    private fun startListen(args: JSONObject): InterpreterLanguage {
        val language = InterpreterLanguage.fromId(
            args.optString(GeminiLiveTools.LISTEN_LANGUAGE_ARG),
            fallback = ListenMode.language(appContext),
        )
        ListenMode.activate(appContext, language)
        AssistantFeedback.modeChanged(appContext)
        return language
    }

    private fun listenStarted(language: InterpreterLanguage): JSONObject = JSONObject()
        .put("result", "listen_started")
        .put("target_language", language.id)
        .put(
            "message",
            "동시통역 듣기(${language.label} → 한국어, 이어폰 출력)로 전환했습니다. 인사·설명 없이 조용히, " +
                "다음에 들리는 말부터 한국어 통역만 말하십시오.",
        )

    private fun listenStopped(): JSONObject = JSONObject()
        .put("result", "listen_stopped")
        .put("message", "동시통역을 마쳤습니다. 이제부터는 평소처럼 짧게 답하십시오.")

    /**
     * 🧭 길안내: opens the route in the map app the phone has, then starts live GPS·compass turns. The
     * map app is only a launch (it can be left with Back), so this never commits the user to a route.
     */
    private fun openNavigation(args: JSONObject): JSONObject {
        val destination = args.optString(GeminiLiveTools.NAV_DESTINATION_ARG).trim()
        if (destination.isBlank()) {
            return JSONObject()
                .put("result", "error")
                .put("message", "목적지가 비어 있습니다. 어디로 가는지 한 문장으로 물어보세요.")
        }
        val mode = NavTravelMode.fromId(args.optString(GeminiLiveTools.NAV_MODE_ARG))
        AssistantFeedback.working(appContext)
        val app = NavigationHelper.openRoute(appContext, destination, mode)
        val gps = navigation?.startGpsGuidance(destination, mode) ?: "failed"
        val parts = buildList {
            if (app != null) add("$app 앱으로 '$destination' ${mode.label} 길안내를 열었습니다.")
            else add("이 휴대전화에서 지도 앱을 찾지 못했습니다.")
            when (gps) {
                "started" -> add("GPS 위치와 나침반 안내, 귀로 듣는 단계별 음성 안내도 시작했습니다. 다음 행동을 한 문장으로 안내하십시오.")
                "needs_permission" -> add("위치 권한을 허용하면 GPS·카메라 안내를 시작합니다. 아직 위치를 모르므로 지금은 화면에 보이는 것으로만 안내하십시오.")
                else -> add("GPS 위치를 시작하지 못했습니다. 화면에 보이는 표지판·건물로만 안내하십시오.")
            }
        }
        return JSONObject()
            .put("result", if (app != null) "opened" else "gps_only")
            .put("app", app ?: "")
            .put("destination", destination)
            .put("mode", mode.id)
            .put("gps_guidance", gps)
            .put("message", parts.joinToString(" "))
    }

    /** `get_current_location`: where the user stands, which way the camera looks, and their address. */
    private fun currentLocation(): JSONObject {
        val fix = NavigationMode.currentFix(appContext)
            ?: return JSONObject()
                .put("result", "unavailable")
                .put("message", "위치를 아직 알 수 없습니다(위치 권한이 꺼졌거나 GPS가 켜지지 않았습니다). " +
                    "휴대전화 위치 권한을 허용해 달라고 한 문장으로 부탁하고, 지금은 카메라 화면으로만 답하십시오.")
        return JSONObject()
            .put("result", "ok")
            .put("latitude", fix.latitude)
            .put("longitude", fix.longitude)
            .put("accuracy_m", fix.accuracyM.toDouble())
            .put("address", fix.address)
            .put("heading_compass", fix.headingDeg?.let { LiveLocationTracker.compassLabel(it) } ?: "")
            .put("heading_degrees", fix.headingDeg ?: 0f)
            .put("speed_mps", fix.speedMps ?: 0f)
            .put("summary", fix.describe())
            .put(
                "message",
                "현재 위치·방향·주소입니다. 카메라 화면과 함께 보아 다음 행동을 한 문장으로 안내하십시오.",
            )
    }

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
        /** One scanned page rarely holds more than this many wrong problems; keep the note readable. */
        const val MAX_EXAM_PROBLEMS = 25
    }
}
