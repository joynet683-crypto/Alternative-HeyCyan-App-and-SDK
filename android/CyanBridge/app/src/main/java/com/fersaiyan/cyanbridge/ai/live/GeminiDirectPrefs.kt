package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import com.fersaiyan.cyanbridge.shared.prefs.AssistantPrefs
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set

/**
 * The user's personal Gemini API key ("Direct Gemini Mode") and the models it drives.
 *
 * The key is kept in an EncryptedSharedPreferences file (Android Keystore, AES-256), is read only
 * to build a Google request, and is never written to a log, a diagnostic event or an export. Every
 * getter tolerates a missing or corrupt store: a key that cannot be read is treated as absent, so
 * the app falls back to the CyanBridge relay instead of crashing.
 */
object GeminiDirectPrefs {
    /**
     * Google AI Studio key prefixes. Since 2026-05-28 every new AI Studio key is an **auth key**
     * (`AQ.…`, about 53 characters); older **standard keys** (`AIza…`) keep working, so both are
     * accepted here. The prefix is only a quick plausibility check; the network answers the rest.
     */
    val KEY_PREFIXES: List<String> = listOf("AQ.", "AIza")

    private const val MIN_KEY_LENGTH = 20
    private const val MAX_KEY_LENGTH = 200

    /** `AQ.` for an auth key, `AIza` for a legacy standard key, else null. */
    fun prefixOf(key: String): String? {
        val trimmed = key.trim()
        return KEY_PREFIXES.firstOrNull { trimmed.startsWith(it) }
    }

    /**
     * Default Live model (2026-12-15, P23): the field test on the W630 showed 3.8 Live holds glasses
     * vision (it describes what the camera sees, including large objects) while 4 Live often does not,
     * even from the phone camera. Everything unset therefore reads as 3.8 Live.
     */
    const val DEFAULT_LIVE_MODEL = "gemini-3.8-live"

    /** The default before P23. A stored value nobody re-picked moves to [DEFAULT_LIVE_MODEL] once. */
    private const val LEGACY_DEFAULT_LIVE_MODEL = "gemini-4-live"

    /** Models offered on the Direct Gemini screen, the recommended one first. */
    val LIVE_MODELS: List<GeminiModelChoice> = listOf(
        GeminiModelChoice(
            id = DEFAULT_LIVE_MODEL,
            label = "Gemini 3.8 Live · 권장",
            detail = "W630 실기에서 안경·폰 카메라 화면을 실제로 읽는 기본 모델. 일상 대화·사진 질문에 권장.",
        ),
        GeminiModelChoice(
            id = "gemini-4-live",
            label = "Gemini 4 Live · 최저 지연",
            detail = "첫 음성은 가장 빠르지만, W630 실기에서 카메라 화면(큰 물건 포함)을 제대로 못 읽었습니다. 대화만 할 때의 대안.",
        ),
        GeminiModelChoice(
            id = "gemini-3.1-flash-live-preview",
            label = "Gemini 3.1 Flash Live · 미리보기",
            detail = "구형 미리보기 모델. 폴백용으로만 사용.",
        ),
    )

    val QUESTION_MODELS: List<GeminiModelChoice> = listOf(
        GeminiModelChoice(
            id = "gemini-3.5-flash-lite",
            label = "Gemini 3.5 Flash-Lite · 최저 지연",
            detail = "가장 빠르고 저렴. 한 장의 사진에 짧게 답하는 용도.",
        ),
        GeminiModelChoice(
            id = "gemini-3.8-flash",
            label = "Gemini 3.8 Flash · 정확도 우선",
            detail = "조금 느리지만 복잡한 사진·글자 판독에 강함.",
        ),
    )

    fun apiKey(context: Context): String = runCatching {
        normalizeKey(AssistantPrefs.GeminiDirectSecrets.apiKey[context.applicationContext])
    }.getOrDefault("")

    fun setApiKey(context: Context, key: String) {
        runCatching {
            AssistantPrefs.GeminiDirectSecrets.apiKey[context.applicationContext] = normalizeKey(key)
        }.onFailure { android.util.Log.w("GeminiDirect", "Could not store the key: ${it.javaClass.simpleName}") }
    }

    fun clearApiKey(context: Context) {
        runCatching {
            AssistantPrefs.GeminiDirectSecrets.apiKey[context.applicationContext] = ""
        }.onFailure { android.util.Log.w("GeminiDirect", "Could not clear the key: ${it.javaClass.simpleName}") }
    }

    /**
     * The pasted text as the key itself: trims, drops the quotes a copy can add, and removes the line
     * breaks that a note, a chat bubble or a wrapped terminal can leave inside the key. Keys never
     * contain whitespace, so nothing real is lost.
     */
    fun normalizeKey(raw: String): String =
        raw.trim()
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .filterNot(Char::isWhitespace)

