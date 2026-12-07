package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/**
 * "연결 테스트" for a personal Gemini API key: proves the key works and measures the real latency of
 * the two stages the user feels — Live setup (socket + config) and the first spoken audio — plus a
 * fast REST key check. Each stage is timed separately so a slow network can be told apart from a
 * wrong key, a wrong model, or an account/region restriction.
 *
 * Nothing here is logged with the key: only stages, status codes and durations are reported.
 */
internal class GeminiDirectConnectionTest(private val context: Context) {

    data class Outcome(
        val ok: Boolean,
        /** One short Korean line for the screen. */
        val message: String,
        val keyCheckMs: Long = 0L,
        val setupMs: Long = 0L,
        /** 0 when the model accepted the session but produced no audio within the timeout. */
        val firstAudioMs: Long = 0L,
        val model: String = "",
        val httpStatus: Int = 0,
    ) {
        val detail: String
            get() = buildList {
                if (keyCheckMs > 0) add("키 확인 ${keyCheckMs}ms")
                if (setupMs > 0) add("Live 준비 ${setupMs}ms")
                if (firstAudioMs > 0) add("첫 음성 ${firstAudioMs}ms")
            }.joinToString(" · ")
    }

    private val appContext = context.applicationContext

    suspend fun run(): Outcome = withContext(Dispatchers.IO) {
        val key = GeminiDirectPrefs.apiKey(appContext)
        if (!GeminiDirectPrefs.isKeyPlausible(key)) {
            return@withContext Outcome(
                ok = false,
                message = "키가 없거나 형식이 올바르지 않습니다. AI Studio에서 발급한 AIza… 또는 AQ.… 키를 붙여넣으세요.",
            )
        }
        val model = GeminiDirectPrefs.liveModel(appContext)
        val language = liveLanguageTag(appContext)

        val keyCheck = checkKey(key, model)
        if (keyCheck != null) return@withContext keyCheck

        probeLive(key, model, language)
    }

