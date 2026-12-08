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
        assertTrue(prompt.contains("save_item_location"))
        assertTrue(prompt.contains("save_voice_bookmark"))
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
        assertEquals(AssistantMode.CHOSEO, AssistantMode.fromId("CHOSEO_REFLECTION"))
        assertEquals(AssistantMode.CHOSEO, AssistantMode.fromId("reading_note"))
        assertEquals(AssistantMode.SILENT_COMPANION, AssistantMode.fromId("🌿 말없는 동행자"))
        assertEquals(AssistantMode.WHISPER_FACT_CHECK, AssistantMode.fromId("whisper_fact_check"))
        assertEquals(AssistantMode.WHISPER_FACT_CHECK, AssistantMode.fromId("귓속말"))
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantMode.fromId("study_tutor"))
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantMode.fromId("📚 수학·영어 풀이"))
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantMode.fromId("문제 풀이"))
        assertEquals(AssistantMode.STUDY_TUTOR, AssistantMode.fromId("TUTOR"))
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
