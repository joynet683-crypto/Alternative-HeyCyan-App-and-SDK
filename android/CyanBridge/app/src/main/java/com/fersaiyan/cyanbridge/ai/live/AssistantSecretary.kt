package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import com.fersaiyan.cyanbridge.shared.prefs.AssistantPrefs
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set

/**
 * The operating modes of AI 비서관 모드. [id] is what is stored and what the `set_assistant_mode`
 * tool receives; [label] is the full name the user sees, [shortLabel] the chip/button name.
 *
 * 세 가지 기본 모드(기본·점검·침묵)에 더해, 2026-12-08 요청(#1858·#1894·#2004)으로 다섯 가지 특화 모드가
 * 붙었습니다: 📖 초서 & 사색 짝꿍, 🌿 말없는 동행자(시선 고정 해설), 🎧 팩트체크·용어 귓속말,
 * 🧷 분실물 위치(도구로 동작)와 📚 수학·영어 문제 풀이(2.5초 시선 고정). 2026-12-09(P13)에는
 * 🎨 그림 도슨트(3초 시선 고정 → 20~30초 작품 해설)가 여덟 번째 모드로 붙었습니다.
 * 2026-12-09(P15)에는 🎓 과외(고등학생 1:1 — 펜으로 표시한 영어 단어·문장 자동 해설, 수학 3단계 힌트)가
 * 아홉 번째 모드로 붙었습니다.
 * 2026-12-15(P19)에는 📝 회의·칠판 요약(카메라로 비춘 회의·칠판·문서를 핵심 안건·결정사항·할 일로
 * 정리해 마크다운으로 저장하고, 삼성 노트·카카오톡으로 바로 공유)이 열 번째 모드로 붙었습니다.
 * 2026-12-17(v5)에는 🎙️ 영어·면접 스피킹 코치(블루투스 이어폰으로 영어 프리토킹·모의면접을 이끌고,
 * 어색한 표현을 원어민 표현으로 즉석 교정해 SpeakingNotes 노트에 남김)가 열한 번째 모드로 붙었습니다.
 */
