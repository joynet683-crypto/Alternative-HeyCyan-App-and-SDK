package com.fersaiyan.cyanbridge.ui.pocket

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fersaiyan.cyanbridge.ai.live.AssistantMode

/**
 * 제미나이 포켓 홈의 화면(Compose) — v5 UI 리디자인 (2026-12-17).
 *
 * 전문 디자이너 관점의 시선 흐름:
 * ① 미니멀 헤더(제목 + 🔑 설정·❓ 도움말) → ② 슬림 상태 칩 1줄 → ③ **히어로 액션**(🤖 말로 바로 시작)
 * → ④ 보조 버튼 2개(▶ 일반 Live · 📺 화면 공유) → ⑤ ⭐ 내 즐겨찾기(3열) → ⑥ 카테고리 필터 + 통일 카드
 * 그리드 → ⑦ 하단 빠른 도구 3열(🎙️ 녹음 요약 · 🧪 모의고사 PDF · 📁 보관함).
 *
 * 17개 모드를 한 화면에 쏟아 놓지 않습니다: `전체(17)` · `📚 학습·시험` · `🌐 통역·여행` · `💼 업무·생활`
 * · `⭐ 내 모드` 필터 탭으로 나누고, 모든 카드는 톤온톤 서피스 + 1dp 테두리 + 16dp 라운딩 + 12dp 간격,
 * 이모지 1개 · 굵은 제목 1줄 · 옅은 부제 1줄의 고정 높이로 자로 잰 듯 맞춥니다.
 * ⭐ 핀은 고정된 모드에만 아주 옅게 보이고, 나머지는 카드를 길게 눌러 고정합니다.
 */

/** 🗂 카테고리 필터: 17개 모드를 시선 흐름에 맞춰 나눕니다. */
internal enum class PocketCategory(val label: String, val emoji: String) {
    ALL("전체", "🗂"),
    STUDY("학습·시험", "📚"),
    TRAVEL("통역·여행", "🌐"),
    LIFE("업무·생활", "💼"),
    MINE("내 모드", "⭐"),
}

internal data class PocketMode(
    val emoji: String,
    val title: String,
    val subtitle: String,
    val category: PocketCategory = PocketCategory.LIFE,
    val mode: AssistantMode? = null,
    val interpreter: Boolean = false,
    /** 🎧 v10 동시통역 듣기: 세미나·회의·영화의 외국어를 이어폰으로 듣는 일방향 동시통역. */
    val listen: Boolean = false,
    val personalMemory: Boolean = false,
    val navigation: Boolean = false,
    /** 📺 화면 공유 코치 (v5): MediaProjection으로 폰 화면을 보며 코칭. */
    val screenShare: Boolean = false,
) {
    /** ⭐ 상단 고정이 저장하는 키 — `SPEAKING_COACH`, `screen_share`, … */
    val key: String
        get() = when {
            screenShare -> "screen_share"
            interpreter -> "interpreter"
            listen -> "listen"
            personalMemory -> "personal_memory"
            navigation -> "navigation"
            mode != null -> mode.id
            else -> "default"
        }
}

/** ⭐ 즐겨찾기 카드·1탭 실행에 쓰는 작은 표시 모델. */
internal data class PocketPinnedItem(
    val key: String,
    val emoji: String,
    val title: String,
)

/** 홈 타일·즐겨찾기·실행이 모두 같은 목록을 씁니다. 순서는 카테고리 그룹 순입니다. */
/**
 * 전체 모드 수 표기 — 홈 섹션 부제와 `work/pocket-verify.py`가 같은 문자열을 보도록 한곳에 둡니다.
 * 모드를 더하거나 빼면 이 상수와 POCKET_MODES, pocket-verify.py를 함께 고칩니다.
 */
internal const val POCKET_MODE_COUNT_LABEL = "18가지 AI 모드"

