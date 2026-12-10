package com.fersaiyan.cyanbridge.ai.live

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/**
 * 🎓 고등학생 1:1 과외 (P18) — the notebook's readability formatter.
 *
 * The tutor writes math and grammar the way a teacher does on a whiteboard (`x^2`, `sqrt(2)`,
 * `3 * 4`, `12 / 4`, `[S] [V] [O]`), and a phone card should not make a student decode that again.
 * [readable] turns the ASCII forms into Unicode math (`x²`, `√(2)`, `3 × 4`, `12 ÷ 4`) without
 * touching Markdown bold (`**`), fractions in prose (`1/3`), units (`km/h`) or paths.
 *
 * [annotated] additionally colours the English sentence-role markers the tutor writes —
 * `[S]` 주어, `[V]` 동사, `[O]` 목적어, `[C]` 보어, `[M]` 수식어 — so a parsed sentence reads like the
 * grammar diagram the student gets in class.
 */
object TutorNotebookFormat {

    /** The sentence-role markers, with the colour and the Korean name shown in the legend. */
    val ROLES: List<Triple<String, Long, String>> = listOf(
        Triple("[S]", 0xFF2E7D32, "주어"),
        Triple("[V]", 0xFFC62828, "동사"),
        Triple("[O]", 0xFF1565C0, "목적어"),
        Triple("[C]", 0xFF6A1B9A, "보어"),
        Triple("[M]", 0xFFEF6C00, "수식어"),
    )

    private val SUPERSCRIPT: Map<Char, Char> = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '-' to '⁻', '+' to '⁺',
    )

    private val POWER = Regex("\\^\\{?(-?\\d+)}?")
    private val MULTIPLY = Regex("(?<=[0-9A-Za-z)\\]]) ?\\* ?(?=[0-9A-Za-z(\\[]])")
    private val DIVIDE = Regex("(?<=\\d) ?/ ?(?=\\d)")
    private val LESS_EQUAL = Regex("<=")
    private val GREATER_EQUAL = Regex(">=")
    private val NOT_EQUAL = Regex("!=")

    /**
     * The note body with Unicode math: `x^2` → `x²`, `sqrt(` → `√(`, `3 * 4` → `3 × 4`,
     * `12 / 4` → `12 ÷ 4`, `<=` → `≤`. Markdown `**bold**` and prose slashes stay as they are.
     */
    fun readable(text: String): String {
        if (text.isBlank()) return text
        var out = text
        out = POWER.replace(out) { match ->
            val power = match.groupValues[1]
            val superscript = buildString {
                power.forEach { char -> append(SUPERSCRIPT[char] ?: char) }
            }
            if (superscript.any { it in SUPERSCRIPT.values }) superscript else match.value
        }
        out = out.replace("sqrt(", "√(").replace("SQRT(", "√(")
        out = MULTIPLY.replace(out, " × ")
        out = DIVIDE.replace(out, " ÷ ")
        out = LESS_EQUAL.replace(out, "≤")
        out = GREATER_EQUAL.replace(out, "≥")
        out = NOT_EQUAL.replace(out, "≠")
        return out
    }

    /** [readable] plus coloured `[S] [V] [O] [C] [M]` roles for the notebook card. */
    fun annotated(text: String): AnnotatedString {
        val readable = readable(text)
        return buildAnnotatedString {
            var index = 0
            while (index < readable.length) {
                val role = ROLES.firstOrNull { readable.startsWith(it.first, index) }
                if (role == null) {
                    append(readable[index])
                    index++
                    continue
                }
                withStyle(SpanStyle(color = Color(role.second), fontWeight = FontWeight.Bold)) {
                    append(role.first)
                }
                index += role.first.length
            }
        }
    }

    /** The one-line legend under a parsed sentence: `[S] 주어 · [V] 동사 · …`. */
    fun roleLegend(): String = ROLES.joinToString(" · ") { "${it.first} ${it.third}" }

    /** True when [text] shows at least one role marker, so a card can show the legend only then. */
    fun hasRoles(text: String): Boolean = ROLES.any { text.contains(it.first) }
}