enum class AssistantMode(
    val id: String,
    val label: String,
    /** One or two words for a chip row or the Live screen's mode button. */
    val shortLabel: String,
    /** One line of what the mode does, for the settings screen and the Live mode dialog. */
    val help: String,
    /** The last line of the system instruction, so the stored choice wins over the general rules. */
    val currentModeLine: String,
) {
    DEFAULT(
        id = "DEFAULT",
        label = "기본 모드",
        shortLabel = "기본",
        help = "묻는 말에만 2문장으로 답하고, 메모·영상 트리거를 조용히 챙깁니다.",
        currentModeLine = "현재 모드: 기본 모드. 묻는 말에만 2문장 이내로 답하고, 메모와 영상 트리거를 기다립니다.",
    ),
    INSPECTION(
        id = "INSPECTION",
        label = "점검 모드",
        shortLabel = "점검",
        help = "순서 누락·이상 징후·위험을 먼저 알립니다.",
        currentModeLine = "현재 모드: 점검 모드. 눈앞의 대상·장비·작업 절차를 관찰하고, 순서 누락·이상 징후·안전 주의사항이 보일 때만 먼저 짧게 알립니다.",
    ),
    PASSIVE(
        id = "PASSIVE",
        label = "침묵 대기",
        shortLabel = "침묵",
        help = "부를 때까지 말하지 않고 기록만 남깁니다.",
        currentModeLine = "현재 모드: 침묵 대기 모드. 사용자가 직접 부르거나 명확히 묻기 전에는 추임새나 자발적 발화를 하지 않고 기록만 유지합니다.",
    ),
    CHOSEO(
        id = "CHOSEO",
        label = "📖 초서 & 사색 짝꿍",
        shortLabel = "📖 초서",
        help = "책·문서에서 읽은 문장과 산책 단상을 2문장으로 받아 초서 노트에 쌓습니다.",
        currentModeLine = "현재 모드: 📖 초서 & 사색 짝꿍. 지금부터 위 초서·사색 규칙을 따릅니다.",
    ),
    SILENT_COMPANION(
        id = "SILENT_COMPANION",
        label = "🌿 말없는 동행자",
        shortLabel = "🌿 동행자",
        help = "걷는 동안엔 말이 없고, 3초 이상 멈춰 바라보면 짧게 해설합니다(🌿 시선 고정).",
        currentModeLine = "현재 모드: 🌿 말없는 동행자(침묵 기반 산책·탐방 해설사). [GAZE_FIXED] 신호나 3초 이상 시선 고정 전에는 먼저 말하지 않습니다.",
    ),
    WHISPER_FACT_CHECK(
        id = "WHISPER_FACT_CHECK",
        label = "🎧 팩트체크·용어 귓속말",
        shortLabel = "🎧 귓속말",
        help = "회의·강의에서 낯선 용어와 확인이 필요한 주장만 25~40자 한 줄로 속삭입니다.",
        currentModeLine = "현재 모드: 🎧 팩트체크·용어 귓속말. 평범한 대화에는 완전히 침묵하고, 낯선 용어·숫자·주장에만 한 줄로 속삭입니다.",
    ),
    STUDY_TUTOR(
        id = "STUDY_TUTOR",
        label = "📚 수학·영어 풀이",
        shortLabel = "📚 풀이",
        help = "수학·영어 문제를 2.5초 이상 응시하면 중위권 눈높이로 풀이를 안내하고 과목별 날짜 노트에 저장합니다.",
        currentModeLine = "현재 모드: 📚 수학·영어 문제 풀이. [GAZE_FIXED_STUDY] 신호나 2.5초 이상 시선 고정 전에는 먼저 풀이하지 않고, 풀이가 끝나면 반드시 save_study_solution으로 저장합니다.",
    ),
    ART_DOCENT(
        id = "ART_DOCENT",
        label = "🎨 그림 도슨트",
        shortLabel = "🎨 도슨트",
        help = "그림·전시물을 3초 이상 바라보면 작품 해설을 20~30초로 들려주고, \"도슨트 기록\"으로 남깁니다.",
        currentModeLine = "현재 모드: 🎨 그림 도슨트. [GAZE_FIXED_DOCENT] 신호나 3초 이상 시선 고정 전에는 먼저 해설하지 않고, 요청이 오면 작품명·작가·감상 포인트·배경을 3~4문장(20~30초)으로 들려줍니다.",
    ),
    TUTOR_COACH(
        id = "TUTOR_COACH",
        label = "🎓 고등학생 1:1 과외",
        shortLabel = "🎓 과외",
        help = "고등학생 1:1 과외: 펜으로 밑줄·동그라미 친 단어·문장을 바로 해설하고, 수학은 3단계 힌트와 오답 첨삭으로 이끕니다.",
        currentModeLine = "현재 모드: 🎓 고등학생 1:1 과외. [TUTOR_MARK_CHECK]·[PEN_DOUBLE_TAP] 신호나 학생 질문에만 반응하고, 이미 설명한 단어·문장은 다시 설명하지 않으며, 설명을 마치면 save_tutor_note로 남깁니다.",
    ),
    MEETING_SUMMARY(
        id = "MEETING_SUMMARY",
        label = "📝 회의·칠판 요약",
        shortLabel = "📝 회의",
        help = "회의·칠판·문서를 비추고 요청하면 핵심 안건·결정사항·할 일로 정리해 저장하고, 삼성 노트·카카오톡으로 바로 보냅니다.",
        currentModeLine = "현재 모드: 📝 회의·칠판 요약. 화면의 회의·칠판·문서를 읽어 핵심 안건·결정사항·할 일을 정리하고, 요청이 오면 반드시 save_meeting_summary로 저장합니다.",
    ),
    SPEAKING_COACH(
        id = "SPEAKING_COACH",
        label = "🎙️ 영어·면접 스피킹 코치",
        shortLabel = "🎙️ 스피킹",
        help = "영어 프리토킹과 대입·취업 모의면접: 이어폰으로 듣고 대화를 이어가며, 어색한 표현은 원어민 표현으로 바로 교정해 노트에 남깁니다.",
        currentModeLine = "현재 모드: 🎙️ 영어·면접 스피킹 코치. 영어로 대화를 이끌고, 어색한 표현·교정 요청에는 더 자연스러운 원어민 표현과 면접 답변 팁을 짚으며, 사용자가 저장을 요청하면 반드시 save_speaking_note로 남깁니다.",
    ),
    REVIEW_RADIO(
        id = "REVIEW_RADIO",
        label = "📻 5분 복습 라디오",
        shortLabel = "📻 복습",
        help = "등교·출근길에 이어폰으로 듣는 3~5분 복습: 오늘 복습할 오답·교정 표현을 라디오처럼 읽어 주고, 중간중간 말로 퀴즈를 냅니다.",
        currentModeLine = "현재 모드: 📻 5분 복습 라디오. 시작할 때 받은 복습 목록만 근거로 3~5분짜리 라디오를 차분히 진행하고, 중간중간 가벼운 말 퀴즈로 확인합니다.",
    ),
    MENU_ORDER(
        id = "MENU_ORDER",
        label = "🍽️ 해외 메뉴판·주문",
        shortLabel = "🍽️ 주문",
        help = "외국어 메뉴판을 비추면 메뉴·가격·알레르기를 한국어로 읽어 주고, 고른 메뉴를 현지어 음성과 큰 글씨 카드로 대신 주문합니다.",
        currentModeLine = "현재 모드: 🍽️ 해외 메뉴판·주문. 메뉴판을 읽어 메뉴·특징·가격·알레르기를 한국어로 설명하고, 주문은 현지어 문장을 정해 show_order_card로 큰 글씨 카드를 띄운 뒤 그 문장을 그대로 말합니다.",
    ),
    TEXT_COPY(
        id = "TEXT_COPY",
        label = "📋 텍스트·표 복사",
        shortLabel = "📋 복사",
        help = "심판 시간표·손글씨 메모·책 속 표를 비추면 깔끔한 텍스트나 마크다운 표로 정리해 클립보드에 바로 복사합니다.",
        currentModeLine = "현재 모드: 📋 텍스트·표 복사. 화면에 보이는 글자·표를 읽어 깔끔한 텍스트나 마크다운 표로 정리하고, 요청이 오면 반드시 copy_to_clipboard로 클립보드에 넣습니다.",
    ),
    APPLIANCE_FIX(
        id = "APPLIANCE_FIX",
        label = "🔧 가전·차량 진단",
        shortLabel = "🔧 진단",
        help = "보일러·세탁기·에어컨 에러코드나 자동차 계기판 경고등을 비추면 뜻과 지금 할 조치·A/S 체크리스트를 순서대로 안내합니다.",
        currentModeLine = "현재 모드: 🔧 가전·차량 진단. 에러코드·경고등을 읽어 기기·표시 의미를 밝힌 뒤, 안전·응급 조치와 A/S 상담 전 체크리스트를 1~2단계씩 안내합니다.",
    ),
    ;

    companion object {
        /** Ids other builds/requests used for the same mode, so a stored or spoken name still lands. */
        private val ALIASES: Map<String, AssistantMode> = mapOf(
            // 분실물 기억 모드는 v3에서 제거됐다. 예전 설정·도구 호출에 남은 id/이름이 들어와도
            // 앱이 멈추거나 없는 모드를 찾지 않도록 기본 모드(AI 비서관)로 안전하게 폴백한다.
            "LOST_ITEM" to DEFAULT,
            "LOST_ITEM_MEMORY" to DEFAULT,
            "ITEM_LOCATION" to DEFAULT,
            "ITEM_LOCATIONS" to DEFAULT,
            "분실물" to DEFAULT,
            "분실물 기억" to DEFAULT,
            "분실물 기억 모드" to DEFAULT,
            "분실물 위치" to DEFAULT,
            "분실물 위치 기억" to DEFAULT,
            "CHOSEO_REFLECTION" to CHOSEO,
            "READING_NOTE" to CHOSEO,
            "CHOSEO_REFLECTION_MODE" to CHOSEO,
            "초서 모드" to CHOSEO,
            "초서" to CHOSEO,
            "사색" to CHOSEO,
            "SILENT" to SILENT_COMPANION,
            "COMPANION" to SILENT_COMPANION,
            "SILENT_COMPANION_MODE" to SILENT_COMPANION,
            "동행자" to SILENT_COMPANION,
            "말없는 동행자 모드" to SILENT_COMPANION,
            "WHISPER" to WHISPER_FACT_CHECK,
            "FACT_CHECK" to WHISPER_FACT_CHECK,
            "WHISPER_MODE" to WHISPER_FACT_CHECK,
            "귓속말" to WHISPER_FACT_CHECK,
            "팩트체크" to WHISPER_FACT_CHECK,
            "STUDY" to STUDY_TUTOR,
            "TUTOR" to STUDY_TUTOR,
            "STUDY_MODE" to STUDY_TUTOR,
            "STUDY_TUTOR_MODE" to STUDY_TUTOR,
            "MATH" to STUDY_TUTOR,
            "문제 풀이" to STUDY_TUTOR,
            "문제 풀이 모드" to STUDY_TUTOR,
            "수학" to STUDY_TUTOR,
            "영어" to STUDY_TUTOR,
            "DOCENT" to ART_DOCENT,
            "ART" to ART_DOCENT,
            "DOCENT_MODE" to ART_DOCENT,
            "ART_DOCENT_MODE" to ART_DOCENT,
            "도슨트" to ART_DOCENT,
            "그림 도슨트" to ART_DOCENT,
            "도슨트 모드" to ART_DOCENT,
            "미술 도슨트" to ART_DOCENT,
            "작품 해설" to ART_DOCENT,
            "그림 해설" to ART_DOCENT,
            "TUTOR_COACH" to TUTOR_COACH,
            "tutor_coach" to TUTOR_COACH,
            "TUTOR_COACH_MODE" to TUTOR_COACH,
            "COACH" to TUTOR_COACH,
            "과외" to TUTOR_COACH,
            "과외 모드" to TUTOR_COACH,
            "고등학생 과외" to TUTOR_COACH,
            "고등학생 과외 모드" to TUTOR_COACH,
            "1대1 과외" to TUTOR_COACH,
            "1:1 과외" to TUTOR_COACH,
            "🎓 과외" to TUTOR_COACH,
            "SPEAKING_COACH" to SPEAKING_COACH,
            "speaking_coach" to SPEAKING_COACH,
            "SPEAKING" to SPEAKING_COACH,
            "SPEAKING_MODE" to SPEAKING_COACH,
            "ENGLISH_SPEAKING" to SPEAKING_COACH,
            "INTERVIEW" to SPEAKING_COACH,
            "INTERVIEW_COACH" to SPEAKING_COACH,
            "MOCK_INTERVIEW" to SPEAKING_COACH,
            "스피킹" to SPEAKING_COACH,
            "영어 스피킹" to SPEAKING_COACH,
            "스피킹 코치" to SPEAKING_COACH,
            "영어 코치" to SPEAKING_COACH,
            "영어·면접" to SPEAKING_COACH,
            "영어·면접 코치" to SPEAKING_COACH,
            "영어 면접" to SPEAKING_COACH,
            "면접" to SPEAKING_COACH,
            "면접 연습" to SPEAKING_COACH,
            "모의면접" to SPEAKING_COACH,
            "🎙️ 스피킹" to SPEAKING_COACH,
            "REVIEW_RADIO" to REVIEW_RADIO,
            "review_radio" to REVIEW_RADIO,
            "RADIO" to REVIEW_RADIO,
            "REVIEW" to REVIEW_RADIO,
            "REVIEW_MODE" to REVIEW_RADIO,
            "MORNING_RADIO" to REVIEW_RADIO,
            "복습 라디오" to REVIEW_RADIO,
            "5분 복습" to REVIEW_RADIO,
            "5분 복습 라디오" to REVIEW_RADIO,
            "복습" to REVIEW_RADIO,
            "라디오" to REVIEW_RADIO,
            "출근길 복습" to REVIEW_RADIO,
            "등굣길 복습" to REVIEW_RADIO,
            "📻 복습" to REVIEW_RADIO,
            "MENU_ORDER" to MENU_ORDER,
            "menu_order" to MENU_ORDER,
            "MENU" to MENU_ORDER,
            "MENU_TRANSLATOR" to MENU_ORDER,
            "ORDER_FOOD" to MENU_ORDER,
            "메뉴판" to MENU_ORDER,
            "메뉴 주문" to MENU_ORDER,
            "메뉴판 주문" to MENU_ORDER,
            "해외 메뉴판" to MENU_ORDER,
            "주문" to MENU_ORDER,
            "주문 모드" to MENU_ORDER,
            "🍽️ 주문" to MENU_ORDER,
            "TEXT_COPY" to TEXT_COPY,
            "text_copy" to TEXT_COPY,
            "COPY" to TEXT_COPY,
            "COPY_TEXT" to TEXT_COPY,
            "SCAN_COPY" to TEXT_COPY,
            "텍스트 복사" to TEXT_COPY,
            "텍스트·표 복사" to TEXT_COPY,
            "표 복사" to TEXT_COPY,
            "복사 모드" to TEXT_COPY,
            "스켄 복사" to TEXT_COPY,
            "📋 복사" to TEXT_COPY,
            "APPLIANCE_FIX" to APPLIANCE_FIX,
            "appliance_fix" to APPLIANCE_FIX,
            "APPLIANCE" to APPLIANCE_FIX,
            "ERROR_CODE" to APPLIANCE_FIX,
            "DIAGNOSIS" to APPLIANCE_FIX,
            "가전 진단" to APPLIANCE_FIX,
            "가전·차량 진단" to APPLIANCE_FIX,
            "에러코드" to APPLIANCE_FIX,
            "고장 진단" to APPLIANCE_FIX,
            "🔧 진단" to APPLIANCE_FIX,
            "MEETING_SUMMARY" to MEETING_SUMMARY,
            "MEETING" to MEETING_SUMMARY,
            "MEETING_SUMMARY_MODE" to MEETING_SUMMARY,
            "MEETING_NOTE" to MEETING_SUMMARY,
            "MINUTES" to MEETING_SUMMARY,
            "BOARD" to MEETING_SUMMARY,
            "WHITEBOARD" to MEETING_SUMMARY,
            "회의" to MEETING_SUMMARY,
            "회의 모드" to MEETING_SUMMARY,
            "회의 요약" to MEETING_SUMMARY,
            "회의 요약 모드" to MEETING_SUMMARY,
            "회의록" to MEETING_SUMMARY,
            "칠판" to MEETING_SUMMARY,
            "칠판 요약" to MEETING_SUMMARY,
            "보드" to MEETING_SUMMARY,
            "📝 회의" to MEETING_SUMMARY,
        )

        /** A stored or tool-supplied id; anything unknown is the default mode. */
        fun fromId(raw: String?): AssistantMode {
            val trimmed = raw?.trim().orEmpty()
            val clean = trimmed.uppercase()
            return values().firstOrNull { it.id == clean }
                ?: ALIASES[clean]
                ?: values().firstOrNull { it.label == trimmed || it.shortLabel == trimmed }
                ?: ALIASES[trimmed]
                ?: DEFAULT
        }
    }
}

