package com.fersaiyan.cyanbridge.ai.live

import com.fersaiyan.cyanbridge.shared.ui.UiMessage
import com.fersaiyan.cyanbridge.shared.viewmodel.DialogButton
import com.fersaiyan.cyanbridge.shared.viewmodel.ScreenDialog

/**
 * The Live screen shows lines that the shared (`commonMain`) ViewModel and client still write in
 * English, because the iOS app uses the same strings. Rather than fork those strings, the W630 screen
 * passes everything through here on its way to the screen — status line, indicator line, elapsed
 * clock, start dialog and toasts (#2098 item 4: 남은 영어 UI 정리).
 *
 * Anything not in the tables is returned untouched, so a new message still shows (in English) instead
 * of disappearing.
 */
object W630KoreanUi {

    /** Exact sentences the Live route reports; keys are the English originals. */
    private val LINES: Map<String, String> = mapOf(
        "Stopped" to "세션이 끝났습니다",
        "Gemini Live is listening" to "듣는 중",
        "Connected; waiting for Gemini setup" to "연결됨 · 준비 중",
        "Audio route changed" to "오디오 경로를 바꿨습니다",
        "Waiting for network" to "네트워크를 기다리는 중",
        "Renewing the Live session" to "세션을 갱신하는 중",
        "Live session expired. Start a new session." to "세션이 만료되었습니다. 새 세션을 시작하세요.",
        "Live session renewal was unavailable. Start a new session." to "세션 갱신에 실패했습니다. 새 세션을 시작하세요.",
        "Live disconnected. Start a new session manually to continue." to "연결이 끊겼습니다. 새 세션을 시작하세요.",
        "Live quota exhausted. Please wait for quota reset or upgrade." to "사용 한도를 다 썼습니다. 한도 초기화를 기다리거나 유료 등급으로 바꾸세요.",
        "Gemini Live connection failed. Please try again." to "Gemini Live 연결에 실패했습니다. 다시 시도하세요.",
        "Live visual-input safety limit reached" to "이미지 안전 한도에 도달했습니다(음성은 계속됩니다)",
        "Microphone permission is required" to "마이크 권한이 필요합니다",
        "Session not running" to "세션 없음",
        "Receiving glasses AI photo" to "안경 AI 사진을 받는 중",
        "Image queued for Gemini Live" to "사진을 Gemini Live로 보냈습니다",
        "Live connection is not ready for an image" to "아직 사진을 보낼 수 없습니다",
        "Gemini was interrupted. Listening for you." to "Gemini 응답을 멈췄습니다. 듣는 중.",
        "Glasses vision: relay (server holds key)" to "안경 시야: 릴레이(서버가 키 보관)",
        "Glasses vision: waiting" to "안경 시야: 대기 중",
        "Glasses vision: preparing" to "안경 시야: 준비 중",
        "Glasses vision: off" to "안경 시야: 꺼짐",
        "Glasses vision: manual AI-photo queued" to "안경 시야: AI 사진 전송됨",
        "Glasses vision: image was not queued" to "안경 시야: 사진을 보내지 못함",
        "Glasses vision: starting live video; the newest frame goes to Gemini when you speak" to
            "안경 시야: 라이브 영상 시작 — 말할 때 최신 프레임을 보냅니다",
        "Glasses vision: live video not delivering frames yet" to "안경 시야: 아직 영상 프레임이 오지 않습니다",
        "Glasses vision: only the initial image; manual AI-photo button remains available" to
            "안경 시야: 처음 사진 한 장 + AI 사진 버튼",
        "Glasses vision: fresh stills on eligible speech turns" to "안경 시야: 말할 때마다 새 사진",
        "Glasses vision: manual still images" to "안경 시야: AI 사진 버튼으로 촬영",
        "Glasses vision: no compatible live camera source detected" to "안경 시야: 호환되는 카메라를 찾지 못했습니다",
        // toast texts
        "Microphone permission is required for Gemini Live" to "Gemini Live에는 마이크 권한이 필요합니다",
        "Notifications are off: Live will run only in the open preview. Use its Stop button." to
            "알림이 꺼져 있어 화면을 켜 둔 동안에만 Live가 동작합니다. 화면의 중지 버튼을 쓰세요.",
    )