internal val POCKET_MODES: List<PocketMode> = listOf(
    PocketMode(
        emoji = "🤖",
        title = "AI 비서관",
        subtitle = "기본·점검·침묵 · 2문장 응답",
        category = PocketCategory.LIFE,
        mode = AssistantMode.DEFAULT,
    ),
    PocketMode(
        emoji = "🌐",
        title = "마주보기 통역",
        subtitle = "180° 실시간 통역",
        category = PocketCategory.TRAVEL,
        interpreter = true,
    ),
    PocketMode(
        emoji = "🎧",
        title = "동시통역 듣기",
        subtitle = "세미나·회의·영화를 이어폰으로",
        category = PocketCategory.TRAVEL,
        listen = true,
    ),
    PocketMode(
        emoji = "🍽️",
        title = "해외 메뉴판·주문",
        subtitle = "메뉴판 번역 · 현지어 주문",
        category = PocketCategory.TRAVEL,
        mode = AssistantMode.MENU_ORDER,
    ),
    PocketMode(
        emoji = "🧭",
        title = "턴바이턴 길안내",
        subtitle = "귀로 듣는 한 단계씩",
        category = PocketCategory.TRAVEL,
        navigation = true,
    ),
    PocketMode(
        emoji = "🎓",
        title = "고등학생 과외",
        subtitle = "펜 표시 해설 · 학습 패널",
        category = PocketCategory.STUDY,
        mode = AssistantMode.TUTOR_COACH,
    ),
    PocketMode(
        emoji = "📚",
        title = "수학·영어 풀이",
        subtitle = "2.5초 응시 → 풀이·노트",
        category = PocketCategory.STUDY,
        mode = AssistantMode.STUDY_TUTOR,
    ),
    PocketMode(
        emoji = "🎙️",
        title = "영어·면접 코치",
        subtitle = "프리토킹·모의면접 교정",
        category = PocketCategory.STUDY,
        mode = AssistantMode.SPEAKING_COACH,
    ),
    PocketMode(
        emoji = "📻",
        title = "5분 복습 라디오",
        subtitle = "오답·표현을 귀로 3~5분",
        category = PocketCategory.STUDY,
        mode = AssistantMode.REVIEW_RADIO,
    ),
    PocketMode(
        emoji = "📺",
        title = "화면 공유 코치",
        subtitle = "인강·PDF·차트를 화면째로",
        category = PocketCategory.STUDY,
        screenShare = true,
    ),
    PocketMode(
        emoji = "📝",
        title = "회의·칠판 요약",
        subtitle = "안건·결정·할 일로 공유",
        category = PocketCategory.LIFE,
        mode = AssistantMode.MEETING_SUMMARY,
    ),
    PocketMode(
        emoji = "📋",
        title = "텍스트·표 복사",
        subtitle = "칠판·손글씨·표 → 클립보드",
        category = PocketCategory.LIFE,
        mode = AssistantMode.TEXT_COPY,
    ),
    PocketMode(
        emoji = "🔧",
        title = "가전·차량 진단",
        subtitle = "에러코드·경고등 해결사",
        category = PocketCategory.LIFE,
        mode = AssistantMode.APPLIANCE_FIX,
    ),
    PocketMode(
        emoji = "🎧",
        title = "팩트체크 귓속말",
        subtitle = "낯선 용어·주장만 한 줄로",
        category = PocketCategory.LIFE,
        mode = AssistantMode.WHISPER_FACT_CHECK,
    ),
    PocketMode(
        emoji = "🧠",
        title = "개인 기억",
        subtitle = "내 메모를 기억하고 답하기",
        category = PocketCategory.LIFE,
        personalMemory = true,
    ),
    PocketMode(
        emoji = "📖",
        title = "초서 & 사색",
        subtitle = "읽은 문장·단상을 노트로",
        category = PocketCategory.LIFE,
        mode = AssistantMode.CHOSEO,
    ),
    PocketMode(
        emoji = "🌿",
        title = "말없는 동행자",
        subtitle = "3초 시선 고정에만 해설",
        category = PocketCategory.LIFE,
        mode = AssistantMode.SILENT_COMPANION,
    ),
    PocketMode(
        emoji = "🎨",
        title = "그림 도슨트",
        subtitle = "작품·작가·사조 해설",
        category = PocketCategory.LIFE,
        mode = AssistantMode.ART_DOCENT,
    ),
)

// ── 디자인 토큰 ─────────────────────────────────────────────────────────────────────
// 원색 남발 대신 톤온톤 서피스 2단(배경/카드) + 1dp 테두리 + 16dp 라운딩 + 12dp 간격으로 통일합니다.
private val PocketBackground = Color(0xFF08111A)
private val PocketSurface = Color(0xFF101B25)
private val PocketSurfaceRaised = Color(0xFF15222D)
private val PocketBorder = Color(0x1FFFFFFF)
private val PocketAccent = Color(0xFF35E0D0)
private val PocketText = Color(0xFFECF4F8)
private val PocketMuted = Color(0xFF93A8B8)
private val PocketDim = Color(0xFF65798A)
private val PocketCardRadius = 16.dp
private val PocketGap = 12.dp

