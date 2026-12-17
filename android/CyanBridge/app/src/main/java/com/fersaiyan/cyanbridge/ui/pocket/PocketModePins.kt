package com.fersaiyan.cyanbridge.ui.pocket

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * ⭐ TOP 3 상단 고정 & ➕ 나만의 커스텀 모드 (v5, 2026-12-17).
 *
 * Two small stores behind the pocket home:
 *
 * - **pins**: up to [MAX_PINS] mode keys the user starred, kept in SharedPreferences and shown as large
 *   one-tap cards at the top of the home. A key is a built-in tile's [PocketMode] key
 *   (`SPEAKING_COACH`, `screen_share`, …) or `custom:<id>`.
 * - **custom modes**: the user's own name, emoji and role prompt (`id` is a timestamp string), stored as
 *   JSON. Tapping such a tile starts Gemini Live with that prompt as the opening turn.
 *
 * Nothing here needs a permission or a network call: it is the user's own configuration on their phone.
 */
object PocketModePins {
    /** How many modes the home keeps at the top. */
    const val MAX_PINS = 3

    private const val PREFS = "pocket_modes"
    private const val KEY_PINS = "pinned_mode_keys"
    private const val KEY_CUSTOM = "custom_modes_json"

    /** One user-made mode: what the tile shows and the role the session is given. */
    data class CustomMode(
        val id: String,
        val emoji: String,
        val title: String,
        val prompt: String,
    ) {
        /** The pin key used by [pinnedKeys]. */
        val key: String get() = "$CUSTOM_PREFIX$id"
    }

    const val CUSTOM_PREFIX = "custom:"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The pinned keys, in the order the user starred them (never more than [MAX_PINS]). */
    fun pinnedKeys(context: Context): List<String> =
        prefs(context).getString(KEY_PINS, "")
            .orEmpty()
            .split('\u0001')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_PINS)

    /**
     * Stars or unstars [key]. Adding a fourth pin is refused (the user's oldest pin stays), the same
     * rule the Live screen's 📌 즐겨찾기 uses.
     */
    fun togglePin(context: Context, key: String): List<String> {
        val current = pinnedKeys(context)
        val next = when {
            key.isBlank() -> current
            key in current -> current - key
            current.size >= MAX_PINS -> current
            else -> current + key
        }
        prefs(context).edit().putString(KEY_PINS, next.joinToString("\u0001")).apply()
        return next
    }

    /** The custom modes, newest last. */
    fun customModes(context: Context): List<CustomMode> {
        val raw = prefs(context).getString(KEY_CUSTOM, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val row = array.optJSONObject(index) ?: return@mapNotNull null
                val title = row.optString("title").trim()
                if (title.isBlank()) return@mapNotNull null
                CustomMode(
                    id = row.optString("id").ifBlank { title.hashCode().toString() },
                    emoji = row.optString("emoji").trim().ifBlank { "✨" },
                    title = title,
                    prompt = row.optString("prompt").trim(),
                )
            }
        }.getOrDefault(emptyList())
    }

    /** Adds or replaces (same [CustomMode.id]) one custom mode. */
    fun saveCustom(context: Context, mode: CustomMode): List<CustomMode> {
        val next = customModes(context).filterNot { it.id == mode.id } + mode
        writeCustom(context, next)
        return next
    }

    /** Removes one custom mode and its pin. */
    fun deleteCustom(context: Context, id: String): List<CustomMode> {
        val next = customModes(context).filterNot { it.id == id }
        writeCustom(context, next)
        val pins = pinnedKeys(context).filterNot { it == "$CUSTOM_PREFIX$id" }
        prefs(context).edit().putString(KEY_PINS, pins.joinToString("\u0001")).apply()
        return next
    }

    /** The opening turn a custom mode's session receives. */
    fun openingPrompt(mode: CustomMode): String = buildString {
        append("[나의 커스텀 모드 · ${mode.title}] 지금부터 아래 역할을 맡아 주세요. 이 지시에는 답하지 말고 ")
        append("다음 사용자 발화부터 따르십시오. 한국어로 짧고 분명하게 답하세요.\n")
        append(mode.prompt.trim().ifBlank { "사용자가 말하는 대로 돕는 나만의 비서입니다." })
    }

    private fun writeCustom(context: Context, modes: List<CustomMode>) {
        val array = JSONArray()
        modes.forEach { mode ->
            array.put(
                JSONObject()
                    .put("id", mode.id)
                    .put("emoji", mode.emoji)
                    .put("title", mode.title)
                    .put("prompt", mode.prompt),
            )
        }
        prefs(context).edit().putString(KEY_CUSTOM, array.toString()).apply()
    }
}
