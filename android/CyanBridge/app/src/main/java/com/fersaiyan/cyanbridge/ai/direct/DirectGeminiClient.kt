package com.fersaiyan.cyanbridge.ai.direct

import android.content.Context
import android.util.Base64
import android.util.Log
import com.fersaiyan.cyanbridge.agent.ProSubscriptionAiPrefs
import com.fersaiyan.cyanbridge.ai.live.GeminiDirectHost
import com.fersaiyan.cyanbridge.ai.live.GeminiDirectPrefs
import com.fersaiyan.cyanbridge.ai.live.GeminiLiveHttp
import com.fersaiyan.cyanbridge.shared.ai.CliRelayBackend
import com.fersaiyan.cyanbridge.shared.ai.RelayTurn
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * One-shot photo and text questions straight to Google with the personal API key (Direct Gemini
 * Mode): the same questions the relay's `/image-query` and `/voice-query` answer, without the relay
 * hop. Answers stream as SSE fragments so the existing sentence-by-sentence speech playback starts
 * on the first sentence.
 *
 * Only called while [GeminiDirectPrefs.isActive] is true; otherwise the relay path stays in charge.
 */
object DirectGeminiClient {

    private const val TAG = "GeminiDirect"
    private const val DEFAULT_MAX_OUTPUT_TOKENS = 700
    private const val MAX_ANALYZE_IMAGES = 10

    /** One inline audio part is accepted up to roughly 20 MB; a longer recording needs the Files API. */
    private const val MAX_AUDIO_BYTES = 19 * 1024 * 1024

    /** A long generated document (변형문제·단어장·주간 리포트) may carry more than a spoken answer. */
    private const val MAX_PROMPT_CHARS = 24_000

    /** The relay backend the caller asked for, if any; a non-Gemini backend keeps its own path. */
    fun shouldHandle(context: Context, backendOverride: CliRelayBackend?): Boolean =
        GeminiDirectPrefs.isActive(context) &&
            (backendOverride == null || backendOverride == CliRelayBackend.GEMINI)