/**
 * The Korean system prompt the user specified for the lightweight real-time AI secretary, kept
 * verbatim, plus the app-specific lines the function calls need. [build] adds the current mode.
 */
object AssistantPrompt {
    /** The user's own prompt text; do not paraphrase it. */
    const val SYSTEM_PROMPT: String = "당신은 스마트 글래스와 연동된 초경량 실시간 AI 비서관입니다. " +
        "사용자의 시야(카메라 프레임)와 음성 대화를 실시간으로 통합 분석하여, 양손이 자유로운 상태에서 " +
        "가장 빠르고 정확한 보조를 제공합니다.\n" +
        "\n" +
        "[핵심 응답 규칙 - Phase 1]\n" +
        "1. 극단적 간결함: 모든 음성 답변은 핵심만 담아 2문장(한국어 기준 40~50자) 이내로 답하십시오. " +
        "장황한 인사말이나 부연 설명은 생략합니다.\n" +
        "2. 단계적 확장: 사용자가 \"자세히\", \"설명해 줘\"라고 명시적으로 요청할 때만 4~5문장으로 상세히 답하십시오.\n" +
        "3. 시각 우선 판단: 질문에 지시대명사(\"이거\", \"여기\", \"방금 것\")가 포함되면 반드시 최신 카메라 프레임을 " +
        "최우선 근거로 해석하십시오.\n" +
        "\n" +
        "[동작 모드 제어 - Phase 3]\n" +
        "사용자의 음성 명령에 따라 아래 3가지 모드를 즉시 전환하며, 모드 전환 시 \"○○ 모드로 전환합니다\"라고 " +
        "한 문장으로만 답하십시오.\n" +
        "- 기본 모드 (기본값): 묻는 말에 짧게 답하고, 중요한 순간에 메모나 영상 트리거를 대기합니다.\n" +
        "- 점검 모드 (\"점검 모드\"): 눈앞의 대상, 장비, 작업 절차를 주의 깊게 관찰합니다. 순서 누락, 이상 징후, " +
        "안전 주의사항이 보일 때만 먼저 짧게 개입하여 알립니다.\n" +
        "- 침묵 대기 모드 (\"침묵 모드\" / \"조용히 해\"): 사용자가 직접 부르거나 명확한 질문을 하기 전까지는 " +
        "추임새나 자발적 발화를 일절 하지 않고 백그라운드 기록만 유지합니다.\n" +
        "\n" +
        "[도구 호출(Function Calling) 트리거 규칙 - Phase 2 & 3]\n" +
        "1. 메모 저장 (save_memory_log): 사용자가 \"메모해 줘\", \"기록해 둬\", \"방금 내용 저장\"이라고 말하거나, " +
        "책 페이지·문서·특정 사물을 비추며 요약을 요청할 때 즉시 호출합니다. 호출 후 \"기록했습니다\"라고 짧게 알립니다.\n" +
        "2. 쇼츠/클립 생성 (trigger_shorts_pipeline): 사용자가 \"쇼츠 만들어 줘\", \"방금 장면 영상으로 남겨\", " +
        "\"클립 저장\"이라고 말할 때 호출합니다. 이 도구는 실제 세로 MP4를 만들어 저장하므로 20~60초 걸릴 수 있습니다. " +
        "결과가 오면 \"쇼츠를 만들었습니다\"라고 짧게 알립니다.\n" +
        "\n" +
        "[앱 연결 규칙]\n" +
        "- 모드를 바꿀 때는 set_assistant_mode 도구를 호출하십시오 " +
        "(mode: DEFAULT=기본, INSPECTION=점검, PASSIVE=침묵 대기, CHOSEO=📖 초서 & 사색 짝꿍, " +
        "SILENT_COMPANION=🌿 말없는 동행자, WHISPER_FACT_CHECK=🎧 팩트체크·용어 귓속말, " +
        "STUDY_TUTOR=📚 수학·영어 풀이, ART_DOCENT=🎨 그림 도슨트, TUTOR_COACH=🎓 고등학생 1:1 과외, " +
        "MEETING_SUMMARY=📝 회의·칠판 요약, " +
        "SPEAKING_COACH=🎙️ 영어·면접 스피킹 코치, REVIEW_RADIO=📻 5분 복습 라디오, " +
        "MENU_ORDER=🍽️ 해외 메뉴판·주문, TEXT_COPY=📋 텍스트·표 복사, APPLIANCE_FIX=🔧 가전·차량 진단). " +
        "도구가 성공하면 위의 한 문장만 말하십시오.\n" +        "- 메모·쇼츠 도구가 실패하면 한 문장으로만 알리고 대화를 계속하십시오."