@Composable
internal fun PocketTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = PocketAccent,
            onPrimary = Color(0xFF00201C),
            background = PocketBackground,
            onBackground = PocketText,
            surface = PocketSurface,
            onSurface = PocketText,
        ),
        content = content,
    )
}

@Composable
internal fun PocketHomeScreen(
    audioRoute: String,
    folderCounts: List<Int>,
    countsLoaded: Boolean,
    pinnedItems: List<PocketPinnedItem>,
    customModes: List<PocketModePins.CustomMode>,
    customEditor: PocketModePins.CustomMode?,
    audioImportBusy: Boolean,
    onDismissCustomEditor: () -> Unit,
    onSaveCustomMode: (PocketModePins.CustomMode) -> Unit,
    onDeleteCustomMode: (PocketModePins.CustomMode) -> Unit,
    onStartLive: () -> Unit,
    onStartInterpreter: () -> Unit,
    /** 🎧 v10 동시통역 듣기 카드. */
    onStartListen: () -> Unit,
    onMode: (AssistantMode?) -> Unit,
    onScreenShare: () -> Unit,
    onAutoRouter: () -> Unit,
    onPinned: (PocketPinnedItem) -> Unit,
    onTogglePin: (String) -> Unit,
    onPinnedUnpin: (PocketPinnedItem) -> Unit,
    onCustomMode: (PocketModePins.CustomMode) -> Unit,
    onEditCustomMode: (PocketModePins.CustomMode) -> Unit,
    onAddCustomMode: () -> Unit,
    onImportAudio: () -> Unit,
    onOpenHelp: () -> Unit,
    onMockExamPdf: () -> Unit,
    onPersonalMemory: () -> Unit,
    onNavigation: () -> Unit,
    onOpenArchive: () -> Unit,
    onOpenDirect: () -> Unit,
) {
    var category by remember { mutableStateOf(PocketCategory.ALL) }
    val pinnedKeys = pinnedItems.map { it.key }
    val archiveLabel = if (!countsLoaded) "보관함" else "보관함 ${folderCounts.sum()}개"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Color(0xFF0A1620), PocketBackground, Color(0xFF06101A))),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        ) {
            // ① 미니멀 헤더
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "제미나이 포켓",
                    color = PocketText,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                HeaderIcon("🔑", "설정", onOpenDirect)
                Spacer(Modifier.width(6.dp))
                HeaderIcon("❓", "도움말", onOpenHelp)
            }
            Spacer(Modifier.height(6.dp))
            // ② 슬림 상태 칩 1줄
            Text(
                text = audioRoute.ifBlank { "🎧 오디오 경로 확인 중" },
                color = PocketMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // ③ 히어로 액션 — 화면에서 유일하게 강조하는 카드
            Spacer(Modifier.height(16.dp))
            Card(
                shape = RoundedCornerShape(PocketCardRadius),
                colors = CardDefaults.cardColors(containerColor = PocketSurfaceRaised),
                border = BorderStroke(1.dp, Color(0x3335E0D0)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onAutoRouter),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "🤖 말로 바로 시작",
                            color = PocketText,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "한 번 누르고 말하면 알맞은 모드로 바뀝니다",
                            color = PocketMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text("›", color = PocketAccent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
            }

            // ④ 보조 버튼 2개 (1:1)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(PocketGap)) {
                SecondaryAction("▶", "일반 Live", Modifier.weight(1f), onStartLive)
                SecondaryAction("📺", "화면 공유", Modifier.weight(1f), onScreenShare)
            }

            // ⑤ ⭐ 내 즐겨찾기 TOP 3
            if (pinnedItems.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                SectionTitle("⭐ 내 즐겨찾기", "길게 누르면 고정이 풀립니다")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(PocketGap)) {
                    val shownPins = pinnedItems.take(PocketModePins.MAX_PINS)
                    shownPins.forEach { item ->
                        FavoriteCard(
                            item = item,
                            modifier = Modifier.weight(1f),
                            onClick = { onPinned(item) },
                            onLongPress = { onPinnedUnpin(item) },
                        )
                    }
                    repeat(PocketModePins.MAX_PINS - shownPins.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }

            // ⑥ 카테고리 필터 + 카드 그리드
            Spacer(Modifier.height(20.dp))
            SectionTitle("AI 모드", "$POCKET_MODE_COUNT_LABEL · 눌러서 시작")
            Spacer(Modifier.height(8.dp))
            CategoryChips(selected = category, customCount = customModes.size, onSelect = { category = it })
            Spacer(Modifier.height(10.dp))

            val shown = when (category) {
                PocketCategory.ALL -> POCKET_MODES
                PocketCategory.MINE -> emptyList()
                else -> POCKET_MODES.filter { it.category == category }
            }
            shown.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = PocketGap),
                    horizontalArrangement = Arrangement.spacedBy(PocketGap),
                ) {
                    pair.forEach { mode ->
                        ModeCard(
                            emoji = mode.emoji,
                            title = mode.title,
                            subtitle = mode.subtitle,
                            pinned = mode.key in pinnedKeys,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                when {
                                    mode.interpreter -> onStartInterpreter()
                                    mode.listen -> onStartListen()
                                    mode.screenShare -> onScreenShare()
                                    mode.personalMemory -> onPersonalMemory()
                                    mode.navigation -> onNavigation()
                                    else -> onMode(mode.mode)
                                }
                            },
                            onLongPress = { onTogglePin(mode.key) },
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            if (category == PocketCategory.MINE) {
                if (customModes.isEmpty()) {
                    Text(
                        "아직 나만의 모드가 없습니다. 자주 쓰는 역할을 한 번 만들어 두면 1탭으로 시작합니다.",
                        color = PocketMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                customModes.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = PocketGap),
                        horizontalArrangement = Arrangement.spacedBy(PocketGap),
                    ) {
                        pair.forEach { mode ->
                            ModeCard(
                                emoji = mode.emoji,
                                title = mode.title,
                                subtitle = mode.prompt.lineSequence().firstOrNull().orEmpty()
                                    .ifBlank { "내가 만든 모드" },
                                pinned = mode.key in pinnedKeys,
                                modifier = Modifier.weight(1f),
                                onClick = { onCustomMode(mode) },
                                onLongPress = { onEditCustomMode(mode) },
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                OutlinedButton(
                    onClick = onAddCustomMode,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(PocketCardRadius),
                    border = BorderStroke(1.dp, PocketBorder),
                ) {
                    Text("➕ 나만의 모드 만들기", color = PocketAccent, fontSize = 14.sp)
                }
            }

            // ⑦ 하단 빠른 도구 3열
            Spacer(Modifier.height(14.dp))
            SectionTitle("빠른 도구", "자주 쓰는 세 가지")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(PocketGap)) {
                QuickTool(
                    emoji = "🎙️",
                    label = if (audioImportBusy) "정리 중…" else "녹음 요약",
                    modifier = Modifier.weight(1f),
                    enabled = !audioImportBusy,
                    onClick = onImportAudio,
                )
                QuickTool("🧪", "모의고사 PDF", Modifier.weight(1f), onClick = onMockExamPdf)
                QuickTool("📁", archiveLabel, Modifier.weight(1f), onClick = onOpenArchive)
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "이어폰을 연결하면 Live의 마이크·소리가 이어폰으로 자동 전환됩니다. " +
                    "메모는 Documents/W630_Memos 에 쌓이고, 처음 시작할 때 카메라·마이크 권한을 한 번 허용해 주세요.",
                color = PocketDim,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
        }

        customEditor?.let { editing ->
            PocketCustomModeDialog(
                initial = editing,
                onSave = onSaveCustomMode,
                onDelete = onDeleteCustomMode,
                onDismiss = onDismissCustomEditor,
            )
        }
    }
}

@Composable
private fun HeaderIcon(emoji: String, label: String, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(50),
        colors = CardDefaults.cardColors(containerColor = PocketSurface),
        border = BorderStroke(1.dp, PocketBorder),
        modifier = Modifier
            .size(38.dp)
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(emoji, fontSize = 16.sp)
        }
    }
}

