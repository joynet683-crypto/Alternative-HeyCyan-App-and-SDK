package com.fersaiyan.cyanbridge.ai.live

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 🎧 동시통역 듣기 (v10) — 세미나·회의·영화의 외국어를 이어폰으로 한국어 동시통역으로 듣는 화면.
 *
 * 마주보기 통역처럼 화면을 반으로 나누거나 상대 칸을 180° 돌리지 않습니다. **내 시점 정방향**으로
 * 위에는 지금 들리는 원문(외국어)과 그 한국어 통역을 크게, 아래에는 지나간 문장이 시간순으로
 * 쌓여 스크롤됩니다. 조작 막대에는 언어 칩, `🔇 자막만 보기`, `📋 전체 복사`, `💾 보관함 저장`,
 * `🎧 동시통역 종료`가 있습니다.
 *
 * 이어폰이 없으면 폰 스피커로 소리가 새지 않도록 **자막만** 보여 주고, 그 사실을 위쪽 배너로
 * 알립니다(`🔊 스피커 허용`을 직접 켜면 그때만 폰 스피커를 씁니다). 모드가 꺼져 있으면 아무것도
 * 그리지 않으므로 평소 Live 화면은 그대로입니다.
 */
@Composable
fun ListenOverlay(
    state: ListenUiState,
    onSelectLanguage: (InterpreterLanguage) -> Unit,
    onToggleMuted: () -> Unit,
    onToggleSpeakerAllowed: () -> Unit,
    onCopyAll: () -> Unit,
    onSave: () -> Unit,
    onExit: () -> Unit,
    /** 🎧 v11: 세션이 아직 없을 때(IDLE) 패널에서 바로 Live 를 시작한다. */
    onStartSession: () -> Unit = {},
) {
    if (!state.active) return

    // 뒤로 가기: 동시통역을 끝내고 평소 Live 화면으로 돌아간다(모드를 켜 둔 채 화면만 닫히지 않게).
    BackHandler(enabled = state.active) { onExit() }

    val listState = rememberLazyListState()
    LaunchedEffect(state.lines.size) {
        if (state.lines.isNotEmpty()) listState.animateScrollToItem(state.lines.lastIndex)
    }
    val silent = !state.headsetConnected && !state.speakerAllowed
    val sourceLabel = "${state.language.nativeName} · ${state.language.label}"
    // 🎧 v11: 지금 연결이 된 건지, 대기 중인지, 왜 안 되는지 — 머리말 작은 배지 하나로 바로 보이게 한다.
    var badgeText = "세션 대기"
    var badgeColor = ListenColors.BadgeIdle
    when (state.phase) {
        ListenSessionPhase.LISTENING -> {
            badgeText = "🟢 듣는 중"
            badgeColor = ListenColors.BadgeOn
        }
        ListenSessionPhase.CONNECTING -> {
            badgeText = "연결 중…"
            badgeColor = ListenColors.BadgeBusy
        }
        ListenSessionPhase.ERROR -> {
            badgeText = "연결 오류"
            badgeColor = ListenColors.BadgeError
        }
        ListenSessionPhase.IDLE -> Unit
    }
    val badgeHint = when {
        state.phase == ListenSessionPhase.ERROR ->
            "연결 실패: ${state.phaseDetail.ifBlank { "Gemini Live 에 연결하지 못했습니다 · 다시 시작을 눌러 주세요" }}"
        state.phase == ListenSessionPhase.IDLE -> "세션이 아직 시작되지 않았습니다 · 다시 시작을 눌러 주세요"
        state.phase == ListenSessionPhase.CONNECTING -> "Gemini Live 에 연결하는 중입니다 · 잠시만 기다려 주세요"
        !state.heardSpeech && !state.modelSpoke -> "첫 말을 기다리는 중입니다 · 소리가 들리면 첫 문장이 나옵니다"
        state.heardSpeech && !state.modelSpoke -> "말소리는 들리는데 통역이 아직 없습니다 · 조금만 기다려 주세요"
        else -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ListenColors.Background)
            // 아래 Live 화면이 실수로 눌리지 않게 탭을 삼킨다.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        // ── 머리말: 모드 · 언어쌍 · 출력 상태 ─────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ListenColors.Header)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "🎧 동시통역 듣기",
                    color = ListenColors.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "$sourceLabel → 한국어 · ${when {
                        state.muted -> "🔇 자막만"
                        state.headsetConnected -> "이어폰으로 듣는 중"
                        state.speakerAllowed -> "🔊 폰 스피커(직접 허용)"
                        else -> "이어폰 없음 · 자막만"
                    }}",
                    color = ListenColors.Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                "📄 ${state.lines.size}문장",
                color = ListenColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        // ── 🎧 v11 연결 상태 배지: 연결 중 / 듣는 중 / 오류(사유) ─────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ListenColors.Header)
                .padding(start = 16.dp, end = 16.dp, bottom = if (badgeHint.isBlank()) 8.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .background(badgeColor, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(badgeText, color = ListenColors.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            if (badgeHint.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    badgeHint,
                    modifier = Modifier.weight(1f),
                    color = ListenColors.Muted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.phase == ListenSessionPhase.IDLE || state.phase == ListenSessionPhase.ERROR) {
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = onStartSession,
                    colors = ButtonDefaults.buttonColors(containerColor = ListenColors.Accent),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text("다시 시작", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ListenColors.Background)
                }
            }
        }

        // ── 이어폰이 없을 때: 폰 스피커로 소리가 나가지 않게 자막만 (배너) ─────────
        if (silent) {
            Text(
                "⚠️ 이어폰이 연결되지 않았습니다 — 폰 스피커로 소리가 새지 않도록 자막만 보여 드립니다. " +
                    "이어폰을 연결하거나, 정말 괜찮을 때만 🔊 스피커 허용을 켜 주세요.",
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ListenColors.Warning)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                color = ListenColors.Text,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }

        // ── 지금 문장: 원문 + 한국어 ─────────────────────────────────────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ListenColors.Live)
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            Text(
                state.liveForeign.ifBlank {
                    if (state.lines.isEmpty()) "세미나·회의·영화 소리를 들려주세요. 들리는 ${state.language.label}를 한국어로 바로 통역합니다."
                    else "다음 말을 기다리는 중…"
                },
                modifier = Modifier.fillMaxWidth(),
                color = if (state.liveForeign.isBlank()) ListenColors.Muted else ListenColors.ForeignText,
                fontSize = if (state.liveForeign.isBlank()) 12.sp else 15.sp,
                lineHeight = if (state.liveForeign.isBlank()) 18.sp else 22.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                state.liveKorean,
                modifier = Modifier.fillMaxWidth(),
                color = ListenColors.KoreanText,
                fontSize = 24.sp,
                lineHeight = 33.sp,
                fontWeight = if (state.liveKorean.isBlank()) FontWeight.Normal else FontWeight.Bold,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // ── 지난 문장: 시간순 스크롤(최신이 아래) ────────────────────────────────
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(ListenColors.Background)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(state.lines) { line ->
                Column(Modifier.fillMaxWidth()) {
                    if (line.foreign.isNotBlank()) {
                        Text(
                            line.foreign,
                            color = ListenColors.ForeignText,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                    }
                    Text(
                        line.korean,
                        color = ListenColors.PastKorean,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                    )
                }
            }
        }

        // ── 조작 막대 ───────────────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ListenColors.Controls)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                InterpreterLanguage.values().forEach { language ->
                    FilterChip(
                        selected = language == state.language,
                        onClick = { onSelectLanguage(language) },
                        label = { Text(language.label, fontSize = 12.sp, color = ListenColors.Text) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = ListenColors.ChipOff,
                            selectedContainerColor = ListenColors.Accent,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = state.muted,
                    onClick = onToggleMuted,
                    label = {
                        Text(
                            if (state.muted) "🔇 자막만 보기" else "🔊 소리도 통역",
                            fontSize = 12.sp,
                            color = ListenColors.Text,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = ListenColors.ChipOff,
                        selectedContainerColor = ListenColors.ChipOn,
                    ),
                )
                FilterChip(
                    selected = state.speakerAllowed,
                    onClick = onToggleSpeakerAllowed,
                    label = {
                        Text(
                            if (state.speakerAllowed) "🔊 스피커 허용" else "🎧 이어폰만",
                            fontSize = 12.sp,
                            color = ListenColors.Text,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = ListenColors.ChipOff,
                        selectedContainerColor = ListenColors.ChipWarn,
                    ),
                )
                TextButton(onClick = onCopyAll) {
                    Text("📋 전체 복사", fontSize = 13.sp, color = ListenColors.Accent, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onSave) {
                    Text("💾 보관함 저장", fontSize = 13.sp, color = ListenColors.Accent, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onExit,
                    colors = ButtonDefaults.buttonColors(containerColor = ListenColors.Exit),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("동시통역 종료", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ListenColors.Text)
                }
            }
            if (state.notice.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    state.notice,
                    fontSize = 11.sp,
                    color = ListenColors.Muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 🎧 동시통역 듣기 화면의 어두운 팔레트 — 영화관·세미나장에서 눈부시지 않게. */
private object ListenColors {
    val Background = Color(0xFF06090D)
    val Header = Color(0xFF0D1620)
    val Live = Color(0xFF0B141C)
    val Controls = Color(0xFF101922)
    val Text = Color(0xFFF2F7FB)
    val Muted = Color(0xFF8CA0B3)
    val ForeignText = Color(0xFF9FB6C8)
    val KoreanText = Color(0xFFFFFFFF)
    val PastKorean = Color(0xFFD7E3EC)
    val Accent = Color(0xFF35D0E0)
    val Warning = Color(0xFF3A2416)
    val ChipOn = Color(0xFF1F4F5C)
    val ChipOff = Color(0xFF18202A)
    val ChipWarn = Color(0xFF5A3A16)
    val Exit = Color(0xFF7A2530)
    /** 🎧 v11 연결 상태 배지 — 듣는 중(짬은 청록) · 연결 중(노랑) · 오류(붉은색) · 대기(회색). */
    val BadgeOn = Color(0xFF1B4D3A)
    val BadgeBusy = Color(0xFF4A3A12)
    val BadgeError = Color(0xFF5A1E24)
    val BadgeIdle = Color(0xFF243040)
}
