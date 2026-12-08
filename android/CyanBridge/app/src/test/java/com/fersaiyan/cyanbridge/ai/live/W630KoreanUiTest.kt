package com.fersaiyan.cyanbridge.ai.live

import com.fersaiyan.cyanbridge.shared.ui.UiMessage
import com.fersaiyan.cyanbridge.shared.viewmodel.DialogButton
import com.fersaiyan.cyanbridge.shared.viewmodel.ScreenDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 남은 영어 UI 정리 (#2098): the Live screen turns the shared English status, indicator, clock and
 * start dialog into Korean, and leaves anything it does not know untouched.
 */
class W630KoreanUiTest {

    @Test
    fun `status details are shown in Korean`() {
        assertEquals("듣는 중", W630KoreanUi.line("Gemini Live is listening"))
        assertEquals("세션이 끝났습니다", W630KoreanUi.line("Stopped"))
        assertEquals("경과 1:23", W630KoreanUi.line("Session 1:23"))
        assertEquals("세션 없음", W630KoreanUi.line("Session not running"))
        assertEquals("마이크 권한이 필요합니다", W630KoreanUi.line("Microphone permission is required"))
        assertTrue(W630KoreanUi.line("Live quota exhausted. Please wait for quota reset or upgrade.").contains("한도"))
        // Already-Korean lines (the vision controller's own statuses) pass through unchanged.
        assertEquals("폰 카메라 Live: 휴대전화 카메라로 봅니다", W630KoreanUi.line("폰 카메라 Live: 휴대전화 카메라로 봅니다"))
        // A line this build does not know still shows instead of disappearing.
        assertEquals("Some new status", W630KoreanUi.line("Some new status"))
    }

    @Test
    fun `the indicator line becomes one Korean sentence`() {
        assertEquals(
            "🎤 마이크 켜짐 · 👁 안경 시야: 릴레이(서버가 키 보관)",
            W630KoreanUi.indicators("Microphone: on   Glasses vision: relay (server holds key)"),
        )
        assertEquals(
            "🎤 마이크 꺼짐 · 👁 안경 시야: 꺼짐",
            W630KoreanUi.indicators("Microphone: off   Glasses vision: off"),
        )
        assertEquals(
            "🎤 마이크 켜짐 · 👁 폰 카메라 Live: 휴대전화 카메라로 봅니다",
            W630KoreanUi.indicators("Microphone: on   폰 카메라 Live: 휴대전화 카메라로 봅니다"),
        )
    }

    @Test
    fun `the start dialog speaks Korean and keeps its buttons working`() {
        var continued = 0
        val dialog = ScreenDialog(
            title = "Gemini Live — Direct (personal key)",
            message = "Gemini Live uses your personal Gemini API key: ...",
            positive = DialogButton("Continue") { continued++ },
            negative = DialogButton("Cancel"),
        )
        val korean = W630KoreanUi.dialog(dialog)

        assertEquals("Gemini Live — 직접 연결(개인 키)", korean.title)
        assertTrue(korean.message!!.contains("개인 Gemini API 키"))
        assertEquals("계속", korean.positive!!.label)
        assertEquals("취소", korean.negative!!.label)
        // The button still does what it did.
        korean.positive!!.onClick!!.invoke()
        assertEquals(1, continued)
    }

    @Test
    fun `a dialog this screen does not own is left alone`() {
        val other = ScreenDialog(title = "Some other screen", message = "Body")
        assertEquals(other, W630KoreanUi.dialog(other))
    }

    @Test
    fun `a toast keeps its length flag`() {
        val message = W630KoreanUi.message(UiMessage("Microphone permission is required for Gemini Live", long = true))
        assertEquals("Gemini Live에는 마이크 권한이 필요합니다", message.text)
        assertTrue(message.long)
    }
}