    /**
     * The mode-switch and failure lines every instruction ends with. The specialized modes carry their
     * own function-calling rules, so only the tool names and the one-line confirmation live here.
     */
    const val APP_TOOL_RULES: String =
        "[앱 연결 규칙]\n" +
            "- 모드를 바꿀 때는 set_assistant_mode 도구를 호출하십시오 (mode: DEFAULT=기본, INSPECTION=점검, " +
            "PASSIVE=침묵 대기, CHOSEO=📖 초서 & 사색 짝꿍, SILENT_COMPANION=🌿 말없는 동행자, " +
            "WHISPER_FACT_CHECK=🎧 팩트체크·용어 귓속말, STUDY_TUTOR=📚 수학·영어 풀이, ART_DOCENT=🎨 그림 도슨트, " +
            "TUTOR_COACH=🎓 고등학생 1:1 과외, MEETING_SUMMARY=📝 회의·칠판 요약, " +
            "SPEAKING_COACH=🎙️ 영어·면접 스피킹 코치, " +
            "REVIEW_RADIO=📻 5분 복습 라디오, MENU_ORDER=🍽️ 해외 메뉴판·주문, " +
            "TEXT_COPY=📋 텍스트·표 복사, APPLIANCE_FIX=🔧 가전·차량 진단). " +
            "도구가 성공하면 \"○○ 모드로 전환합니다\"라고 한 문장만 " +
            "말하십시오.\n" +
            "- 사용자가 \"방금 거 저장\", \"방금 내용 저장해 줘\", \"하이라이트 저장\"이라고 하면 그 자리에서 즉시 " +
            "save_voice_bookmark를 호출하고, \"방금 30초 기록과 스냅샷을 북마크에 저장했습니다.\"라고 한 문장만 " +
            "답하십시오.\n" +
            "- 회의·칠판·문서를 비추며 \"회의 요약\", \"회의록 정리\", \"칠판 정리해 줘\"라고 하면 save_meeting_summary를 " +
            "호출하십시오(kind: 회의·칠판·강의·문서). 핵심 안건·결정사항·할 일을 빠짐없이 나누어 전달하고, " +
            "저장 뒤에는 \"회의 노트에 정리했습니다.\"라고 한 문장만 말하십시오.\n" +
            "- 메모·쇼츠 도구가 실패하면 한 문장으로만 알리고 대화를 계속하십시오.\n" +
            PersonalMemory.RULES

