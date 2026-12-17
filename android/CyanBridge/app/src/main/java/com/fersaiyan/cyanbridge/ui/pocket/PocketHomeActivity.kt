package com.fersaiyan.cyanbridge.ui.pocket

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fersaiyan.cyanbridge.MainActivity
import com.fersaiyan.cyanbridge.ai.direct.DirectGeminiClient
import com.fersaiyan.cyanbridge.ai.live.AssistantMode
import com.fersaiyan.cyanbridge.ai.live.AssistantSecretary
import com.fersaiyan.cyanbridge.ai.live.ExamMock
import com.fersaiyan.cyanbridge.ai.live.AudioImport
import com.fersaiyan.cyanbridge.ai.live.GeminiDirectDestination
import com.fersaiyan.cyanbridge.ai.live.GeminiLiveDestination
import com.fersaiyan.cyanbridge.ai.live.PersonalMemory
import com.fersaiyan.cyanbridge.ai.live.SpecializedModePrompts
import com.fersaiyan.cyanbridge.ai.live.W630DocumentStore
import com.fersaiyan.cyanbridge.ai.live.W630Folder
import com.fersaiyan.cyanbridge.ai.live.W630NoteShare
import com.fersaiyan.cyanbridge.ui.nav.AppRoute
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 제미나이 포켓 (2026-12-16): the launcher screen of the phone + Bluetooth-earphone edition.
 *
 * The W630 glasses build opened on its glasses dashboard (device scan/pairing, glasses battery,
 * Wi-Fi P2P, hotspot, gallery sync, "안경 미연결" warnings). This edition has no glasses at all, so
 * the app opens here instead: eleven AI modes, one-tap Gemini Live, the memo/photo/shorts archives
 * and the direct Gemini connection are one tap away, and the audio route in use is always visible
 * at the top (🎧 블루투스 이어폰 / 📱 폰 스피커).
 *
 * Every tile hands over to the shared Live screen in [MainActivity] with
 * [MainActivity.EXTRA_POCKET_NO_ROOT], so the glasses host is never created underneath and Back
 * returns here instead of the dashboard.
 */
class PocketHomeActivity : ComponentActivity() {

    companion object {
        /** 📱 홈 위젯이 어느 버튼으로 열었는지 — [PocketWidgetProvider.ACTIONS] 중 하나. */
        const val EXTRA_WIDGET_ACTION = "pocket_widget_action"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var audioRoute by mutableStateOf("")
    /** 보관함 카드에 표시할 폴더별 파일 수 — 메모, 사진, 영상, 쇼츠 순서. */
    private var folderCounts by mutableStateOf(List(4) { 0 })
    private var countsLoaded by mutableStateOf(false)

    // ⭐ TOP 3 상단 고정 · ➕ 나만의 커스텀 모드 (v5)
    /** The starred modes, resolved to what the top cards show. */
    private var pinnedItems by mutableStateOf<List<PocketPinnedItem>>(emptyList())
    /** The user's own modes (emoji · 이름 · 역할 프롬프트). */
    private var customModes by mutableStateOf<List<PocketModePins.CustomMode>>(emptyList())
    /** The mode being edited in the ➕ dialog; a blank id means a new one. */
    private var customEditor by mutableStateOf<PocketModePins.CustomMode?>(null)
    /** 🎙️ 녹음 파일 요약 in flight, so the button says so. */
    private var audioImportBusy by mutableStateOf(false)

    /** 🎙️ 녹음 파일 요약: the system picker needs no storage permission. */
    private val audioPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) summarizePickedAudio(uri)
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
            audioRoute = PocketAudioRoute.label(this@PocketHomeActivity)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            audioRoute = PocketAudioRoute.label(this@PocketHomeActivity)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        audioRoute = PocketAudioRoute.label(this)
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        runCatching { audioManager?.registerAudioDeviceCallback(audioDeviceCallback, mainHandler) }
        refreshFolderCounts()
        customModes = PocketModePins.customModes(this)
        refreshPins()
        setContent {
            PocketTheme {
                PocketHomeScreen(
                    audioRoute = audioRoute,
                    folderCounts = folderCounts,
                    countsLoaded = countsLoaded,
                    pinnedItems = pinnedItems,
                    customModes = customModes,
                    customEditor = customEditor,
                    audioImportBusy = audioImportBusy,
                    onDismissCustomEditor = { customEditor = null },
                    onSaveCustomMode = { mode -> saveCustomMode(mode) },
                    onDeleteCustomMode = { mode -> deleteCustomMode(mode) },
                    onStartLive = { openLive() },
                    onStartInterpreter = { openLive(interpreter = true) },
                    onStartListen = { openLive(listen = true) },
                    onMode = { mode -> openLive(mode = mode) },
                    onScreenShare = { openLive(screenShare = true) },
                    onAutoRouter = { openLive(autoRouter = true) },
                    onPinned = { item -> startPinned(item) },
                    onTogglePin = { key -> togglePin(key) },
                    onPinnedUnpin = { item -> togglePin(item.key) },
                    onCustomMode = { mode -> openLive(initialPrompt = PocketModePins.openingPrompt(mode)) },
                    onEditCustomMode = { mode -> customEditor = mode },
                    onAddCustomMode = {
                        customEditor = PocketModePins.CustomMode(id = "", emoji = "✨", title = "", prompt = "")
                    },
                    onImportAudio = { audioPicker.launch(AudioImport.PICKER_MIME) },
                    onOpenHelp = { openRoute(AppRoute.GEMINI_HELP) },
                    onMockExamPdf = { makeMockExamPdf() },
                    onPersonalMemory = { openLive(mode = AssistantMode.DEFAULT, personalMemory = true) },
                    onNavigation = {
                        openLive(mode = AssistantMode.DEFAULT)
                        toast("Live에서 \"○○까지 길안내\"라고 말하면 귀로 한 단계씩 안내합니다.")
                    },
                    onOpenArchive = { openArchive() },
                    onOpenDirect = { openRoute(AppRoute.GEMINI_DIRECT) },
                )
            }
        }
        // 📱 홈 위젯(제미나이 포켓 빠른 실행)에서 열렸으면 바로 그 모드로 Live를 시작한다.
        handleWidgetAction(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetAction(intent)
    }

