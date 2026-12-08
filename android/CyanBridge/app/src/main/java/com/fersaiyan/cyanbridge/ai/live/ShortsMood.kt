package com.fersaiyan.cyanbridge.ai.live

/**
 * The narration tone `trigger_shorts_pipeline` can ask for (#1858): 📖 초서 uses `calm` (a 30-second
 * essay), 🌿 말없는 동행자 uses `cinematic` (a documentary/vlog of the scene), and a plain "쇼츠
 * 만들어 줘" without a mood keeps the old neutral draft.
 *
 * The tone changes the script Gemini writes (title, subtitles) and is recorded in `script.md` /
 * `shorts.json`, so the clip can be found by what it was meant to feel like.
 */
enum class ShortsMood(
    val id: String,
    /** The label shown in `script.md` and the tool answer. */
    val label: String,
    /** What the script writer is told. */
    val tone: String,
) {
    CALM(
        id = "calm",
        label = "차분한 에세이",
        tone = "차분한 1인칭 에세이 톤. 짧은 문장, 느린 호흡, 담담한 감정. 관찰한 것을 곱씹어 한 줄씩 남깁니다.",
    ),
    CINEMATIC(
        id = "cinematic",
        label = "시네마틱 다큐",
        tone = "현장감 있는 다큐멘터리·브이로그 톤. 장면의 소리와 분위기를 살리고, 관찰자 시점으로 지금 이 순간을 전합니다.",
    ),
    UPBEAT(
        id = "upbeat",
        label = "경쾌한 브이로그",
        tone = "밝고 경쾌한 브이로그 톤. 짧은 감탄과 리듬감 있는 문장.",
    ),
    WARM(
        id = "warm",
        label = "따뜻한 기록",
        tone = "따뜻한 일상 기록 톤. 다정하고 소박한 문장.",
    ),
    ;

    companion object {
        /** A blank or unknown mood is "no mood asked for", not an error. */
        fun fromIdOrNull(raw: String?): ShortsMood? {
            val clean = raw?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return null
            return values().firstOrNull { it.id == clean }
                ?: values().firstOrNull { it.label == raw?.trim() }
        }
    }
}
