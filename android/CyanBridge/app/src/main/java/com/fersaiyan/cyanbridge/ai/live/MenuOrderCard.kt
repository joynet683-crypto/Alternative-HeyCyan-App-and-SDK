package com.fersaiyan.cyanbridge.ai.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The big order card 🍽️ 해외 메뉴판·주문 puts on the screen for the restaurant staff to read. */
data class MenuOrderUi(
    /** The menu-board language, e.g. `태국어`, `영어`, `일본어`. */
    val language: String,
    /** The sentence to show and say, in the local language. */
    val orderText: String,
    /** The same sentence in 한글 발음, so the user can read it out. */
    val reading: String = "",
    /** What it means in Korean. */
    val korean: String = "",
    /** `팟타이 2 · 물 1` — the items, for a quick check. */
    val items: String = "",
    /** `땅콩 제외 요청` or a warning when an allergen cannot be ruled out. */
    val allergyNote: String = "",
) {
    /** The text the 📋 복사 / 📤 공유 buttons carry. */
    val plainText: String
        get() = buildString {
            appendLine(orderText)
            if (reading.isNotBlank()) appendLine("발음: $reading")
            if (korean.isNotBlank()) appendLine("뜻: $korean")
            if (items.isNotBlank()) appendLine("주문: $items")
            if (allergyNote.isNotBlank()) appendLine("알레르기: $allergyNote")
        }.trim()
}

/**
 * 🍽️ 해외 메뉴판·주문 (v5, 2026-12-17): the state behind the order card. `show_order_card` (called by
 * Gemini through [AssistantToolRunner]) fills it from the menu the user picked, and the Live screen draws
 * it full-width with the local-language sentence in the largest type — the user turns the phone to the
 * staff, and the same sentence is spoken aloud by the session.
 */
object MenuOrderState {
    private val _state = MutableStateFlow<MenuOrderUi?>(null)
    val state: StateFlow<MenuOrderUi?> = _state.asStateFlow()

    fun show(order: MenuOrderUi) {
        _state.value = order
    }

    fun dismiss() {
        _state.value = null
    }

    fun current(): MenuOrderUi? = _state.value
}

/**
 * The card itself: full-width, dark, one big local-language sentence, its 한글 reading under it, then the
 * Korean meaning, the item list and the allergy note, with 닫기 / 복사 / 공유.
 */
@Composable
fun MenuOrderCardOverlay(
    order: MenuOrderUi,
    onClose: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE6000000))
            .padding(horizontal = 14.dp, vertical = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = Color(0xFF12222E),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 18.dp, vertical = 16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "🍽️ ${order.language.ifBlank { "현지어" }}로 주문",
                        color = Color(0xFF35E0D0),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClose) { Text("닫기", color = Color(0xFF9FB3BC), fontSize = 13.sp) }
                }
                Spacer(Modifier.height(8.dp))
                // 직원에게 보여 줄 한 문장 — 이 카드에서 가장 큰 글씨.
                Text(
                    text = order.orderText,
                    color = Color(0xFFFFFFFF),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 40.sp,
                )
                if (order.reading.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "발음 · ${order.reading}",
                        color = Color(0xFFFFD98A),
                        fontSize = 17.sp,
                        lineHeight = 24.sp,
                    )
                }
                if (order.korean.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = order.korean,
                        color = Color(0xFFCBE0EA),
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                    )
                }
                if (order.items.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text("주문 · ${order.items}", color = Color(0xFF93A8B8), fontSize = 13.sp)
                }
                if (order.allergyNote.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "⚠️ 알레르기 · ${order.allergyNote}",
                        color = Color(0xFFFFA38A),
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onShare,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF35E0D0),
                            contentColor = Color(0xFF00201C),
                        ),
                    ) { Text("📤 직원에게 보여 주기", fontSize = 13.sp) }
                    TextButton(onClick = onCopy) { Text("📋 복사", color = Color(0xFF35E0D0), fontSize = 13.sp) }
                }
                Text(
                    "카드가 떠 있는 동안 같은 문장을 음성으로도 읽어 줍니다. 화면을 직원 쪽으로 돌려 보여 주세요.",
                    color = Color(0xFF7C8F9C),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}