    /** 위젯의 1탭(▶ Live · 🌐 통역 · 🎓 과외 · 📺 화면 공유)을 그대로 모드 시작으로 옮긴다. */
    private fun handleWidgetAction(raw: Intent?) {
        val intent = raw ?: return
        val action = intent.getStringExtra(EXTRA_WIDGET_ACTION)?.takeIf { it.isNotBlank() } ?: return
        // 같은 인텐트로 다시 시작되지 않도록 한 번만 처리한다.
        intent.removeExtra(EXTRA_WIDGET_ACTION)
        when (action) {
            PocketWidgetProvider.ACTION_LIVE -> openLive()
            PocketWidgetProvider.ACTION_INTERPRETER -> openLive(interpreter = true)
            PocketWidgetProvider.ACTION_TUTOR -> openLive(mode = AssistantMode.TUTOR_COACH)
            PocketWidgetProvider.ACTION_SCREEN_SHARE -> openLive(screenShare = true)
        }
    }

    override fun onResume() {
        super.onResume()
        audioRoute = PocketAudioRoute.label(this)
        // 🖼 Live에서 사진 저장·기록을 남기고 돌아오면 보관함 개수를 즉시 다시 센다.
        refreshFolderCounts()
    }

    /** MediaStore + 앱 저장소를 함께 조회해 보관함 카드 개수를 최신 상태로 유지한다. */
    private fun refreshFolderCounts() {
        lifecycleScope.launch {
            val counts = withContext(Dispatchers.IO) {
                val store = W630DocumentStore(applicationContext)
                POCKET_ARCHIVE_FOLDERS.map { folder ->
                    runCatching { store.files(folder).size }.getOrDefault(0)
                }
            }
            folderCounts = counts
            countsLoaded = true
        }
    }