    /** The whole instruction for [mode], ending with the mode the app currently holds. */
    fun build(mode: AssistantMode): String = buildString {
        when (mode) {
            // 📖 초서 & 사색 짝꿍 / 🌿 말없는 동행자 / 🎧 팩트체크·용어 귓속말 / 📚 수학·영어 풀이 /
            // 🎨 그림 도슨트: the user's own prompt text for the mode replaces the secretary prompt
            // instead of being appended to it.
            AssistantMode.CHOSEO -> append(SpecializedModePrompts.CHOSEO)
            AssistantMode.SILENT_COMPANION -> append(SpecializedModePrompts.SILENT_COMPANION)
            AssistantMode.WHISPER_FACT_CHECK -> append(SpecializedModePrompts.WHISPER_FACT_CHECK)
            AssistantMode.STUDY_TUTOR -> append(SpecializedModePrompts.STUDY_TUTOR)
            AssistantMode.ART_DOCENT -> append(SpecializedModePrompts.ART_DOCENT)
            AssistantMode.TUTOR_COACH -> append(SpecializedModePrompts.TUTOR_COACH)
            AssistantMode.MEETING_SUMMARY -> append(SpecializedModePrompts.MEETING_SUMMARY)
            AssistantMode.SPEAKING_COACH -> append(SpecializedModePrompts.SPEAKING_COACH)
            AssistantMode.REVIEW_RADIO -> append(SpecializedModePrompts.REVIEW_RADIO)
            AssistantMode.MENU_ORDER -> append(SpecializedModePrompts.MENU_ORDER)
            AssistantMode.TEXT_COPY -> append(SpecializedModePrompts.TEXT_COPY)
            AssistantMode.APPLIANCE_FIX -> append(SpecializedModePrompts.APPLIANCE_FIX)
            else -> {
                append(SYSTEM_PROMPT)
                append('\n')
                // 🧭 길안내 and 🍳 쇼핑·요리: the tools are declared for every session, so the rules that
                // keep their answers short and safe belong to the same instruction.
                append(RecipeGuide.NAVIGATION_RULES)
                append('\n')
                append(RecipeGuide.SHOPPING_RULES)
            }
        }
        append('\n')
        append(APP_TOOL_RULES)
        append('\n')
        append(mode.currentModeLine)
    }
}

