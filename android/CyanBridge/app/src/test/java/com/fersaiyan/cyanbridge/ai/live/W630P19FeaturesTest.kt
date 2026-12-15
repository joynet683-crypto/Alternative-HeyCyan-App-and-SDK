package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * 📝 회의·칠판 요약 (P19): the note format and the Markdown/plain-text twins, without Android.
 */
class MeetingSummaryDocumentTest {

    private val body = MeetingSummaryBody(
        kind = MeetingKind.MEETING,
        title = "사남면 개발 회의",
        summary = "3분기 예산과 일정을 확정했다.",
        agenda = listOf("예산 배분", "착공 일정"),
        decisions = listOf("예산은 2억으로 한다"),
        actionItems = listOf("예산안 정리 — 김 선생님 (12/18)"),
        followUps = listOf("다음 회의는 12/22"),
        participants = "김성종, 박 과장",
    )

    @Test
    fun `markdown section keeps the four blocks`() {
        val section = MeetingSummaryDocument.section(body, atMs = AT_MS, zone = SEOUL)
        assertTrue(section.contains("## [14:32] 사남면 개발 회의"))
        assertTrue(section.contains("### 한 줄 요약"))
        assertTrue(section.contains("### 핵심 안건"))
        assertTrue(section.contains("### 결정사항"))
        assertTrue(section.contains("### 할 일 (Action Items)"))
        assertTrue(section.contains("- [ ] 예산안 정리 — 김 선생님 (12/18)"))
        assertTrue(section.contains("**참석**: 김성종, 박 과장"))
    }

    @Test
    fun `plain text has no markdown marks and keeps every item`() {
        val plain = MeetingSummaryDocument.plainText(body, atMs = AT_MS, zone = SEOUL)
        assertTrue(plain.contains("📝 사남면 개발 회의"))
        assertTrue(plain.contains("■ 핵심 안건"))
        assertTrue(plain.contains("□ 예산안 정리 — 김 선생님 (12/18)"))
        assertTrue(!plain.contains("###"))
        assertTrue(!plain.contains("**"))
        assertTrue(!plain.contains("- [ ]"))
    }

    @Test
    fun `heading uses the first non blank line`() {
        assertEquals("회의 요약", MeetingSummaryDocument.heading("   \n  \n"))
        assertEquals("주간 회의", MeetingSummaryDocument.heading("\n 주간 회의\n둘째 줄"))
    }

    @Test
    fun `kind is read from what the model wrote`() {
        assertEquals(MeetingKind.WHITEBOARD, MeetingKind.fromId("칠판"))
        assertEquals(MeetingKind.LECTURE, MeetingKind.fromId("LECTURE"))
        assertEquals(MeetingKind.DOCUMENT, MeetingKind.fromId("문서·메모"))
        assertEquals(MeetingKind.MEETING, MeetingKind.fromId(""))
    }

    @Test
    fun `file names follow the day note layout`() {
        assertEquals("2026-12-15.md", MeetingSummaryDocument.fileName("2026-12-15"))
        assertEquals("2026-12-15", MeetingSummaryDocument.date(AT_MS, SEOUL))
        assertTrue(MeetingSummaryDocument.imageFileName(AT_MS, SEOUL).startsWith("meeting_20261215_1432"))
        assertEquals(MeetingSummaryDocument.NOTES_FOLDER, "W630_Memos/MeetingNotes")
    }

