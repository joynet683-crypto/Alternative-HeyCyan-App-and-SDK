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
                    onPersonalMemory = { openLive(mode = AssistantMode.DEFAULT, personalMemory = true) },
                    onNavigation = {
                        openLive(mode = AssistantMode.DEFAULT)
                        toast("Live에서 \"○○까지 길안내\"라고 말하면 귀로 한 단계씩 안내합니다.")
                    },
                    onMemoFolder = { openArchiveFolder(W630Folder.MEMOS) },
                    onPhotoFolder = { openArchiveFolder(W630Folder.PHOTOS) },
                    onShortsFolder = { openArchiveFolder(W630Folder.SHORTS) },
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

private data class PocketMode(
    val emoji: String,
    val title: String,
    val subtitle: String,
    val mode: AssistantMode? = null,
    val interpreter: Boolean = false,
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
            personalMemory -> "personal_memory"
            navigation -> "navigation"
            mode != null -> mode.id
            else -> "default"
        }
}

private val POCKET_MODES = listOf(
    PocketMode(
        emoji = "🤖",
        title = "AI 비서관",
        subtitle = "기본·점검·침묵 · 2문장 응답",
        mode = AssistantMode.DEFAULT,
    ),
    PocketMode(
        emoji = "📖",
        title = "초서 & 사색",
        subtitle = "읽은 문장·단상을 초서 노트로",
        mode = AssistantMode.CHOSEO,
    ),
    PocketMode(
        emoji = "🌿",
        title = "말없는 동행자",
        subtitle = "3초 시선 고정에만 해설",
        mode = AssistantMode.SILENT_COMPANION,
    ),
    PocketMode(
        emoji = "🎧",
        title = "팩트체크 귓속말",
        subtitle = "낯선 용어·주장만 한 줄로",
        mode = AssistantMode.WHISPER_FACT_CHECK,
    ),
    PocketMode(
        emoji = "🌐",
        title = "마주보기 통역",
        subtitle = "180° 실시간 통역",
        interpreter = true,
    ),
    PocketMode(
        emoji = "📚",
        title = "수학·영어 풀이",
        subtitle = "2.5초 응시 → 풀이·노트",
        mode = AssistantMode.STUDY_TUTOR,
    ),
    PocketMode(
        emoji = "🎨",
        title = "그림 도슨트",
        subtitle = "작품·작가·사조 해설",
        mode = AssistantMode.ART_DOCENT,
    ),
    PocketMode(
        emoji = "🎓",
        title = "고등학생 과외",
        subtitle = "펜 표시 해설 · 학습 패널",
        mode = AssistantMode.TUTOR_COACH,
    ),
    PocketMode(
        emoji = "📝",
        title = "회의·칠판 요약",
        subtitle = "안건·결정·할 일로 공유",
        mode = AssistantMode.MEETING_SUMMARY,
    ),
    PocketMode(
        emoji = "🧭",
        title = "턴바이턴 길안내",
        subtitle = "귀로 듣는 한 단계씩",
        navigation = true,
    ),
    PocketMode(
        emoji = "🧠",
        title = "개인 기억",
        subtitle = "내 메모를 기억하고 답하기",
        personalMemory = true,
    ),
    // ── v5 (2026-12-17) 새 모드 ──────────────────────────────────────────────
    PocketMode(
        emoji = "📺",
        title = "화면 공유 코치",
        subtitle = "인강·PDF·차트를 화면째로",
        screenShare = true,
    ),
    PocketMode(
        emoji = "🎙️",
        title = "영어·면접 코치",
        subtitle = "프리토킹·모의면접 즉석 교정",
        mode = AssistantMode.SPEAKING_COACH,
    ),
    PocketMode(
        emoji = "📻",
        title = "5분 복습 라디오",
        subtitle = "오답·교정 표현을 귀로 3~5분",
        mode = AssistantMode.REVIEW_RADIO,
    ),
    PocketMode(
        emoji = "🍽️",
        title = "해외 메뉴판·주문",
        subtitle = "메뉴판 번역 · 현지어 주문",
        mode = AssistantMode.MENU_ORDER,
    ),
    PocketMode(
        emoji = "📋",
        title = "텍스트·표 복사",
        subtitle = "칠판·손글씨·표 → 클립보드",
        mode = AssistantMode.TEXT_COPY,
    ),
    PocketMode(
        emoji = "🔧",
        title = "가전·차량 진단",
        subtitle = "에러코드·경고등 해결사",
        mode = AssistantMode.APPLIANCE_FIX,
    ),
)

/** 보관함 요약 줄과 카드가 같은 순서로 쓰는 폴더 목록. */
private val POCKET_ARCHIVE_FOLDERS = listOf(
    W630Folder.MEMOS,
    W630Folder.PHOTOS,
    W630Folder.VIDEOS,
    W630Folder.SHORTS,
)

private val PocketBackground = Color(0xFF08111A)
private val PocketCardColor = Color(0xFF121F2B)
private val PocketAccent = Color(0xFF35E0D0)
private val PocketText = Color(0xFFECF4F8)
private val PocketMuted = Color(0xFF93A8B8)