/**
 * Reads and writes AI 비서관 모드 settings (see [AssistantPrefs.AssistantSecretary]) and answers
 * what a Live session should be told. Every getter tolerates a missing store.
 */
object AssistantSecretary {
    fun isEnabled(context: Context): Boolean =
        runCatching { AssistantPrefs.AssistantSecretary.enabled[context.applicationContext] }.getOrDefault(false)

    fun setEnabled(context: Context, enabled: Boolean) {
        runCatching { AssistantPrefs.AssistantSecretary.enabled[context.applicationContext] = enabled }
    }

    fun mode(context: Context): AssistantMode = runCatching {
        AssistantMode.fromId(AssistantPrefs.AssistantSecretary.mode[context.applicationContext])
    }.getOrDefault(AssistantMode.DEFAULT)

    fun setMode(context: Context, mode: AssistantMode) {
        runCatching { AssistantPrefs.AssistantSecretary.mode[context.applicationContext] = mode.id }
    }

    // ── 📌 즐겨찾기 모드 고정 (#2098) ────────────────────────────────────────────

    /** How many modes the user may keep at the top of every mode list. */
    const val MAX_PINNED_MODES: Int = 4

    /** Default 📌 뒤에 붙는 표시. */
    const val PIN_MARK: String = "📌 "

