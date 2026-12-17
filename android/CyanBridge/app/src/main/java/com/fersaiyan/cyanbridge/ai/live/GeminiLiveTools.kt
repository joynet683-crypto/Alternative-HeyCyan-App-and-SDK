package com.fersaiyan.cyanbridge.ai.live

import org.json.JSONArray
import org.json.JSONObject

/**
 * Function tools Gemini Live may call. The relay declares them in the setup it constrains into the
 * session (website `lib/gemini-live.ts` GEMINI_LIVE_TOOL_DECLARATIONS); the app only names the ones
 * it handles. [declarations] mirrors the relay for setups the client builds itself (no relay setup).
 */
internal object GeminiLiveTools {
    const val END_SESSION = "end_session"
    const val PHONE_TASK = "phone_task"
    const val PHONE_TASK_ARG = "task"

    /** AI 비서관 모드: Phase 2 memo, Phase 3 shorts handoff, and switching its modes by voice. */
    const val SAVE_MEMORY_LOG = "save_memory_log"
    const val TRIGGER_SHORTS = "trigger_shorts_pipeline"
    const val SET_ASSISTANT_MODE = "set_assistant_mode"

    /** 🎙 음성 북마크 (#1931): "방금 거 저장" → 지난 30초 음성 + 스냅샷 + 위치. */
    const val SAVE_VOICE_BOOKMARK = "save_voice_bookmark"
    const val BOOKMARK_NOTE_ARG = "note"

    /** 📚 수학·영어 문제 풀이 (#2004 → #2098 중위권 학습자 개편): the full solution of the problem the wearer looked at. */
    const val SAVE_STUDY_SOLUTION = "save_study_solution"
    const val STUDY_SUBJECT_ARG = "subject"
    const val STUDY_PROBLEM_SUMMARY_ARG = "problem_summary"
    const val STUDY_QUESTION_INTENT_ARG = "question_intent"
    const val STUDY_THINKING_FOCUS_ARG = "thinking_focus"
    const val STUDY_MUST_NOT_MISS_ARG = "must_not_miss"
    const val STUDY_SOLUTION_STEPS_ARG = "solution_steps"
    const val STUDY_KEY_TAKEAWAYS_ARG = "key_takeaways"
    const val STUDY_ANSWER_ARG = "answer"

    /** 🎓 고등학생 1:1 과외 (P15): one explained word, sentence or correction, kept in the day's tutor note. */
    const val SAVE_TUTOR_NOTE = "save_tutor_note"
    const val TUTOR_SUBJECT_ARG = "subject"
    const val TUTOR_KIND_ARG = "kind"
    const val TUTOR_TERM_ARG = "term"
    const val TUTOR_CONTENT_ARG = "content"
    const val TUTOR_PRONUNCIATION_ARG = "pronunciation"
    const val TUTOR_MEANING_ARG = "meaning"

    /** 🎓 P18: what the structured notebook adds — 오답 원인, 단원, and the answer behind its spoiler. */
    const val TUTOR_MISTAKE_TAG_ARG = "mistake_tag"
    const val TUTOR_UNIT_ARG = "unit"
    const val TUTOR_ANSWER_ARG = "answer"

    /** 📝 회의·칠판 요약 (P19): 핵심 안건 · 결정사항 · 할 일을 담은 회의 노트. */
    const val SAVE_MEETING_SUMMARY = "save_meeting_summary"
    const val MEETING_KIND_ARG = "kind"
    const val MEETING_TITLE_ARG = "title"
    const val MEETING_SUMMARY_ARG = "summary"
    const val MEETING_AGENDA_ARG = "agenda"
    const val MEETING_DECISIONS_ARG = "decisions"
    const val MEETING_ACTIONS_ARG = "action_items"
    const val MEETING_FOLLOW_UPS_ARG = "follow_ups"
    const val MEETING_PARTICIPANTS_ARG = "participants"

    /** 🧠 개인 기억 (P19): 저장된 메모·회의 요약·풀이 노트에서 실제 기록을 찾는다. */
    const val SEARCH_MY_NOTES = "search_my_notes"
    const val MEMORY_QUERY_ARG = "query"

    /** 🎙️ 영어·면접 스피킹 코치 (v5): 교정한 표현·모범 답변을 SpeakingNotes 노트에 남긴다. */
    const val SAVE_SPEAKING_NOTE = "save_speaking_note"
    const val SPEAKING_KIND_ARG = "kind"
    const val SPEAKING_PHRASE_ARG = "phrase"
    const val SPEAKING_BETTER_ARG = "better"
    const val SPEAKING_TIP_ARG = "tip"
    const val SPEAKING_EXAMPLE_ARG = "example"

    /** 📄 시험지 통째 스캔 (v5): 틀린 문제·체크된 문제만 추려 오답 노트와 시험 노트에 쌓는다. */
    const val SAVE_EXAM_SCAN = "save_exam_scan"

    /** 🍽️ 해외 메뉴판·주문 (v5): 현지어 주문 문장을 큰 글씨 카드로 띄운다. */
    const val SHOW_ORDER_CARD = "show_order_card"
    const val ORDER_LANGUAGE_ARG = "language"
    const val ORDER_TEXT_ARG = "order_text"
    const val ORDER_READING_ARG = "reading"
    const val ORDER_KOREAN_ARG = "korean"
    const val ORDER_ITEMS_ARG = "items"
    const val ORDER_ALLERGY_ARG = "allergy_note"