@Composable
private fun PocketTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = PocketAccent,
            onPrimary = Color(0xFF00201C),
            background = PocketBackground,
            onBackground = PocketText,
            surface = PocketCardColor,
            onSurface = PocketText,
        ),
        content = content,
    )
}

@Composable
private fun PocketHomeScreen(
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
    onPersonalMemory: () -> Unit,
    onNavigation: () -> Unit,
    onMemoFolder: () -> Unit,
    onPhotoFolder: () -> Unit,
    onShortsFolder: () -> Unit,
    onOpenArchive: () -> Unit,
    onOpenDirect: () -> Unit,
) {
    fun countOf(index: Int): Int = folderCounts.getOrElse(index) { 0 }
    val pinnedKeys = pinnedItems.map { it.key }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Color(0xFF0B1A26), PocketBackground, Color(0xFF04101A))),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // 상태바·내비게이션 바(3버튼/제스처 모두) 안쪽에만 내용을 그려 상단/하단 잘림을 막는다.
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 26.dp),
        ) {
            Text(
                text = "제미나이 포켓",
                color = PocketText,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "폰 카메라 + 블루투스 이어폰 · 안경 없이 쓰는 제미나이",
                color = PocketMuted,
                fontSize = 13.sp,
            )

            // 🤖 말로 모드 자동 연결 (v5): 무엇을 할지만 말하면 맞는 모드로 바꿔 주는 원버튼 입구.
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onAutoRouter,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF123244),
                    contentColor = PocketAccent,
                ),
            ) {
                Text("🤖 말로 모드 자동 연결", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                text = "\"영어 면접 연습하자\" · \"메뉴판 읽어 줘\" · \"에러코드 봐 줘\"처럼 말하면 그 모드로 알아서 바꿔 드립니다.",
                color = PocketMuted,
                fontSize = 11.sp,
            )

            Spacer(Modifier.height(10.dp))
            AudioRouteChip(audioRoute)

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onStartLive,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PocketAccent,
                    contentColor = Color(0xFF00201C),
                ),
            ) {
                Text("▶  Gemini Live 시작", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }

            // ⭐ TOP 3 상단 고정 (v5): 모드 타일의 ⭐를 누르면 여기 큰 카드로 올라온다.
            if (pinnedItems.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                Text("⭐ 자주 쓰는 모드", color = PocketText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    "타일의 ⭐를 누르면 여기 최대 ${PocketModePins.MAX_PINS}개까지 고정됩니다",
                    color = PocketMuted,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(8.dp))
                pinnedItems.forEach { item ->
                    PinnedModeCard(item) {
                        onPinned(item)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = "17가지 AI 모드 — 누르면 그 모드로 Live가 시작합니다",
                color = PocketMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            POCKET_MODES.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        // 같은 행의 두 카드가 더 긴 설명을 가진 쪽에 맞춰 같은 높이가 되게 한다.
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { mode ->
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            ModeTile(
                                mode = mode,
                                pinned = mode.key in pinnedKeys,
                                onPin = { onTogglePin(mode.key) },
                            ) {
                                when {
                                    mode.interpreter -> onStartInterpreter()
                                    mode.screenShare -> onScreenShare()
                                    mode.personalMemory -> onPersonalMemory()
                                    mode.navigation -> onNavigation()
                                    else -> onMode(mode.mode)
                                }
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f).fillMaxHeight())
                }
            }

            // ➕ 나만의 커스텀 모드 (v5): 이름·이모지·역할 프롬프트를 직접 적어 저장한다.
            Spacer(Modifier.height(6.dp))
            Text("나만의 모드", color = PocketText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(
                "이름·이모지·역할 프롬프트를 적으면 그 프롬프트로 Live가 시작합니다",
                color = PocketMuted,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(8.dp))
            customModes.forEach { mode ->
                CustomModeCard(
                    mode = mode,
                    pinned = mode.key in pinnedKeys,
                    onClick = { onCustomMode(mode) },
                    onPin = { onTogglePin(mode.key) },
                    onEdit = { onEditCustomMode(mode) },
                )
                Spacer(Modifier.height(8.dp))
            }
            OutlinedButton(
                onClick = onAddCustomMode,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text("➕ 나만의 커스텀 모드 만들기", color = PocketAccent, fontSize = 14.sp)
            }

            Spacer(Modifier.height(6.dp))
            Text("보관함", color = PocketText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(
                text = if (!countsLoaded) {
                    "보관함 개수 확인 중…"
                } else {
                    "메모 ${countOf(0)} · 사진 ${countOf(1)} · 영상 ${countOf(2)} · 쇼츠 ${countOf(3)}"
                },
                color = PocketMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    ArchiveCard("📝 메모·과외·통역", "W630_Memos", countOf(0), onMemoFolder)
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    ArchiveCard("🖼 사진", "W630_Photos", countOf(1), onPhotoFolder)
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    ArchiveCard("🎬 영상·쇼츠", "Videos · Shorts", countOf(3), onShortsFolder)
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    ArchiveCard("🗂 전체 기록", "통역·녹음·노트", folderCounts.sum(), onOpenArchive)
                }
            }

            // 🎙️ 녹음 파일 요약 (v5): 시스템 파일 선택기(권한 없음)로 .m4a/.mp3/.wav를 골라 요약한다.
            OutlinedButton(
                onClick = onImportAudio,
                enabled = !audioImportBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text(
                    if (audioImportBusy) "🎙️ 요약하는 중… (파일 크기에 따라 1분 이상)" else "🎙️ 녹음 파일 요약 · .m4a/.mp3/.wav",
                    color = PocketAccent,
                    fontSize = 14.sp,
                )
            }
            Text(
                "파일을 고르면 Gemini가 핵심 요약·결정사항·할 일을 뽑아 Documents/W630_Memos/AudioNotes 에 마크다운으로 저장합니다. " +
                    "(개인 Gemini API 키가 필요합니다)",
                color = PocketMuted,
                fontSize = 11.sp,
            )

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.weight(1f).fillMaxHeight()) { DirectCard(onOpenDirect) }
                Box(Modifier.weight(1f).fillMaxHeight()) { AudioCard(audioRoute) }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = "이어폰을 연결하면 Live의 마이크·소리가 이어폰으로 자동 전환됩니다. " +
                    "처음 시작할 때 카메라·마이크 권한을 한 번 허용해 주세요.",
                color = PocketMuted,
                fontSize = 11.sp,
            )
        }

        // ➕/✏️ 나만의 모드 편집 시트.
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