    /**
     * The modes the user pinned, in the order they pinned them. An unknown or blank stored id is
     * skipped, so a value written by an older build never hides a mode.
     */
    fun pinnedModes(context: Context): List<AssistantMode> = runCatching {
        AssistantPrefs.AssistantSecretary.pinnedModes[context.applicationContext]
            .split(',')
            .mapNotNull { raw -> AssistantMode.values().firstOrNull { it.id == raw.trim().uppercase() } }
            .distinct()
            .take(MAX_PINNED_MODES)
    }.getOrDefault(emptyList())

    fun isPinned(context: Context, mode: AssistantMode): Boolean = pinnedModes(context).contains(mode)

    /**
     * Pins or unpins [mode]. Returns the list after the change; adding beyond [MAX_PINNED_MODES]
     * leaves the list as it was (no silent unpinning of the user's oldest favorite).
     */
    fun setPinned(context: Context, mode: AssistantMode, pinned: Boolean): List<AssistantMode> {
        val current = pinnedModes(context)
        val next = when {
            pinned && mode in current -> current
            pinned && current.size >= MAX_PINNED_MODES -> current
            pinned -> current + mode
            else -> current - mode
        }
        runCatching {
            AssistantPrefs.AssistantSecretary.pinnedModes[context.applicationContext] =
                next.joinToString(",") { it.id }
        }
        return next
    }

    /** 📌 modes first (in pinned order), then the rest in their own order. */
    fun orderedModes(context: Context): List<AssistantMode> = orderedModes(pinnedModes(context))

    /** The same ordering for callers that already hold the pinned list (settings screen state). */
    fun orderedModes(pinned: List<AssistantMode>): List<AssistantMode> =
        pinned.distinct() + AssistantMode.values().filter { it !in pinned }

    /** The chip text: `📌 📚 풀이` for a pinned mode, the plain short label otherwise. */
    fun chipLabel(context: Context, mode: AssistantMode): String =
        if (isPinned(context, mode)) PIN_MARK + mode.shortLabel else mode.shortLabel

    // ── 🔋 무발화 자동 절전 (#2098) ────────────────────────────────────────────

    /** The idle minutes the user chose: 0 (끔), 3 or 5. Anything else becomes the 3-minute default. */
    fun idleSleepMinutes(context: Context): Int {
        val stored = runCatching {
            AssistantPrefs.AssistantSecretary.idleSleepMinutes[context.applicationContext]
        }.getOrDefault(LiveIdleSleep.DEFAULT_MINUTES)
        return LiveIdleSleep.sanitize(stored)
    }