    /** 📋 텍스트·표 복사 (v5): 정리한 글·마크다운 표를 클립보드에 넣는다. */
    const val COPY_TO_CLIPBOARD = "copy_to_clipboard"
    const val COPY_TEXT_ARG = "text"
    const val COPY_FORMAT_ARG = "format"
    const val COPY_TITLE_ARG = "title"
    const val COPY_SAVE_ARG = "save"
    const val EXAM_SUBJECT_ARG = "subject"
    const val EXAM_TITLE_ARG = "title"
    const val EXAM_PROBLEMS_ARG = "problems"
    const val EXAM_NUMBER_ARG = "number"
    const val EXAM_SUMMARY_ARG = "summary"
    const val EXAM_MY_ANSWER_ARG = "my_answer"
    const val EXAM_ANSWER_ARG = "answer"
    const val EXAM_REASON_ARG = "reason"
    const val EXAM_SOLUTION_ARG = "solution"
    const val EXAM_UNIT_ARG = "unit"

    /** 🌐 마주보기 실시간 통역 모드: entering and leaving it by voice ([InterpreterMode]). */
    const val START_INTERPRETER = "start_interpreter_mode"
    const val STOP_INTERPRETER = "stop_interpreter_mode"
    const val INTERPRETER_LANGUAGE_ARG = "target_language"

    /** 🎧 v10 동시통역 듣기: 세미나·회의·영화의 외국어를 이어폰으로 듣는 일방향 동시통역([ListenMode]). */
    const val START_LISTEN = "start_simultaneous_listen"
    const val STOP_LISTEN = "stop_simultaneous_listen"
    const val LISTEN_LANGUAGE_ARG = "target_language"

    /** 🧭 길안내: a map app for the route, plus live GPS·compass turns ([NavigationHelper], [NavigationMode]). */
    const val NAVIGATE_TO_PLACE = "navigate_to_place"
    const val GET_CURRENT_LOCATION = "get_current_location"
    const val STOP_NAVIGATION = "stop_navigation"
    const val NAV_DESTINATION_ARG = "destination"
    const val NAV_MODE_ARG = "mode"

    const val MEMO_SUMMARY = "summary"
    const val MEMO_KEY_POINTS = "key_points"
    const val MEMO_CATEGORY = "category"
    const val MEMO_USER_INTENT = "user_intent"
    const val SHORTS_TITLE = "title"
    const val SHORTS_SUMMARY = "highlight_summary"
    const val SHORTS_DURATION_SEC = "duration_sec"
    /** 📖 초서(calm) / 🌿 동행자(cinematic) / 일반 쇼츠의 나레이션 톤. */
    const val SHORTS_MOOD = "mood"
    const val ASSISTANT_MODE_ARG = "mode"

    /** The tools AI 비서관 모드 adds to a session ([AssistantSecretary]). */
    val ASSISTANT_TOOLS: List<String> = listOf(
        SAVE_MEMORY_LOG,
        TRIGGER_SHORTS,
        SET_ASSISTANT_MODE,
        SAVE_VOICE_BOOKMARK,
        SAVE_STUDY_SOLUTION,
        SAVE_TUTOR_NOTE,
        SAVE_MEETING_SUMMARY,
        SAVE_SPEAKING_NOTE,
        SAVE_EXAM_SCAN,
        SHOW_ORDER_CARD,
        COPY_TO_CLIPBOARD,
    )

    /** 🧠 개인 기억: declared while the memory is on, in every assistant mode. */
    val PERSONAL_MEMORY_TOOLS: List<String> = listOf(SEARCH_MY_NOTES)

    /** The interpreter mode's tools; every Live session declares them, secretary mode or not. */
    val INTERPRETER_TOOLS: List<String> = listOf(START_INTERPRETER, STOP_INTERPRETER, START_LISTEN, STOP_LISTEN)

    /** 🧭 길안내's tools; every Live session declares them, so asking for directions always works. */
    val NAVIGATION_TOOLS: List<String> = listOf(NAVIGATE_TO_PLACE, GET_CURRENT_LOCATION, STOP_NAVIGATION)

    /** Query parameter / body field carrying the requested tool names. */
    const val REQUEST_FIELD = "tools"