    /** Prefix rewrites for lines that carry a value at the end. */
    private val PREFIXES: List<Pair<String, String>> = listOf(
        "Session " to "경과 ",
        "Glasses vision: " to "안경 시야: ",
    )

    /** One status or detail line in Korean. */
    fun line(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return text
        LINES[trimmed]?.let { return it }
        PREFIXES.forEach { (from, to) ->
            if (trimmed.startsWith(from)) return to + trimmed.removePrefix(from)
        }
        return text
    }

    /** `Session 1:23` → `경과 1:23`; `Session not running` → `세션 없음`. */
    fun elapsed(text: String): String = line(text)

    /**
     * `Microphone: on   Glasses vision: …` → `🎤 마이크 켜짐 · 👁 안경 시야: …`.
     * The vision half keeps whatever the controller last reported.
     */
    fun indicators(text: String): String {
        val on = text.contains("Microphone: on")
        // `Microphone: on   <vision status>`: the vision half is whatever the controller reported,
        // English ("Glasses vision: …") or already Korean ("폰 카메라 Live: …").
        val parts = text.split(Regex("\\s{2,}"), limit = 2)
        val vision = parts.getOrNull(1)?.trim().orEmpty()
        val mic = if (on) "🎤 마이크 켜짐" else "🎤 마이크 꺼짐"
        val eye = if (vision.isBlank()) "👁 안경 시야 대기" else "👁 ${line(vision)}"
        return "$mic · $eye"
    }

    /** A toast a shared screen asked for. */
    fun message(message: UiMessage): UiMessage = message.copy(text = line(message.text))

    /** The start dialog and the microphone prompt, in Korean; every other dialog is left alone. */
    fun dialog(dialog: ScreenDialog): ScreenDialog {
        val title = when (dialog.title) {
            "Gemini Live — Direct (personal key)" -> "Gemini Live — 직접 연결(개인 키)"
            "Gemini Live — Pro (direct)" -> "Gemini Live — Pro(직접 연결)"
            "Gemini Live — Free (relay)" -> "Gemini Live — 무료(릴레이)"
            else -> return dialog
        }
        val message = when {
            dialog.title.contains("Direct") ->
                "개인 Gemini API 키로 Gemini Live를 씁니다. 마이크와 안경 이미지는 이 휴대전화에서 Google로 곧바로 가고, " +
                    "사이언브리지 릴레이도 하루 25분 제한도 없습니다. 사용량은 내 AI Studio 키로 과금됩니다."
            dialog.title.contains("Pro") ->
                "Gemini Live(Pro)는 짧은 수명의 토큰과 GCP Vertex 유료 경로를 씁니다. 마이크는 그 토큰으로 Google에 " +
                    "직접 전송되고(기기에 API 키 없음), 안경 화면은 실시간으로 스트리밍됩니다."
            else ->
                "Gemini Live(무료)는 사이언브리지 서버를 거쳐 연결됩니다. Vercel이 Google API 키와 단기 토큰을 보관하며 " +
                    "선택한 음성과 이미지를 중계합니다. 이 기기에는 Google 자격 증명이 저장되지 않습니다."
        } + " 호환되는 스트리밍 안경은 시야 정보를 보탭니다. 다른 Pro 모델은 영향을 받지 않습니다."
        return dialog.copy(
            title = title,
            message = message,
            positive = dialog.positive?.let { DialogButton(button(it.label), it.onClick) },
            negative = dialog.negative?.let { DialogButton(button(it.label), it.onClick) },
            neutral = dialog.neutral?.let { DialogButton(button(it.label), it.onClick) },
        )
    }

    /** `Continue` / `Cancel` / `Stop` / `Skip` for a dialog button. */
    private fun button(label: String): String = when (label.trim()) {
        "Continue" -> "계속"
        "Cancel" -> "취소"
        "Stop" -> "중지"
        "Skip" -> "건너뛰기"
        "Start" -> "시작"
        "OK", "Ok" -> "확인"
        else -> label
    }
}
