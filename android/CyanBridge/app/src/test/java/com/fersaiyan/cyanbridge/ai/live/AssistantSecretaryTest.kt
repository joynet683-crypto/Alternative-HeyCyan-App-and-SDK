package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The assistant's modes, prompts and frame cadence; Robolectric supplies org.json for the tool schema. */
@RunWith(RobolectricTestRunner::class)
class AssistantSecretaryTest {
    @Test
    fun `prompt keeps the user's brevity rule and all three modes`() {
        val prompt = AssistantPrompt.build(AssistantMode.DEFAULT)

        assertTrue(prompt.contains("2문장(한국어 기준 40~50자) 이내"))
        assertTrue(prompt.startsWith(AssistantPrompt.SYSTEM_PROMPT))
        assertTrue(prompt.contains("자세히"))
        assertTrue(prompt.contains("기본 모드"))
        assertTrue(prompt.contains("점검 모드"))
        assertTrue(prompt.contains("침묵 대기 모드"))
        assertTrue(prompt.contains("save_memory_log"))
        assertTrue(prompt.contains("trigger_shorts_pipeline"))
        assertTrue(prompt.contains("save_voice_bookmark"))
        // v3: 분실물 기억 기능이 제거되어 프롬프트에도 해당 도구가 없다.
        assertFalse(prompt.contains("save_item_location"))
        assertFalse(prompt.contains("find_item_location"))
        assertTrue(prompt.endsWith(AssistantMode.DEFAULT.currentModeLine))
    }

    @Test
    fun `inspection and passive modes end with their own current-mode line`() {
        assertTrue(AssistantPrompt.build(AssistantMode.INSPECTION).contains("현재 모드: 점검 모드"))
        assertTrue(AssistantPrompt.build(AssistantMode.PASSIVE).contains("현재 모드: 침묵 대기 모드"))
    }

    @Test
    fun `the specialized modes carry the user's own prompt text`() {
        val choseo = AssistantPrompt.build(AssistantMode.CHOSEO)
        assertTrue(choseo.contains("1인칭 초서(抄書) & 사색 비서관"))
        assertTrue(choseo.contains("2문장(50자 이내)"))
        assertTrue(choseo.contains("reading_note"))
        assertTrue(choseo.contains("mood: \"calm\""))
        assertTrue(choseo.endsWith(AssistantMode.CHOSEO.currentModeLine))

        val companion = AssistantPrompt.build(AssistantMode.SILENT_COMPANION)
        assertTrue(companion.contains("침묵 기반 산책·탐방 해설사"))
        assertTrue(companion.contains("[GAZE_FIXED]"))
        assertTrue(companion.contains("3초 이상"))
        assertTrue(companion.contains("mood: \"cinematic\""))
        assertTrue(companion.endsWith(AssistantMode.SILENT_COMPANION.currentModeLine))

        val whisper = AssistantPrompt.build(AssistantMode.WHISPER_FACT_CHECK)
        assertTrue(whisper.contains("1줄 귓속말 팩트체커 & 용어 통역사"))
        assertTrue(whisper.contains("25~40자"))
        assertTrue(whisper.contains("완전 침묵"))
    }

    @Test
    fun `every mode answers the voice bookmark request the same way`() {
        AssistantMode.values().forEach { mode ->
            val prompt = AssistantPrompt.build(mode)
            assertTrue("${mode.id} misses the bookmark rule", prompt.contains("save_voice_bookmark"))
            assertTrue("${mode.id} misses the confirmation", prompt.contains("방금 30초 기록과 스냅샷을 북마크에 저장했습니다."))
        }
    }