@Composable
private fun SectionTitle(title: String, hint: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = PocketText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text(hint, color = PocketDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SecondaryAction(
    emoji: String,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(PocketCardRadius),
        colors = CardDefaults.cardColors(containerColor = PocketSurface),
        border = BorderStroke(1.dp, PocketBorder),
        modifier = modifier
            .height(52.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(emoji, fontSize = 15.sp)
            Spacer(Modifier.width(6.dp))
            Text(label, color = PocketText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun FavoriteCard(
    item: PocketPinnedItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(PocketCardRadius),
        colors = CardDefaults.cardColors(containerColor = PocketSurfaceRaised),
        border = BorderStroke(1.dp, PocketBorder),
        modifier = modifier
            .height(76.dp)
            .pointerInput(item.key) {
                detectTapGestures(onTap = { onClick() }, onLongPress = { onLongPress() })
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(item.emoji, fontSize = 20.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                item.title,
                color = PocketText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 가로 스크롤 카테고리 칩: `전체(17)` `📚 학습·시험(5)` … */
@Composable
private fun CategoryChips(
    selected: PocketCategory,
    customCount: Int,
    onSelect: (PocketCategory) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PocketCategory.entries.forEach { entry ->
            val count = when (entry) {
                PocketCategory.ALL -> POCKET_MODES.size
                PocketCategory.MINE -> customCount
                else -> POCKET_MODES.count { it.category == entry }
            }
            val active = entry == selected
            Card(
                shape = RoundedCornerShape(50),
                colors = CardDefaults.cardColors(
                    containerColor = if (active) Color(0xFF14303A) else PocketSurface,
                ),
                border = BorderStroke(1.dp, if (active) Color(0x5535E0D0) else PocketBorder),
                modifier = Modifier.clickable { onSelect(entry) },
            ) {
                Text(
                    "${entry.emoji} ${entry.label}($count)",
                    color = if (active) PocketAccent else PocketMuted,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

/**
 * 모드 카드 — 모든 타일이 같은 높이·여백·라운딩: 이모지 1개, 굵은 제목 1줄, 옅은 부제 1줄.
 * ⭐는 고정된 모드에만 아주 옅게 표시하고, 나머지는 길게 눌러 고정합니다(시선 방해 없음).
 */
@Composable
private fun ModeCard(
    emoji: String,
    title: String,
    subtitle: String,
    pinned: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(PocketCardRadius),
        colors = CardDefaults.cardColors(containerColor = PocketSurface),
        border = BorderStroke(1.dp, PocketBorder),
        modifier = modifier
            .height(92.dp)
            .pointerInput(title) {
                detectTapGestures(onTap = { onClick() }, onLongPress = { onLongPress() })
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Text(emoji, fontSize = 18.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    title,
                    color = PocketText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    color = PocketMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (pinned) {
                Text("⭐", fontSize = 10.sp, color = Color(0x66FFD98A))
            }
        }
    }
}

@Composable
private fun QuickTool(
    emoji: String,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(PocketCardRadius),
        colors = CardDefaults.cardColors(containerColor = PocketSurface),
        border = BorderStroke(1.dp, PocketBorder),
        modifier = modifier
            .height(74.dp)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(emoji, fontSize = 18.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                label,
                color = if (enabled) PocketMuted else PocketDim,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** ➕/✏️ 편집 시트: 이모지 · 이름 · 역할 프롬프트, 저장과 삭제. */
@Composable
private fun PocketCustomModeDialog(
    initial: PocketModePins.CustomMode,
    onSave: (PocketModePins.CustomMode) -> Unit,
    onDelete: (PocketModePins.CustomMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var emoji by remember(initial.id) { mutableStateOf(initial.emoji) }
    var title by remember(initial.id) { mutableStateOf(initial.title) }
    var prompt by remember(initial.id) { mutableStateOf(initial.prompt) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "➕ 나만의 커스텀 모드" else "✏️ 모드 편집") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = emoji,
                        onValueChange = { emoji = it.take(4) },
                        label = { Text("이모지") },
                        singleLine = true,
                        modifier = Modifier.width(92.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it.take(20) },
                        label = { Text("모드 이름") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it.take(1_200) },
                    label = { Text("AI 역할·프롬프트") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "예: \"당신은 제 여행 일정을 정리하는 비서입니다. 장소·시간·예산을 한 줄로 정리해 주세요.\"",
                    color = PocketMuted,
                    fontSize = 11.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(initial.copy(emoji = emoji, title = title, prompt = prompt))
            }) { Text("저장") }
        },
        dismissButton = {
            Row {
                if (initial.id.isNotBlank()) {
                    TextButton(onClick = { onDelete(initial) }) { Text("삭제") }
                }
                TextButton(onClick = onDismiss) { Text("닫기") }
            }
        },
    )
}