    fun declarations(names: List<String>): JSONArray? {
        val functions = JSONArray()
        if (END_SESSION in names) functions.put(
            JSONObject()
                .put("name", END_SESSION)
                .put(
                    "description",
                    "End this Live conversation. Call it only when the user clearly asks to stop or end the conversation, " +
                        "or says goodbye to end it. Never call it for questions that only mention stopping or arriving. " +
                        "Say a short goodbye before calling it.",
                ),
        )
        if (PHONE_TASK in names) functions.put(
            JSONObject()
                .put("name", PHONE_TASK)
                .put(
                    "description",
                    "Ask the user's phone agent to operate the phone or an app for them (open an app, play music, send a message, " +
                        "set an alarm). Use it only when the user asks you to do something on their phone, not for questions about " +
                        "how to do it. The agent asks the user to confirm calls, messages, email and alarms.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject().put(
                                PHONE_TASK_ARG,
                                JSONObject().put("type", "STRING").put("description", "The task in the user's words, complete enough to act on."),
                            ),
                        )
                        .put("required", JSONArray().put(PHONE_TASK_ARG)),
                ),
        )
        if (SAVE_MEMORY_LOG in names) functions.put(
            JSONObject()
                .put("name", SAVE_MEMORY_LOG)
                .put(
                    "description",
                    "Save a Markdown memo of what the user just showed or said, with the latest glasses frame and the time. " +
                        "Call it when the user says 메모해 줘 / 기록해 둬 / 방금 내용 저장, asks to keep a passage or a scene " +
                        "(초서 기록, 방금 문장 남겨줘, 여기 풍경 남겨줘), or asks for a summary while showing " +
                        "a book page, a document or an object. Never call it for ordinary questions.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(MEMO_SUMMARY, JSONObject().put("type", "STRING").put("description", "One or two Korean sentences: what this memo is about. For 초서, keep the quoted passage and the user's own comment apart."))
                                .put(
                                    MEMO_KEY_POINTS,
                                    JSONObject()
                                        .put("type", "ARRAY")
                                        .put("description", "The important points to keep, each a short Korean phrase.")
                                        .put("items", JSONObject().put("type", "STRING")),
                                )
                                .put(
                                    MEMO_CATEGORY,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "A category id: reading_note (독서·문서), idea (산책·사색 단상), daily_log (풍경·장소·산책 기록), " +
                                            "art_docent (🎨 그림·전시 작품 해설과 감상), " +
                                            "or a short Korean category such as 작업 점검, 쇼핑, 레시피.",
                                    ),
                                )
                                .put(MEMO_USER_INTENT, JSONObject().put("type", "STRING").put("description", "What the user wanted from this moment, in their words.")),
                        )
                        .put("required", JSONArray().put(MEMO_SUMMARY)),
                ),
        )
        if (SAVE_VOICE_BOOKMARK in names) functions.put(
            JSONObject()
                .put("name", SAVE_VOICE_BOOKMARK)
                .put(
                    "description",
                    "Save a retrospective bookmark of the last ~30 seconds: the microphone audio already in the ring " +
                        "buffer, the newest camera snapshot, the current location and the time, plus a one-line summary, " +
                        "into Documents/W630_Memos. Call it the moment the user says 방금 거 저장 / 방금 내용 저장해 줘 / " +
                        "하이라이트 저장 (also 방금 거 남겨 줘). Then reply with exactly one short line: " +
                        "\"방금 30초 기록과 스냅샷을 북마크에 저장했습니다.\"",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject().put(
                                BOOKMARK_NOTE_ARG,
                                JSONObject().put("type", "STRING").put(
                                    "description",
                                    "One short Korean line on why this moment matters (what was just said or seen). " +
                                        "Leave it out when you have nothing to add — the app also keeps the recent transcript.",
                                ),
                            ),
                        ),
                ),
        )
        if (SAVE_STUDY_SOLUTION in names) functions.put(
            JSONObject()
                .put("name", SAVE_STUDY_SOLUTION)
                .put(
                    "description",
                    "Save the full solution of the math or English problem the wearer just looked at, written for a " +
                        "middle-tier learner: what the question is really testing (question_intent), where to anchor the " +
                        "thinking (thinking_focus), what must not be missed (must_not_miss), and an easy step-by-step " +
                        "walkthrough that skips no intermediate logic. The app stored the problem's camera snapshot and " +
                        "appends this solution under a new timestamp heading in " +
                        "Documents/W630_Memos/StudyNotes/<subject>/<YYYY-MM-DD>.md. Call it as soon as you have read and " +
                        "solved the problem, after a [GAZE_FIXED_STUDY] signal or when the user asks to solve what is in " +
                        "view. Never call it when no problem is readable. Then say \"풀이를 과목별 날짜 노트에 저장했습니다.\"",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    STUDY_SUBJECT_ARG,
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "The subject of the problem: 수학 (math) or 영어 (English).")
                                        .put("enum", JSONArray().put("수학").put("영어")),
                                )
                                .put(
                                    STUDY_PROBLEM_SUMMARY_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "One or two Korean sentences: the given conditions and what is asked (수학), or the " +
                                            "question type and the gist of the passage (영어).",
                                    ),
                                )
                                .put(
                                    STUDY_QUESTION_INTENT_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "🎯 출제 의도 및 의미: what this problem is actually asking and why it tests this " +
                                            "concept, in the learner's own words (one or two Korean sentences).",
                                    ),
                                )
                                .put(
                                    STUDY_THINKING_FOCUS_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "🧭 생각의 중심: what to focus on first — which condition to turn into an equation or " +
                                            "which sentence/connector to find — so the learner anchors instead of guessing " +
                                            "(one or two Korean sentences).",
                                    ),
                                )
                                .put(
                                    STUDY_MUST_NOT_MISS_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "⚠️ 놓치면 안 되는 사항: common traps and hidden conditions (단서·단위·부호·시제·수일치·" +
                                            "역접 연결어 등) plus the checkpoints to verify before answering, one per line.",
                                    ),
                                )
                                .put(
                                    STUDY_SOLUTION_STEPS_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "📝 쉬운 단계별 해설: the numbered step-by-step solution in Korean, written for a middle-tier " +
                                            "learner with no intermediate logic skipped. 수학: 1. 적용 개념/공식 → 2. 조건 대입 및 식 변형 " +
                                            "→ 3. 계산 과정 → 4. 정답 및 검산 포인트. 영어: 1. 핵심 문장 구문 분석 → 2. 정답 단서 및 해석 " +
                                            "→ 3. 선택지 검토 및 오답 소거 이유. Use line breaks between steps.",
                                    ),
                                )
                                .put(
                                    STUDY_KEY_TAKEAWAYS_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "💡 핵심 정리 (optional but helpful): Korean takeaways, one per line — 핵심 공식·구문, " +
                                            "유사 유형 체크포인트, 자주 틀리는 함정.",
                                    ),
                                )
                                .put(
                                    STUDY_ANSWER_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "The concise final answer in Korean (정답, 보기 번호, or the completed translation). Optional.",
                                    ),
                                ),
                        )
                        .put(
                            "required",
                            JSONArray()
                                .put(STUDY_SUBJECT_ARG)
                                .put(STUDY_PROBLEM_SUMMARY_ARG)
                                .put(STUDY_QUESTION_INTENT_ARG)
                                .put(STUDY_THINKING_FOCUS_ARG)
                                .put(STUDY_MUST_NOT_MISS_ARG)
                                .put(STUDY_SOLUTION_STEPS_ARG),
                        ),
                ),
        )
        if (SAVE_TUTOR_NOTE in names) functions.put(
            JSONObject()
                .put("name", SAVE_TUTOR_NOTE)
                .put(
                    "description",
                    "Save one explanation from the 🎓 고등학생 1:1 과외 session — the word, sentence or math correction the " +
                        "student just asked about — into the subject's day note. The app appends it under a new timestamp " +
                        "heading in Documents/W630_Memos/TutorNotes/<영어|수학>/<YYYY-MM-DD>.md, keeps the page snapshot " +
                        "beside it, and adds a structured record (mistake_tag, unit, answer, 복습 주기) to the 🎓 과외 노트. " +
                        "Call it when the student says 저장해 줘 / 노트에 남겨 줘 / 정리해 둬, or right after a " +
                        "correction is finished. Never call it in the middle of an explanation. Then say " +
                        "\"과외 노트에 저장했어.\"",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    TUTOR_SUBJECT_ARG,
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "The subject: 영어 (English) or 수학 (math).")
                                        .put("enum", JSONArray().put("영어").put("수학")),
                                )
                                .put(
                                    TUTOR_KIND_ARG,
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put(
                                            "description",
                                            "단어 (an English word), 구문 (an English sentence/grammar point) or 오답코칭 " +
                                                "(a math problem or a wrong notebook line).",
                                        )
                                        .put("enum", JSONArray().put("단어").put("구문").put("오답코칭")),
                                )
                                .put(
                                    TUTOR_TERM_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "The word, sentence or problem that was marked, as short as it is on the page " +
                                            "(e.g. regard, \"The book which I bought yesterday\", 이차방정식 3번). It becomes the heading.",
                                    ),
                                )
                                .put(
                                    TUTOR_CONTENT_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "The explanation the student just heard, written so they can read it again: 뜻·품사·유의어 " +
                                            "for a word, 끊어 읽기·핵심 구문·전체 해석 for a sentence, 단계별 힌트와 틀린 줄 for math.",
                                    ),
                                )
                                .put(
                                    TUTOR_PRONUNCIATION_ARG,
                                    JSONObject().put("type", "STRING").put("description", "Pronunciation of a word, optional (e.g. /rɪˈɡɑːrd/)."),
                                )
                                .put(
                                    TUTOR_MEANING_ARG,
                                    JSONObject().put("type", "STRING").put("description", "One-line core meaning, optional (e.g. ~을 ~로 여기다 / 관심·존중)."),
                                )
                                .put(
                                    TUTOR_MISTAKE_TAG_ARG,
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put(
                                            "description",
                                            "오답 원인 하나 (optional, the notebook groups reviews by it): 개념부족 (the concept itself), " +
                                                "조건누락 (a condition/unit/sign was missed), 식세우기 (could not set up the equation), " +
                                                "계산실수 (arithmetic slip), 시간부족 (ran out of time), 어휘·구문 (a word or structure was unknown).",
                                        )
                                        .put(
                                            "enum",
                                            JSONArray().put("개념부족").put("조건누락").put("식세우기")
                                                .put("계산실수").put("시간부족").put("어휘·구문"),
                                        ),
                                )
                                .put(
                                    TUTOR_UNIT_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "단원·유형 (optional, e.g. 이차방정식의 판별식, 관계대명사 which, 빈칸 추론). Used as the card's subtitle.",
                                    ),
                                )
                                .put(
                                    TUTOR_ANSWER_ARG,
                                    JSONObject().put("type", "STRING").put(
                                        "description",
                                        "정답·핵심 해설 (optional but fill it whenever there is a definite answer). Stored apart from " +
                                            "content so the notebook can hide it behind [정답·해설 보기] — the student can retry before seeing it.",
                                    ),
                                ),
                        )
                        .put(
                            "required",
                            JSONArray()
                                .put(TUTOR_SUBJECT_ARG)
                                .put(TUTOR_KIND_ARG)
                                .put(TUTOR_TERM_ARG)
                                .put(TUTOR_CONTENT_ARG),
                        ),
                ),
        )
        if (SAVE_MEETING_SUMMARY in names) functions.put(
            JSONObject()
                .put("name", SAVE_MEETING_SUMMARY)
                .put(
                    "description",
                    "Save a structured meeting / whiteboard / document summary: one-line summary, agenda, decisions " +
                        "and action items (owner and due date when the page shows them). Call it when the user says " +
                        "회의 요약 / 회의록 정리 / 칠판 정리해 줘, presses the 📝 회의 요약 button ([MEETING_SUMMARY_REQUEST]), " +
                        "or asks to keep what is written on the board. The app writes " +
                        "Documents/W630_Memos/MeetingNotes/<YYYY-MM-DD>.md with this moment's camera snapshot and " +
                        "shows a 📤 공유 button for 삼성 노트·카카오톡. Never call it when nothing readable is in view; " +
                        "ask the user to hold the page closer instead. Then say \"회의 노트에 정리했습니다.\"",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    MEETING_KIND_ARG,
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "What is being summarized: 회의 (a meeting), 칠판 (a whiteboard/board), 강의 (a lecture/slide), 문서 (a printed document or memo).")
                                        .put("enum", JSONArray().put("회의").put("칠판").put("강의").put("문서")),
                                )
                                .put(MEETING_TITLE_ARG, JSONObject().put("type", "STRING").put("description", "A short Korean title (e.g. 사남면 개발 회의, 3분기 예산 회의). Use \"회의 요약\" when the page shows no title."))
                                .put(MEETING_SUMMARY_ARG, JSONObject().put("type", "STRING").put("description", "One Korean sentence: what this meeting or page was about or decided."))
                                .put(
                                    MEETING_AGENDA_ARG,
                                    JSONObject()
                                        .put("type", "ARRAY")
                                        .put("description", "The topics that were discussed, each one short Korean line. Unresolved ones stay here marked 논의 중.")
                                        .put("items", JSONObject().put("type", "STRING")),
                                )
                                .put(
                                    MEETING_DECISIONS_ARG,
                                    JSONObject()
                                        .put("type", "ARRAY")
                                        .put("description", "Only what was actually decided (\"~로 한다\", \"~로 정했다\"), each one short Korean line.")
                                        .put("items", JSONObject().put("type", "STRING")),
                                )
                                .put(
                                    MEETING_ACTIONS_ARG,
                                    JSONObject()
                                        .put("type", "ARRAY")
                                        .put("description", "Action items as `할 일 — 담당 (기한)` when the page shows an owner or a date (e.g. \"예산안 정리 — 김 선생님 (12/18)\").")
                                        .put("items", JSONObject().put("type", "STRING")),
                                )
                                .put(
                                    MEETING_FOLLOW_UPS_ARG,
                                    JSONObject()
                                        .put("type", "ARRAY")
                                        .put("description", "Optional: what happens next, open questions or notes worth keeping.")
                                        .put("items", JSONObject().put("type", "STRING")),
                                )
                                .put(MEETING_PARTICIPANTS_ARG, JSONObject().put("type", "STRING").put("description", "Optional: the people named on the page or heard in the room.")),
                        )
                        .put(
                            "required",
                            JSONArray().put(MEETING_KIND_ARG).put(MEETING_TITLE_ARG).put(MEETING_SUMMARY_ARG),
                        ),
                ),
        )
        if (SAVE_SPEAKING_NOTE in names) functions.put(
            JSONObject()
                .put("name", SAVE_SPEAKING_NOTE)
                .put(
                    "description",
                    "Save one English speaking correction or mock-interview feedback line: what the user said, " +
                        "the more natural expression, why, and an example. Call it when the user says 저장해 줘 / " +
                        "방금 표현 노트에 남겨 줘 / 교정한 거 저장, presses the 📌 표현 저장 button ([SPEAKING_SAVE]), or " +
                        "finishes an interview answer worth reviewing. The app appends it to " +
                        "Documents/W630_Memos/SpeakingNotes/<YYYY-MM-DD>.md. Then say \"스피킹 노트에 저장했어요.\" one line.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    SPEAKING_KIND_ARG,
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "표현 (a phrase worth keeping), 교정 (a correction of what the user said) or 면접피드백 (mock-interview feedback).")
                                        .put("enum", JSONArray().put("표현").put("교정").put("면접피드백")),
                                )
                                .put(SPEAKING_PHRASE_ARG, JSONObject().put("type", "STRING").put("description", "What the user actually said, verbatim (English)."))
                                .put(SPEAKING_BETTER_ARG, JSONObject().put("type", "STRING").put("description", "The more natural native expression (or the model answer skeleton for a 면접피드백)."))
                                .put(SPEAKING_TIP_ARG, JSONObject().put("type", "STRING").put("description", "One short Korean line: why the new expression is better (grammar, preposition, tense or nuance)."))
                                .put(SPEAKING_EXAMPLE_ARG, JSONObject().put("type", "STRING").put("description", "One short English example sentence using the better expression (optional)."))
                        )
                        .put("required", JSONArray().put(SPEAKING_KIND_ARG).put(SPEAKING_PHRASE_ARG).put(SPEAKING_BETTER_ARG)),
                ),
        )
        if (SAVE_EXAM_SCAN in names) functions.put(
            JSONObject()
                .put("name", SAVE_EXAM_SCAN)
                .put(
                    "description",
                    "Save the wrong or checked problems of a whole exam page / workbook page the camera is looking at: " +
                        "only the problems the student got wrong or marked, each with the number, a one-line summary, the " +
                        "student's answer, the correct answer, the mistake tag and a two- or three-line re-solve. Call it " +
                        "when the user says 오답 스캔 / 시험지 스캔 / 틀린 문제만 추려 줘 / 모의고사 만들 오답 저장, or " +
                        "presses the 📄 오답 스캔 button ([EXAM_SCAN]). The app writes " +
                        "Documents/W630_Memos/ExamNotes/<YYYY-MM-DD>.md and adds each problem to the 🎓 과외 노트, " +
                        "which the 🧪 5문항 모의고사 PDF and the 📻 5분 복습 라디오 read. If no wrong/checked problem is " +
                        "readable, do not save: ask the user to show the page closer.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(EXAM_SUBJECT_ARG, JSONObject().put("type", "STRING").put("description", "영어, 수학 or the subject printed on the page (e.g. 영어, 수학, 국어, 과학)."))
                                .put(EXAM_TITLE_ARG, JSONObject().put("type", "STRING").put("description", "The test/workbook title and range when printed (e.g. 2학기 중간고사, 쎈 3-2 유리수). Use \"오답 스캔\" when there is none."))
                                .put(
                                    EXAM_PROBLEMS_ARG,
                                    JSONObject()
                                        .put("type", "ARRAY")
                                        .put("description", "Only the problems the student got wrong or marked, in page order.")
                                        .put(
                                            "items",
                                            JSONObject()
                                                .put("type", "OBJECT")
                                                .put(
                                                    "properties",
                                                    JSONObject()
                                                        .put(EXAM_NUMBER_ARG, JSONObject().put("type", "STRING").put("description", "The number printed on the page (e.g. 3, 12, 서술형 2)."))
                                                        .put(EXAM_SUMMARY_ARG, JSONObject().put("type", "STRING").put("description", "One short Korean line: what the problem asks."))
                                                        .put(EXAM_MY_ANSWER_ARG, JSONObject().put("type", "STRING").put("description", "What the student wrote, when the page shows it (손글씨 답)."))
                                                        .put(EXAM_ANSWER_ARG, JSONObject().put("type", "STRING").put("description", "The correct answer (정답지/해설이 보이면 그대로, 아니면 직접 풀이한 답)."))
                                                        .put(EXAM_REASON_ARG, JSONObject().put("type", "STRING").put("description", "오답 원인: 개념부족·조건누락·식세우기·계산실수·시간부족·어휘·구문 중 하나 (모르면 비움)."))
                                                        .put(EXAM_SOLUTION_ARG, JSONObject().put("type", "STRING").put("description", "Two or three lines of how to solve it correctly."))
                                                        .put(EXAM_UNIT_ARG, JSONObject().put("type", "STRING").put("description", "단원·유형 (optional, e.g. 이차방정식, 관계대명사).")),
                                                )
                                                .put("required", JSONArray().put(EXAM_NUMBER_ARG).put(EXAM_SUMMARY_ARG)),
                                        ),
                                ),
                        )
                        .put("required", JSONArray().put(EXAM_SUBJECT_ARG).put(EXAM_TITLE_ARG).put(EXAM_PROBLEMS_ARG)),
                ),
        )
        if (SHOW_ORDER_CARD in names) functions.put(
            JSONObject()
                .put("name", SHOW_ORDER_CARD)
                .put(
                    "description",
                    "Show the local-language order sentence in huge letters on the phone so the user can hand it to the " +
                        "waiter, and say the same sentence aloud. Call it when the user picks food from the menu board and " +
                        "asks you to order for them (이거 2개랑 물 하나 주문해 줘, 땅콩 빼 달라고 해 줘, 이거로 할게요) or presses " +
                        "the 🍽️ 주문 카드 button ([MENU_ORDER_CARD]). Fill language, order_text (the sentence to show), " +
                        "reading (한글 발음), korean (한국어 뜻), items (메뉴·수량) and allergy_note (빼 달라는 재료·주의 사항).",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(ORDER_LANGUAGE_ARG, JSONObject().put("type", "STRING").put("description", "The menu-board language in Korean: 태국어, 영어, 일본어, 중국어, 베트남어, 스페인어, 프랑스어, 이탈리아어 등."))
                                .put(ORDER_TEXT_ARG, JSONObject().put("type", "STRING").put("description", "The order sentence exactly as the staff should read it, in that language, polite and short."))
                                .put(ORDER_READING_ARG, JSONObject().put("type", "STRING").put("description", "The same sentence written in 한글 발음, so the user can read it out."))
                                .put(ORDER_KOREAN_ARG, JSONObject().put("type", "STRING").put("description", "What the sentence means in Korean."))
                                .put(ORDER_ITEMS_ARG, JSONObject().put("type", "STRING").put("description", "The items and quantities, e.g. 팟타이 2 · 물 1."))
                                .put(ORDER_ALLERGY_ARG, JSONObject().put("type", "STRING").put("description", "Allergy handling: 땅콩 제외 요청, 갑각류 제외 요청, or a warning when the board does not say. Empty when not needed.")),
                        )
                        .put("required", JSONArray().put(ORDER_LANGUAGE_ARG).put(ORDER_TEXT_ARG)),
                ),
        )
        if (COPY_TO_CLIPBOARD in names) functions.put(
            JSONObject()
                .put("name", COPY_TO_CLIPBOARD)
                .put(
                    "description",
                    "Put the cleaned text or Markdown table read from the camera onto the phone's clipboard, so the user " +
                        "can paste it into any app. Call it when the user says 복사해 줘 / 이 표 복사 / 클립보드로 / 시간표 정리해 줘, " +
                        "or presses the 📋 복사 button ([TEXT_COPY_REQUEST]). text must be the final result (the whole Markdown " +
                        "table included), format is 표 or 텍스트, title is what it is (시간표, 책 표, 메모), and save is true " +
                        "only when the user also asked to keep it in the notes.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(COPY_TEXT_ARG, JSONObject().put("type", "STRING").put("description", "The exact text to place on the clipboard: plain lines, or a full Markdown table with a header row and |---| separator."))
                                .put(
                                    COPY_FORMAT_ARG,
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "표 (a Markdown table) or 텍스트 (plain lines).")
                                        .put("enum", JSONArray().put("표").put("텍스트")),
                                )
                                .put(COPY_TITLE_ARG, JSONObject().put("type", "STRING").put("description", "A short Korean label of what was copied, e.g. 시간표, 책 표, 손글씨 메모."))
                                .put(COPY_SAVE_ARG, JSONObject().put("type", "BOOLEAN").put("description", "true only when the user also asked to keep it (메모에도 저장, 문서로도 남겨 줘).")),
                        )
                        .put("required", JSONArray().put(COPY_TEXT_ARG)),
                ),
        )
        if (SEARCH_MY_NOTES in names) functions.put(
            JSONObject()
                .put("name", SEARCH_MY_NOTES)
                .put(
                    "description",
                    "Search the notes this app stored on the phone: memos, meeting summaries, study solutions, " +
                        "tutor corrections, interpreter summaries, lost-item records. Call it whenever the user asks " +
                        "about their own records (내가 아까 찍은 메모 뭐였지, 지난 회의 결정사항 알려 줘, 저번에 정리한 오답, " +
                        "내가 어디 뒀다고 했지). Answer from the returned text only — with the date — and say " +
                        "\"기록에서 찾지 못했어요\" when nothing matches. Never invent a note.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject().put(
                                MEMORY_QUERY_ARG,
                                JSONObject().put("type", "STRING").put(
                                    "description",
                                    "What to look for, in Korean, using the words the user used (e.g. 회의 결정사항, 이차방정식 오답, 열쇠, 어제 메모).",
                                ),
                            ),
                        )
                        .put("required", JSONArray().put(MEMORY_QUERY_ARG)),
                ),
        )
        if (TRIGGER_SHORTS in names) functions.put(
            JSONObject()
                .put("name", TRIGGER_SHORTS)
                .put(
                    "description",
                    "Make a real vertical MP4 Short (9:16, Korean subtitles burned in) from the last 30~60 seconds of what the " +
                        "camera saw, and save it to the phone's gallery/shorts folder. Call it when the user " +
                        "says 쇼츠 만들어 줘 / 방금 장면 영상으로 남겨 / 클립 저장, or clearly asks to keep an impressive moment as a clip.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(SHORTS_TITLE, JSONObject().put("type", "STRING").put("description", "A short Korean title for the clip."))
                                .put(SHORTS_SUMMARY, JSONObject().put("type", "STRING").put("description", "What the highlight shows and why it is worth a clip."))
                                .put(SHORTS_DURATION_SEC, JSONObject().put("type", "INTEGER").put("description", "Clip length in seconds, 5 to 30."))
                                .put(
                                    SHORTS_MOOD,
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put(
                                            "description",
                                            "The narration tone: calm (📖 초서 — 차분한 1인칭 에세이, 30초 내외), cinematic " +
                                                "(🌿 동행자 — 현장감 있는 다큐멘터리·브이로그), upbeat (경쾌한 브이로그), warm (따뜻한 일상 기록).",
                                        )
                                        .put("enum", JSONArray().put("calm").put("cinematic").put("upbeat").put("warm")),
                                ),
                        )
                        .put("required", JSONArray().put(SHORTS_TITLE)),
                ),
        )
        if (START_INTERPRETER in names) functions.put(
            JSONObject()
                .put("name", START_INTERPRETER)
                .put(
                    "description",
                    "Enter the full-screen face-to-face interpreter (🌐 마주보기 실시간 통역): the phone splits into the " +
                        "partner's half and the user's half and you become a strict bidirectional interpreter between Korean and " +
                        "the target language — translate only, faithfully and completely, with no commentary and no brevity rule. " +
                        "Call it when the user says 통역 시작, 통역해 줘, 영어/일본어/중국어/스페인어/베트남어/태국어 통역 시작, " +
                        "or asks you to interpret for someone in front of them.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject().put(
                                INTERPRETER_LANGUAGE_ARG,
                                JSONObject()
                                    .put("type", "STRING")
                                    .put(
                                        "description",
                                        "The language the other person speaks: ENGLISH (영어), JAPANESE (일본어), CHINESE (중국어), " +
                                            "SPANISH (스페인어), VIETNAMESE (베트남어), THAI (태국어). Use the stored choice when the user names no language.",
                                    )
                                    .put(
                                        "enum",
                                        JSONArray()
                                            .put("ENGLISH").put("JAPANESE").put("CHINESE")
                                            .put("SPANISH").put("VIETNAMESE").put("THAI"),
                                    ),
                            ),
                        )
                        .put("required", JSONArray().put(INTERPRETER_LANGUAGE_ARG)),
                ),
        )
        if (STOP_INTERPRETER in names) functions.put(
            JSONObject()
                .put("name", STOP_INTERPRETER)
                .put(
                    "description",
                    "Leave the face-to-face interpreter mode and go back to the normal assistant. Call it only when the user " +
                        "says 통역 그만, 통역 끝, 통역 종료, or clearly asks to stop interpreting.",
                ),
        )
        if (START_LISTEN in names) functions.put(
            JSONObject()
                .put("name", START_LISTEN)
                .put(
                    "description",
                    "Enter 🎧 동시통역 듣기 — one-way simultaneous interpreting for an English (or other foreign-language) " +
                        "seminar, meeting, lecture or film the user is listening to: the phone microphone hears the speaker, " +
                        "and the Korean translation is played only through the user's earphone (never the phone speaker) " +
                        "while the original and the translation scroll as subtitles. Translate only: no commentary, no " +
                        "summary, no answering, and silence when nothing foreign is heard. Call it when the user says " +
                        "동시통역, 동시통역으로 들어줘, 영어 세미나/회의/강의/영화 통역, 이어폰으로 통역해 줘, " +
                        "or asks to hear a talk or a film interpreted in Korean.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject().put(
                                LISTEN_LANGUAGE_ARG,
                                JSONObject()
                                    .put("type", "STRING")
                                    .put(
                                        "description",
                                        "The language being listened to: ENGLISH (영어), JAPANESE (일본어), CHINESE (중국어), " +
                                            "SPANISH (스페인어), VIETNAMESE (베트남어), THAI (태국어). Use the stored choice when the user names no language.",
                                    )
                                    .put(
                                        "enum",
                                        JSONArray()
                                            .put("ENGLISH").put("JAPANESE").put("CHINESE")
                                            .put("SPANISH").put("VIETNAMESE").put("THAI"),
                                    ),
                            ),
                        )
                        .put("required", JSONArray().put(LISTEN_LANGUAGE_ARG)),
                ),
        )
        if (STOP_LISTEN in names) functions.put(
            JSONObject()
                .put("name", STOP_LISTEN)
                .put(
                    "description",
                    "Leave 🎧 동시통역 듣기 and go back to the normal assistant. Call it only when the user says " +
                        "동시통역 그만, 동시통역 끝, 듣기 종료, or clearly asks to stop the simultaneous interpreting.",
                ),
        )
        if (SET_ASSISTANT_MODE in names) functions.put(
            JSONObject()
                .put("name", SET_ASSISTANT_MODE)
                .put(
                    "description",
                    "Switch the secretary's operating mode when the user asks for 점검 모드, 침묵 모드 / 조용히 해, " +
                        "초서 모드 / 초서 & 사색, 말없는 동행자 / 산책 해설사 모드, 팩트체크 / 귓속말 모드, " +
                        "문제 풀이 / 수학·영어 풀이 모드, 도슨트 / 그림 도슨트 모드, 과외 / 고등학생 과외 모드, " +
                        "회의 요약 / 회의록 / 칠판 정리 모드, 스피킹 / 영어 회화 / 면접 연습 모드, " +
                        "복습 라디오 / 5분 복습, 메뉴판 / 주문 도우미 모드, 텍스트 복사 / 표 복사, " +
                        "가전 진단 / 에러코드 / 계기판 경고등 모드, or back to 기본 모드. " +
                        "Then say the one-sentence confirmation the prompt asks for.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject().put(
                                ASSISTANT_MODE_ARG,
                                JSONObject()
                                    .put("type", "STRING")
                                    .put(
                                        "description",
                                        "DEFAULT (기본), INSPECTION (점검), PASSIVE (침묵 대기), CHOSEO (📖 초서 & 사색 짝꿍), " +
                                            "SILENT_COMPANION (🌿 말없는 동행자), WHISPER_FACT_CHECK (🎧 팩트체크·용어 귓속말), " +
                                            "STUDY_TUTOR (📚 수학·영어 풀이), ART_DOCENT (🎨 그림 도슨트), " +
                                            "TUTOR_COACH (🎓 고등학생 1:1 과외), MEETING_SUMMARY (📝 회의·칠판 요약), " +
                                            "SPEAKING_COACH (🎙️ 영어·면접 스피킹 코치), REVIEW_RADIO (📻 5분 복습 라디오), " +
                                            "MENU_ORDER (🍽️ 해외 메뉴판·주문), TEXT_COPY (📋 텍스트·표 복사), " +
                                            "APPLIANCE_FIX (🔧 가전·차량 진단).",
                                    )
                                    .put(
                                        "enum",
                                        JSONArray().put("DEFAULT").put("INSPECTION").put("PASSIVE")
                                            .put("CHOSEO").put("SILENT_COMPANION").put("WHISPER_FACT_CHECK")
                                            .put("STUDY_TUTOR").put("ART_DOCENT").put("TUTOR_COACH")
                                            .put("MEETING_SUMMARY").put("SPEAKING_COACH").put("REVIEW_RADIO")
                                            .put("MENU_ORDER").put("TEXT_COPY").put("APPLIANCE_FIX"),
                                    ),
                            ),
                        )
                        .put("required", JSONArray().put(ASSISTANT_MODE_ARG)),
                ),
        )
        if (NAVIGATE_TO_PLACE in names) functions.put(
            JSONObject()
                .put("name", NAVIGATE_TO_PLACE)
                .put(
                    "description",
                    "Open route guidance to a destination: picks the map app this phone has (네이버 지도, 카카오맵, 티맵, " +
                        "구글 지도) and starts live GPS + compass guidance you then speak. Call it whenever the user asks how " +
                        "to get somewhere, says ~까지 길 안내해 줘 / ~에 어떻게 가 / 집에 가는 길 알려 줘, or names a place " +
                        "they want to walk, ride or drive to. Right after it succeeds, give your first one-sentence direction " +
                        "using the GPS position and the camera picture.",
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "OBJECT")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    NAV_DESTINATION_ARG,
                                    JSONObject().put("type", "STRING")
                                        .put("description", "The place to go, in Korean, as the user named it (e.g. 사남면 우체국, 홈플러스 사천점, 집)."),
                                )
                                .put(
                                    NAV_MODE_ARG,
                                    JSONObject()
                                        .put("type", "STRING")
                                        .put("description", "WALK (도보), TRANSIT (대중교통) or DRIVE (자동차). 걷기 좋은 짧은 거리면 WALK, 말이 없으면 TRANSIT.")
                                        .put("enum", JSONArray().put("WALK").put("TRANSIT").put("DRIVE")),
                                ),
                        )
                        .put("required", JSONArray().put(NAV_DESTINATION_ARG)),
                ),
        )
        if (GET_CURRENT_LOCATION in names) functions.put(
            JSONObject()
                .put("name", GET_CURRENT_LOCATION)
                .put(
                    "description",
                    "Read the user's live GPS position, accuracy, Korean address, the compass direction the camera faces and " +
                        "the walking speed. Call it when you need to know where the user is (길을 잃었을 때, 근처 가게·버스 정류장을 " +
                        "찾을 때, 지금 위치에서 어디로 가야 하는지 물을 때). During 🧭 길안내 the same position also arrives as " +
                        "periodic [GPS 위치 업데이트] turns.",
                ),
        )
        if (STOP_NAVIGATION in names) functions.put(
            JSONObject()
                .put("name", STOP_NAVIGATION)
                .put(
                    "description",
                    "End 🧭 길안내 and stop the GPS turns. Call it only when the user says 길안내 그만, 다 왔어, 안내 끝, " +
                        "or clearly asks to stop being guided.",
                ),
        )
        return if (functions.length() == 0) null else JSONArray().put(JSONObject().put("functionDeclarations", functions))
    }
}