    @Test
    fun `mode ids round trip and unknown ids fall back to default`() {
        assertEquals(AssistantMode.INSPECTION, AssistantMode.fromId("inspection"))
        assertEquals(AssistantMode.PASSIVE, AssistantMode.fromId("침묵 대기"))
        assertEquals(AssistantMode.DEFAULT, AssistantMode.fromId("nonsense"))
        assertEquals(AssistantMode.DEFAULT, AssistantMode.fromId(null))
        // v3: 예전 분실물 기억 설정이 남아 있어도 기본 모드로 안전하게 폴백한다.
        assertEquals(AssistantMode.DEFAULT, AssistantMode.fromId("ITEM_LOCATION"))
        assertEquals(AssistantMode.DEFAULT, AssistantMode.fromId("LOST_ITEM_MEMORY"))
        assertEquals(AssistantMode.DEFAULT, AssistantMode.fromId("분실물 기억"))
        assertEquals(AssistantMode.CHOSEO, AssistantMode.fromId("CHOSEO_REFLECTION"))
        assertEquals(AssistantMode.CHOSEO, AssistantMode.fromId("reading_note"))
        assertEquals(AssistantMode.SILENT_COMPANION, AssistantMode.fromId("🌿 말없는 동행자"))
        assertEquals(AssistantMode.WHISPER_FACT_CHECK, AssistantMode.fromId("whisper_fact_check"))
        assertEquals(AssistantMode.WHISPER_FACT_CHECK, AssistantMode.fromId("귓속말"))
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantMode.fromId("study_tutor"))
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantMode.fromId("📚 수학·영어 풀이"))
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantMode.fromId("문제 풀이"))
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantMode.fromId("TUTOR"))
        // 🎨 그림 도슨트 (P13): the id, the label and the spoken names all land on it.
        assertEquals(AssistantMode.ART_DOCENT, AssistantMode.fromId("art_docent"))
        assertEquals(AssistantMode.ART_DOCENT, AssistantMode.fromId("🎨 그림 도슨트"))
        assertEquals(AssistantMode.ART_DOCENT, AssistantMode.fromId("도슨트"))
        assertEquals(AssistantMode.ART_DOCENT, AssistantMode.fromId("그림 도슨트"))
        assertEquals(AssistantMode.ART_DOCENT, AssistantMode.fromId("DOCENT"))
        assertEquals(AssistantMode.ART_DOCENT, AssistantMode.fromId("DOCENT_MODE"))
        assertEquals("🎨 그림 도슨트", AssistantMode.ART_DOCENT.label)
        assertEquals("🎨 도슨트", AssistantMode.ART_DOCENT.shortLabel)
        // 🎓 고등학생 1:1 과외 (P15): the id, the label and the spoken names all land on it.
        assertEquals(AssistantMode.TUTOR_COACH, AssistantMode.fromId("TUTOR_COACH"))
        assertEquals(AssistantMode.TUTOR_COACH, AssistantMode.fromId("tutor_coach"))
        assertEquals(AssistantMode.TUTOR_COACH, AssistantMode.fromId("🎓 고등학생 1:1 과외"))
        assertEquals(AssistantMode.TUTOR_COACH, AssistantMode.fromId("과외"))
        assertEquals(AssistantMode.TUTOR_COACH, AssistantMode.fromId("과외 모드"))
        assertEquals(AssistantMode.TUTOR_COACH, AssistantMode.fromId("고등학생 과외"))
        assertEquals("🎓 고등학생 1:1 과외", AssistantMode.TUTOR_COACH.label)
        assertEquals("🎓 과외", AssistantMode.TUTOR_COACH.shortLabel)
        // The older spoken name for the problem-solving mode still lands where it used to.
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantMode.fromId("TUTOR"))
    }

    @Test
    fun `the art docent mode narrates the work and stores an art_docent memo`() {
        val prompt = AssistantPrompt.build(AssistantMode.ART_DOCENT)

        assertTrue(prompt.startsWith("당신은 스마트 글래스 카메라와 연동된 '미술관·전시 그림 도슨트'입니다."))
        // The 3 s client-side hold sends this signal; walking stays silent.
        assertTrue(prompt.contains("[GAZE_FIXED_DOCENT]"))
        assertTrue(prompt.contains("3초 이상"))
        assertTrue(prompt.contains("평소 침묵 유지"))
        // 흐릴 때 추측하지 않고, 이름을 지어내지 않는다.
        assertTrue(prompt.contains("가까이 비춰 주세요"))
        assertTrue(prompt.contains("지어내지 말고"))
        // 해설 ① 작품 소개 ② 감상 포인트 ③ 배경, 3~4문장 100~140자(20~30초).
        assertTrue(prompt.contains("작품명·작가·사조"))
        assertTrue(prompt.contains("감상 포인트 1~2가지"))
        assertTrue(prompt.contains("배경·비하인드"))
        assertTrue(prompt.contains("20~30초"))
        assertTrue(prompt.contains("3~4문장 100~140자"))
        assertTrue(prompt.contains("3~5문장"))
        // 저장: art_docent 카테고리의 save_memory_log.
        assertTrue(prompt.contains("save_memory_log"))
        assertTrue(prompt.contains("art_docent"))
        assertTrue(prompt.contains("🎨 도슨트 기록에 저장했습니다."))
        // The standard footer keeps mode switching and the voice bookmark working in this mode too.
        assertTrue(prompt.contains("ART_DOCENT=🎨 그림 도슨트"))
        assertTrue(prompt.contains("save_voice_bookmark"))
        assertTrue(prompt.endsWith(AssistantMode.ART_DOCENT.currentModeLine))
        assertTrue(AssistantPrompt.build(AssistantMode.DEFAULT).contains("ART_DOCENT=🎨 그림 도슨트"))
    }

    @Test
    fun `the set_assistant_mode tool offers the art docent mode`() {
        val declarations = GeminiLiveTools.declarations(listOf(GeminiLiveTools.SET_ASSISTANT_MODE))
        assertTrue(declarations != null)
        val function = declarations!!.getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(0)
        val modes = function.getJSONObject("parameters").getJSONObject("properties")
            .getJSONObject("mode").getJSONArray("enum")
        val ids = (0 until modes.length()).map { modes.getString(it) }
        assertTrue(ids.contains("ART_DOCENT"))
        assertTrue(
            function.getJSONObject("parameters").getJSONObject("properties")
                .getJSONObject("mode").getString("description").contains("ART_DOCENT (🎨 그림 도슨트)"),
        )
    }

    @Test
    fun `the study mode carries the user's own prompt and the save tool`() {
        val prompt = AssistantPrompt.build(AssistantMode.STUDY_TUTOR)

        assertTrue(prompt.startsWith("당신은 스마트 글래스 카메라와 연동된 '2.5초 시선 고정 기반 수학·영어 문제 풀이 비서관'입니다."))
        assertTrue(prompt.contains("[GAZE_FIXED_STUDY]"))
        // #2098: 중위권 학습자 눈높이 — 출제 의도·생각의 중심·놓치면 안 되는 사항·쉬운 단계별 해설.
        assertTrue(prompt.contains("중위권 학습자"))
        assertTrue(prompt.contains("빠른 정답이 목표가 아닙니다"))
        assertTrue(prompt.contains("`question_intent`"))
        assertTrue(prompt.contains("`thinking_focus`"))
        assertTrue(prompt.contains("`must_not_miss`"))
        assertTrue(prompt.contains("3~4문장(약 80~110자)"))
        assertTrue(prompt.contains("풀이를 과목별 날짜 노트에 저장했습니다."))
        assertTrue(prompt.contains("`subject: \"수학\"`"))
        assertTrue(prompt.contains("`subject: \"영어\"`"))
        assertTrue(prompt.contains("`save_study_solution` 함수를 호출"))
        // The standard footer keeps mode switching and the voice bookmark working in this mode too.
        assertTrue(prompt.contains("[앱 연결 규칙]"))
        assertTrue(prompt.contains("STUDY_TUTOR=📚 수학·영어 풀이"))
        assertTrue(prompt.contains("save_voice_bookmark"))
        assertTrue(prompt.endsWith(AssistantMode.STUDY_TUTOR.currentModeLine))
    }

    @Test
    fun `the study tool is declared with its subject enum and required fields`() {
        val declarations = GeminiLiveTools.declarations(listOf(GeminiLiveTools.SAVE_STUDY_SOLUTION))
        assertTrue(declarations != null)
        val functions = declarations!!.getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(1, functions.length())
        val function = functions.getJSONObject(0)
        assertEquals("save_study_solution", function.getString("name"))
        val parameters = function.getJSONObject("parameters")
        val required = parameters.getJSONArray("required")
        val requiredNames = (0 until required.length()).map { required.getString(it) }
        assertEquals(
            listOf("subject", "problem_summary", "question_intent", "thinking_focus", "must_not_miss", "solution_steps"),
            requiredNames,
        )
        val properties = parameters.getJSONObject("properties")
        val subjects = properties.getJSONObject("subject").getJSONArray("enum")
        assertEquals("수학", subjects.getString(0))
        assertEquals("영어", subjects.getString(1))
        assertEquals("STRING", properties.getJSONObject("answer").getString("type"))
        assertEquals("STRING", properties.getJSONObject("key_takeaways").getString("type"))
        assertTrue(properties.getJSONObject("question_intent").getString("description").contains("🎯"))
        assertTrue(properties.getJSONObject("thinking_focus").getString("description").contains("🧭"))
        assertTrue(properties.getJSONObject("must_not_miss").getString("description").contains("⚠️"))
        assertTrue(properties.getJSONObject("solution_steps").getString("description").contains("📝"))
        assertTrue(GeminiLiveTools.ASSISTANT_TOOLS.contains(GeminiLiveTools.SAVE_STUDY_SOLUTION))
    }

    @Test
    fun `the tutor mode explains a marked word or sentence and leads math with hints`() {
        val prompt = AssistantPrompt.build(AssistantMode.TUTOR_COACH)

        assertTrue(prompt.startsWith("당신은 스마트 글래스 카메라와 연동된 '고등학생 1:1 과외 선생님'입니다."))
        assertTrue(prompt.contains("고등학생"))
        // The two client signals the mode answers to.
        assertTrue(prompt.contains("[TUTOR_MARK_CHECK]"))
        assertTrue(prompt.contains("[PEN_DOUBLE_TAP]"))
        // 영어 단어: 문맥 속 핵심 뜻 + 발음 + 품사 + 유의어/반의어/파생어 1개, 10초 내외.
        assertTrue(prompt.contains("핵심 뜻 1~2개"))
        assertTrue(prompt.contains("발음"))
        assertTrue(prompt.contains("파생어"))
        assertTrue(prompt.contains("10초 내외"))
        // 영어 문장: 끊어 읽기 + 핵심 구문 + 전체 해석, 20초 내외.
        assertTrue(prompt.contains("직독직해"))
        assertTrue(prompt.contains("분사구문"))
        assertTrue(prompt.contains("전체 해석"))
        assertTrue(prompt.contains("20초 내외"))
        // 수학: 정답을 바로 말하지 않는 3단계 힌트, 틀린 줄 짚기, 이해도 확인 한 줄.
        assertTrue(prompt.contains("3단계 소크라테스 힌트"))
        assertTrue(prompt.contains("바로 정답을 말하지"))
        assertTrue(prompt.contains("왜 이 식을 썼는지 한 줄로 말해볼래?"))
        // 중복 방지와 저장 도구.
        assertTrue(prompt.contains("이미 설명한 같은 단어·문장은 반복하지 않습니다"))
        assertTrue(prompt.contains("save_tutor_note"))
        assertTrue(prompt.contains("과외 노트에 저장했어."))
        // The standard footer keeps mode switching and the voice bookmark working in this mode too.
        assertTrue(prompt.contains("TUTOR_COACH=🎓 고등학생 1:1 과외"))
        assertTrue(prompt.contains("save_voice_bookmark"))
        assertTrue(prompt.endsWith(AssistantMode.TUTOR_COACH.currentModeLine))
    }

    @Test
    fun `the tutor note tool is declared with its subject and kind enums`() {
        val declarations = GeminiLiveTools.declarations(listOf(GeminiLiveTools.SAVE_TUTOR_NOTE))
        assertTrue(declarations != null)
        val functions = declarations!!.getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(1, functions.length())
        val function = functions.getJSONObject(0)
        assertEquals("save_tutor_note", function.getString("name"))
        val parameters = function.getJSONObject("parameters")
        val required = parameters.getJSONArray("required")
        val requiredNames = (0 until required.length()).map { required.getString(it) }
        assertEquals(listOf("subject", "kind", "term", "content"), requiredNames)
        val properties = parameters.getJSONObject("properties")
        val subjects = properties.getJSONObject("subject").getJSONArray("enum")
        assertEquals("영어", subjects.getString(0))
        assertEquals("수학", subjects.getString(1))
        val kinds = properties.getJSONObject("kind").getJSONArray("enum")
        assertEquals(listOf("단어", "구문", "오답코칭"), (0 until kinds.length()).map { kinds.getString(it) })
        assertTrue(GeminiLiveTools.ASSISTANT_TOOLS.contains(GeminiLiveTools.SAVE_TUTOR_NOTE))
    }

    @Test
    fun `the set_assistant_mode tool offers the tutor mode`() {
        val declarations = GeminiLiveTools.declarations(listOf(GeminiLiveTools.SET_ASSISTANT_MODE))
        assertTrue(declarations != null)
        val function = declarations!!.getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(0)
        val mode = function.getJSONObject("parameters").getJSONObject("properties").getJSONObject("mode")
        val ids = (0 until mode.getJSONArray("enum").length()).map { mode.getJSONArray("enum").getString(it) }
        assertTrue(ids.contains("TUTOR_COACH"))
        assertTrue(mode.getString("description").contains("TUTOR_COACH (🎓 고등학생 1:1 과외)"))
    }

    @Test
    fun `pinned modes move to the front and stay inside the pin limit`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val defaultPinned = AssistantSecretary.pinnedModes(context)
        assertEquals(listOf(AssistantMode.DEFAULT, AssistantMode.STUDY_TUTOR), defaultPinned)
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantSecretary.orderedModes(context).first())

        AssistantSecretary.setPinned(context, AssistantMode.WHISPER_FACT_CHECK, true)
        assertEquals(
            listOf(AssistantMode.DEFAULT, AssistantMode.STUDY_TUTOR, AssistantMode.WHISPER_FACT_CHECK),
            AssistantSecretary.pinnedModes(context),
        )
        assertEquals("📌 🎧 귓속말", AssistantSecretary.chipLabel(context, AssistantMode.WHISPER_FACT_CHECK))
        assertEquals("점검", AssistantSecretary.chipLabel(context, AssistantMode.INSPECTION))

        // A fifth pin is refused instead of silently dropping an older favorite.
        AssistantSecretary.setPinned(context, AssistantMode.CHOSEO, true)
        AssistantSecretary.setPinned(context, AssistantMode.SILENT_COMPANION, true)
        AssistantSecretary.setPinned(context, AssistantMode.PASSIVE, true)
        assertEquals(AssistantSecretary.MAX_PINNED_MODES, AssistantSecretary.pinnedModes(context).size)
        assertFalse(AssistantSecretary.isPinned(context, AssistantMode.PASSIVE))

        // Unpinning restores the mode's own place in the list.
        AssistantSecretary.setPinned(context, AssistantMode.WHISPER_FACT_CHECK, false)
        assertFalse(AssistantSecretary.isPinned(context, AssistantMode.WHISPER_FACT_CHECK))
        assertEquals(AssistantMode.values().size, AssistantSecretary.orderedModes(context).size)
    }

    @Test
    fun `idle sleep setting keeps only the offered choices`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(LiveIdleSleep.DEFAULT_MINUTES, AssistantSecretary.idleSleepMinutes(context))

        AssistantSecretary.setIdleSleepMinutes(context, 5)
        assertEquals(5, AssistantSecretary.idleSleepMinutes(context))
        AssistantSecretary.setIdleSleepMinutes(context, 0)
        assertEquals(0, AssistantSecretary.idleSleepMinutes(context))
        // Anything the build never offered falls back to the default instead of sticking.
        AssistantSecretary.setIdleSleepMinutes(context, 7)
        assertEquals(LiveIdleSleep.DEFAULT_MINUTES, AssistantSecretary.idleSleepMinutes(context))
    }

    @Test
    fun `frame gate follows the assistant mode`() {
        assertEquals(4_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.DEFAULT, userSpeaking = false))
        assertEquals(2_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.INSPECTION, userSpeaking = false))
        assertEquals(5_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.PASSIVE, userSpeaking = false))
        assertEquals(4_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.CHOSEO, userSpeaking = false))
        assertEquals(3_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.SILENT_COMPANION, userSpeaking = false))
        assertEquals(5_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.WHISPER_FACT_CHECK, userSpeaking = false))
        // 📚 문제 풀이 keeps a sharp frame every two seconds while the page is held.
        assertEquals(2_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.STUDY_TUTOR, userSpeaking = false))
        // 🎨 그림 도슨트: a gallery walk refreshes every three seconds.
        assertEquals(3_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.ART_DOCENT, userSpeaking = false))
        // 🎓 과외: the pen stops for a moment after a mark, so a fresh frame every 1.5 s.
        assertEquals(1_500L, GeminiLiveFrameGate.intervalMs(AssistantMode.TUTOR_COACH, userSpeaking = false))
        assertEquals(1_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.TUTOR_COACH, userSpeaking = true))
        // The half second is said out loud, not rounded down to "1초".
        assertEquals("평소 1.5초 · 말할 때 1초", GeminiLiveFrameGate.describe(AssistantMode.TUTOR_COACH))
        assertEquals("평소 4초 · 말할 때 1초", GeminiLiveFrameGate.describe(AssistantMode.DEFAULT))
        assertEquals(1_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.ART_DOCENT, userSpeaking = true))
        assertEquals(1_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.STUDY_TUTOR, userSpeaking = true))
        assertEquals(1_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.DEFAULT, userSpeaking = true))
        assertTrue(
            GeminiLiveFrameGate.isDue(
                nowMs = 10_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.DEFAULT, userSpeaking = false,
            ),
        )
        assertFalse(
            GeminiLiveFrameGate.isDue(
                nowMs = 7_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.DEFAULT, userSpeaking = false,
            ),
        )
        // 점검 모드 asks for a frame every two seconds instead of four.
        assertTrue(
            GeminiLiveFrameGate.isDue(
                nowMs = 8_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.INSPECTION, userSpeaking = false,
            ),
        )
        // 침묵 대기 waits five seconds.
        assertFalse(
            GeminiLiveFrameGate.isDue(
                nowMs = 10_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.PASSIVE, userSpeaking = false,
            ),
        )
        assertTrue(
            GeminiLiveFrameGate.isDue(
                nowMs = 7_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.DEFAULT, userSpeaking = true,
            ),
        )
        assertTrue(
            GeminiLiveFrameGate.isDue(
                nowMs = 1L, lastFrameSentMs = 0L, mode = AssistantMode.DEFAULT, userSpeaking = false,
            ),
        )
    }

    @Test
    fun `archive keeps the newest frames inside the age window`() {
        val archive = GeminiLiveFrameArchive(capacity = 5, maxAgeMs = 10_000L)
        for (index in 1..6) archive.offer(byteArrayOf(index.toByte()), atMs = index * 1_000L)

        assertEquals(5, archive.size())
        assertEquals(6, archive.latest()?.jpeg?.first()?.toInt() ?: -1)
        // The 1 s entry fell out by capacity; 2 s..6 s remain.
        assertEquals(5, archive.recent(withinMs = 10_000L, nowMs = 12_000L).size)
        assertEquals(4, archive.recent(withinMs = 3_000L, nowMs = 6_000L).size)
        archive.clear()
        assertEquals(0, archive.size())
    }

    @Test
    fun `memo markdown carries front matter, points, intent and the frame`() {
        val markdown = MemoryLogDocument.build(
            summary = "배전반 3번 차단기를 점검했다. 나사가 느슨하다.",
            keyPoints = listOf("3번 차단기 나사 느슨함", "다음 점검은 2주 뒤"),
            category = "작업 점검",
            userIntent = "점검 결과를 남기려 함",
            transcript = "여기 기록해 줘",
            location = "35.07720, 128.06380 (±12m)",
            atMs = 1_766_000_000_000L,
            zone = ZoneId.of("Asia/Seoul"),
            imageFileName = "memo_20260101_000000.jpg",
        )

        assertTrue(markdown.startsWith("---"))
        assertTrue(markdown.contains("category: \"작업 점검\""))
        assertTrue(markdown.contains("location: \"35.07720, 128.06380 (±12m)\""))
        assertTrue(markdown.contains("image: \"memo_20260101_000000.jpg\""))
        assertTrue(markdown.contains("# 배전반 3번 차단기를 점검했다"))
        assertTrue(markdown.contains("- 3번 차단기 나사 느슨함"))
        assertTrue(markdown.contains("점검 결과를 남기려 함"))
        assertTrue(markdown.contains("> 여기 기록해 줘"))
        assertTrue(markdown.contains("![[memo_20260101_000000.jpg]]"))
    }

    @Test
    fun `memo file name uses the local timestamp`() {
        assertEquals(
            "memo_20260101_090000.md",
            MemoryLogDocument.fileName(1_767_229_200_000L, ZoneId.of("Asia/Seoul")),
        )
    }

    @Test
    fun `shorts folder slug keeps korean words and drops punctuation`() {
        assertEquals("w630-하이라이트", ShortsHandoffDocument.slug("W630 하이라이트!"))
        assertEquals("clip", ShortsHandoffDocument.slug("   "))
        assertFalse(ShortsHandoffDocument.slug("a/b:c").contains("/"))
        assertTrue(ShortsHandoffDocument.folderName(1_767_229_200_000L, "배전반 점검", ZoneId.of("Asia/Seoul"))
            .endsWith("_배전반-점검"))
    }
}
