package com.fersaiyan.cyanbridge.ai.live

import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.fersaiyan.cyanbridge.plugins.settings.PluginFieldLabel
import com.fersaiyan.cyanbridge.plugins.settings.PluginFilterChip
import com.fersaiyan.cyanbridge.plugins.settings.PluginSettingsCard
import com.fersaiyan.cyanbridge.plugins.settings.PluginSettingsScaffold
import com.fersaiyan.cyanbridge.plugins.settings.PluginSettingsSectionTitle
import com.fersaiyan.cyanbridge.plugins.settings.PluginSwitchRow
import com.fersaiyan.cyanbridge.ui.nav.AppRoute
import com.fersaiyan.cyanbridge.ui.nav.NavScreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Gemini 직접 연결, in three compact sections:
 *
 * 1. 연결 상태 & API 키 — one status banner, `Live 시작`, `연결 테스트`, and the key field only while
 *    it is needed (a saved key collapses behind `키 변경`).
 * 2. AI 비서관 모드 — the three modes as one chip row; the frame cadence follows the mode, so there
 *    is no gating switch to explain.
 * 3. 저장소 — the four folders as a 2×2 grid with their item counts; a tap opens the folder in the
 *    file manager and always offers the in-app file list.
 *
 * Everything a first-time user needs to read lives in the `? 도움말` screen instead of on this page.
 */
class GeminiDirectDestination : NavScreen() {

    private data class FolderSummary(val count: Int, val label: String)

    private data class ScreenState(
        val keySaved: Boolean = false,
        val maskedKey: String = "",
        val enabled: Boolean = false,
        val liveModel: String = "gemini-4-live",
        val questionModel: String = "gemini-3.5-flash-lite",
        val testing: Boolean = false,
        val testOk: Boolean? = null,
        val testMessage: String = "",
        val testDetail: String = "",
        val lastTestLine: String = "",
        val assistantEnabled: Boolean = false,
        val assistantModeId: String = AssistantMode.DEFAULT.id,
        val assistantFeedback: Boolean = true,
        val phoneCameraLive: Boolean = true,
        val lastMemoPath: String = "",
        val folders: Map<W630Folder, FolderSummary> = emptyMap(),
        val foldersLoading: Boolean = true,
    )

    private var screen by mutableStateOf(ScreenState())

    /** The folder whose in-app file list is open, and what it holds. */
    private var viewerFolder by mutableStateOf<W630Folder?>(null)
    private var viewerFiles by mutableStateOf<List<W630File>>(emptyList())
    private var viewerLoading by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refresh()
        setContent { GeminiDirectScreen() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val context = applicationContext
        val last = GeminiDirectPrefs.lastTest(context)
        screen = screen.copy(
            keySaved = GeminiDirectPrefs.hasKey(context),
            maskedKey = GeminiDirectPrefs.maskedKey(context),
            enabled = GeminiDirectPrefs.isEnabled(context),
            liveModel = GeminiDirectPrefs.liveModel(context),
            questionModel = GeminiDirectPrefs.questionModel(context),
            lastTestLine = last?.let {
                val at = SimpleDateFormat("MM.dd HH:mm", Locale.getDefault()).format(Date(it.atMs))
                val parts = buildList {
                    add("$at")
                    add(it.model)
                    if (it.setupMs > 0) add("준비 ${it.setupMs}ms")
                    if (it.firstAudioMs > 0) add("첫 음성 ${it.firstAudioMs}ms")
                }
                "마지막 테스트: " + parts.joinToString(" · ")
            }.orEmpty(),
            assistantEnabled = AssistantSecretary.isEnabled(context),
            assistantModeId = AssistantSecretary.mode(context).id,
            assistantFeedback = AssistantSecretary.feedbackEnabled(context),
            phoneCameraLive = PhoneCameraLive.isEnabled(context),
            lastMemoPath = AssistantSecretary.lastMemoPath(context),
        )
        refreshFolders()
    }

    /** Counts what is really on disk, so a tile never claims files the folder does not hold. */
    private fun refreshFolders() {
        lifecycleScope.launch {
            val folders = withContext(Dispatchers.IO) {
                val store = W630DocumentStore(applicationContext)
                W630Folder.entries.associateWith { folder ->
                    FolderSummary(
                        count = runCatching { store.count(folder) }.getOrDefault(0),
                        label = store.pathLabel(folder),
                    )
                }
            }
            screen = screen.copy(folders = folders, foldersLoading = false)
        }
    }

