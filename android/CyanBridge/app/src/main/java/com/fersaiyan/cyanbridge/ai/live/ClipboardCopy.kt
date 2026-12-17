package com.fersaiyan.cyanbridge.ai.live

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 📋 텍스트·표 복사 (v5, 2026-12-17) — the clipboard behind the mode: the `copy_to_clipboard` tool
 * ([AssistantToolRunner]) puts the cleaned text or Markdown table on the system clipboard and leaves a
 * one-line preview for the Live screen's chip ("📋 12줄 · 34줄 표 복사됨"), so the user sees the copy
 * happened without leaving the camera view.
 *
 * Clipboard access needs no permission and nothing leaves the phone: the text only goes where the user
 * pastes it next.
 */
object ClipboardCopy {
    private val _last = MutableStateFlow("")

    /** The last copy's one-line message; empty before the first copy. */
    val last: StateFlow<String> = _last.asStateFlow()

    /** Puts [text] on the clipboard. Returns the copied character count, 0 when it could not. */
    fun copy(context: Context, text: String, label: String = "제미나이 포켓"): Int {
        val clean = text.trim()
        if (clean.isEmpty()) return 0
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return 0
        return runCatching {
            manager.setPrimaryClip(ClipData.newPlainText(label, clean))
            _last.value = message(label, clean)
            clean.length
        }.onFailure {
            Log.w(TAG, "Clipboard copy failed: ${it.javaClass.simpleName}")
        }.getOrDefault(0)
    }

    /** Clears the chip after the screen has shown it. */
    fun clear() {
        if (_last.value.isNotEmpty()) _last.value = ""
    }

    /** `📋 시간표 · 12줄 · 84자 복사됨` */
    fun message(label: String, text: String): String {
        val lines = text.count { it == '\n' } + 1
        val title = label.trim().ifBlank { "텍스트" }
        return "📋 $title · ${lines}줄 · ${text.length}자 복사됨"
    }

    private const val TAG = "ClipboardCopy"
}