/** ⭐ 상단 고정 카드: 이모지·이름을 크게, 누르면 바로 그 모드로 Live가 시작된다. */
@Composable
private fun PinnedModeCard(item: PocketPinnedItem, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF13293A)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(item.emoji, fontSize = 22.sp)
            Spacer(Modifier.size(10.dp))
            Text(
                item.title,
                color = PocketText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("⭐", fontSize = 16.sp)
        }
    }
}

/** ➕ 나만의 모드 타일: 누르면 그 프롬프트로 Live, ✏️는 편집, ⭐는 상단 고정. */
@Composable
private fun CustomModeCard(
    mode: PocketModePins.CustomMode,
    pinned: Boolean,
    onClick: () -> Unit,
    onPin: () -> Unit,
    onEdit: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2430)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(mode.emoji, fontSize = 20.sp)
            Spacer(Modifier.size(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    mode.title,
                    color = PocketText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    mode.prompt.lineSequence().firstOrNull().orEmpty().take(40).ifBlank { "역할 프롬프트 없음" },
                    color = PocketMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                if (pinned) "⭐" else "☆",
                fontSize = 16.sp,
                modifier = Modifier
                    .clickable(onClick = onPin)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
            Text(
                "✏️",
                fontSize = 15.sp,
                modifier = Modifier
                    .clickable(onClick = onEdit)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

/** ➕/✏️ sheet: 이름 · 이모지 · 역할 프롬프트, 저장과 삭제. */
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
                        modifier = Modifier.width(96.dp),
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

@Composable
private fun AudioRouteChip(audioRoute: String) {
    Card(
        shape = RoundedCornerShape(50),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF10222E)),
    ) {
        Text(
            text = audioRoute.ifBlank { "🎧 오디오 경로 확인 중" },
            color = PocketAccent,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private data class PocketPinnedItem(
    val key: String,
    val emoji: String,
    val title: String,
)

@Composable
private fun ModeTile(
    mode: PocketMode,
    pinned: Boolean,
    onPin: () -> Unit,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PocketCardColor),
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .heightIn(min = 88.dp)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(mode.emoji, fontSize = 18.sp)
                Spacer(Modifier.size(5.dp))
                Text(
                    text = mode.title,
                    color = PocketText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // ⭐ 상단 고정 토글 (v5: 길게 누르기 대신 명시적 버튼).
                Text(
                    if (pinned) "⭐" else "☆",
                    fontSize = 15.sp,
                    modifier = Modifier
                        .clickable(onClick = onPin)
                        .padding(start = 4.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(
                text = mode.subtitle,
                color = PocketMuted,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ArchiveCard(title: String, subtitle: String, count: Int, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PocketCardColor),
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .heightIn(min = 74.dp)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text(
                title,
                color = PocketText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    subtitle,
                    color = PocketMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                // 보관함 카드 안에서 바로 보이는 파일 개수(예: 12개).
                Text(
                    text = "${count}개",
                    color = PocketAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DirectCard(onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PocketCardColor),
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text(
                "🔑 Gemini 직접 연결",
                color = PocketText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                "API 키·모델·연결 시험",
                color = PocketMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = onClick,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            ) { Text("열기", color = PocketAccent, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun AudioCard(audioRoute: String) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PocketCardColor),
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text(
                "🎧 오디오 경로",
                color = PocketText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = audioRoute.ifBlank { "이어폰을 연결하면 자동 전환" },
                color = PocketMuted,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
