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
    /** Google AI Studio keys start with this prefix. */
    const val KEY_PREFIX = "AIza"

    /** Models offered on the Direct Gemini screen, fastest first. */
    val LIVE_MODELS: List<GeminiModelChoice> = listOf(
        GeminiModelChoice(
            id = "gemini-4-live",
            label = "Gemini 4 Live · 최저 지연",
            detail = "첫 음성까지 가장 빠름(3.8 Live 대비 3배 이상). 일상 대화·사진 질문에 권장.",
        ),
        GeminiModelChoice(
            id = "gemini-3.8-live",
            label = "Gemini 3.8 Live · 안정",
            detail = "GA 안정 버전. 4 Live에서 문제가 생길 때 대안.",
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
        AssistantPrefs.GeminiDirectSecrets.apiKey[context.applicationContext].trim()
    }.getOrDefault("")

    fun setApiKey(context: Context, key: String) {
        runCatching {
            AssistantPrefs.GeminiDirectSecrets.apiKey[context.applicationContext] = key.trim()
        }.onFailure { android.util.Log.w("GeminiDirect", "Could not store the key: ${it.javaClass.simpleName}") }
    }

    fun clearApiKey(context: Context) {
        runCatching {
            AssistantPrefs.GeminiDirectSecrets.apiKey[context.applicationContext] = ""
        }.onFailure { android.util.Log.w("GeminiDirect", "Could not clear the key: ${it.javaClass.simpleName}") }
    }

    /** True when the key looks like an AI Studio key; the network check is the real test. */
    fun isKeyPlausible(key: String): Boolean {
        val trimmed = key.trim()
        return trimmed.startsWith(KEY_PREFIX) && trimmed.length in 30..80 && trimmed.none(Char::isWhitespace)
    }

    /** A short identifying form for the UI: `AIza…4f9c`. Never the whole key. */
    fun maskedKey(context: Context): String {
        val key = apiKey(context)
        if (key.isBlank()) return ""
        return if (key.length <= 10) "$KEY_PREFIX…" else "${key.take(4)}…${key.takeLast(4)}"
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
        AssistantPrefs.GeminiDirect.liveModel[context.applicationContext].trim()
    }.getOrDefault("").ifBlank { LIVE_MODELS.first().id }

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
