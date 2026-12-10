package com.fersaiyan.cyanbridge.ai.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fersaiyan.cyanbridge.plugins.settings.PluginFilterChip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 🎓 과외 노트 (P18, 2026-12-10) — the dedicated study notebook that replaces the raw `.md` list.
 *
 * The screen answers the three questions a student or a parent actually has:
 *
 * - **무엇을 복습해야 하지?** `오늘 복습 (N)` counts the records whose +3/+7/+14일 clock is due; the
 *   record's own `복습 완료 ✓` moves it to the next interval.
 * - **왜 틀렸지?** every card carries the subject, the unit and the 오답 원인 tag, and the explanation
 *   is formatted for reading (`x^2` → `x²`, `[S]/[V]/[O]` roles coloured).
 * - **정답을 미리 보지 않게** the answer is stored apart from the body and hidden behind
 *   `[정답·해설 보기]`, so the student can retry first.
 *
 * The three action buttons at the bottom build follow-up material from the saved records with the
 * user's Gemini key ([TutorReportGenerator]): 변형문제 5문항, 3·7·14일 단어장, 주간 학부모 리포트
 * (shareable through the phone's own chooser). The raw Markdown day notes stay reachable from the
 * header's `📄 원문 .md` menu.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TutorNotebookDialog(
    onDismiss: () -> Unit,
    onOpenRawNotes: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var records by remember { mutableStateOf<List<TutorRecord>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    /** 0 = 오늘 복습, 1 = 전체 기록. */
    var tab by remember { mutableStateOf(0) }
    var tagFilter by remember { mutableStateOf("") }
    var openedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busyId by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<TutorRecord?>(null) }
    var variants by remember { mutableStateOf<TutorReportGenerator.VariantSet?>(null) }
    var vocab by remember { mutableStateOf<TutorReportGenerator.VocabSheet?>(null) }
    var report by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf("") }

    suspend fun reload() {
        val loaded = TutorNotebookStore(context).load()
        records = loaded
        nowMs = System.currentTimeMillis()
    }

    LaunchedEffect(Unit) {
        loading = true
        withContext(Dispatchers.IO) { TutorNotebookStore(context).load() }.let { loaded ->
            records = loaded
            nowMs = System.currentTimeMillis()
        }
        loading = false
    }

    val dueCount = records.count { it.isDue(nowMs) }
    val tags = TutorNotebook.MISTAKE_TAGS
    val shown = when {
        tagFilter.isNotBlank() -> records.filter { it.mistakeTag == tagFilter }
        tab == 0 -> records.filter { it.isDue(nowMs) }
        else -> records
    }

    val rowDateFormat = remember { SimpleDateFormat("MM.dd HH:mm", Locale.getDefault()) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("tutor_notebook"),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
                // ── 머리말 ────────────────────────────────────────────────────────────
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "🎓 과외 노트",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${records.size}건",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onOpenRawNotes) {
                        Text("📄 원문 .md", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = onDismiss) { Text("닫기") }
                }

                // ── 필터 ──────────────────────────────────────────────────────────────
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PluginFilterChip(
                        selected = tab == 0 && tagFilter.isBlank(),
                        onClick = {
                            tab = 0
                            tagFilter = ""
                        },
                        label = "오늘 복습 ($dueCount)",
                        modifier = Modifier.testTag("tutor_tab_due"),
                    )
                    PluginFilterChip(
                        selected = tab == 1 && tagFilter.isBlank(),
                        onClick = {
                            tab = 1
                            tagFilter = ""
                        },
                        label = "전체 기록 (${records.size})",
                        modifier = Modifier.testTag("tutor_tab_all"),
                    )
                    tags.forEach { tag ->
                        val count = records.count { it.mistakeTag == tag }
                        if (count > 0 || tagFilter == tag) {
                            PluginFilterChip(
                                selected = tagFilter == tag,
                                onClick = { tagFilter = if (tagFilter == tag) "" else tag },
                                label = "$tag ($count)",
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                // ── 기록 목록 ─────────────────────────────────────────────────────────
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                        }
                        shown.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                            Text(
                                when {
                                    records.isEmpty() ->
                                        "아직 과외 노트가 없습니다. Live의 🎓 과외에서 단어·문장을 표시하거나\n" +
                                            "“저장해 줘”라고 하면 이곳에 카드로 쌓입니다."
                                    tagFilter.isNotBlank() -> "‘$tagFilter’ 태그의 기록이 없습니다. 「전체 기록」으로 돌아가 보세요."
                                    tab == 0 -> "오늘 복습할 기록이 없습니다. 「전체 기록」에서 지난 기록을 볼 수 있습니다."
                                    else -> "표시할 기록이 없습니다."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        else -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(shown, key = { it.id + it.key }) { record ->
                                val answerOpen = openedIds.contains(record.id)
                                TutorRecordCard(
                                    record = record,
                                    nowMs = nowMs,
                                    dateLabel = rowDateFormat.format(Date(record.createdAtMs)),
                                    answerOpen = answerOpen,
                                    busy = busyId == record.id,
                                    onToggleAnswer = {
                                        openedIds = if (answerOpen) openedIds - record.id else openedIds + record.id
                                    },
                                    onReviewed = {
                                        busyId = record.id
                                        scope.launch {
                                            val advanced = withContext(Dispatchers.IO) {
                                                TutorNotebookStore(context).markReviewed(record)
                                            }
                                            busyId = ""
                                            if (advanced != null) {
                                                reload()
                                                message = "복습 완료 · 다음은 ${advanced.reviewLabel(System.currentTimeMillis())}"
                                            } else {
                                                message = "복습 상태를 저장하지 못했습니다"
                                            }
                                        }
                                    },
                                    onDelete = { pendingDelete = record },
                                )
                            }
                        }
                    }
                }

                // ── 생성 버튼 ─────────────────────────────────────────────────────────
                if (message.isNotBlank()) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            if (generating.isNotBlank()) return@OutlinedButton
                            generating = "변형문제"
                            message = ""
                            scope.launch {
                                TutorReportGenerator.variantQuestions(context, records)
                                    .onSuccess { variants = it }
                                    .onFailure { message = it.message ?: "변형문제를 만들지 못했습니다" }
                                generating = ""
                            }
                        },
                        enabled = generating.isBlank() && records.isNotEmpty(),
                        modifier = Modifier.testTag("tutor_make_variants"),
                    ) { Text(if (generating == "변형문제") "만드는 중…" else "📝 변형문제 5문항") }
                    OutlinedButton(
                        onClick = {
                            if (generating.isNotBlank()) return@OutlinedButton
                            generating = "단어장"
                            message = ""
                            scope.launch {
                                TutorReportGenerator.vocabularySheet(context, records)
                                    .onSuccess { vocab = it }
                                    .onFailure { message = it.message ?: "단어장을 만들지 못했습니다" }
                                generating = ""
                            }
                        },
                        enabled = generating.isBlank() && records.isNotEmpty(),
                        modifier = Modifier.testTag("tutor_make_vocab"),
                    ) { Text(if (generating == "단어장") "만드는 중…" else "📖 3·7·14일 단어장") }
                    OutlinedButton(
                        onClick = {
                            if (generating.isNotBlank()) return@OutlinedButton
                            generating = "리포트"
                            message = ""
                            scope.launch {
                                TutorReportGenerator.weeklyReport(context, records)
                                    .onSuccess { report = it }
                                    .onFailure { message = it.message ?: "리포트를 만들지 못했습니다" }
                                generating = ""
                            }
                        },
                        enabled = generating.isBlank() && records.isNotEmpty(),
                        modifier = Modifier.testTag("tutor_make_report"),
                    ) { Text(if (generating == "리포트") "만드는 중…" else "📊 주간 학부모 리포트") }
                }
                if (generating.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "$generating 생성 중…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    // ── 🗑 삭제 확인 ────────────────────────────────────────────────────────────────
    pendingDelete?.let { record ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("이 기록을 삭제할까요?") },
            text = {
                Column {
                    Text(
                        "${record.subject} · ${record.kind} · ${record.term}",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "과외 노트의 이 항목과 페이지 사진이 지워집니다. 같은 날 다른 기록은 그대로 남습니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = busyId.isBlank(),
                    onClick = {
                        val target = record
                        busyId = target.id
                        pendingDelete = null
                        scope.launch {
                            val deleted = withContext(Dispatchers.IO) {
                                TutorNotebookStore(context).delete(target)
                            }
                            busyId = ""
                            message = if (deleted) "기록을 삭제했습니다" else "기록을 삭제하지 못했습니다"
                            reload()
                        }
                    },
                ) { Text("삭제", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("취소") } },
        )
    }

    // ── 📝 변형문제 결과 ─────────────────────────────────────────────────────────────
    variants?.let { set ->
        var openAnswers by remember(set) { mutableStateOf<Set<Int>>(emptySet()) }
        AlertDialog(
            onDismissRequest = { variants = null },
            title = { Text("📝 변형문제 5문항") },
            text = {
                if (set.questions.isEmpty()) {
                    Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                        Text(
                            "문제를 형식에 맞게 받지 못했습니다. 아래 원문을 그대로 보여 줍니다.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(TutorNotebookFormat.readable(set.raw), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(set.questions, key = { it.number }) { question ->
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                ),
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(
                                        "${question.number}. ${question.type.ifBlank { "변형문제" }}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        TutorNotebookFormat.readable(question.question),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    if (question.hint.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            "💡 ${TutorNotebookFormat.readable(question.hint)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    val open = openAnswers.contains(question.number)
                                    TextButton(
                                        onClick = {
                                            openAnswers = if (open) {
                                                openAnswers - question.number
                                            } else {
                                                openAnswers + question.number
                                            }
                                        },
                                    ) { Text(if (open) "정답·해설 가리기" else "정답·해설 보기") }
                                    if (open && question.answer.isNotBlank()) {
                                        Text(
                                            TutorNotebookFormat.annotated(question.answer),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    TutorReportGenerator.share(
                        context,
                        "📝 과외 변형문제",
                        set.questions.joinToString("\n\n") { question ->
                            "${question.number}. ${question.type}\n${question.question}\n힌트: ${question.hint}\n정답: ${question.answer}"
                        }.ifBlank { set.raw },
                    )
                }) { Text("공유하기") }
            },
            dismissButton = { TextButton(onClick = { variants = null }) { Text("닫기") } },
        )
    }

    // ── 📖 단어장 결과 ──────────────────────────────────────────────────────────────
    vocab?.let { sheet ->
        AlertDialog(
            onDismissRequest = { vocab = null },
            title = { Text("📖 3·7·14일 단어장") },
            text = {
                if (sheet.items.isEmpty()) {
                    Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                        Text(TutorNotebookFormat.readable(sheet.raw), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(sheet.items) { item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(10.dp),
                                    )
                                    .padding(10.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        item.word,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "${item.section} 복습",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                if (item.pronunciation.isNotBlank()) {
                                    Text(
                                        item.pronunciation,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (item.meaning.isNotBlank()) {
                                    Text(
                                        TutorNotebookFormat.readable(item.meaning),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                if (item.example.isNotBlank()) {
                                    Text(
                                        "예) ${TutorNotebookFormat.readable(item.example)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    TutorReportGenerator.share(
                        context,
                        "📖 3·7·14일 단어장",
                        sheet.items.joinToString("\n") { "${it.section}) ${it.word} — ${it.meaning} ${it.pronunciation}".trim() }
                            .ifBlank { sheet.raw },
                    )
                }) { Text("공유하기") }
            },
            dismissButton = { TextButton(onClick = { vocab = null }) { Text("닫기") } },
        )
    }

    // ── 📊 주간 리포트 결과 ─────────────────────────────────────────────────────────
    if (report.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { report = "" },
            title = { Text("📊 주간 학부모 리포트") },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                    Text(TutorNotebookFormat.readable(report), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val shared = TutorReportGenerator.share(context, "📊 주간 학습 리포트", report)
                    if (!shared) message = "공유할 앱을 열지 못했습니다"
                }) { Text("공유하기") }
            },
            dismissButton = { TextButton(onClick = { report = "" }) { Text("닫기") } },
        )
    }
}

/**
 * One saved explanation: subject, unit, 오답 원인, the readable explanation, and the answer behind a
 * spoiler — with the review clock (`D+3 · 오늘 복습`) and its two actions.
 */
@Composable
private fun TutorRecordCard(
    record: TutorRecord,
    nowMs: Long,
    dateLabel: String,
    answerOpen: Boolean,
    busy: Boolean,
    onToggleAnswer: () -> Unit,
    onReviewed: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (record.subject == TutorNoteDocument.SUBJECT_ENGLISH) "영어" else "수학",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    " · ${record.kind}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (record.unit.isNotBlank()) {
                    Text(
                        " · ${record.unit}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    dateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                TutorNotebookFormat.readable(record.term),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            if (record.mistakeTag.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "🏷 ${record.mistakeTag}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFB23C17),
                )
            }
            if (record.meaning.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    TutorNotebookFormat.readable(record.meaning),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (record.pronunciation.isNotBlank()) {
                Text(
                    record.pronunciation,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                TutorNotebookFormat.annotated(record.content),
                style = MaterialTheme.typography.bodySmall,
            )
            if (TutorNotebookFormat.hasRoles(record.content)) {
                Spacer(Modifier.height(2.dp))
                Text(
                    TutorNotebookFormat.roleLegend(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (record.answer.isNotBlank()) {
                TextButton(
                    onClick = onToggleAnswer,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                ) { Text(if (answerOpen) "정답·해설 가리기" else "정답·해설 보기", style = MaterialTheme.typography.labelMedium) }
                if (answerOpen) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Text(
                                TutorNotebookFormat.annotated(record.answer),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    record.reviewLabel(nowMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onReviewed,
                    enabled = !busy,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) {
                    Text("복습 완료 ✓", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onDelete,
                    enabled = !busy,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) { Text("🗑️", style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}