    override fun onDestroy() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        runCatching { audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback) }
        super.onDestroy()
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    /** 보관함 카드 → 앱 안의 Gemini 직접 연결 화면에서 해당 폴더 목록(열기·공유·삭제)을 바로 연다. */
    private fun openArchiveFolder(folder: W630Folder) {
        startActivity(
            AppRoute.GEMINI_DIRECT.intent(this).apply {
                putExtra(MainActivity.EXTRA_POCKET_NO_ROOT, true)
                putExtra(GeminiDirectDestination.EXTRA_OPEN_FOLDER, folder.folder)
            },
        )
    }

    /** One Live session for [mode] (stored first), the interpreter, personal memory, screen share or plain Live. */
    private fun openLive(
        mode: AssistantMode? = null,
        interpreter: Boolean = false,
        listen: Boolean = false,
        personalMemory: Boolean = false,
        screenShare: Boolean = false,
        autoRouter: Boolean = false,
        initialPrompt: String? = null,
    ) {
        if (mode != null) {
            AssistantSecretary.setEnabled(this, true)
            AssistantSecretary.setMode(this, mode)
        }
        if (personalMemory) {
            AssistantSecretary.setEnabled(this, true)
            PersonalMemory.setEnabled(this, true)
        }
        val intent = AppRoute.GEMINI_LIVE.intent(this).apply {
            putExtra(GeminiLiveDestination.EXTRA_AUTO_START, true)
            putExtra(MainActivity.EXTRA_POCKET_NO_ROOT, true)
            if (interpreter) putExtra(GeminiLiveDestination.EXTRA_INTERPRETER, true)
            if (listen) putExtra(GeminiLiveDestination.EXTRA_LISTEN, true)
            if (screenShare) putExtra(GeminiLiveDestination.EXTRA_SCREEN_SHARE, true)
            val prompt = when {
                autoRouter -> SpecializedModePrompts.autoRouterInstruction()
                else -> initialPrompt
            }
            if (!prompt.isNullOrBlank()) putExtra(GeminiLiveDestination.EXTRA_INITIAL_PROMPT, prompt)
        }
        startActivity(intent)
    }

    // ── ⭐ TOP 3 고정 · ➕ 나만의 커스텀 모드 (v5) ──────────────────────────────────────

    /** The starred keys turned into what the top cards show, skipping modes that vanished. */
    private fun refreshPins() {
        val customs = customModes.associateBy { it.key }
        pinnedItems = PocketModePins.pinnedKeys(this).mapNotNull { key ->
            if (key.startsWith(PocketModePins.CUSTOM_PREFIX)) {
                customs[key]?.let { PocketPinnedItem(key, it.emoji, it.title) }
            } else {
                POCKET_MODES.firstOrNull { it.key == key }?.let { PocketPinnedItem(key, it.emoji, it.title) }
            }
        }
    }

    private fun togglePin(key: String) {
        val pins = PocketModePins.togglePin(this, key)
        if (pins.size >= PocketModePins.MAX_PINS && key !in pins) {
            toast("⭐는 최대 ${PocketModePins.MAX_PINS}개까지 고정할 수 있습니다")
        }
        refreshPins()
    }

    /** One tap on a ⭐ card starts exactly what its tile would. */
    private fun startPinned(item: PocketPinnedItem) {
        if (item.key.startsWith(PocketModePins.CUSTOM_PREFIX)) {
            val mode = customModes.firstOrNull { it.key == item.key }
            if (mode != null) openLive(initialPrompt = PocketModePins.openingPrompt(mode))
            return
        }
        val mode = POCKET_MODES.firstOrNull { it.key == item.key } ?: return
        when {
            mode.interpreter -> openLive(interpreter = true)
            mode.listen -> openLive(listen = true)
            mode.screenShare -> openLive(screenShare = true)
            mode.personalMemory -> openLive(mode = AssistantMode.DEFAULT, personalMemory = true)
            mode.navigation -> {
                openLive(mode = AssistantMode.DEFAULT)
                toast("Live에서 \"○○까지 길안내\"라고 말하면 귀로 한 단계씩 안내합니다.")
            }
            else -> openLive(mode = mode.mode)
        }
    }

    /** ➕/✏️ dialog result: a blank id becomes a new mode, an existing id is replaced. */
    private fun saveCustomMode(mode: PocketModePins.CustomMode) {
        val title = mode.title.trim()
        if (title.isBlank()) {
            toast("모드 이름을 적어 주세요")
            return
        }
        val clean = mode.copy(
            id = mode.id.ifBlank { System.currentTimeMillis().toString() },
            emoji = mode.emoji.trim().ifBlank { "✨" },
            title = title.take(20),
            prompt = mode.prompt.trim(),
        )
        customModes = PocketModePins.saveCustom(this, clean)
        customEditor = null
        refreshPins()
        toast("\"${clean.title}\" 모드를 저장했습니다")
    }

    private fun deleteCustomMode(mode: PocketModePins.CustomMode) {
        customModes = PocketModePins.deleteCustom(this, mode.id)
        customEditor = null
        refreshPins()
        toast("\"${mode.title}\" 모드를 삭제했습니다")
    }

    // ── 🎙️ 녹음 파일 요약 (v5) ─────────────────────────────────────────────────────

    /** Reads the picked recording and asks Gemini for the summary, then shows where the note went. */
    private fun summarizePickedAudio(uri: Uri) {
        if (audioImportBusy) return
        audioImportBusy = true
        lifecycleScope.launch {
            val name = queryDisplayName(uri) ?: "recording"
            val mime = contentResolver.getType(uri) ?: DirectGeminiClient.audioMimeTypeOf(name)
            toast("🎙️ $name 요약을 시작합니다 (파일 크기에 따라 1분 넘게 걸릴 수 있어요)")
            val bytes = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
            }
            if (bytes == null || bytes.isEmpty()) {
                audioImportBusy = false
                toast("파일을 읽지 못했습니다")
                return@launch
            }
            val result = AudioImport.summarize(applicationContext, name, mime, bytes)
            audioImportBusy = false
            result.onSuccess { saved ->
                toast(AudioImport.savedLine(saved))
                W630NoteShare.shareText(this@PocketHomeActivity, "🎙️ ${saved.title} 요약", saved.markdown)
            }.onFailure { error ->
                toast("요약하지 못했습니다: ${error.message ?: "Gemini API 키를 확인해 주세요"}")
            }
        }
    }

    // ── 🧪 내 오답 5문항 모의고사 PDF (v5) ────────────────────────────────────────────

    /** Builds the 5-question PDF from the accumulated wrong answers and opens the share sheet. */
    private fun makeMockExamPdf() {
        toast("🧪 오답으로 모의고사를 만드는 중…")
        lifecycleScope.launch {
            val questions = ExamMock.questions(applicationContext)
            if (questions.isEmpty()) {
                toast("오답 기록이 아직 없습니다 · 🎓 과외 모드나 📄 오답 스캔으로 먼저 쌓아 주세요")
                return@launch
            }
            val pdf = ExamMock.writePdf(applicationContext, questions)
            if (pdf == null) {
                toast("모의고사 PDF를 만들지 못했습니다")
                return@launch
            }
            toast(ExamMock.savedLine(pdf))
            if (!ExamMock.share(this@PocketHomeActivity, pdf, open = false)) {
                toast("PDF를 저장했습니다: ${pdf.documentPath}")
            }
        }
    }

    /** The picked file's name from its content URI (the picker gives no path). */
    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun openArchive() {
        startActivity(
            AppRoute.RECORDINGS.intent(this).apply {
                putExtra(MainActivity.EXTRA_POCKET_NO_ROOT, true)
            },
        )
    }

    private fun openRoute(route: AppRoute) {
        startActivity(route.intent(this).apply { putExtra(MainActivity.EXTRA_POCKET_NO_ROOT, true) })
    }
}