    /** True when the key looks like an AI Studio key; the network check is the real test. */
    fun isKeyPlausible(key: String): Boolean {
        val trimmed = normalizeKey(key)
        if (prefixOf(trimmed) == null) return false
        // AI Studio's key list shows a shortened form (`AQ.…4f9c`, `AIza…4f9c`); that is not the key.
        if (trimmed.contains("…") || trimmed.contains("...")) return false
        if (trimmed.length !in MIN_KEY_LENGTH..MAX_KEY_LENGTH) return false
        // Keys are printable ASCII without spaces; anything else means a wrong paste (a Korean word,
        // a smart quote, a line of prose). The exact alphabet is Google's business, not ours.
        return trimmed.all { it.code in 0x21..0x7E }
    }

    /** A short identifying form for the UI: `AQ.…4f9c` or `AIza…4f9c`. Never the whole key. */
    fun maskedKey(context: Context): String {
        val key = apiKey(context)
        if (key.isBlank()) return ""
        val head = prefixOf(key) ?: key.take(4)
        return if (key.length <= head.length + 8) "$head…" else "$head…${key.takeLast(4)}"
    }

    fun hasKey(context: Context): Boolean = apiKey(context).isNotBlank()

    fun isEnabled(context: Context): Boolean =
        runCatching { AssistantPrefs.GeminiDirect.enabled[context.applicationContext] }.getOrDefault(false)

    fun setEnabled(context: Context, enabled: Boolean) {
        AssistantPrefs.GeminiDirect.enabled[context.applicationContext] = enabled
    }

    /** The switch is on and a key is stored: everything routes straight to Google. */
    fun isActive(context: Context): Boolean = isEnabled(context) && hasKey(context)

    fun liveModel(context: Context): String = runCatching {
        val appContext = context.applicationContext
        val stored = AssistantPrefs.GeminiDirect.liveModel[appContext].trim()
        // P23: 4 Live was the old default. Move a value nobody re-picked to 3.8 Live once; a later
        // manual 4 Live choice stays, because the one-shot flag is already written.
        if (stored == LEGACY_DEFAULT_LIVE_MODEL && !AssistantPrefs.GeminiDirect.liveModel38DefaultMigrated[appContext]) {
            AssistantPrefs.GeminiDirect.liveModel38DefaultMigrated[appContext] = true
            AssistantPrefs.GeminiDirect.liveModel[appContext] = DEFAULT_LIVE_MODEL
            return@runCatching DEFAULT_LIVE_MODEL
        }
        stored
    }.getOrDefault("").ifBlank { DEFAULT_LIVE_MODEL }

    fun setLiveModel(context: Context, model: String) {
        AssistantPrefs.GeminiDirect.liveModel[context.applicationContext] = model.trim()
    }

    fun questionModel(context: Context): String = runCatching {
        AssistantPrefs.GeminiDirect.questionModel[context.applicationContext].trim()
    }.getOrDefault("").ifBlank { QUESTION_MODELS.first().id }

    fun setQuestionModel(context: Context, model: String) {
        AssistantPrefs.GeminiDirect.questionModel[context.applicationContext] = model.trim()
    }

    fun voiceName(context: Context): String = runCatching {
        AssistantPrefs.GeminiDirect.voiceName[context.applicationContext].trim()
    }.getOrDefault("").ifBlank { "Kore" }

    fun setVoiceName(context: Context, voice: String) {
        AssistantPrefs.GeminiDirect.voiceName[context.applicationContext] = voice.trim()
    }

    fun recordTest(context: Context, model: String, setupMs: Long, firstAudioMs: Long) {
        val appContext = context.applicationContext
        AssistantPrefs.GeminiDirect.lastTestAtMs[appContext] = System.currentTimeMillis()
        AssistantPrefs.GeminiDirect.lastTestSetupMs[appContext] = setupMs
        AssistantPrefs.GeminiDirect.lastTestFirstAudioMs[appContext] = firstAudioMs
        AssistantPrefs.GeminiDirect.lastTestModel[appContext] = model
    }

    data class LastTest(
        val atMs: Long,
        val setupMs: Long,
        val firstAudioMs: Long,
        val model: String,
    )

    fun lastTest(context: Context): LastTest? {
        val appContext = context.applicationContext
        val at = runCatching { AssistantPrefs.GeminiDirect.lastTestAtMs[appContext] }.getOrDefault(0L)
        if (at <= 0L) return null
        return LastTest(
            atMs = at,
            setupMs = runCatching { AssistantPrefs.GeminiDirect.lastTestSetupMs[appContext] }.getOrDefault(0L),
            firstAudioMs = runCatching { AssistantPrefs.GeminiDirect.lastTestFirstAudioMs[appContext] }.getOrDefault(0L),
            model = runCatching { AssistantPrefs.GeminiDirect.lastTestModel[appContext] }.getOrDefault(""),
        )
    }

    /** Model id plus its two-way label, for pickers. */
    data class GeminiModelChoice(val id: String, val label: String, val detail: String)
}
