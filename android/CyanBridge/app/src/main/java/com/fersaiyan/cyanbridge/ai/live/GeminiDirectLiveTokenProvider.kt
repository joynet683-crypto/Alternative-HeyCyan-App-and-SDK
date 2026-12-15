package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import com.fersaiyan.cyanbridge.ui.localization.AppLanguagePreferences
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Where a personal Gemini API key talks to Google. One place, so the host and the auth header stay consistent. */
internal object GeminiDirectHost {
    const val REST_BASE = "https://generativelanguage.googleapis.com/v1beta"
    const val LIVE_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    /**
     * The header Google reads a Gemini API key from. Both key kinds travel here: the auth keys AI
     * Studio issues since 2026-05-28 (`AQ.…`) and the older standard keys (`AIza…`). The key never
     * goes into a URL, so it cannot end up in a log, a diagnostic line or a redirect.
     */
    const val API_KEY_HEADER = "x-goog-api-key"

    /** `models/…` as the API expects it in a setup frame. */
    fun qualifiedModel(id: String): String {
        val clean = id.trim().ifBlank { GeminiDirectPrefs.DEFAULT_LIVE_MODEL }
        return if (clean.startsWith("models/")) clean else "models/$clean"
    }

    /**
     * The API-key-authenticated Live WebSocket, without the key: [GeminiLiveProtocol.buildConnectRequest]
     * sets [API_KEY_HEADER] from [LiveTokenConfig.apiKey] on the upgrade request instead.
     */
    fun liveUrl(): String = LIVE_ENDPOINT

    /** A cheap single-model lookup on the same host: validates the key and warms DNS + TLS for the socket. */
    fun modelUrl(modelId: String): String =
        "$REST_BASE/models/${qualifiedModel(modelId).removePrefix("models/")}"

    /** The models list, used only to warm DNS + TLS: it costs no tokens. */
    fun modelsUrl(pageSize: Int = 1): String = "$REST_BASE/models?pageSize=$pageSize"
}

/**
 * The personal-key Live session: no relay token, no window, no daily limit.
 *
 * [LiveTokenConfig.renewable] is still true so the client's existing `goAway` handling rotates the
 * socket the moment Google asks for it: the "renewal" is a fresh local config (the key never
 * expires), so a rotation costs one local object, not a relay round trip. Keeping the switch on
 * therefore never hits the CyanBridge 25-minute Free limit or a Pro reservation.
 */
class DirectGeminiLiveTokenProvider(
    private val appContext: Context,
) : GeminiLiveTokenProvider {
    private val context = appContext.applicationContext

    override suspend fun requestToken(
        language: String,
        imagePrompt: String,
        tools: List<String>,
        renewal: LiveTokenRenewal?,
    ): LiveTokenConfig = withContext(Dispatchers.IO) {
        val key = GeminiDirectPrefs.apiKey(context)
        check(GeminiDirectPrefs.isKeyPlausible(key)) {
            "Personal Gemini API key is missing. Open Settings → Gemini direct."
        }
        // Warm DNS + TLS on the same host so the socket's handshake reuses a live connection's session.
        GeminiDirectWarmup.warm(context)
        val model = GeminiDirectPrefs.liveModel(context)
        if (renewal != null) {
            Log.i(TAG, "Rotating the direct Live socket on the personal key model=$model reason=${renewal.connectError ?: "window"}")
        }
        directConfig(context, model, key, language)
    }

    companion object {
        private const val TAG = "GeminiDirect"

        /** How long a personal-key session may run before the client rotates it (Google closes it far earlier). */
        private const val SESSION_CONFIG_TTL_MS = 8L * 60L * 60L * 1000L

        /** Visual token budget per glasses frame: MEDIUM keeps product labels readable at ~1/4 of HIGH's tokens. */
        private const val MEDIA_RESOLUTION = "MEDIA_RESOLUTION_MEDIUM"

        fun directConfig(context: Context, modelId: String, apiKey: String, language: String): LiveTokenConfig {
            val tag = language.trim().ifBlank { "ko" }
            val korean = tag.lowercase(Locale.ROOT).startsWith("ko")
            return LiveTokenConfig(
                token = "",
                model = GeminiDirectHost.qualifiedModel(modelId),
                websocketUrl = GeminiDirectHost.liveUrl(),
                expiresAtMs = System.currentTimeMillis() + SESSION_CONFIG_TTL_MS,
                reservationId = "direct",
                // No Authorization header: the key itself rides in x-goog-api-key (buildConnectRequest), which
                // is where Google reads an AQ. auth key as well as an AIza standard key.
                authorizationHeader = null,
                apiKey = apiKey.trim(),
                setupJson = null,
                economy = false,
                freeTier = false,
                mode = "direct",
                renewable = true,
                maxImagesPerSession = 0,
                voiceName = if (korean) GeminiDirectPrefs.voiceName(context) else null,
                languageCode = languageCode(tag),
                mediaResolution = MEDIA_RESOLUTION,
            )
        }

        /** A BCP-47 locale the Live speech config accepts, or null when the tag is not one. */
        private fun languageCode(tag: String): String? =
            tag.takeIf { it.matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})?")) }
    }
}

/**
 * Which token provider a Live session uses: the personal key when Direct Gemini Mode is on, else the
 * debug endpoint (debug builds only), else null — the default CyanBridge relay.
 */
object GeminiLiveTokenRouter {
    fun providerFor(context: Context): GeminiLiveTokenProvider? = when {
        GeminiDirectPrefs.isActive(context) -> DirectGeminiLiveTokenProvider(context.applicationContext)
        else -> GeminiLiveDebugEndpoint.tokenProvider(context)
    }
}

/**
 * Pre-warms the DNS lookup and TLS handshake for generativelanguage.googleapis.com through the same
 * OkHttp client the Live socket uses, so a session's first socket does not pay for both. A cheap
 * models lookup that costs no tokens; throttled and fire-and-forget.
 */
internal object GeminiDirectWarmup {
    private const val MIN_INTERVAL_MS = 90_000L
    @Volatile private var lastStartedAtMs = 0L
    @Volatile private var inFlight = false

    fun warm(context: Context, http: OkHttpClient = GeminiLiveHttp.client(context)) {
        if (!GeminiDirectPrefs.isActive(context)) return
        val key = GeminiDirectPrefs.apiKey(context)
        if (!GeminiDirectPrefs.isKeyPlausible(key)) return
        val now = System.currentTimeMillis()
        if (inFlight || now - lastStartedAtMs < MIN_INTERVAL_MS) return
        synchronized(this) {
            if (inFlight || now - lastStartedAtMs < MIN_INTERVAL_MS) return
            inFlight = true
            lastStartedAtMs = now
        }
        val request = Request.Builder()
            .url(GeminiDirectHost.modelsUrl())
            .header(GeminiDirectHost.API_KEY_HEADER, key)
            .get()
            .build()
        runCatching {
            http.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    inFlight = false
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                    inFlight = false
                }
            })
        }.onFailure {
            inFlight = false
            Log.d("GeminiDirect", "Warmup skipped: ${it.javaClass.simpleName}")
        }
    }
}

/** The language tag a direct session speaks in (the app language, else the device's). */
internal fun liveLanguageTag(context: Context): String =
    AppLanguagePreferences.selected(context).languageTag.ifBlank { Locale.getDefault().toLanguageTag() }
