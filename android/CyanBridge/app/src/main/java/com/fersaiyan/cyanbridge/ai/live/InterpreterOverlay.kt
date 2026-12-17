package com.fersaiyan.cyanbridge.ai.live

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * The full-screen 🌐 마주보기 실시간 통역 view drawn over the Live screen.
 *
 * Top half is the partner's side, rotated 180° by default so the phone can lie flat on a table with
 * the person across reading it upright; the 🔄 chip in the middle bar flips it back for sitting
 * side by side. Bottom half is the user's own side in Korean, upright. The control bar keeps the
 * language chips, the phone-microphone priority, the output chip (v6: my translation → phone
 * speaker for the partner, their translation → my earphone), 조용한 통역 (text only), 🎙 저장
 * (recording, off by default), 📝 요약 저장 and the exit button. While saving is on, the middle bar carries
 * `● 녹음·기록 중` with the session clock: the microphone audio and every turn are being saved to
 * `Documents/W630_Memos`. Android Back ends the interpreter instead of leaving it switched on.
 *
 * Draws nothing while the mode is off, so the ordinary Live screen is untouched.
 */
@Composable
fun InterpreterOverlay(
    state: InterpreterUiState,
    onSelectLanguage: (InterpreterLanguage) -> Unit,
    onToggleRotation: () -> Unit,
    onTogglePhoneMic: () -> Unit,
    /** 🌐 출력 칩: 내 번역 → 폰 스피커 / 모두 폰 스피커 / 모두 이어폰. */
    onToggleOutput: () -> Unit,
    onToggleQuiet: () -> Unit,
    onToggleRecording: () -> Unit,
    onSaveSummary: () -> Unit,
    onExit: () -> Unit,
) {
    if (!state.active) return

    // 안드로이드 뒤로 가기: 통역을 끝내고 평소 Live 화면으로 돌아간다. 통역을 켜 둔 채 화면만
    // 닫히면 다음 Live 화면을 전체 화면 통역이 덮어 버리므로, 뒤로 가기는 항상 '통역 종료'다.
    BackHandler(enabled = state.active) { onExit() }

    // The newest exchange stays big until the next one starts: after a turn completes the pair moves
    // to history, so the last turn stands in for the empty live text.
    val lastTurn = state.turns.lastOrNull()
    val showingLastTurn = state.liveKorean.isBlank() && state.liveForeign.isBlank()
    val koreanMain = if (showingLastTurn) lastTurn?.korean.orEmpty() else state.liveKorean
    val foreignMain = if (showingLastTurn) lastTurn?.foreign.orEmpty() else state.liveForeign
    val olderTurns = if (showingLastTurn) state.turns.dropLast(1) else state.turns

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(InterpreterColors.Background)
            // Swallows taps so the Live screen underneath cannot be pressed by accident.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        // ── 상대방 시점 (위쪽 절반, 기본 180° 회전) ────────────────────────────────
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .graphicsLayer { rotationZ = if (state.partnerRotated) 180f else 0f }
                .background(InterpreterColors.PartnerPane),
        ) {
            PaneContent(
                label = "상대방 화면 · ${state.language.nativeName}",
                older = olderTurns.map { it.foreign },
                live = foreignMain,
                emptyHint = if (koreanMain.isNotBlank()) "통역 중…" else "상대방이 말하면 ${state.language.label} 통역이 여기에 나옵니다.",
                liveColor = InterpreterColors.PartnerText,
            )
        }

        // ── 가운데 막대: 180° 회전 토글 ────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(InterpreterColors.Divider),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "🌐 마주보기 통역 · 한국어 ↔ ${state.language.label}",
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 16.dp),
                fontSize = 12.sp,
                color = InterpreterColors.DividerText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.recording) {
                RecordingBadge(startedAtMs = state.recordingStartedAtMs)
            }
            TextButton(onClick = onToggleRotation) {
                Text(
                    if (state.partnerRotated) "🔄 180° 회전됨" else "🔄 180° 회전",
                    fontSize = 13.sp,
                    color = InterpreterColors.Accent,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // ── 내 시점 (아래쪽 절반, 정방향 한국어) ────────────────────────────────────
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(InterpreterColors.MyPane),
        ) {
            PaneContent(
                label = "내 화면 · 한국어",
                older = olderTurns.map { it.korean },
                live = koreanMain,
                emptyHint = "말씀하시면 여기에 한국어가 표시됩니다. 상대방 말은 한국어로 통역됩니다.",
                liveColor = InterpreterColors.MyText,
            )
        }

        // ── 조작 막대 ──────────────────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(InterpreterColors.Controls)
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
                        label = { Text(language.label, fontSize = 12.sp, color = InterpreterColors.MyText) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = InterpreterColors.ChipOff,
                            selectedContainerColor = InterpreterColors.Accent,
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
                    selected = state.phoneMicFirst,
                    onClick = onTogglePhoneMic,
                    label = {
                        Text(
                            if (state.phoneMicFirst) "🎤 폰 마이크 우선" else "🎤 안경/기본 마이크",
                            fontSize = 12.sp,
                            color = InterpreterColors.MyText,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = InterpreterColors.ChipOff,
                        selectedContainerColor = InterpreterColors.ChipOn,
                    ),
                )
                // 🌐 v6 출력 경로: 이어폰을 끼고 있어도 내 번역은 상대가 듣도록 폰 스피커로 나간다.
                // 한 번 누를 때마다 내 번역→스피커(AUTO) → 모두 스피커 → 모두 이어폰 순서로 바뀐다.
                FilterChip(
                    selected = state.output != InterpreterOutputRoute.HEADSET,
                    onClick = onToggleOutput,
                    label = {
                        Text(
                            when (state.output) {
                                InterpreterOutputRoute.AUTO ->
                                    if (state.headsetConnected) "🔊 내 번역→스피커 · 상대→🎧" else "🔊 내 번역 → 폰 스피커"
                                InterpreterOutputRoute.SPEAKER_BOTH -> "🔊 모두 폰 스피커"
                                InterpreterOutputRoute.HEADSET -> "🎧 모두 이어폰"
                            },
                            fontSize = 12.sp,
                            color = InterpreterColors.MyText,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = InterpreterColors.ChipOff,
                        selectedContainerColor = InterpreterColors.ChipOn,
                    ),
                )
                FilterChip(
                    selected = state.quiet,
                    onClick = onToggleQuiet,
                    label = {
                        Text(
                            if (state.quiet) "🔇 조용한 통역 (글자만)" else "🔊 소리도 통역",
                            fontSize = 12.sp,
                            color = InterpreterColors.MyText,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = InterpreterColors.ChipOff,
                        selectedContainerColor = InterpreterColors.ChipOn,
                    ),
                )
                // 🎙 저장: 필요할 때만 녹음·기록을 남긴다(기본 꺼짐). 켜면 지금부터 저장한다.
                FilterChip(
                    selected = state.recording,
                    onClick = onToggleRecording,
                    label = {
                        Text(
                            if (state.recording) "🎙 저장 중" else "🎙 저장",
                            fontSize = 12.sp,
                            color = InterpreterColors.MyText,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = InterpreterColors.ChipOff,
                        selectedContainerColor = InterpreterColors.ChipRecordingOn,
                    ),
                )
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onSaveSummary) {
                    Text("📝 요약 저장", fontSize = 13.sp, color = InterpreterColors.Accent, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onExit,
                    colors = ButtonDefaults.buttonColors(containerColor = InterpreterColors.Exit),
                ) {
                    Text("통역 종료", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (state.notice.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    state.notice,
                    fontSize = 11.sp,
                    color = InterpreterColors.Label,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** `● 녹음·기록 중 · 03:12`: 마이크 음성과 대화 기록이 저장되고 있다는 표시. */
@Composable
private fun RecordingBadge(startedAtMs: Long) {
    var now by remember(startedAtMs) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAtMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val elapsedSec = ((now - startedAtMs).coerceAtLeast(0)) / 1_000
    val clock = String.format(
        Locale.US,
        "%02d:%02d",
        (elapsedSec / 60) % 60,
        elapsedSec % 60,
    )
    Text(
        "● 녹음·기록 중 · $clock",
        fontSize = 11.sp,
        color = InterpreterColors.Recording,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
    )
}

/** One half of the split screen: the label and the last exchanges, the current one largest. */
@Composable
private fun PaneContent(
    label: String,
    older: List<String>,
    live: String,
    emptyHint: String,
    liveColor: Color,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = InterpreterColors.Label,
        )
        Spacer(Modifier.height(10.dp))
        older.takeLast(2).forEach { text ->
            if (text.isNotBlank()) {
                Text(
                    text,
                    modifier = Modifier.fillMaxWidth(),
                    fontSize = 16.sp,
                    // v4: 지난 교환도 줄이 붙어 보이지 않게 1.45배(16sp → 23sp) 줄간격을 준다.
                    lineHeight = 23.sp,
                    color = InterpreterColors.OlderText,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
            }
        }
        Text(
            live.ifBlank { emptyHint },
            modifier = Modifier.fillMaxWidth(),
            fontSize = if (live.isBlank()) 15.sp else 30.sp,
            // v4: 마주보기 통역의 본문 줄간격. 기본 폰트 행간(≈1.2배)은 두 사람이 마주 보고 읽기에
            // 너무 다닥다닥 붙어 있었다(성종님 "줄간격 적당하게 조정해줘요 현재 너무 붙어있음").
            // 지금 말은 30sp → 42sp(1.4배), 안내 문구는 15sp → 23sp(1.53배)로 숨 쉴 자리를 준다.
            lineHeight = if (live.isBlank()) 23.sp else 42.sp,
            fontWeight = if (live.isBlank()) FontWeight.Normal else FontWeight.Bold,
            color = if (live.isBlank()) InterpreterColors.Label else liveColor,
            textAlign = TextAlign.Center,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The dark palette of the interpreter view: high contrast for reading across a table. */
private object InterpreterColors {
    val Background = Color(0xFF07090C)
    val PartnerPane = Color(0xFF0E1A24)
    val MyPane = Color(0xFF0B0F14)
    val Divider = Color(0xFF1B2430)
    val DividerText = Color(0xFF8FA3B8)
    val Controls = Color(0xFF11161C)
    val PartnerText = Color(0xFFFFFFFF)
    val MyText = Color(0xFFF2F6FA)
    val OlderText = Color(0xFF9FB0C0)
    val Label = Color(0xFF6E8195)
    val Accent = Color(0xFF35D0E0)
    val Recording = Color(0xFFFF6B6B)
    val ChipOn = Color(0xFF1F4F5C)
    val ChipOff = Color(0xFF1A2029)
    /** 🎙 저장 중 칩: 어두운 적색 바탕 위 흰 글씨라 360dp 화면에서도 또렷하다. */
    val ChipRecordingOn = Color(0xFF8A2530)
    val Exit = Color(0xFF7A2530)
}
