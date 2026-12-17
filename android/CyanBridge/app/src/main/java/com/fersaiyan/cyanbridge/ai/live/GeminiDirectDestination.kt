package com.fersaiyan.cyanbridge.ai.live

import android.app.Activity
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import kotlinx.coroutines.delay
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

    companion object {
        /** 제미나이 포켓 홈의 보관함 카드에서 해당 폴더 목록을 바로 열 때 넘기는 W630Folder.folder 이름. */
        const val EXTRA_OPEN_FOLDER = "gemini_direct_open_folder"
    }

    private data class FolderSummary(val count: Int, val label: String)

    private data class ScreenState(
        val keySaved: Boolean = false,
        val maskedKey: String = "",
        val enabled: Boolean = false,
        val liveModel: String = GeminiDirectPrefs.DEFAULT_LIVE_MODEL,
        val questionModel: String = "gemini-3.5-flash-lite",
        val testing: Boolean = false,
        val testOk: Boolean? = null,
        val testMessage: String = "",
        val testDetail: String = "",
        val lastTestLine: String = "",
        val assistantEnabled: Boolean = false,
        val assistantModeId: String = AssistantMode.DEFAULT.id,
        val assistantFeedback: Boolean = true,
        val pinnedModes: List<String> = emptyList(),
        val idleSleepMinutes: Int = LiveIdleSleep.DEFAULT_MINUTES,
        val phoneCameraLive: Boolean = true,
        /** 🌐 통역 시 음성·대화 자동 저장(기본 꺼짐): 통역을 시작할 때부터 저장할지. */
        val interpreterAutoSave: Boolean = false,
        val autoRecipe: Boolean = true,
        /** 🧠 개인 기억 (P19): 메모·회의 요약·풀이 노트를 세션에 넣고 search_my_notes 로 찾는다. */
        val personalMemory: Boolean = true,
        val memoryCount: Int = 0,
        /** 🧭 귀로 듣는 길안내 (P19): 회전을 음성으로 읽어 준다. */
        val navVoice: Boolean = true,
        val lastMemoPath: String = "",
        val folders: Map<W630Folder, FolderSummary> = emptyMap(),
        val foldersLoading: Boolean = true,
    )

    private var screen by mutableStateOf(ScreenState())

    /** The folder whose in-app file list is open, and what it holds. */
    private var viewerFolder by mutableStateOf<W630Folder?>(null)
    private var viewerFiles by mutableStateOf<List<W630File>>(emptyList())
    private var viewerLoading by mutableStateOf(false)
    /** 📝 메모 보기의 종류 필터 (#2098): 전체 / 일반 / 🎙️ / 🔍 / 📚. */
    private var memoFilter by mutableStateOf(W630MemoFilter.ALL)

    /** 🎓 과외 노트 (P18): the dedicated notebook screen over the raw `.md` list. */
    private var notebookOpen by mutableStateOf(false)

    /** A 🗑 waiting for the user's answer: one file, or every file the open list shows (목록 비우기). */
    private data class PendingDelete(
        val files: List<W630File>,
        val scope: String,
        val single: Boolean,
    )

    private var pendingDelete by mutableStateOf<PendingDelete?>(null)
    private var deleteBusy by mutableStateOf(false)
    /** Files Android stopped at (a row the app did not write), retried once the user confirms. */
    private var awaitingConfirmation by mutableStateOf<List<W630File>>(emptyList())

    /**
     * Android's own one-tap permission for deleting a file the app did not write: Android 11+ deletes
     * the rows itself when the user agrees, Android 10 only opens the door for our retry.
     */
    private val deleteConfirmation = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result -> onDeleteConfirmed(result.resultCode == Activity.RESULT_OK) }

    /** In-app viewers: a memo/subtitle/script reader, an image viewer and a video player. */
    private data class TextSheet(
        val file: W630File,
        val body: String,
        val loading: Boolean = false,
    )

    private data class ImageSheet(val file: W630File, val bitmap: Bitmap)

    private var textSheet by mutableStateOf<TextSheet?>(null)
    private var imageSheet by mutableStateOf<ImageSheet?>(null)
    private var videoSheet by mutableStateOf<W630File?>(null)
    private var audioSheet by mutableStateOf<W630File?>(null)
    private var videoViewRef: VideoView? = null

    private var shortsBusy by mutableStateOf(false)
    private var shortsMessage by mutableStateOf("")

    /** 🧠 개인 기억 미리보기: the digest the next Live session is given, or null while closed. */
    private var memoryPreview by mutableStateOf<String?>(null)
    private var memoryPreviewLoading by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refresh()
        // 제미나이 포켓 홈의 보관함 카드(메모·사진·영상·쇼츠) → 파일 아이콘을 누르지 않아도 해당 목록을 바로 연다.
        intent.getStringExtra(EXTRA_OPEN_FOLDER)?.let { raw ->
            W630Folder.entries.firstOrNull { it.folder == raw }?.let { folder -> openViewer(folder) }
        }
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
            pinnedModes = AssistantSecretary.pinnedModes(context).map { it.id },
            idleSleepMinutes = AssistantSecretary.idleSleepMinutes(context),
            phoneCameraLive = PhoneCameraLive.isEnabled(context),
            interpreterAutoSave = InterpreterMode.autoSave(context),
            autoRecipe = RecipeGuide.autoEnabled(context),
            personalMemory = PersonalMemory.isEnabled(context),
            navVoice = VoiceNavGuide.isVoiceEnabled(context),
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
        // 🧠 개인 기억: how many notes the assistant can actually answer from.
        lifecycleScope.launch {
            val count = runCatching { PersonalMemory.count(applicationContext) }.getOrDefault(0)
            screen = screen.copy(memoryCount = count)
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

    /**
     * 🧠 기억 미리보기 (P19): builds the same digest a Live session receives, so the user can see
     * exactly which of their notes the assistant starts from.
     */
    private fun previewMemoryDigest() {
        if (memoryPreviewLoading) return
        memoryPreviewLoading = true
        lifecycleScope.launch {
            val digest = runCatching { PersonalMemory.digest(applicationContext) }.getOrDefault("")
            memoryPreview = digest.ifBlank { "아직 기억할 기록이 없습니다. 메모·회의 요약을 저장하면 여기에 모입니다." }
            memoryPreviewLoading = false
        }
    }

    private fun shortModeLabel(mode: AssistantMode): String = mode.shortLabel

    /**
     * A wrapping chip row: chips keep their natural width, at most three share a line, and a fourth
     * chip starts the next line instead of being pushed over the screen edge. Used by every chip
     * group on this screen (modes, pinned modes, idle sleep, memo filters) so none of them can clip.
     */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun ChipWrap(content: @Composable FlowRowScope.() -> Unit) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = 3,
            content = content,
        )
    }

    /** `📌 즐겨찾기 고정 편집 (2/4개) ▾` — the one row that opens and closes the pin picker. */
    @Composable
    private fun PinEditorHeader(count: Int, expanded: Boolean, onToggle: () -> Unit) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .testTag("w630_pin_editor_toggle")
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "📌 즐겨찾기 고정 편집 (${count}/${AssistantSecretary.MAX_PINNED_MODES}개)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (expanded) "▴ 접기" else "▾ 펼치기",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }

    /**
     * The selected mode on one tidy panel: what it does, the frame cadence it runs at, and at most one
     * extra line the [AssistantMode.help] sentence does not already say — no sentence twice.
     */
    @Composable
    private fun ModeSummaryBox(mode: AssistantMode) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    "✓ 지금 모드 · ${mode.label}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(4.dp))
                Text(mode.help, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(2.dp))
                Text(
                    "프레임 자동 ${AssistantSecretary.frameGateDescription(applicationContext)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                modeExtraLine(mode)?.let { extra ->
                    Spacer(Modifier.height(2.dp))
                    Text(
                        extra,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    /** Only what [AssistantMode.help] does not already state, so the panel never repeats itself. */
    private fun modeExtraLine(mode: AssistantMode): String? = when (mode) {
        AssistantMode.WHISPER_FACT_CHECK ->
            "Live 화면의 🎧 버튼을 누르면 방금 들린 용어를 바로 묻습니다."
        AssistantMode.STUDY_TUTOR ->
            "풀이는 Documents/W630_Memos/StudyNotes/<과목>/<날짜>.md 에 저장됩니다."
        AssistantMode.ART_DOCENT ->
            "\"도슨트 기록\"이라고 하면 art_docent 메모로 남깁니다."
        AssistantMode.TUTOR_COACH ->
            "과외 노트는 Documents/W630_Memos/TutorNotes/<과목>/<날짜>.md 에 쌓입니다. 📄 오답 스캔과 🧪 5문항 모의고사 PDF도 같은 오답을 씁니다."
        AssistantMode.MEETING_SUMMARY ->
            "요약은 Documents/W630_Memos/MeetingNotes/<날짜>.md 에 쌓이고, Live 화면의 📝 패널에서 📤 공유로 삼성 노트·카카오톡에 바로 보냅니다."
        AssistantMode.SPEAKING_COACH ->
            "교정한 표현은 Documents/W630_Memos/SpeakingNotes/<날짜>.md 에 쌓이고, Live 화면의 📌 저장 버튼으로 바로 남깁니다."
        AssistantMode.REVIEW_RADIO ->
            "과외 노트의 +3/+7/+14일 복습 대상·오답·교정 표현·최근 메모를 모아 시작하므로, 카메라 없이 이어폰만으로 들을 수 있습니다."
        AssistantMode.MENU_ORDER ->
            "주문 문장은 Live 화면의 🍽️ 주문 카드 버튼으로 다시 띄울 수 있습니다."
        else -> null
    }

    /** 🧪 내 오답 5문항 모의고사 (v5): build the PDF and open the share sheet for it. */
    private fun makeMockExamPdf() {
        lifecycleScope.launch {
            val questions = ExamMock.questions(applicationContext)
            if (questions.isEmpty()) {
                Toast.makeText(this@GeminiDirectDestination, "오답 기록이 아직 없습니다. 과외 모드나 오답 스캔으로 먼저 쌓아 주세요.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val pdf = ExamMock.writePdf(applicationContext, questions)
            if (pdf == null) {
                Toast.makeText(this@GeminiDirectDestination, "모의고사 PDF를 만들지 못했습니다", Toast.LENGTH_LONG).show()
                return@launch
            }
            Toast.makeText(this@GeminiDirectDestination, ExamMock.savedLine(pdf), Toast.LENGTH_LONG).show()
            if (!ExamMock.share(this@GeminiDirectDestination, pdf, open = false)) {
                Toast.makeText(this@GeminiDirectDestination, "PDF를 저장했습니다: ${pdf.documentPath}", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Writes one real memo, so the Documents path can be checked before the glasses arrive. */    private fun writeTestMemo() {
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

    /**
     * 🍳 오늘의 레시피 보기: Live starts on that question, so the answer is spoken without typing.
     * The daily automatic version (once a day) is the switch above it.
     */
    private fun startRecipeGuide() {
        if (!GeminiDirectPrefs.hasKey(this)) {
            Toast.makeText(this, "먼저 개인 Gemini API 키를 저장하세요.", Toast.LENGTH_LONG).show()
            return
        }
        if (!GeminiDirectPrefs.isEnabled(this)) setEnabled(true)
        startActivity(
            AppRoute.GEMINI_LIVE.intent(this)
                .putExtra(GeminiLiveDestination.EXTRA_AUTO_START, true)
                .putExtra(GeminiLiveDestination.EXTRA_INITIAL_PROMPT, RecipeGuide.quickPrompt()),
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
        // Every folder opens on 전체; a filter chosen in the memo list never hides another folder's files.
        memoFilter = W630MemoFilter.ALL
        lifecycleScope.launch {
            val files = withContext(Dispatchers.IO) { W630DocumentStore(applicationContext).files(folder) }
            viewerFiles = files
            viewerLoading = false
        }
    }

    private fun openFile(folder: W630Folder, file: W630File) {
        openViewerFile(file)
    }

    private fun shareFile(file: W630File) {
        val shared = W630StorageActions.shareFile(this, W630DocumentStore(applicationContext), file)
        if (!shared) Toast.makeText(this, "${file.name}을(를) 공유할 수 없습니다", Toast.LENGTH_LONG).show()
    }

    /**
     * A tap on any stored file opens it *inside* the app: text and subtitles in the reader, photos in
     * the image viewer, videos in a player. No installed viewer app is needed, and each sheet still
     * offers 공유 and "외부 앱으로 열기".
     */
    private fun openViewerFile(file: W630File) {
        val store = W630DocumentStore(applicationContext)
        when (W630StorageActions.kindOf(file.name)) {
            W630FileKind.TEXT -> {
                textSheet = TextSheet(file, "", loading = true)
                lifecycleScope.launch {
                    val body = withContext(Dispatchers.IO) {
                        store.readText(file) ?: "이 파일을 읽지 못했습니다. '외부 앱'으로 열어 보세요."
                    }
                    textSheet = TextSheet(file, body)
                }
            }
            W630FileKind.IMAGE -> lifecycleScope.launch {
                val bitmap = withContext(Dispatchers.IO) { loadPreviewBitmap(store, file) }
                if (bitmap == null) {
                    Toast.makeText(this@GeminiDirectDestination, "${file.name}을(를) 열 수 없습니다", Toast.LENGTH_LONG).show()
                } else {
                    imageSheet = ImageSheet(file, bitmap)
                }
            }
            W630FileKind.VIDEO -> videoSheet = file
            W630FileKind.AUDIO -> audioSheet = file
            W630FileKind.OTHER -> openExternal(file)
        }
    }

    /** Decodes a stored image for the viewer, downsampled so a 12MP photo cannot exhaust memory. */
    private fun loadPreviewBitmap(store: W630DocumentStore, file: W630File): Bitmap? {
        val bytes = store.readBytes(file, maxBytes = 24 * 1024 * 1024) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest > 0 && longest / (sample * 2) >= 1440) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }.getOrNull()
    }

    private fun openExternal(file: W630File) {
        val opened = W630StorageActions.openFile(this, W630DocumentStore(applicationContext), file)
        if (!opened) Toast.makeText(this, "${file.name}을(를) 열 수 있는 앱이 없습니다", Toast.LENGTH_LONG).show()
    }

    private fun closeVideo() {
        runCatching { videoViewRef?.stopPlayback() }
        videoViewRef = null
        videoSheet = null
    }

    /** 🗑 on one file in the list: ask first, then delete just that file. */
    private fun requestDeleteFile(file: W630File) {
        if (deleteBusy) return
        pendingDelete = PendingDelete(listOf(file), file.name, single = true)
    }

    /** 🗑 목록 비우기: the files the list shows right now — the chosen 메모 filter, or the whole folder. */
    private fun requestClearList(files: List<W630File>, scope: String) {
        if (deleteBusy || files.isEmpty()) return
        pendingDelete = PendingDelete(files.toList(), scope, single = false)
    }

    private fun cancelDelete() {
        if (!deleteBusy) pendingDelete = null
    }

    private fun performDelete(plan: PendingDelete) {
        if (deleteBusy) return
        deleteBusy = true
        val store = W630DocumentStore(applicationContext)
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) { store.deleteFiles(plan.files) }
            deleteBusy = false
            pendingDelete = null
            refreshAfterDelete(plan.files)
            // When Android wants its own confirmation first, the count is announced after that answer.
            if (outcome.deleted > 0 || outcome.confirmation == null) {
                announceDelete(plan.files, outcome.deleted, outcome.failed)
            }
            val request = outcome.confirmation
            if (request != null) {
                awaitingConfirmation = plan.files.filter { it.contentUri != null }
                val launched = runCatching {
                    deleteConfirmation.launch(IntentSenderRequest.Builder(request).build())
                }.isSuccess
                if (!launched) {
                    awaitingConfirmation = emptyList()
                    Toast.makeText(this@GeminiDirectDestination, "삭제 확인 창을 열 수 없습니다", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** The user answered Android's own delete request: the list and the tile counts are what is stale. */
    private fun onDeleteConfirmed(confirmed: Boolean) {
        val files = awaitingConfirmation
        awaitingConfirmation = emptyList()
        if (!confirmed) {
            Toast.makeText(this, "삭제를 취소했습니다", Toast.LENGTH_SHORT).show()
            return
        }
        // Android 10's permission only opens the door; the delete itself is still ours to repeat.
        val retry = Build.VERSION.SDK_INT < Build.VERSION_CODES.R && files.isNotEmpty()
        lifecycleScope.launch {
            val again = if (retry) {
                withContext(Dispatchers.IO) {
                    W630DocumentStore(applicationContext).deleteFiles(files)
                }
            } else {
                W630DeleteResult(deleted = files.size)
            }
            refreshAfterDelete(files)
            announceDelete(files, again.deleted, again.failed)
        }
    }

    private fun refreshAfterDelete(files: List<W630File>) {
        closeDeletedSheets(files)
        refreshFolders()
        reloadViewerFiles()
    }

    private fun announceDelete(files: List<W630File>, deleted: Int, failed: Int) {
        val text = when {
            files.size == 1 && deleted == 1 -> "\"${files.first().name}\" 파일을 삭제했습니다"
            deleted > 0 && failed > 0 -> "${deleted}개 파일을 삭제했습니다 · ${failed}개는 남았습니다"
            deleted > 0 -> "${deleted}개 파일을 삭제했습니다"
            else -> "파일을 삭제하지 못했습니다"
        }
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    /** A viewer left open on a file that has just been deleted is closed instead of showing a ghost. */
    private fun closeDeletedSheets(files: List<W630File>) {
        if (files.isEmpty()) return
        val paths = files.map { it.pathLabel }.toSet()
        fun gone(file: W630File?): Boolean = file != null && file.pathLabel in paths
        if (gone(textSheet?.file)) textSheet = null
        if (gone(imageSheet?.file)) imageSheet = null
        if (gone(videoSheet)) closeVideo()
        if (gone(audioSheet)) audioSheet = null
    }

    /** Re-reads the open folder so a deleted file leaves the list without reopening the dialog. */
    private fun reloadViewerFiles() {
        val folder = viewerFolder ?: return
        lifecycleScope.launch {
            val files = withContext(Dispatchers.IO) {
                runCatching { W630DocumentStore(applicationContext).files(folder) }.getOrDefault(emptyList())
            }
            if (viewerFolder == folder) {
                viewerFiles = files
                viewerLoading = false
            }
        }
    }

    /** 🎬 숏츠 만들기: scenes → Gemini title/subtitles → MP4 with the captions burned in. */
    private fun buildShorts() {
        if (shortsBusy) return
        shortsBusy = true
        shortsMessage = "장면을 모으는 중…"
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                ShortsPipeline.build(applicationContext, durationSec = 15) { stage ->
                    runOnUiThread { shortsMessage = stage }
                }
            }
            shortsBusy = false
            shortsMessage = outcome.message
            Toast.makeText(this@GeminiDirectDestination, outcome.message, Toast.LENGTH_LONG).show()
            refresh()
            if (outcome.ok) openViewer(W630Folder.SHORTS)
        }
    }

    @Composable
    private fun GeminiDirectScreen() {
        var keyInput by remember { mutableStateOf("") }
        var showKey by remember { mutableStateOf(false) }
        var keyExpanded by remember { mutableStateOf(false) }
        var confirmingDelete by remember { mutableStateOf(false) }
        var showAdvanced by remember { mutableStateOf(false) }
        // 📌 즐겨찾기 고정 편집은 기본 접힘: 화면을 열 때마다 16개 칩이 펼쳐져 있지 않게 한다.
        var pinEditorOpen by remember { mutableStateOf(false) }
        // 🛡️ API 과금 가드레일 (v5): 세션 시간 제한과 백그라운드 자동 종료 선택.
        var guardTimeMinutes by remember { mutableStateOf(LiveCostGuard.timeLimitMinutes(applicationContext)) }
        var guardBackgroundMinutes by remember { mutableStateOf(LiveCostGuard.backgroundMinutes(applicationContext)) }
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
                Spacer(Modifier.height(6.dp))
                // 🌐 통역 저장은 필요할 때만(기본 꺼짐): 켜 두면 통역이 시작될 때부터 음성·대화를 남긴다.
                // P14 의 정리된 배치를 지키려고 한 줄 짜리 스위치만 두고, 자세한 설명은 아래 한 줄로 끝낸다.
                PluginSwitchRow(
                    label = "통역 시 음성·대화 자동 저장",
                    checked = screen.interpreterAutoSave,
                    onCheckedChange = {
                        InterpreterMode.setAutoSavePref(applicationContext, it)
                        refresh()
                    },
                )
                Text(
                    if (screen.interpreterAutoSave) {
                        "통역을 시작하면 W630_Memos 에 음성(.wav)과 대화 기록(.md)이 바로 쌓입니다."
                    } else {
                        "끔: 통역 화면의 '🎙 저장'을 켤 때만 녹음·기록합니다."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                            // 짧은 라벨: '키 변경·삭제' 버튼과 같은 줄에 두어도 좀은 화면에서 넘치지 않는다.
                            label = if (screen.enabled) "직접 연결" else "릴레이 사용",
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
                    // 📌 고정한 모드가 앞에 오고, 나머지는 원래 순서대로. 칩은 글자 폭만큼만 차지하고
                    // 한 줄에 최대 3개까지만 놓여, 화면이 좁아도 잘리거나 세로로 꺾이지 않는다.
                    val pinnedModes = screen.pinnedModes
                        .mapNotNull { id -> AssistantMode.values().firstOrNull { it.id == id } }
                    val orderedModes = AssistantSecretary.orderedModes(pinnedModes)
                    ChipWrap {
                        orderedModes.forEach { mode ->
                            PluginFilterChip(
                                selected = screen.assistantModeId == mode.id,
                                onClick = { setAssistantMode(mode) },
                                label = if (mode.id in screen.pinnedModes) {
                                    AssistantSecretary.PIN_MARK + shortModeLabel(mode)
                                } else {
                                    shortModeLabel(mode)
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    // 📌 고정 고르기는 평소 접어 두고, 필요할 때만 펼친다(예전에는 16개 칩이 늘 펼쳐졌다).
                    PinEditorHeader(
                        count = pinnedModes.size,
                        expanded = pinEditorOpen,
                        onToggle = { pinEditorOpen = !pinEditorOpen },
                    )
                    if (pinEditorOpen) {
                        Spacer(Modifier.height(6.dp))
                        ChipWrap {
                            AssistantMode.values().forEach { mode ->
                                val pinned = mode.id in screen.pinnedModes
                                PluginFilterChip(
                                    selected = pinned,
                                    onClick = {
                                        AssistantSecretary.setPinned(applicationContext, mode, !pinned)
                                        refresh()
                                    },
                                    label = mode.shortLabel,
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "고른 모드는 이 화면과 Live 화면의 📖 모드 목록 맨 앞에 📌 표시로 나옵니다. " +
                                "최대 ${AssistantSecretary.MAX_PINNED_MODES}개까지 고를 수 있습니다.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    ModeSummaryBox(AssistantMode.fromId(screen.assistantModeId))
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
                    if (screen.phoneCameraLive) {
                        "켜짐: Live를 시작하면 휴대전화 카메라(전·후면)가 그대로 제미나이의 눈이 됩니다. " +
                            "화면 미리보기와 제미나이가 받는 프레임이 같아서, 보이는 것이 곷 인식되는 것입니다."
                    } else {
                        "끔: 카메라 없이 마이크만으로 대화합니다(화면 공유·카메라 질문 없음)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                // 🔋 무발화 자동 절전 (#2098): no speech and no Gemini audio → the session closes itself.
                PluginFieldLabel(LiveIdleSleep.settingLabel(screen.idleSleepMinutes))
                Spacer(Modifier.height(4.dp))
                ChipWrap {
                    LiveIdleSleep.CHOICES.forEach { minutes ->
                        PluginFilterChip(
                            selected = screen.idleSleepMinutes == minutes,
                            onClick = {
                                AssistantSecretary.setIdleSleepMinutes(applicationContext, minutes)
                                refresh()
                            },
                            label = LiveIdleSleep.label(minutes),
                        )
                    }
                }
                Text(
                    if (screen.idleSleepMinutes == 0) {
                        "끔: 말이 없어도 Live가 스스로 끝나지 않습니다. 배터리와 API 사용량이 계속 줄어듭니다."
                    } else {
                        "${LiveIdleSleep.label(screen.idleSleepMinutes)} 동안 사용자 말소리와 Gemini 음성이 모두 없으면 " +
                            "\"${LiveIdleSleep.NOTICE}\"라고 알리고 Live를 종료합니다."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                // 🛡️ API 과금 가드레일 (v5): 세션 시간 제한과 백그라운드 자동 종료.
                PluginFieldLabel(LiveCostGuard.settingLabel(guardTimeMinutes))
                Spacer(Modifier.height(4.dp))
                ChipWrap {
                    LiveCostGuard.TIME_CHOICES.forEach { minutes ->
                        PluginFilterChip(
                            selected = guardTimeMinutes == minutes,
                            onClick = {
                                LiveCostGuard.setTimeLimitMinutes(applicationContext, minutes)
                                guardTimeMinutes = LiveCostGuard.timeLimitMinutes(applicationContext)
                            },
                            label = LiveCostGuard.timeLabel(minutes),
                        )
                    }
                }
                Text(
                    when (guardTimeMinutes) {
                        LiveCostGuard.TIME_UNLIMITED ->
                            "무제한: 시간으로는 끊지 않고, 무발화 절전과 알림의 중지 버튼으로만 마칩니다."
                        LiveCostGuard.TIME_STOP_15 ->
                            "Live 화면 상단에 경과 시간과 추정 요금을 계속 보여 주고, 14분부터 종료 카운트다운을, " +
                                "15분이 되면 자동으로 세션을 끊습니다."
                        else ->
                            "10분이 지나면 알림음과 함께 \"10분이 지났습니다 · 추정 요금\"을 화면과 알림으로 한 번 알려 줍니다" +
                                "(자동 종료는 없습니다)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                PluginFieldLabel(LiveCostGuard.backgroundSettingLabel(guardBackgroundMinutes))
                Spacer(Modifier.height(4.dp))
                ChipWrap {
                    LiveCostGuard.BACKGROUND_CHOICES.forEach { minutes ->
                        PluginFilterChip(
                            selected = guardBackgroundMinutes == minutes,
                            onClick = {
                                LiveCostGuard.setBackgroundMinutes(applicationContext, minutes)
                                guardBackgroundMinutes = LiveCostGuard.backgroundMinutes(applicationContext)
                            },
                            label = LiveCostGuard.backgroundLabel(minutes),
                        )
                    }
                }
                Text(
                    if (guardBackgroundMinutes <= 0) {
                        "끔: 화면을 나가도 Live가 스스로 끝나지 않습니다. 알림의 ⏹ 중지로 직접 끌 수 있습니다."
                    } else {
                        "카메라·음성 모드에서 화면을 나가면 중지 버튼이 있는 알림을 띄우고, " +
                            "${guardBackgroundMinutes}분 뒤에 Live를 자동으로 끊습니다. 📺 화면 공유 코치는 이 규칙에서 제외됩니다(다른 앱을 보면서 코칭을 들어야 하므로)."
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
                // 🎓 과외 노트 (P18): 날것의 .md 목록 대신 복습·오답 태그·변형문제가 있는 전용 화면.
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { notebookOpen = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("w630_tutor_notebook"),
                ) { Text("🎓 과외 노트 · 오늘 복습·변형문제") }
                Text(
                    "과외 모드에서 저장한 단어·문장·오답을 카드로 모아 봅니다. 오늘 복습(+3·+7·+14일), 오답 태그별 필터, " +
                        "정답 가리기, 변형문제 5문항·3·7·14일 단어장·주간 학부모 리포트를 만들 수 있습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 🧪 내 오답 5문항 미니 모의고사 (v5): 쌓인 오답만으로 문제지 + 정답·해설을 나눈 PDF.
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = ::makeMockExamPdf,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("w630_mock_exam_pdf"),
                ) { Text(ExamMock.buttonLabel()) }
                Text(
                    "🎓 과외 노트와 📄 시험 오답 스캔에 쌓인 오답만으로 5문항을 뽑아, 문제지를 먼저 두고 정답·해설을 " +
                        "뒤에 붙인 PDF를 만듭니다(Documents/W630_Memos/ExamMocks). 만든 뒤 공유 화면이 바로 뜨고, " +
                        "인쇄·카톡·드라이브로 보낼 수 있습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ── 🧠 개인 기억 (P19) ────────────────────────────────────────────
            PluginSettingsSectionTitle("🧠 개인 기억")
            PluginSettingsCard {
                PluginSwitchRow(
                    label = "내 메모를 기억하고 답하기",
                    checked = screen.personalMemory,
                    onCheckedChange = { enabled ->
                        PersonalMemory.setEnabled(applicationContext, enabled)
                        refresh()
                    },
                )
                Text(
                    if (screen.personalMemory) {
                        "켜짐: 이 휴대전화에 저장된 메모·회의 요약·풀이·과외 노트 ${screen.memoryCount}건을 Live가 알고 시작합니다. " +
                            "\"내가 아까 찍은 메모 뭐였지\", \"지난 회의 결정사항 알려 줘\"라고 물으면 실제 기록에서 찾아 답합니다."
                    } else {
                        "꺼짐: Live는 저장된 노트를 읽지 않고, 기록을 묻는 질문에도 내 기록을 근거로 답하지 않습니다."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = ::previewMemoryDigest,
                    enabled = screen.personalMemory,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("w630_memory_preview"),
                ) { Text("🧠 기억 미리보기 · Live가 아는 내 기록") }
                Text(
                    "기록은 휴대전화(Documents/W630_Memos)에만 있고, 켜져 있는 동안에만 세션 프롬프트와 검색 결과로 쓰입니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ── 🧭 음성 길안내 (P19) ──────────────────────────────────────────
            PluginSettingsSectionTitle("🧭 음성 길안내")
            PluginSettingsCard {
                PluginSwitchRow(
                    label = "귀로 듣는 단계별 안내",
                    checked = screen.navVoice,
                    onCheckedChange = { enabled ->
                        VoiceNavGuide.setVoiceEnabled(applicationContext, enabled)
                        refresh()
                    },
                )
                Text(
                    if (screen.navVoice) {
                        "켜짐: 목적지를 말하면 무료 공개 지도(OSRM·Valhalla)로 단계별 경로를 받아, 회전 400·180·60·15미터 전에 " +
                            "\"약 80미터 앞에서 우회전입니다\"처럼 읽고, 도착하면 \"목적지 부근에 도착했습니다\"라고 알려 줍니다."
                    } else {
                        "꺼짐: 단계별 안내를 읽지 않고, 네이버 지도·카카오맵 등 지도 앱 안내만 사용합니다."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "걷기·자전거·운전 경로를 받고, 대중교통은 단계 API가 없어 지도 앱이 안내합니다. " +
                        "Live 중에는 \"~까지 길 안내해 줘\"로, 화면에서는 Live의 🧭 길안내 버튼으로 시작합니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ── 🍳 요리 안내 ──────────────────────────────────────────────────
            PluginSettingsSectionTitle("🍳 요리 안내")
            PluginSettingsCard {
                PluginSwitchRow(
                    label = "🍳 오늘의 추천 레시피 자동 안내",
                    checked = screen.autoRecipe,
                    onCheckedChange = {
                        RecipeGuide.setAutoEnabled(applicationContext, it)
                        refresh()
                    },
                )
                Text(
                    "Live를 시작할 때 하루 한 번, 시간대·계절·최근에 본 식재료에 맞는 오늘의 추천 레시피를 먼저 제안합니다. " +
                        "지금은 ${RecipeGuide.timeSlot()}·${RecipeGuide.season()} 기준입니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "마트·냉장고의 재료를 비추면 보이는 재료로 바로 해 먹을 수 있는 한국 가정식 2~3가지를 추천하고, " +
                        "부족한 기본 재료는 1~2개만 알려 줍니다. 마음에 드는 요리는 \"메모해 줘\"로 W630_Memos에 저장됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = ::startRecipeGuide,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("w630_today_recipe"),
                ) { Text("🍳 오늘의 레시피 보기") }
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

            // ── 🎬 숏츠 만들기 ────────────────────────────────────────────────
            Spacer(Modifier.height(12.dp))
            PluginSettingsCard {
                Text(
                    "🎬 숏츠 만들기",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "최근 60초 장면(없으면 저장한 폰 사진)에 AI가 제목·한국어 자막을 붙여 9:16 MP4로 만듭니다. " +
                        "갤러리 W630_Shorts 폴더에 저장되고 자막이 화면에 새겨집니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = ::buildShorts,
                    enabled = !shortsBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("w630_make_shorts"),
                ) { Text(if (shortsBusy) "만드는 중…" else "🎬 숏츠 만들기") }
                if (shortsMessage.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        shortsMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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

        if (notebookOpen) {
            TutorNotebookDialog(
                onDismiss = { notebookOpen = false },
                onOpenRawNotes = {
                    notebookOpen = false
                    openViewer(W630Folder.MEMOS)
                    memoFilter = W630MemoFilter.TUTOR
                },
            )
        }

        // 🧠 기억 미리보기 (P19): exactly what the next Live session is told it may remember.
        memoryPreview?.let { digest ->
            AlertDialog(
                onDismissRequest = { memoryPreview = null },
                title = { Text("🧠 기억 미리보기") },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(digest, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    Row {
                        TextButton(onClick = {
                            W630NoteShare.copyText(applicationContext, digest)
                            Toast.makeText(this@GeminiDirectDestination, "기억 목록을 복사했습니다", Toast.LENGTH_SHORT).show()
                        }) { Text("복사") }
                        TextButton(onClick = { memoryPreview = null }) { Text("닫기") }
                    }
                },
            )
        }

        viewerFolder?.let { folder ->
            FolderViewerDialog(
                folder = folder,
                files = viewerFiles,
                loading = viewerLoading,
                filter = memoFilter,
                onFilterChange = { memoFilter = it },
                onClose = { viewerFolder = null },
                onOpenFile = { openFile(folder, it) },
                onShareFile = { shareFile(it) },
                onDeleteFile = { requestDeleteFile(it) },
                onClearList = { files, scope -> requestClearList(files, scope) },
                busy = deleteBusy,
                onOpenTutorNotebook = {
                    viewerFolder = null
                    notebookOpen = true
                },
                onOpenSystemFolder = {
                    if (W630StorageActions.openFolder(this, folder)) {
                        Toast.makeText(this, "파일 앱에서 열었습니다", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "이 휴대전화의 파일 앱이 폴더 열기를 지원하지 않습니다", Toast.LENGTH_LONG).show()
                    }
                },
            )
        }

        // Deletion always asks once, and says exactly what will go: one named file, or the shown list.
        pendingDelete?.let { plan ->
            AlertDialog(
                onDismissRequest = { cancelDelete() },
                title = { Text(if (plan.single) "이 파일을 삭제할까요?" else "목록을 비울까요?") },
                text = {
                    Column {
                        if (plan.single) {
                            Text(
                                plan.files.first().name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                plan.files.first().pathLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "되돌릴 수 없습니다.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            Text(
                                "현재 목록(${plan.scope})의 파일 ${plan.files.size}개를 모두 삭제할까요? (되돌릴 수 없습니다)",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { performDelete(plan) }, enabled = !deleteBusy) {
                        Text(
                            if (deleteBusy) "삭제 중…" else "삭제",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { cancelDelete() }, enabled = !deleteBusy) { Text("취소") }
                },
            )
        }

        textSheet?.let { sheet -> TextReaderDialog(sheet) }
        imageSheet?.let { sheet -> ImageViewerDialog(sheet) }
        videoSheet?.let { file -> VideoPlayerDialog(file) }
        audioSheet?.let { file -> AudioPlayerDialog(file) }
    }

    /** A memo, subtitle, script or JSON, read inside the app: no Markdown viewer app needed. */
    @Composable
    private fun TextReaderDialog(sheet: TextSheet) {
        AlertDialog(
            onDismissRequest = { textSheet = null },
            title = { Text(sheet.file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (sheet.loading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("여는 중…", style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        Text(
                            sheet.body,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { W630NoteShare.shareNoteFile(this@GeminiDirectDestination, W630DocumentStore(applicationContext), sheet.file) }) {
                        Text("📤 텍스트 공유")
                    }
                    TextButton(onClick = {
                        val copied = W630NoteShare.copyText(applicationContext, sheet.body)
                        Toast.makeText(
                            this@GeminiDirectDestination,
                            if (copied) "본문을 복사했습니다" else "복사할 본문이 없습니다",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }) { Text("📋 복사") }
                    TextButton(onClick = { shareFile(sheet.file) }) { Text("파일" ) }
                    TextButton(onClick = { openExternal(sheet.file) }) { Text("외부 앱") }
                }
            },
            dismissButton = {
                TextButton(onClick = { textSheet = null }) { Text("닫기") }
            },
        )
    }

    /** A saved photo or a shorts thumbnail, shown inside the app with a Gallery shortcut. */
    @Composable
    private fun ImageViewerDialog(sheet: ImageSheet) {
        AlertDialog(
            onDismissRequest = { imageSheet = null },
            title = { Text(sheet.file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Image(
                    bitmap = sheet.bitmap.asImageBitmap(),
                    contentDescription = sheet.file.name,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp),
                    contentScale = ContentScale.Fit,
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { openExternal(sheet.file) }) { Text("갤러리로 열기") }
                    TextButton(onClick = { shareFile(sheet.file) }) { Text("공유") }
                }
            },
            dismissButton = {
                TextButton(onClick = { imageSheet = null }) { Text("닫기") }
            },
        )
    }

    /** Plays a stored MP4 right here, so a clip always plays in one tap. */
    @Composable
    private fun VideoPlayerDialog(file: W630File) {
        val uri = remember(file.pathLabel) { W630DocumentStore(applicationContext).openUri(file) }
        AlertDialog(
            onDismissRequest = { closeVideo() },
            title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                if (uri == null) {
                    Text(
                        "이 영상의 위치를 찾지 못했습니다. '외부 앱'으로 열어 보세요.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(420.dp),
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                videoViewRef = this
                                setVideoURI(uri)
                                val controller = MediaController(ctx)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                setOnPreparedListener { player ->
                                    player.isLooping = true
                                    start()
                                }
                                setOnErrorListener { _, _, _ ->
                                    Toast.makeText(ctx, "이 영상을 재생할 수 없습니다", Toast.LENGTH_SHORT).show()
                                    true
                                }
                            }
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { openExternal(file) }) { Text("외부 앱으로") }
            },
            dismissButton = {
                TextButton(onClick = { closeVideo() }) { Text("닫기") }
            },
        )
    }

    /**
     * Plays a stored WAV (🌐 통역 녹음) right here with MediaPlayer: a phone with no music app that
     * understands audio/wav still plays the recording, and `외부 앱으로` stays one tap away.
     */
    @Composable
    private fun AudioPlayerDialog(file: W630File) {
        val context = LocalContext.current
        val uri = remember(file.pathLabel) { W630DocumentStore(applicationContext).openUri(file) }
        var player by remember(uri) { mutableStateOf<MediaPlayer?>(null) }
        var playing by remember(uri) { mutableStateOf(false) }
        var positionMs by remember(uri) { mutableStateOf(0) }
        var durationMs by remember(uri) { mutableStateOf(0) }
        var problem by remember(uri) { mutableStateOf("") }

        DisposableEffect(uri) {
            val created = if (uri == null) {
                problem = "저장된 위치를 찾지 못했습니다"
                null
            } else {
                runCatching {
                    MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                        setDataSource(context, uri)
                        prepare()
                    }
                }.getOrElse { error ->
                    problem = "녹음을 열 수 없습니다 (${error.javaClass.simpleName})"
                    null
                }
            }
            player = created
            durationMs = created?.let { runCatching { it.duration }.getOrDefault(0) } ?: 0
            onDispose {
                player?.let { active ->
                    runCatching { active.stop() }
                    runCatching { active.release() }
                }
                player = null
                playing = false
            }
        }

        LaunchedEffect(playing, player) {
            while (playing) {
                positionMs = player?.let { runCatching { it.currentPosition }.getOrDefault(0) } ?: 0
                delay(500)
            }
        }

        AlertDialog(
            onDismissRequest = { audioSheet = null },
            title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Text(
                        "🎙 통역 녹음 · ${formatSize(file.sizeBytes)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (problem.isNotBlank()) problem else "${clockOf(positionMs)} / ${clockOf(durationMs)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (problem.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "이 휴대전화의 다른 앱으로 열어 보세요.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (problem.isBlank()) {
                        TextButton(onClick = {
                            val active = player ?: return@TextButton
                            if (playing) {
                                runCatching { active.pause() }
                                playing = false
                            } else {
                                runCatching { active.start() }
                                playing = true
                            }
                        }) { Text(if (playing) "⏸ 일시정지" else "▶ 재생") }
                    }
                    TextButton(onClick = { openExternal(file) }) { Text("외부 앱으로") }
                }
            },
            dismissButton = {
                TextButton(onClick = { audioSheet = null }) { Text("닫기") }
            },
        )
    }

    /** `00:12 / 17:27` for the recording player. */
    private fun clockOf(ms: Int): String {
        val total = (ms / 1_000).coerceAtLeast(0)
        return String.format(Locale.getDefault(), "%02d:%02d", (total / 60) % 60, total % 60)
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

    /** The in-app fallback: what the folder holds, tap to open, share or 🗑 per file, or 비우기 the list. */
    @Composable
    private fun FolderViewerDialog(
        folder: W630Folder,
        files: List<W630File>,
        loading: Boolean,
        onClose: () -> Unit,
        onOpenFile: (W630File) -> Unit,
        onShareFile: (W630File) -> Unit,
        onOpenSystemFolder: () -> Unit,
        filter: W630MemoFilter = W630MemoFilter.ALL,
        onFilterChange: (W630MemoFilter) -> Unit = {},
        onDeleteFile: (W630File) -> Unit = {},
        onClearList: (List<W630File>, String) -> Unit = { _, _ -> },
        busy: Boolean = false,
        onOpenTutorNotebook: () -> Unit = {},
    ) {
        // 📝 메모만 종류가 섞여 있다: 회의·음성 북마크·풀이노트를 한 번에 골라 본다.
        val showFilters = folder == W630Folder.MEMOS
        val shown = if (showFilters) W630MemoFilter.apply(files, filter) else files
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text("${folder.title} · ${folder.pathLabels.firstOrNull() ?: folder.pathLabel}") },
            text = {
                Column {
                    if (showFilters) {
                        ChipWrap {
                            W630MemoFilter.CHIPS.forEach { chip ->
                                PluginFilterChip(
                                    selected = filter == chip,
                                    onClick = { onFilterChange(chip) },
                                    label = chip.label,
                                )
                            }
                        }
                        // 🎓 과외 노트 (P18): the tutor chip leads to the dedicated notebook; the raw
                        // `.md` list below stays as the 원문 보기.
                        if (filter == W630MemoFilter.TUTOR) {
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = onOpenTutorNotebook,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("🎓 과외 노트로 보기 · 복습·변형문제") }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    if (loading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("불러오는 중…", style = MaterialTheme.typography.bodySmall)
                        }
                    } else if (shown.isEmpty()) {
                        Text(
                            if (showFilters && filter != W630MemoFilter.ALL) {
                                "${filter.label}에 해당하는 파일이 없습니다. 「전체」로 바꾸면 이 폴더의 모든 파일을 봅니다."
                            } else {
                                "아직 저장된 파일이 없습니다.\nLive 대화에서 \"메모해 줘\", Live 화면의 \"사진 저장\", " +
                                    "또는 설정의 \"🎬 숏츠 만들기\"로 만들면 이 폴더에 쌓입니다."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                            items(shown, key = { it.pathLabel }) { file ->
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
                                            "${kindLabel(file)} · ${formatSize(file.sizeBytes)} · ${formatDate(file.modifiedMs)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    TextButton(
                                        onClick = { onDeleteFile(file) },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                        modifier = Modifier.defaultMinSize(minWidth = 34.dp, minHeight = 32.dp),
                                    ) { Text("🗑️", style = MaterialTheme.typography.labelLarge) }
                                    TextButton(
                                        onClick = { onShareFile(file) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                        modifier = Modifier.defaultMinSize(minWidth = 34.dp, minHeight = 32.dp),
                                    ) { Text("공유", style = MaterialTheme.typography.labelMedium) }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    // 목록 비우기 empties exactly what is on screen: the chosen 메모 filter, or the folder.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (loading) "" else "${shown.size}개",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        val canClear = shown.isNotEmpty() && !loading && !busy
                        TextButton(
                            onClick = { onClearList(shown, if (showFilters) filter.label else "전체") },
                            enabled = canClear,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 34.dp, minHeight = 32.dp),
                        ) {
                            Text(
                                "🗑️ 목록 비우기",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (canClear) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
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

    /** The tap hint in the list: what opens when the file is touched. */
    private fun kindLabel(file: W630File): String = when (W630StorageActions.kindOf(file.name)) {
        W630FileKind.VIDEO -> "영상 · 앱에서 재생"
        W630FileKind.IMAGE -> "사진 · 앱에서 보기"
        W630FileKind.AUDIO -> "음성 · 앱에서 듣기"
        W630FileKind.TEXT -> "글 · 앱에서 읽기"
        W630FileKind.OTHER -> "파일"
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.getDefault(), "%.1fMB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format(Locale.getDefault(), "%.0fKB", bytes / 1024.0)
        else -> "${bytes}B"
    }

    private fun formatDate(ms: Long): String =
        SimpleDateFormat("MM.dd HH:mm", Locale.getDefault()).format(Date(ms))
}