    /** GET models/{id}: validates the key, the model and the project's access in one cheap call. */
    private fun checkKey(key: String, model: String): Outcome? {
        val http = GeminiLiveHttp.client(appContext)
        val started = System.currentTimeMillis()
        val request = Request.Builder()
            .url(GeminiDirectHost.modelUrl(model))
            .header(GeminiDirectHost.API_KEY_HEADER, key)
            .get()
            .build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                val elapsed = System.currentTimeMillis() - started
                if (response.isSuccessful) return null
                val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                val serverMessage = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() }
                Outcome(
                    ok = false,
                    message = describeHttpFailure(response.code, serverMessage, model),
                    keyCheckMs = elapsed,
                    model = model,
                    httpStatus = response.code,
                )
            }
                // A body is only read on failure; a successful response needs nothing further.
        }.getOrElse { error ->
            Outcome(
                ok = false,
                message = "Google에 연결하지 못했습니다: ${error.javaClass.simpleName}. 네트워크를 확인하세요.",
                keyCheckMs = System.currentTimeMillis() - started,
                model = model,
            )
        }
    }

    private fun describeHttpFailure(code: Int, serverMessage: String?, model: String): String = when (code) {
        400 -> "키가 유효하지 않습니다 (HTTP 400). AI Studio에서 키를 다시 확인하세요."
        401, 403 -> "키가 거부되었습니다 (HTTP $code)." +
            (serverMessage?.take(160)?.let { " $it" } ?: " 키에 Gemini API 권한이 있는지 확인하세요.")
        404 -> "이 모델($model)을 이 키로 쓸 수 없습니다 (HTTP 404). 다른 Live 모델을 선택해 보세요."
        429 -> "요청 한도를 초과했습니다 (HTTP 429). 잠시 후 다시 시도하세요."
        in 500..599 -> "Google 서버 오류 (HTTP $code). 잠시 후 다시 시도하세요."
        else -> "HTTP $code" + (serverMessage?.take(160)?.let { " · $it" } ?: "")
    }

    /**
     * Opens the same WebSocket a session opens, waits for `setupComplete`, then sends one short text
     * turn and times the first audio chunk: the true "time to first audio" of this phone, network,
     * key and model.
     */
    private fun probeLive(key: String, model: String, language: String): Outcome {
        val config = DirectGeminiLiveTokenProvider.directConfig(appContext, model, key, language)
        val http: OkHttpClient = GeminiLiveHttp.client(appContext)
        val started = System.currentTimeMillis()
        val setupMs = AtomicLong(0L)
        val firstAudioMs = AtomicLong(0L)
        var failure: String? = null
        var httpStatus = 0
        val setupDone = CountDownLatch(1)

        val request = GeminiLiveProtocol.buildConnectRequest(config, visionReportId = "probe") { language }
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val setup = GeminiLiveProtocol.buildSetup(
                    config = config,
                    sessionResumptionHandle = null,
                    language = language,
                    imagePrompt = "Describe what you can see.",
                    systemPrompt = PROBE_SYSTEM_PROMPT,
                    tools = emptyList(),
                    storedSystemPrompt = { PROBE_SYSTEM_PROMPT },
                )
                webSocket.send(setup.json)
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(webSocket, text)

            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = handle(webSocket, bytes.utf8())

            private fun handle(webSocket: WebSocket, raw: String) {
                val events = GeminiLiveProtocol.parseServerMessage(raw) ?: return
                for (event in events) {
                    when (event) {
                        GeminiLiveServerEvent.SetupComplete -> {
                            if (setupMs.compareAndSet(0L, System.currentTimeMillis() - started)) {
                                setupDone.countDown()
                                webSocket.send(GeminiLiveProtocol.buildClientTextTurn(PROBE_PROMPT))
                            }
                        }
                        is GeminiLiveServerEvent.ModelAudio -> {
                            firstAudioMs.compareAndSet(0L, System.currentTimeMillis() - started)
                        }
                        is GeminiLiveServerEvent.Error -> {
                            failure = "Google이 세션을 거부했습니다. 키와 모델을 확인하세요."
                            setupDone.countDown()
                        }
                        else -> Unit
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                httpStatus = response?.code ?: 0
                failure = when (val code = response?.code) {
                    null -> "Live 연결 실패: ${t.javaClass.simpleName} (${t.message?.take(80) ?: "network"})"
                    401, 403 -> "키가 거부되었습니다 (HTTP $code)."
                    else -> "Live 연결 실패 (HTTP $code)."
                }
                setupDone.countDown()
            }
        }

        val socket = http.newWebSocket(request, listener)
        try {
            scenario@ while (true) {
                val configured = setupDone.await(SETUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                if (!configured) {
                    failure = failure ?: "Live 준비 시간이 초과되었습니다 (${SETUP_TIMEOUT_MS / 1000}초)."
                    break@scenario
                }
                // After setup, wait for the first audio chunk of the probe prompt.
                val deadline = System.currentTimeMillis() + AUDIO_TIMEOUT_MS
                while (firstAudioMs.get() == 0L && System.currentTimeMillis() < deadline) {
                    if (failure != null) break
                    Thread.sleep(40)
                }
                break@scenario
            }
        } finally {
            runCatching { socket.close(1000, "test_done") }
        }

        val setup = setupMs.get()
        val audio = firstAudioMs.get()
        if (setup == 0L) {
            return Outcome(
                ok = false,
                message = failure ?: "Live 세션을 열지 못했습니다.",
                model = model,
                httpStatus = httpStatus,
            )
        }
        val message = when {
            failure != null && audio == 0L -> "Live 준비는 성공(${setup}ms)했지만 첫 음성을 받지 못했습니다. ${failure}"
            audio == 0L -> "Live 준비 성공(${setup}ms). 첫 음성은 ${AUDIO_TIMEOUT_MS / 1000}초 안에 오지 않았습니다(모델이 응답을 생략했을 수 있음)."
            else -> "연결 성공 · 첫 음성까지 ${audio}ms"
        }
        Log.i(
            "GeminiDirect",
            "Connection test model=$model setupMs=$setup firstAudioMs=$audio ok=${setup > 0 && audio > 0}",
        )
        if (setup > 0) GeminiDirectPrefs.recordTest(appContext, model, setup, audio)
        return Outcome(
            ok = setup > 0 && audio > 0,
            message = message,
            setupMs = setup,
            firstAudioMs = audio,
            model = model,
            httpStatus = httpStatus,
        )
    }

    private companion object {
        const val PROBE_PROMPT = "안녕하세요. 한 문장으로 짧게 인사해 주세요."
        const val PROBE_SYSTEM_PROMPT =
            "You are testing a live voice connection. Answer the user's greeting in one short sentence in Korean."
        const val SETUP_TIMEOUT_MS = 15_000L
        const val AUDIO_TIMEOUT_MS = 10_000L
    }
}