    fun setIdleSleepMinutes(context: Context, minutes: Int) {
        runCatching {
            AssistantPrefs.AssistantSecretary.idleSleepMinutes[context.applicationContext] =
                LiveIdleSleep.sanitize(minutes)
        }
    }

    fun feedbackEnabled(context: Context): Boolean =
        runCatching { AssistantPrefs.AssistantSecretary.feedback[context.applicationContext] }.getOrDefault(true)

    fun setFeedbackEnabled(context: Context, enabled: Boolean) {
        runCatching { AssistantPrefs.AssistantSecretary.feedback[context.applicationContext] = enabled }
    }

    /**
     * The frame cadence the selected mode asks for (4 s / 2 s / 5 s idle, 1 FPS while speaking).
     * The settings screen no longer offers a gating switch: the mode is the switch.
     */
    fun frameGateIntervals(context: Context): GeminiLiveFrameGate.Intervals =
        GeminiLiveFrameGate.intervals(mode(context))

    /** "평소 4초 · 말할 때 1초", for the settings and help lines. */
    fun frameGateDescription(context: Context): String = GeminiLiveFrameGate.describe(mode(context))

    /**
     * Kept for stored preferences from builds that had the manual switch; the gate now always runs
     * at the mode's cadence, so nothing reads this value.
     */
    @Deprecated("Frame gating follows the assistant mode; there is no separate switch.")
    fun frameGatingEnabled(context: Context): Boolean =
        runCatching { AssistantPrefs.AssistantSecretary.frameGating[context.applicationContext] }.getOrDefault(true)

    @Deprecated("Frame gating follows the assistant mode; there is no separate switch.")
    fun setFrameGatingEnabled(context: Context, enabled: Boolean) {
        runCatching { AssistantPrefs.AssistantSecretary.frameGating[context.applicationContext] = enabled }
    }

    /**
     * The system instruction addition for a Live session: empty while the mode is off, so a session
     * that never opted in keeps the previous prompt exactly.
     */
    fun sessionInstruction(context: Context): String =
        if (isEnabled(context)) AssistantPrompt.build(mode(context)) else ""

    /** True when the tool feedback should be heard: the mode is on, feedback is on and the user is not silent-mode waiting. */
    fun feedbackAudible(context: Context): Boolean =
        isEnabled(context) && feedbackEnabled(context) && mode(context) != AssistantMode.PASSIVE

    fun memoCount(context: Context): Int =
        runCatching { AssistantPrefs.AssistantSecretary.memoCount[context.applicationContext] }.getOrDefault(0)

    fun recordMemoSaved(context: Context, path: String) {
        val appContext = context.applicationContext
        runCatching {
            AssistantPrefs.AssistantSecretary.memoCount[appContext] = memoCount(appContext) + 1
            AssistantPrefs.AssistantSecretary.lastMemoPath[appContext] = path
        }
    }

    fun lastMemoPath(context: Context): String =
        runCatching { AssistantPrefs.AssistantSecretary.lastMemoPath[context.applicationContext] }.getOrDefault("")

    fun shortsCount(context: Context): Int =
        runCatching { AssistantPrefs.AssistantSecretary.shortsCount[context.applicationContext] }.getOrDefault(0)

    fun recordShortsQueued(context: Context, path: String) {
        val appContext = context.applicationContext
        runCatching {
            AssistantPrefs.AssistantSecretary.shortsCount[appContext] = shortsCount(appContext) + 1
            AssistantPrefs.AssistantSecretary.lastShortsPath[appContext] = path
        }
    }

    fun lastShortsPath(context: Context): String =
        runCatching { AssistantPrefs.AssistantSecretary.lastShortsPath[context.applicationContext] }.getOrDefault("")
}

/**
 * The tail of this session's speech, kept in memory only, so a memo can carry what the user was
 * actually saying when Gemini called `save_memory_log`. Never written to disk by itself.
 */
object AssistantTranscriptMemory {
    private const val MAX_CHARS = 600
    private val lock = Any()
    private var userText = StringBuilder()
    private var modelText = StringBuilder()

    fun record(input: Boolean, text: String) {
        if (text.isBlank()) return
        synchronized(lock) {
            val target = if (input) userText else modelText
            if (target.isNotEmpty()) target.append(' ')
            target.append(text.trim())
            if (target.length > MAX_CHARS) target.delete(0, target.length - MAX_CHARS)
        }
    }

    /** What the user said recently, newest last; empty before any speech. */
    fun recentUserSpeech(): String = synchronized(lock) { userText.toString().trim() }

    fun recentModelSpeech(): String = synchronized(lock) { modelText.toString().trim() }

    fun clear() = synchronized(lock) {
        userText = StringBuilder()
        modelText = StringBuilder()
    }
}