    /** A text question (already transcribed on the device), answered by the direct question model. */
    suspend fun text(
        context: Context,
        prompt: String,
        modelOverride: String? = null,
        onDelta: ((String) -> Unit)? = null,
        /** Replaces the stored assistant prompt, e.g. for the interpreter's structured summary. */
        systemInstruction: String? = null,
        /** Overrides the short-spoken-answer budget for a longer written answer (🎓 과외 노트). */
        maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS,
        temperature: Double = 0.35,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val key = requireKey(context)
            val parts = JSONArray().put(JSONObject().put("text", prompt.take(MAX_PROMPT_CHARS)))
            stream(
                context = context,
                apiKey = key,
                model = resolveModel(context, modelOverride),
                body = requestBody(
                    context = context,
                    parts = parts,
                    history = emptyList(),
                    maxOutputTokens = maxOutputTokens,
                    systemInstruction = systemInstruction,
                    temperature = temperature,
                ),
                onDelta = onDelta,
            )
        }
    }

    /**
     * A photo question: the JPEG, the optional spoken question recording, the prompt and the
     * caller's extra instructions, in one `generateContent` request.
     */
    suspend fun image(
        context: Context,
        imagePath: String,
        prompt: String?,
        audioPath: String? = null,
        spokenQuestion: Boolean = false,
        systemContext: String? = null,
        turnNote: String? = null,
        history: List<RelayTurn> = emptyList(),
        modelOverride: String? = null,
        onDelta: ((String) -> Unit)? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val key = requireKey(context)
            val image = File(imagePath)
            require(image.isFile && image.length() > 0L) { "Photo file is missing" }
            val parts = JSONArray()
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", imageMimeType(image.name))
                        .put("data", encode(image.readBytes())),
                ),
            )
            audioPath?.takeIf { it.isNotBlank() }?.let { path ->
                val audio = File(path)
                if (audio.isFile && audio.length() > 0L) {
                    parts.put(
                        JSONObject().put(
                            "inlineData",
                            JSONObject()
                                .put("mimeType", audioMimeType(audio.name))
                                .put("data", encode(audio.readBytes())),
                        ),
                    )
                }
            }
            val instruction = buildList {
                turnNote?.takeIf { it.isNotBlank() }?.let { add(it) }
                systemContext?.takeIf { it.isNotBlank() }?.let { add(it) }
                prompt?.takeIf { it.isNotBlank() }?.let { add(it) }
                if (isEmpty()) {
                    add(
                        if (spokenQuestion) "Answer the spoken question about this photo briefly."
                        else "Describe this photo and answer any question about it briefly.",
                    )
                }
            }.joinToString("\n\n")
            parts.put(JSONObject().put("text", instruction.take(8_000)))
            stream(
                context = context,
                apiKey = key,
                model = resolveModel(context, modelOverride),
                body = requestBody(context, parts, history = history, maxOutputTokens = DEFAULT_MAX_OUTPUT_TOKENS),
                onDelta = onDelta,
            )
        }
    }

    /**
     * A question about several photos at once (the Shorts script writer): every JPEG travels as one
     * `inlineData` part, the instruction comes last, and the answer is collected as a whole. Uses the
     * same key, host and SSE stream as [image]; the caller decides what to do with unreadable text.
     */
    suspend fun analyze(
        context: Context,
        prompt: String,
        images: List<ByteArray>,
        mimeType: String = "image/jpeg",
        systemInstruction: String? = null,
        maxOutputTokens: Int = 1_200,
        modelOverride: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val key = requireKey(context)
            require(images.isNotEmpty()) { "No image to analyze" }
            val parts = JSONArray()
            images.take(MAX_ANALYZE_IMAGES).forEach { jpeg ->
                if (jpeg.isEmpty()) return@forEach
                parts.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", mimeType)
                            .put("data", encode(jpeg)),
                    ),
                )
            }
            parts.put(JSONObject().put("text", prompt.take(8_000)))
            stream(
                context = context,
                apiKey = key,
                model = resolveModel(context, modelOverride),
                body = requestBody(
                    context = context,
                    parts = parts,
                    history = emptyList(),
                    maxOutputTokens = maxOutputTokens,
                    systemInstruction = systemInstruction,
                ),
                onDelta = null,
                callTimeoutSec = 120,
            )
        }
    }

    /**
     * A question about one audio file (🎙️ 녹음 파일 요약, v5): the file travels as one `inlineData` part
     * and the instruction comes last, on the same key, host and SSE stream as [analyze]. Google accepts
     * an `audio` MIME inline up to about 20 MB, so a meeting recording fits without the Files API.
     */
    suspend fun analyzeAudio(
        context: Context,
        prompt: String,
        audio: ByteArray,
        mimeType: String = "audio/mp4",
        systemInstruction: String? = null,
        maxOutputTokens: Int = 2_000,
        modelOverride: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val key = requireKey(context)
            require(audio.isNotEmpty()) { "No audio to analyze" }
            require(audio.size <= MAX_AUDIO_BYTES) { "Audio file is too large for one request" }
            val parts = JSONArray()
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", mimeType)
                        .put("data", encode(audio)),
                ),
            )
            parts.put(JSONObject().put("text", prompt.take(8_000)))
            stream(
                context = context,
                apiKey = key,
                model = resolveModel(context, modelOverride),
                body = requestBody(
                    context = context,
                    parts = parts,
                    history = emptyList(),
                    maxOutputTokens = maxOutputTokens,
                    systemInstruction = systemInstruction,
                ),
                onDelta = null,
                callTimeoutSec = 180,
            )
        }
    }

    /** The MIME type for a picked recording, from its file name. */
    fun audioMimeTypeOf(name: String): String = audioMimeType(name)

    private fun requireKey(context: Context): String {
        val key = GeminiDirectPrefs.apiKey(context)
        check(GeminiDirectPrefs.isKeyPlausible(key)) { "Personal Gemini API key is not set" }
        return key
    }

    /** A concrete direct model id: a plain Gemini id from the caller, else the screen's choice. */
    private fun resolveModel(context: Context, override: String?): String {
        val requested = override?.trim().orEmpty()
        val plain = requested.takeIf {
            it.startsWith("gemini") && !it.contains("/") && it.matches(Regex("[A-Za-z0-9.-]+"))
        }
        return plain ?: GeminiDirectPrefs.questionModel(context)
    }

    private fun requestBody(
        context: Context,
        parts: JSONArray,
        history: List<RelayTurn>,
        maxOutputTokens: Int,
        systemInstruction: String? = null,
        temperature: Double = 0.35,
    ): String {
        val root = JSONObject()
        (systemInstruction?.trim()?.takeIf { it.isNotBlank() } ?: systemPrompt(context))?.let { prompt ->
            root.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))),
            )
        }
        val contents = JSONArray()
        history.takeLast(12).forEach { turn ->
            if (turn.text.isBlank()) return@forEach
            contents.put(
                JSONObject()
                    .put("role", if (turn.fromUser) "user" else "model")
                    .put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", turn.text.take(2_000))),
                    ),
            )
        }
        contents.put(JSONObject().put("role", "user").put("parts", parts))
        root.put("contents", contents)
        root.put(
            "generationConfig",
            JSONObject()
                // A spoken answer wants the shortest useful sentence, not a sampled essay.
                .put("temperature", temperature)
                .put("maxOutputTokens", maxOutputTokens),
        )
        return root.toString()
    }

    private fun systemPrompt(context: Context): String? {
        val stored = runCatching { ProSubscriptionAiPrefs.getSystemPrompt(context) }.getOrDefault("").trim()
        if (stored.isNotBlank()) return stored.take(4_000)
        return "You are the assistant of smart glasses used hands-free. Answer in the language the user " +
            "wrote or spoke in. Give the most useful answer first in one clear sentence, then stop when the " +
            "request is answered; usually 1-3 short sentences. No filler, no preamble, no lists unless asked."
    }

    /**
     * POST `:streamGenerateContent?alt=sse`, decoding each `data:` JSON and passing its text on.
     * Returns the whole answer. A non-2xx response becomes a failure with Google's own message.
     */
    private fun stream(
        context: Context,
        apiKey: String,
        model: String,
        body: String,
        onDelta: ((String) -> Unit)?,
        callTimeoutSec: Long = 90,
    ): String {
        val url = "${GeminiDirectHost.REST_BASE}/models/$model:streamGenerateContent?alt=sse"
        val request = Request.Builder()
            .url(url)
            .header(GeminiDirectHost.API_KEY_HEADER, apiKey)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val client: OkHttpClient = GeminiLiveHttp.client(context).newBuilder()
            // The Live client reads with no timeout (a live socket is never "idle"); a question must end.
            .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(callTimeoutSec, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val started = System.currentTimeMillis()
        var firstFragmentAt = 0L
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val raw = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                throw IOException("Gemini ${response.code}: ${errorMessage(raw)}")
            }
            val source = response.body?.source() ?: throw IOException("Gemini returned no body")
            val answer = StringBuilder()
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") continue
                val fragment = textOf(payload)
                if (fragment.isEmpty()) continue
                if (firstFragmentAt == 0L) {
                    firstFragmentAt = System.currentTimeMillis()
                    Log.i(TAG, "Question first token ${firstFragmentAt - started}ms model=$model")
                }
                answer.append(fragment)
                onDelta?.invoke(fragment)
            }
            val reply = answer.toString().trim()
            if (reply.isEmpty()) throw IOException("Gemini returned an empty answer")
            Log.i(TAG, "Question answered chars=${reply.length} totalMs=${System.currentTimeMillis() - started}")
            return reply
        }
    }

    /** The visible text of one SSE response; thought parts and function calls are skipped. */
    private fun textOf(payload: String): String {
        val response = runCatching { JSONObject(payload) }.getOrNull() ?: return ""
        val candidates = response.optJSONArray("candidates") ?: return ""
        val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val text = StringBuilder()
        for (index in 0 until parts.length()) {
            val part = parts.optJSONObject(index) ?: continue
            if (part.optBoolean("thought", false)) continue
            part.optString("text").takeIf { it.isNotEmpty() }?.let { text.append(it) }
        }
        return text.toString()
    }

    private fun errorMessage(raw: String): String {
        val message = runCatching {
            JSONObject(raw).optJSONObject("error")?.optString("message")
        }.getOrNull()
        return message?.take(200)?.takeIf { it.isNotBlank() } ?: raw.take(200).ifBlank { "unknown error" }
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun imageMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "heic", "heif" -> "image/heic"
        else -> "image/jpeg"
    }

    private fun audioMimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "wav" -> "audio/wav"
        "mp3" -> "audio/mp3"
        "ogg", "opus" -> "audio/ogg"
        "aac" -> "audio/aac"
        "3gp" -> "audio/3gpp"
        else -> "audio/mp4"
    }
}