/** 보관함 개수 집계가 쓰는 폴더 목록 — 메모, 사진, 영상, 쇼츠 순서. */
private val POCKET_ARCHIVE_FOLDERS = listOf(
    W630Folder.MEMOS,
    W630Folder.PHOTOS,
    W630Folder.VIDEOS,
    W630Folder.SHORTS,
)

/**
 * P26/P27 kept "폰 카메라로 보기" as the default for a phone-only session; in this edition it is the
 * only source, so the app says which audio device the session will use before it starts.
 */
object PocketAudioRoute {
    private val HEADSET_TYPES = setOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_BLE_BROADCAST,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
    )

    /** "🎧 블루투스 이어폰 · Galaxy Buds" or "📱 폰 스피커", read from the live audio devices. */
    fun label(context: Context): String {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "📱 폰 스피커"
        val outputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrDefault(emptyArray())
        val inputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS) }
            .getOrDefault(emptyArray())
        val output = outputs.firstOrNull { it.type in HEADSET_TYPES }
        if (output == null) return "📱 폰 스피커 · 폰 마이크"
        val microphone = inputs.firstOrNull { it.type in HEADSET_TYPES }
        val name = output.productName?.toString()?.trim().orEmpty().ifBlank { "블루투스 이어폰" }
        return "🎧 $name · ${if (microphone != null) "이어폰 마이크" else "폰 마이크"}"
    }
}