    private fun setAssistantEnabled(enabled: Boolean) {
        AssistantSecretary.setEnabled(applicationContext, enabled)
        refresh()
    }

    private fun setAssistantMode(mode: AssistantMode) {
        AssistantSecretary.setMode(applicationContext, mode)
        refresh()
    }

    private fun shortModeLabel(mode: AssistantMode): String = when (mode) {
        AssistantMode.DEFAULT -> "기본"
        AssistantMode.INSPECTION -> "점검"
        AssistantMode.PASSIVE -> "침묵"
    }

    private fun assistantModeHelp(mode: AssistantMode): String = when (mode) {
        AssistantMode.DEFAULT -> "묻는 말에만 2문장으로 답합니다."
        AssistantMode.INSPECTION -> "순서 누락·이상 징후·위험을 먼저 알립니다."
        AssistantMode.PASSIVE -> "부를 때까지 말하지 않고 기록만 남깁니다."
    }

    /** Writes one real memo, so the Documents path can be checked before the glasses arrive. */
    private fun writeTestMemo() {
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    MemoryLogWriter(applicationContext).save(
                        summary = "AI 비서관 메모 저장 테스트",
                        keyPoints = listOf(
                            "설정 화면에서 저장한 테스트 메모입니다.",
                            "Obsidian 보관함에 W630_Memos 폴더를 추가하면 바로 읽힙니다.",
                        ),
                        category = "테스트",
                        userIntent = "메모 저장 경로 확인",
                        transcript = "",
                        modelReply = "",
                    )
                }
            }
            outcome.onSuccess { saved ->
                AssistantSecretary.recordMemoSaved(applicationContext, saved.markdownPath)
                refresh()
                Toast.makeText(this@GeminiDirectDestination, "저장: ${saved.markdownPath}", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                Toast.makeText(this@GeminiDirectDestination, "저장 실패: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun saveKey(raw: String) {
        val key = GeminiDirectPrefs.normalizeKey(raw)
        if (!GeminiDirectPrefs.isKeyPlausible(key)) {
            // AI Studio's key list shows a shortened key; copying that value is the usual mistake.
            val hint = if (key.contains("…") || key.contains("...")) {
                "키가 중간에 잘려 있습니다. AI Studio에서 그 키를 열고 '키 복사'로 전체 키를 복사해 붙여넣으세요."
            } else {
                "AIza… 또는 AQ.…로 시작하는 Gemini API 키를 붙여넣으세요."
            }
            Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
            return
        }
        GeminiDirectPrefs.setApiKey(this, key)
        // Saving a working key is the user asking for direct mode; the switch stays visible to turn it off.
        GeminiDirectPrefs.setEnabled(this, true)
        GeminiDirectWarmup.warm(this)
        refresh()
        screen = screen.copy(testMessage = "", testOk = null, testDetail = "")
        Toast.makeText(this, "키를 저장했습니다. 연결 테스트로 확인하세요.", Toast.LENGTH_SHORT).show()
    }

    private fun clearKey() {
        GeminiDirectPrefs.clearApiKey(this)
        GeminiDirectPrefs.setEnabled(this, false)
        refresh()
        screen = screen.copy(testMessage = "", testOk = null, testDetail = "")
    }

    private fun setEnabled(enabled: Boolean) {
        if (enabled && !GeminiDirectPrefs.hasKey(this)) {
            Toast.makeText(this, "먼저 개인 Gemini API 키를 저장하세요.", Toast.LENGTH_SHORT).show()
            return
        }
        GeminiDirectPrefs.setEnabled(this, enabled)
        if (enabled) GeminiDirectWarmup.warm(this)
        refresh()
    }

    private fun testConnection() {
        if (screen.testing) return
        screen = screen.copy(testing = true, testMessage = "연결하는 중…", testOk = null, testDetail = "")
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) { GeminiDirectConnectionTest(applicationContext).run() }
            screen = screen.copy(
                testing = false,
                testOk = outcome.ok,
                testMessage = outcome.message,
                testDetail = listOf(outcome.detail, outcome.model).filter { it.isNotBlank() }.joinToString(" · "),
            )
            refresh()
        }
    }

    private fun startLive() {
        if (!GeminiDirectPrefs.hasKey(this)) {
            Toast.makeText(this, "먼저 개인 Gemini API 키를 저장하세요.", Toast.LENGTH_LONG).show()
            return
        }
        if (!GeminiDirectPrefs.isEnabled(this)) setEnabled(true)
        startActivity(
            AppRoute.GEMINI_LIVE.intent(this)
                .putExtra(GeminiLiveDestination.EXTRA_AUTO_START, true),
        )
    }

    /**
     * 🌐 마주보기 실시간 통역 quick launch: Live starts and the split interpreter screen comes up
     * with the stored language pair (say "영어 통역 시작" or pick another chip there).
     */
    private fun startInterpreter() {
        if (!GeminiDirectPrefs.hasKey(this)) {
            Toast.makeText(this, "먼저 개인 Gemini API 키를 저장하세요.", Toast.LENGTH_LONG).show()
            return
        }
        if (!GeminiDirectPrefs.isEnabled(this)) setEnabled(true)
        startActivity(
            AppRoute.GEMINI_LIVE.intent(this)
                .putExtra(GeminiLiveDestination.EXTRA_AUTO_START, true)
                .putExtra(GeminiLiveDestination.EXTRA_INTERPRETER, true),
        )
    }

    /** One tap on a folder: the file manager when it accepts the folder, the in-app list otherwise. */
    private fun openFolder(folder: W630Folder) {
        val opened = W630StorageActions.openFolder(this, folder)
        if (!opened) {
            Toast.makeText(this, "${folder.pathLabel} 폴더를 앱에서 엽니다", Toast.LENGTH_SHORT).show()
            openViewer(folder)
        } else {
            Toast.makeText(this, "파일 앱에서 ${folder.folder} 폴더를 열었습니다", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openViewer(folder: W630Folder) {
        viewerFolder = folder
        viewerLoading = true
        viewerFiles = emptyList()
        lifecycleScope.launch {
            val files = withContext(Dispatchers.IO) { W630DocumentStore(applicationContext).files(folder) }
            viewerFiles = files
            viewerLoading = false
        }
    }

    private fun openFile(folder: W630Folder, file: W630File) {
        val opened = W630StorageActions.openFile(this, W630DocumentStore(applicationContext), file)
        if (!opened) Toast.makeText(this, "${file.name}을(를) 열 수 있는 앱이 없습니다", Toast.LENGTH_LONG).show()
    }

    private fun shareFile(folder: W630Folder, file: W630File) {
        val shared = W630StorageActions.shareFile(this, W630DocumentStore(applicationContext), file)
        if (!shared) Toast.makeText(this, "${file.name}을(를) 공유할 수 없습니다", Toast.LENGTH_LONG).show()
    }

    @Composable
    private fun GeminiDirectScreen() {
        var keyInput by remember { mutableStateOf("") }
        var showKey by remember { mutableStateOf(false) }
        var keyExpanded by remember { mutableStateOf(false) }
        var confirmingDelete by remember { mutableStateOf(false) }
        var showAdvanced by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()

        PluginSettingsScaffold(
            title = "Gemini 직접 연결",
            onBack = ::finish,
            actions = {
                TextButton(onClick = { startActivity(AppRoute.GEMINI_HELP.intent(this@GeminiDirectDestination)) }) {
                    Text("? 도움말")
                }
            },
        ) {
            // ── 1) 연결 상태 & API 키 ────────────────────────────────────────────
            PluginSettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(
                                color = when {
                                    screen.testOk == false -> MaterialTheme.colorScheme.error
                                    screen.keySaved -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.outline
                                },
                                shape = CircleShape,
                            ),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            screen.keySaved && screen.testOk == true -> "연결 확인됨"
                            screen.keySaved -> "키 연결됨"
                            else -> "미연결"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.weight(1f))
                    if (screen.keySaved) {
                        Text(
                            screen.maskedKey,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = ::startLive,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("gemini_direct_start"),
                    ) { Text("Live 시작") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { scope.launch { testConnection() } },
                        enabled = screen.keySaved && !screen.testing,
                        modifier = Modifier.testTag("gemini_direct_test"),
                    ) { Text(if (screen.testing) "확인 중…" else "연결 테스트") }
                    if (screen.testing) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = ::startInterpreter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gemini_direct_interpreter"),
                ) { Text("🌐 실시간 통역 시작") }
                if (screen.testMessage.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        screen.testMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = when (screen.testOk) {
                            true -> MaterialTheme.colorScheme.primary
                            false -> MaterialTheme.colorScheme.error
                            null -> MaterialTheme.colorScheme.onSurface
                        },
                    )
                    if (screen.testDetail.isNotBlank()) {
                        Text(
                            screen.testDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (screen.lastTestLine.isNotBlank() && !screen.testing) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        screen.lastTestLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val keyFieldVisible = !screen.keySaved || keyExpanded
                if (keyFieldVisible) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gemini_direct_key"),
                        label = { Text("Gemini API 키 (AQ.… 또는 AIza…)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showKey = !showKey }) {
                                Text(if (showKey) "숨기기" else "표시")
                            }
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = {
                                saveKey(keyInput)
                                keyInput = ""
                                keyExpanded = false
                            },
                            modifier = Modifier.testTag("gemini_direct_save"),
                        ) { Text("키 저장") }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { confirmingDelete = true }, enabled = screen.keySaved) {
                            Text("키 삭제")
                        }
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { keyExpanded = true }) { Text("키 변경") }
                        TextButton(onClick = { confirmingDelete = true }) { Text("키 삭제") }
                        Spacer(Modifier.weight(1f))
                        PluginFilterChip(
                            selected = screen.enabled,
                            onClick = { setEnabled(!screen.enabled) },
                            label = if (screen.enabled) "직접 연결 켜짐" else "릴레이 사용",
                        )
                    }
                }
            }

            // ── 2) AI 비서관 모드 ───────────────────────────────────────────────
            PluginSettingsSectionTitle("AI 비서관")
            PluginSettingsCard {
                PluginSwitchRow(
                    label = "AI 비서관 모드",
                    checked = screen.assistantEnabled,
                    onCheckedChange = { setAssistantEnabled(it) },
                )
                if (screen.assistantEnabled) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistantMode.values().forEach { mode ->
                            PluginFilterChip(
                                selected = screen.assistantModeId == mode.id,
                                onClick = { setAssistantMode(mode) },
                                label = shortModeLabel(mode),
                            )
                        }
                    }
                    val mode = AssistantMode.fromId(screen.assistantModeId)
                    Text(
                        "${assistantModeHelp(mode)} 프레임 자동 ${AssistantSecretary.frameGateDescription(applicationContext)}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    PluginSwitchRow(
                        label = "상태 비프음·진동",
                        checked = screen.assistantFeedback,
                        onCheckedChange = {
                            AssistantSecretary.setFeedbackEnabled(applicationContext, it)
                            refresh()
                        },
                    )
                }
                Spacer(Modifier.height(4.dp))
                PluginSwitchRow(
                    label = "폰 카메라 Live",
                    checked = screen.phoneCameraLive,
                    onCheckedChange = {
                        PhoneCameraLive.setEnabled(applicationContext, it)
                        refresh()
                    },
                )
                Text(
                    if (PhoneCameraLive.glassesConnected(applicationContext)) {
                        "안경이 연결되어 있어 안경 카메라를 씁니다."
                    } else {
                        "안경이 연결되지 않았을 때 휴대전화 카메라로 봅니다."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (screen.assistantEnabled) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = ::writeTestMemo) { Text("메모 저장 테스트") }
                        if (screen.lastMemoPath.isNotBlank()) {
                            Text(
                                screen.lastMemoPath.substringAfterLast('/'),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // ── 3) 저장소 ───────────────────────────────────────────────────────
            PluginSettingsSectionTitle("저장소")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FolderTile(W630Folder.MEMOS, Modifier.weight(1f))
                FolderTile(W630Folder.PHOTOS, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FolderTile(W630Folder.VIDEOS, Modifier.weight(1f))
                FolderTile(W630Folder.SHORTS, Modifier.weight(1f))
            }

            TextButton(onClick = { showAdvanced = !showAdvanced }) {
                Text(if (showAdvanced) "고급 설정 닫기" else "고급 설정 · 모델과 지연")
            }
            if (showAdvanced) {
                PluginSettingsCard {
                    PluginFieldLabel("실시간 대화 모델")
                    Spacer(Modifier.height(6.dp))
                    GeminiDirectPrefs.LIVE_MODELS.forEach { choice ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PluginFilterChip(
                                selected = screen.liveModel == choice.id,
                                onClick = {
                                    GeminiDirectPrefs.setLiveModel(applicationContext, choice.id)
                                    refresh()
                                },
                                label = choice.label,
                            )
                        }
                        Text(
                            "${choice.id} · ${choice.detail}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    PluginFieldLabel("사진 질문(한 번 묻기) 모델")
                    Spacer(Modifier.height(6.dp))
                    GeminiDirectPrefs.QUESTION_MODELS.forEach { choice ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PluginFilterChip(
                                selected = screen.questionModel == choice.id,
                                onClick = {
                                    GeminiDirectPrefs.setQuestionModel(applicationContext, choice.id)
                                    refresh()
                                },
                                label = choice.label,
                            )
                        }
                        Text(
                            "${choice.id} · ${choice.detail}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }

        if (confirmingDelete) {
            AlertDialog(
                onDismissRequest = { confirmingDelete = false },
                title = { Text("키를 삭제할까요?") },
                text = { Text("저장된 Gemini API 키를 지우고 직접 연결을 끕니다. 기존 CyanBridge 릴레이 경로로 돌아갑니다.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmingDelete = false
                        keyExpanded = false
                        clearKey()
                    }) { Text("삭제") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingDelete = false }) { Text("취소") }
                },
            )
        }

        viewerFolder?.let { folder ->
            FolderViewerDialog(
                folder = folder,
                files = viewerFiles,
                loading = viewerLoading,
                onClose = { viewerFolder = null },
                onOpenFile = { openFile(folder, it) },
                onShareFile = { shareFile(folder, it) },
                onOpenSystemFolder = {
                    if (W630StorageActions.openFolder(this, folder)) {
                        Toast.makeText(this, "파일 앱에서 열었습니다", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "이 휴대전화의 파일 앱이 폴더 열기를 지원하지 않습니다", Toast.LENGTH_LONG).show()
                    }
                },
            )
        }
    }

    /** One folder of the 2×2 grid: name, item count, path, and a tap that opens it. */
    @Composable
    private fun FolderTile(folder: W630Folder, modifier: Modifier = Modifier) {
        val summary = screen.folders[folder]
        PluginSettingsCardContent(modifier) {
            Text(
                folder.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                when {
                    summary == null && screen.foldersLoading -> "…"
                    summary == null -> "0개"
                    else -> "${summary.count}개"
                },
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                "${folder.hint} · ${summary?.label ?: folder.pathLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            TextButton(
                onClick = { openViewer(folder) },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
            ) { Text("목록", style = MaterialTheme.typography.labelMedium) }
        }
    }

    /** The card look of [PluginSettingsCard] for a grid cell that is itself tappable. */
    @Composable
    private fun PluginSettingsCardContent(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
        androidx.compose.material3.Card(
            modifier = modifier,
            colors = androidx.compose.material3.CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Column(modifier = Modifier.padding(14.dp)) { content() }
        }
    }

    /** The in-app fallback: what the folder holds, tap to open, share per file. */
    @Composable
    private fun FolderViewerDialog(
        folder: W630Folder,
        files: List<W630File>,
        loading: Boolean,
        onClose: () -> Unit,
        onOpenFile: (W630File) -> Unit,
        onShareFile: (W630File) -> Unit,
        onOpenSystemFolder: () -> Unit,
    ) {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text("${folder.title} · ${folder.pathLabel}") },
            text = {
                Column {
                    if (loading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("불러오는 중…", style = MaterialTheme.typography.bodySmall)
                        }
                    } else if (files.isEmpty()) {
                        Text(
                            "아직 저장된 파일이 없습니다.\nLive 대화에서 \"메모해 줘\" 또는 Live 화면의 \"사진 저장\"으로 만들면 이 폴더에 쌓입니다.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                            items(files, key = { it.pathLabel }) { file ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenFile(file) }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            file.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${formatSize(file.sizeBytes)} · ${formatDate(file.modifiedMs)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    TextButton(onClick = { onShareFile(file) }) { Text("공유") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onOpenSystemFolder) { Text("파일 앱에서 열기") }
            },
            dismissButton = {
                TextButton(onClick = onClose) { Text("닫기") }
            },
        )
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.getDefault(), "%.1fMB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format(Locale.getDefault(), "%.0fKB", bytes / 1024.0)
        else -> "${bytes}B"
    }

    private fun formatDate(ms: Long): String =
        SimpleDateFormat("MM.dd HH:mm", Locale.getDefault()).format(Date(ms))
}