    private companion object {
        /** 2026-12-15 14:32 KST, so the note's time label does not depend on the test machine's zone. */
        const val AT_MS = 1_797_312_720_000L
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

/**
 * 🧠 개인 기억 (P19): how a query finds the right note, and what a note's title/category are.
 */
class PersonalMemoryTest {

    private fun note(
        title: String,
        category: String,
        body: String,
        modifiedMs: Long,
        path: String = "Documents/W630_Memos/$title.md",
    ) = MemoryNote(
        title = title,
        category = category,
        body = body,
        dateLabel = "2026-12-15",
        modifiedMs = modifiedMs,
        pathLabel = path,
    )

    @Test
    fun `front matter title and category are read`() {
        val text = """
            ---
            title: "2026-12-15 회의 요약 노트"
            category: "회의"
            date: "2026-12-15"
            ---

            ## 핵심 안건
            - 예산
        """.trimIndent()
        val parsed = MemoryNoteParser.parse("2026-12-15.md", "Documents/W630_Memos/MeetingNotes/2026-12-15.md", text, 1L)
        assertNotNull(parsed)
        assertEquals("2026-12-15 회의 요약 노트", parsed!!.title)
        assertEquals("회의", parsed.category)
        assertEquals("2026-12-15", parsed.dateLabel)
        assertTrue(parsed.body.startsWith("## 핵심 안건"))
        assertTrue(!parsed.body.contains("title:"))
    }

    @Test
    fun `category falls back to what the note holds`() {
        val meeting = "## 핵심 안건\n- 예산\n## 결정사항\n- 2억"
        assertEquals("회의", MemoryNoteParser.category(meeting))
        val study = "## 출제 의도\n...\n## 쉬운 단계별 해설\n..."
        assertEquals("풀이", MemoryNoteParser.category(study))
    }

    @Test
    fun `query tokens drop pronouns and particles`() {
        val tokens = MemoryQuery.tokens("내가 아까 찍은 회의 결정사항을 알려줘")
        assertTrue(tokens.contains("회의"))
        assertTrue(tokens.contains("결정사항"))
        assertTrue(!tokens.contains("내가"))
        assertTrue(!tokens.contains("알려줘"))
    }

    @Test
    fun `the meeting decision note outranks an unrelated memo`() {
        val now = 10_000_000L
        val meeting = note(
            title = "사남면 개발 회의",
            category = "회의",
            body = "## 결정사항\n- 예산은 2억으로 한다\n- 착공은 3월",
            modifiedMs = now - 60_000L,
        )
        val shopping = note(
            title = "장보기",
            category = "메모",
            body = "우유, 계란, 두부",
            modifiedMs = now - 60_000L,
        )
        val hits = PersonalMemory.searchNotes(
            notes = listOf(shopping, meeting),
            query = "지난 회의 결정사항 알려 줘",
            limit = 5,
            nowMs = now,
        )
        assertEquals(1, hits.size)
        assertEquals("사남면 개발 회의", hits.first().note.title)
        assertTrue(hits.first().excerpt.contains("예산"))
    }

    @Test
    fun `nothing matches an unrelated query`() {
        val shopping = note("장보기", "메모", "우유, 계란", modifiedMs = 1L)
        assertTrue(PersonalMemory.searchNotes(listOf(shopping), "열쇠 어디 뒀지", 5, 10_000L).isEmpty())
    }

    @Test
    fun `excerpt centres on the matched word`() {
        val body = "가".repeat(300) + "우회전 지점" + "나".repeat(300)
        val excerpt = MemoryNoteParser.excerpt(body, listOf("우회전"), maxChars = 80)
        assertTrue(excerpt.contains("우회전"))
        assertTrue(excerpt.length <= 84)
    }
}

/**
 * 🧭 귀로 듣는 길안내 (P19): the Korean wording, and the OSRM/Valhalla answers as routes.
 */
class TurnByTurnRouteTest {

    private val osrmJson = """
        {
          "code": "Ok",
          "routes": [{
            "distance": 1200.0,
            "duration": 900.0,
            "legs": [{
              "steps": [
                {"distance": 300.0, "name": "유천길", "maneuver": {"type": "depart", "modifier": "", "location": [128.0638, 35.0772]}},
                {"distance": 700.0, "name": "유천길", "maneuver": {"type": "turn", "modifier": "left", "location": [128.0660, 35.0725]}},
                {"distance": 200.0, "name": "사남로", "maneuver": {"type": "turn", "modifier": "right", "location": [128.0700, 35.0730]}},
                {"distance": 0.0, "name": "", "maneuver": {"type": "arrive", "modifier": "", "location": [128.0710, 35.0740]}}
              ]
            }]
          }]
        }
    """.trimIndent()

    @Test
    fun `osrm steps become korean maneuvers`() {
        val route = TurnByTurnRouter.parseOsrm(osrmJson, "사남면 우체국", NavTravelMode.WALK)
        assertNotNull(route)
        route!!
        assertEquals(3, route.maneuvers.size)
        assertEquals("좌회전", route.maneuvers[0].instruction)
        assertEquals("유천길", route.maneuvers[0].road)
        assertEquals(300.0, route.maneuvers[0].distanceToM, 0.001)
        assertEquals(900.0, route.maneuvers[0].remainingM, 0.001)
        assertEquals("우회전", route.maneuvers[1].instruction)
        assertEquals("목적지 도착", route.maneuvers[2].instruction)
        assertEquals(1200.0, route.totalDistanceM, 0.001)
        assertEquals(15, route.minutes)
        assertEquals("1.2킬로미터 · 약 15분", route.summary)
    }

    @Test
    fun `osrm error and empty routes are refused`() {
        assertNull(TurnByTurnRouter.parseOsrm("{\"code\":\"NoRoute\"}", "x", NavTravelMode.WALK))
        assertNull(TurnByTurnRouter.parseOsrm("{\"code\":\"Ok\",\"routes\":[]}", "x", NavTravelMode.WALK))
    }

    @Test
    fun `valhalla shapes decode into coordinates`() {
        // The reference polyline example (precision 5): (38.5,-120.2), (40.7,-120.95).
        val points = TurnByTurnRouter.decodePolyline("_p~iF~ps|U_ulLnnqC", precision = 5)
        assertEquals(2, points.size)
        assertEquals(38.5, points[0].lat, 0.000001)
        assertEquals(-120.2, points[0].lng, 0.000001)
        assertEquals(40.7, points[1].lat, 0.000001)
        assertEquals(-120.95, points[1].lng, 0.000001)
    }

    @Test
    fun `spoken text reads distance first`() {
        assertEquals("약 80미터 앞에서 우회전입니다.", NavInstructionText.spoken(80, "우회전"))
        assertEquals("약 80미터 앞에서 우회전입니다. 유천길 방향입니다.", NavInstructionText.spoken(80, "우회전", "유천길"))
        assertEquals("지금 좌회전하세요.", NavInstructionText.spoken(0, "좌회전"))
        assertEquals("80미터", NavInstructionText.distanceLabel(82.0))
        assertEquals("1.2킬로미터", NavInstructionText.distanceLabel(1234.0))
        assertEquals("목적지 부근에 도착했습니다.", NavInstructionText.ARRIVED)
    }

    @Test
    fun `maneuver wording covers the common turns`() {
        assertEquals("우회전", NavInstructionText.short("turn", "right"))
        assertEquals("조금 좌회전", NavInstructionText.short("turn", "slight left"))
        assertEquals("유턴", NavInstructionText.short("turn", "uturn"))
        assertEquals("직진", NavInstructionText.short("continue", "straight"))
        assertEquals("회전교차로 2번째 출구", NavInstructionText.short("roundabout", "", 2))
        assertEquals("목적지 도착", NavInstructionText.short("arrive", ""))
        assertEquals("↱", NavInstructionText.arrow("turn", "right"))
        assertEquals("🏁", NavInstructionText.arrow("arrive", ""))
    }

    @Test
    fun `typed coordinates are accepted in either order`() {
        val point = TurnByTurnRouter.parseCoordinates("35.0772, 128.0638")
        assertNotNull(point)
        assertEquals(35.0772, point!!.lat, 0.000001)
        assertEquals(128.0638, point.lng, 0.000001)
        assertNull(TurnByTurnRouter.parseCoordinates("사남면 우체국"))
    }
}
