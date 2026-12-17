package com.fersaiyan.cyanbridge.ai.live

import com.fersaiyan.cyanbridge.ui.nav.NavScreen
import com.fersaiyan.cyanbridge.ui.pocket.PocketAudioRoute
import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.TextureView
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.fersaiyan.cyanbridge.ui.nav.viewModels
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.fersaiyan.cyanbridge.R
import com.fersaiyan.cyanbridge.agent.AndroidProAccountPlatform
import com.fersaiyan.cyanbridge.ai.vision.ImageQuestionPreferences
import com.fersaiyan.cyanbridge.ai.vision.ImageQuestionPromptResolver
import com.fersaiyan.cyanbridge.devices.DeviceProfileStore
import com.fersaiyan.cyanbridge.shared.billing.hasPaidPlan
import com.fersaiyan.cyanbridge.shared.live.GeminiLiveSession
import com.fersaiyan.cyanbridge.shared.live.GeminiLiveState
import com.fersaiyan.cyanbridge.shared.live.GeminiLiveViewModel
import com.fersaiyan.cyanbridge.shared.live.LiveIdleSleepNotice
import com.fersaiyan.cyanbridge.shared.live.LiveImageRequest
import com.fersaiyan.cyanbridge.shared.live.RequestMicrophone
import com.fersaiyan.cyanbridge.shared.viewmodel.CloseScreen
import com.fersaiyan.cyanbridge.shared.viewmodel.ScreenDialog
import com.fersaiyan.cyanbridge.shared.viewmodel.ShowMessage
import com.fersaiyan.cyanbridge.ui.showScreenDialog
import com.fersaiyan.cyanbridge.ui.localization.AppLanguagePreferences
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.android.material.button.MaterialButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import org.json.JSONObject
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Visible Gemini Live session; [GeminiLiveViewModel] owns its state and timers.
 *
 * Opening/using other Pro models never starts this Activity or its audio/vision controllers.
 */
class GeminiLiveDestination : NavScreen(), NavigationBridge {
    private val viewModel: GeminiLiveViewModel by viewModels {
        viewModelFactory {
            initializer {
                val session = AndroidGeminiLiveSession(
                    context = applicationContext,
                    initialImagePath = intent.getStringExtra(EXTRA_INITIAL_IMAGE_PATH)?.takeIf { it.isNotBlank() },
                    initialPrompt = intent.getStringExtra(EXTRA_INITIAL_PROMPT)?.takeIf { it.isNotBlank() },
                    // The personal key (Direct Gemini Mode) wins over the relay; null keeps the relay.
                    tokenProvider = GeminiLiveTokenRouter.providerFor(applicationContext),
                )
                val platform = AndroidProAccountPlatform(applicationContext)
                val appContext = applicationContext
                GeminiLiveViewModel(session, directKeyMode = { GeminiDirectPrefs.isActive(appContext) }) {
                    platform.entitlement.hasPaidPlan()
                }.also { vm ->
                    session.attach(vm)
                    liveSession = session
                }
            }
        }
    }

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onMicrophoneResult(granted)
    }

    /** 폰 카메라 Live: the phone camera asks for CAMERA the first time the session starts. */
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startPhoneCamera()
        } else {
            statusView.text = "폰 카메라: 카메라 권한이 없어 음성만 사용합니다"
        }
    }

    /** 🧭 길안내: GPS·compass turns need the location permission; the map app alone does not. */
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            LiveLocationTracker.hasPermission(this)
        val destination = pendingNavigationDestination
        val mode = pendingNavigationMode
        pendingNavigationDestination = null
        if (granted) {
            startGpsGuidanceNow(destination, mode)
        } else {
            Toast.makeText(this, "위치 권한이 없어 지도 앱만 사용합니다", Toast.LENGTH_LONG).show()
        }
    }

    /** A destination waiting for the location permission answer. */
    private var pendingNavigationDestination: String? = null

    /** How the waiting destination will be travelled. */
    private var pendingNavigationMode: NavTravelMode = NavTravelMode.TRANSIT

    // ── 📺 화면 공유 코치 · 🛡️ 과금 가드레일 (v5) ───────────────────────────────────────

    /** True while [ScreenShareCoachService] holds a MediaProjection for this session. */
    private var screenShareActive = false

    /** The one line the guard chip shows; empty while there is nothing to warn about. */
    private val guardLine = MutableStateFlow("")

    /** The alert minute is announced once per session, not every tick. */
    private var guardAlertShown = false

    /** 📴 백그라운드 자동 종료: the timer that ends a normal-mode session left in the background. */
    private var backgroundStopJob: Job? = null

    /** The ongoing notification's ⏹ 중지 behaves like the screen's own stop button. */
    private val liveStopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != PocketLiveNotifications.ACTION_STOP) return
            guardLine.value = "⏹ 알림에서 Live를 중지했습니다"
            runCatching { viewModel.stop() }
        }
    }

    /**
     * 📺 화면 공유 코치: the system's consent dialog (`createScreenCaptureIntent()`) answer becomes the
     * MediaProjection the foreground service mirrors.
     */
    private val screenShareConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            startScreenShareNow(result.resultCode, data)
        } else {
            if (::statusView.isInitialized) statusView.text = "📺 화면 공유를 시작하지 않았습니다"
            Toast.makeText(this, "화면 공유를 시작하지 않았습니다", Toast.LENGTH_SHORT).show()
        }
    }

    private lateinit var cameraCard: View
    private lateinit var cameraPreview: TextureView
    private lateinit var cameraLabel: TextView
    private lateinit var cameraButtonsRow: View
    private lateinit var modeActionBar: View
    private var shownMode: AssistantMode? = null
    /** 🎧 Which audio device the session uses (Bluetooth earphone or the phone speaker). */
    private lateinit var audioRouteView: TextView
    private var audioRouteRegistered = false
    private val audioRouteCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = updateAudioRoute()
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) = updateAudioRoute()
    }

    private fun updateAudioRoute() {
        if (!::audioRouteView.isInitialized) return
        audioRouteView.text = PocketAudioRoute.label(applicationContext)
    }
    private lateinit var statusView: TextView
    private lateinit var modeButton: MaterialButton
    private lateinit var whisperButton: MaterialButton
    private lateinit var studyButton: MaterialButton
    private lateinit var docentButton: MaterialButton
    private lateinit var tutorButton: MaterialButton
    private lateinit var meetingButton: MaterialButton
    private lateinit var speakingButton: MaterialButton
    private lateinit var menuButton2: MaterialButton
    private lateinit var copyButton: MaterialButton
    private lateinit var batchShotButton: MaterialButton
    private lateinit var batchSummaryButton: MaterialButton
    private lateinit var screenShareButton: MaterialButton
    private var phoneCameraStarted = false
    private var sessionActive = false
    private var shortsBusy = false
    /** v2: 미리보기 크기를 재는 동안만 붙여 두는 1회용 전역 레이아웃 리스너. */
    private var previewLayoutListener: android.view.ViewTreeObserver.OnGlobalLayoutListener? = null

    /** The camera behind the preview card; it hands its frames to the Live session's vision gate. */
    private val phoneCamera: PhoneCameraSource by lazy {
        PhoneCameraSource(
            context = applicationContext,
            onFrame = { jpeg, atMs -> liveSession?.onPhoneFrame(jpeg, atMs) },
            // 카메라가 실제 고른 크기(예: 720×1280)를 알려 오면 그 비율로 미리보기 높이를 한 번 다시 잡는다.
            onStatus = { message ->
                runOnUiThread {
                    if (!isFinishing) {
                        statusView.text = message
                        growCameraPreview()
                    }
                }
            },
        )
    }

    /** The Live session this screen drives, so camera frames reach its vision controller. */
    private var liveSession: AndroidGeminiLiveSession? = null

    private fun startPhoneCamera() {
        if (phoneCameraStarted) return
        if (!PhoneCameraLive.hasPermission(this)) {
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        phoneCameraStarted = phoneCamera.start()
    }

    /**
     * v4: 폰 카메라 미리보기를 **화면 폭을 꽉 채우는 크기**로 되돌린다(제미나이 포켓 v4).
     *
     * v3 는 박스 높이를 "스크롤 뷰포트 − 본문 위 패딩 − 여백"으로 맞췄다. 그것만 보면 맞는 계산이지만,
     * v60(P27)부터 [PhoneCameraSource.applyPreviewTransform] 이 제미나이에 보내는 720×1280 프레임 **전체**를
     * 잘림 없이 그리는 center-fit 이라, 박스 높이가 `폭 × 16/9` 보다 작아지면 그 차이만큼 그림이 작아지고
     * 좌우에 검은 여백이 생긴다. 실기(412dp 폭)에서 v3 박스는 600dp대여서 그림 폭이 약 350dp(85%),
     * 과외·회의 패널이 뜰 때는 박스가 300dp대로 줄어 그림 폭이 180dp(43%)까지 쪼그라들었다 —
     * 성종님 "제미나이 포켓앱내 미리보기 다시 작아짐 적당한 크기로 재 수정해줘요"가 이것이다.
     *
     * 그래서 v4는 높이를 **가용 폭 × 프레임 세로/가로 비율(16/9)** 로 잡는다. 박스가 정확히 그림 비율이라
     * 9:16 영상이 한 픽셀도 잘리지 않고 화면 폭을 100% 채운다(v2처럼 꽉 차게 보이면서, v2의 center-crop
     * 처럼 프레임을 잘라내지도 않는다). 이 높이는 뷰포트보다 클 수 있지만 미리보기는 스크롤 본문 안에
     * 있으므로 아래쪽 상태 문구·보조 버튼은 스크롤로 내려 보면 되고, v3의 고정 헤더·모드 패널·고정 하단
     * 독(Start/Stop·전·후면 전환·사진 저장·모드 액션)은 그대로라 어떤 모드에서도 가려지지 않는다.
     * 가로 화면처럼 창 높이가 더 작은 경우에만 창 높이로 상한을 두고, 아주 좀은 화면을 위해 최소
     * [PREVIEW_MIN_DP] 를 둔다. 박스 크기가 바뀌면 `TextureView` 크기 변경 콜백이
     * [PhoneCameraSource.applyPreviewTransform] 을 다시 돌려 화면 = 인식 화각이 새 크기에서도 유지된다.
     */
    private fun growCameraPreview() {
        if (!::cameraCard.isInitialized || cameraCard.visibility != View.VISIBLE) return
        val scroll = findViewById<View>(R.id.gemini_live_scroll)
        val frame = findViewById<View>(R.id.gemini_live_camera_frame)
        val width = frame.width.takeIf { it > 0 } ?: scroll.width
        if (width <= 0) {
            // 카드가 막 보이게 된 직후에는 아직 측정 전일 수 있어, 다음 레이아웃이 끝난 뒤 한 번 다시 잰다.
            if (previewLayoutListener == null) {
                val listener = object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        val observer = scroll.viewTreeObserver
                        if (observer.isAlive) observer.removeOnGlobalLayoutListener(this)
                        previewLayoutListener = null
                        growCameraPreview()
                    }
                }
                previewLayoutListener = listener
                scroll.viewTreeObserver.addOnGlobalLayoutListener(listener)
            }
            return
        }
        val density = resources.displayMetrics.density
        // 프레임의 실제 세로/가로 비율(기본 720×1280 = 16/9). 카메라가 다른 크기를 골랐으면 그 비율을 쓴다.
        val ratio = phoneCamera.previewAspectRatio
            .takeIf { it.isFinite() && it in 0.5f..3f } ?: PREVIEW_FRAME_RATIO
        val fullWidthHeight = (width * ratio).roundToInt()
        val minHeight = (PREVIEW_MIN_DP * density).toInt()
        val windowHeight = findViewById<View>(R.id.gemini_live_root).height
        val height = if (windowHeight > 0) {
            // 가로 화면처럼 창이 낮을 때는 창 높이가 상한이 되고, 바닥값도 그 아래로 내려간다.
            fullWidthHeight.coerceIn(minOf(minHeight, windowHeight), windowHeight)
        } else {
            max(fullWidthHeight, minHeight)
        }
        val lp = frame.layoutParams
        if (lp.height != height) {
            lp.height = height
            frame.layoutParams = lp
            frame.requestLayout()
        }
    }

    /**
     * Saves a still into `Pictures/W630_Photos`: the newest phone-camera frame, or the newest frame
     * the session sent to Gemini — a live-video frame or a gated assistant frame.
     *
     * v2(제미나이 포켓): 안경 사진 경로가 없어졌으므로 폰 카메라 프레임과 세션 프레임만 저장합니다.
     */
    private fun savePhoneCameraStill() {
        val phoneJpeg = phoneCamera.latestJpeg?.takeIf { it.isNotEmpty() }
        val archivedJpeg = GeminiLiveFrameArchive.shared.latest()?.jpeg?.takeIf { it.isNotEmpty() }
        val jpeg = phoneJpeg ?: archivedJpeg
        if (jpeg == null || jpeg.isEmpty()) {
            Toast.makeText(this, "아직 수신된 카메라 사진이 없습니다", Toast.LENGTH_SHORT).show()
            return
        }
        val label = if (phoneJpeg != null) "사진 저장" else "Live 최근 화면 저장"
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    W630DocumentStore(applicationContext).write(
                        folder = W630Folder.PHOTOS,
                        displayName = "W630_$stamp.jpg",
                        mimeType = "image/jpeg",
                        bytes = jpeg,
                    )
                }
            }
            result.onSuccess { path ->
                Toast.makeText(this@GeminiLiveDestination, "$label: $path", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                Toast.makeText(this@GeminiLiveDestination, "사진 저장 실패: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Warm DNS + TLS for the direct host before the user presses Start (no-op on the relay route).
        GeminiDirectWarmup.warm(applicationContext)
        // 🌐 통역 화면(InterpreterMode)은 프로세스 공용 객체라, 이전에 이 화면을 백으로 닫거나
        // 폰 카메라 Live 로 다시 들어오면 active=true 가 남아 전체 화면 통역이 모든 조작을 가로챈다.
        // 통역을 요청해 열지 않았고 안경 Live 서비스도 돌고 있지 않다면, 새로 연 화면에서 지운다.
        // (회전처럼 상태를 복원해 다시 만든 경우에는 진행 중인 통역을 건드리지 않는다.)
        val openedForInterpreter = intent.getBooleanExtra(EXTRA_INTERPRETER, false)
        val openedForListen = intent.getBooleanExtra(EXTRA_LISTEN, false)
        val liveServiceRunning =
            GeminiLiveForegroundService.sessionRunning || GeminiLiveForegroundService.isRunning(this)
        if (savedInstanceState == null && !openedForInterpreter && !openedForListen && !liveServiceRunning && InterpreterMode.isActive()) {
            InterpreterMode.deactivate(this)
        }
        // 🎧 v10: 같은 이유로 남은 동시통역 듣기 상태도 지운다(다른 화면을 덮지 않게).
        if (savedInstanceState == null && !openedForListen && !liveServiceRunning && ListenMode.isActive()) {
            ListenMode.deactivate(this)
        }
        // 화면이 보이기 전에 저장된 통역 언어·토글을 읽어 칩이 실제 값으로 뜨게 한다.
        InterpreterMode.refreshFromStore(this)
        ListenMode.refreshFromStore(this)
        val layout = LayoutInflater.from(this).inflate(R.layout.activity_gemini_live, null, false)
        setContentView(layout)
        // 🌐 마주보기 실시간 통역 draws over the Live screen and leaves it untouched when the mode is off.
        setContent {
            // v3: 시스템 바(상태바·내비게이션 바·컷아웃) 안쪽에만 이 화면을 그린다. 안드로이드 15+의
            // edge-to-edge 강제에서도 헤더가 상태바에 잘리거나 하단 버튼이 내비게이션 바 아래로 밀리지 않는다.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0B0F14))
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                AndroidView(factory = { layout }, modifier = Modifier.fillMaxSize())
                // 🧭 길안내 중에만 뜨는 위치 칩: "📍 사남면 · 북동쪽". 그 아래 🌿 시선 고정 칩이 잠깐 뜬다.
                // 헤더(제목·오디오 경로 두 줄) 아래 미리보기 위쪽에 겹치도록 top 여백을 둔다.
                val navigationState by NavigationMode.state.collectAsState()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 84.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (navigationState.active) NavigationStatusChip(navigationState.line)
                        // 🧭 귀로 듣는 길안내 (P19): `↱ 80m 뒤 우회전 · 1.2킬로미터 남음`.
                        val guideState by VoiceNavGuide.state.collectAsState()
                        if (guideState.chip.isNotBlank()) NavGuideChip(guideState.chip)
                        GazeFixStatusChip()
                    }
                }
                // ⏱🖼 API·배터리 텔레메트리 (#2098): 헤더 첫 줄 오른쪽 끝에 맞춰, 제목·오디오 경로와 겹치지 않게 둔다.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 8.dp, end = 16.dp),
                    contentAlignment = Alignment.TopEnd,
                ) { LiveTelemetryBadge() }
                val interpreterState by InterpreterMode.state.collectAsState()
                // 통역 조작은 [session] (이 화면의 세션, 회전으로 다시 만들었으면 살아 있는 세션)을 쓰고,
                // 세션이 없으면 InterpreterMode 로 직접 처리한다: 그래야 세션이 끝났거나 화면이 다시
                // 만들어진 뒤에도 '통역 종료'가 화면을 반드시 닫는다.
                InterpreterOverlay(
                    state = interpreterState,
                    onSelectLanguage = { language ->
                        val running = this@GeminiLiveDestination.session
                        if (running != null) running.enterInterpreter(language) else InterpreterMode.activate(this@GeminiLiveDestination, language)
                    },
                    onToggleRotation = { InterpreterMode.togglePartnerRotation(this@GeminiLiveDestination) },
                    onTogglePhoneMic = {
                        val running = this@GeminiLiveDestination.session
                        if (running != null) running.toggleInterpreterPhoneMic()
                        else InterpreterMode.setPhoneMicFirst(this@GeminiLiveDestination, !interpreterState.phoneMicFirst)
                    },
                    onToggleOutput = { InterpreterMode.toggleOutput(this@GeminiLiveDestination) },
                    onToggleQuiet = {
                        val running = this@GeminiLiveDestination.session
                        if (running != null) running.toggleInterpreterQuiet()
                        else InterpreterMode.setQuiet(this@GeminiLiveDestination, !interpreterState.quiet)
                    },
                    onToggleRecording = { InterpreterMode.toggleRecording(this@GeminiLiveDestination) },
                    onSaveSummary = {
                        val running = this@GeminiLiveDestination.session
                        if (running != null) running.saveInterpreterSummary() else InterpreterMode.saveSummary(this@GeminiLiveDestination)
                    },
                    onExit = {
                        val running = this@GeminiLiveDestination.session
                        if (running != null) running.exitInterpreter() else InterpreterMode.deactivate(this@GeminiLiveDestination)
                    },
                )
                // 🎧 v10 동시통역 듣기: 세미나·회의·영화의 외국어를 이어폰으로 듣는 정방향 자막 패널.
                // 모드가 꺼져 있으면 아무것도 그리지 않는다.
                val listenState by ListenMode.state.collectAsState()
                ListenOverlay(
                    state = listenState,
                    onSelectLanguage = { language ->
                        val running = this@GeminiLiveDestination.session
                        if (running != null) running.enterListen(language) else ListenMode.activate(this@GeminiLiveDestination, language)
                    },
                    onToggleMuted = { ListenMode.toggleMuted(this@GeminiLiveDestination) },
                    onToggleSpeakerAllowed = { ListenMode.toggleSpeakerAllowed(this@GeminiLiveDestination) },
                    onCopyAll = {
                        val text = ListenMode.fullText(this@GeminiLiveDestination)
                        val copied = W630NoteShare.copyText(this@GeminiLiveDestination, text)
                        Toast.makeText(
                            this@GeminiLiveDestination,
                            if (copied) "동시통역 자막 전체를 복사했습니다" else "복사할 자막이 없습니다",
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onSave = { ListenMode.saveNow(this@GeminiLiveDestination) },
                    onExit = {
                        val running = this@GeminiLiveDestination.session
                        if (running != null) running.exitListen() else ListenMode.deactivate(this@GeminiLiveDestination)
                        // 듣기를 끝내면 카메라 카드·화면 소스를 원래 모드로 돌린다.
                        applyVisionSourceForMode(AssistantSecretary.mode(this@GeminiLiveDestination))
                    },
                    // 🎧 v11: 세션이 없거나 끝났는데 패널만 열려 있으면, 여기서 바로 다시 시작한다.
                    onStartSession = { startListenMode() },
                )
                // 🍽️ 해외 메뉴판·주문 (v5): 직원에게 보여 줄 현지어 주문 문장을 큰 글씨 카드로 덮어 보여 준다.
                val orderCard by MenuOrderState.state.collectAsState()
                orderCard?.let { order ->
                    MenuOrderCardOverlay(
                        order = order,
                        onClose = { MenuOrderState.dismiss() },
                        onCopy = {
                            val copied = W630NoteShare.copyText(this@GeminiLiveDestination, order.plainText)
                            Toast.makeText(
                                this@GeminiLiveDestination,
                                if (copied) "주문 문장을 복사했습니다" else "복사할 문장이 없습니다",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onShare = {
                            if (!W630NoteShare.shareText(this@GeminiLiveDestination, "주문 · ${order.language}", order.plainText)) {
                                Toast.makeText(this@GeminiLiveDestination, "공유할 앱을 찾지 못했습니다", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }
        }
        // A face-to-face interpreter keeps the phone awake on the table between two people.
        keepScreenOnWhile(InterpreterMode.state.map { it.active })
        // 🎧 동시통역 듣기도 세미나·영화가 끝날 때까지 화면을 켜 둔다.
        keepScreenOnWhile(ListenMode.state.map { it.active })
        val status = findViewById<TextView>(R.id.gemini_live_status)
        statusView = status
        val elapsed = findViewById<TextView>(R.id.gemini_live_elapsed)
        val network = findViewById<TextView>(R.id.gemini_live_network)
        val indicators = findViewById<TextView>(R.id.gemini_live_indicators)
        val startButton = findViewById<MaterialButton>(R.id.gemini_live_start)
        val stopButton = findViewById<MaterialButton>(R.id.gemini_live_stop)
        cameraCard = findViewById(R.id.gemini_live_camera_card)
        cameraPreview = findViewById(R.id.gemini_live_camera_preview)
        cameraLabel = findViewById(R.id.gemini_live_camera_label)
        cameraButtonsRow = findViewById(R.id.gemini_live_camera_buttons)
        modeActionBar = findViewById(R.id.gemini_live_mode_action_bar)
        // v3: 모드 패널(과외·회의)이나 하단 독(모드별 액션·전/후면 버튼)이 나타나 스크롤 뷰 높이가 바뀔 때마다
        // 미리보기 높이를 다시 계산해 카메라·패널·필수 버튼이 한 화면에 나란히 들어오게 한다.
        val liveScroll = findViewById<View>(R.id.gemini_live_scroll)
        liveScroll.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if ((bottom - top) != (oldBottom - oldTop) || (right - left) != (oldRight - oldLeft)) {
                growCameraPreview()
            }
        }
        // 🎧 오디오 경로(블루투스 이어폰 / 폰 스피커): 이어폰을 꽂거나 빼면 즉시 갱신한다.
        audioRouteView = findViewById(R.id.gemini_live_audio_route)
        updateAudioRoute()
        runCatching {
            (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                ?.registerAudioDeviceCallback(audioRouteCallback, Handler(Looper.getMainLooper()))
            audioRouteRegistered = true
        }
        // The view's surface is the camera's own output: bind it now, the session rebuilds when the
        // card becomes visible. Nothing is decoded or scaled on the CPU for the preview any more.
        phoneCamera.bindPreview(cameraPreview)
        findViewById<View>(R.id.gemini_live_camera_switch).setOnClickListener {
            phoneCamera.switchLens()
            cameraLabel.text = "폰 카메라 · ${PhoneCameraLive.lensLabel(phoneCamera.isFront)}"
        }
        findViewById<View>(R.id.gemini_live_camera_shot).setOnClickListener { savePhoneCameraStill() }
        startButton.setOnClickListener { viewModel.requestStart() }
        stopButton.setOnClickListener { viewModel.stop() }
        findViewById<MaterialButton>(R.id.gemini_live_interpreter).setOnClickListener { startInterpreterMode() }
        // 🎧 v10 동시통역 듣기: 세미나·회의·영화를 이어폰으로 한국어 동시통역으로 듣는다.
        findViewById<MaterialButton>(R.id.gemini_live_listen).setOnClickListener { startListenMode() }
        findViewById<MaterialButton>(R.id.gemini_live_shorts).setOnClickListener { buildShorts() }
        // 🧭 길안내: 목적지를 적으면 지도 앱 + GPS·카메라 음성 안내가 같이 시작된다.
        findViewById<MaterialButton>(R.id.gemini_live_nav).setOnClickListener { askDestinationAndNavigate() }
        // 🍳 오늘의 레시피: 대화 중이면 바로 묻고, 아니면 Live를 시작하면서 첫 질문으로 보낸다.
        findViewById<MaterialButton>(R.id.gemini_live_recipe).setOnClickListener { askTodayRecipe() }
        // 📖 대화 모드(기본·점검·침묵·초서·동행자·귓속말·풀이·도슨트·과외)와 🎧 용어/팩트·📚 문제 풀이·🎨 도슨트·🎓 과외 빠른 질문.
        modeButton = findViewById(R.id.gemini_live_mode)
        whisperButton = findViewById(R.id.gemini_live_whisper)
        studyButton = findViewById(R.id.gemini_live_study)
        docentButton = findViewById(R.id.gemini_live_docent)
        tutorButton = findViewById(R.id.gemini_live_tutor)
        meetingButton = findViewById(R.id.gemini_live_meeting)
        speakingButton = findViewById(R.id.gemini_live_speaking)
        menuButton2 = findViewById(R.id.gemini_live_menu)
        copyButton = findViewById(R.id.gemini_live_copy)
        batchShotButton = findViewById(R.id.gemini_live_batch_shot)
        batchSummaryButton = findViewById(R.id.gemini_live_batch_summary)
        screenShareButton = findViewById(R.id.gemini_live_screenshare)
        modeButton.setOnClickListener { chooseAssistantMode() }
        whisperButton.setOnClickListener { askWhisperTerm() }
        studyButton.setOnClickListener { askStudySolution() }
        docentButton.setOnClickListener { askDocentNarration() }
        tutorButton.setOnClickListener { askTutorMark() }
        meetingButton.setOnClickListener { askMeetingSummary() }
        // 🎙️ 영어·면접 스피킹 코치: 방금 교정한 표현을 스피킹 노트에 바로 저장한다.
        speakingButton.setOnClickListener { askSpeakingSave() }
        // 🍽️ 해외 메뉴판·주문: 고른 메뉴를 현지어 큰 글씨 카드로 띄워 그대로 읽어 준다.
        menuButton2.setOnClickListener { askMenuOrderCard() }
        // 📋 텍스트·표 복사: 지금 화면의 글자·표를 정리해 클립보드로.
        copyButton.setOnClickListener { askTextCopy() }
        // 📚 연속 다중 촬영 → 한 번에 요약 (v5).
        batchShotButton.setOnClickListener { captureBatchPage() }
        batchSummaryButton.setOnClickListener { summarizeBatch() }
        updateBatchButtons()
        // 📺 화면 공유 코치: 시스템 화면 공유 승인 팝업 → mediaProjection 포그라운드 서비스로 캐처.
        screenShareButton.setOnClickListener { requestScreenShare() }
        updateScreenShareButton()
        // 🛡️ 과금 가드레일: 알림의 ⏹ 중지가 화면의 중지와 같게 동작하도록 리시버를 등록한다.
        runCatching {
            ContextCompat.registerReceiver(
                this,
                liveStopReceiver,
                IntentFilter(PocketLiveNotifications.ACTION_STOP),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        // 📺 화면 공유가 이미 돌고 있으면(회전·다시 들어오기) 그 프레임을 이 세션으로 이어 받는다.
        screenShareActive = ScreenShareCoach.isActive()
        if (screenShareActive) {
            ScreenShareCoach.frameSink = { jpeg, atMs -> session?.onScreenFrame(jpeg, atMs) }
        }
        startGuardTicker()
        // 🎓 과외 Study Panel / 📝 회의·칠판 요약 패널: 스크롤과 하단 독 사이의 ComposeView 가 차지한다.
        // 패널이 있을 때는 스크롤 뷰 높이가 줄어 미리보기도 그만큼 작아지고, 패널·미리보기·필수 버튼이 겹치지 않는다.
        val panelHost = findViewById<ComposeView>(R.id.gemini_live_panel_host)
        panelHost.setContent {
            val activity = this@GeminiLiveDestination
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF35E0D0),
                    onPrimary = Color(0xFF00201C),
                    background = Color(0xFF0B0F14),
                    onBackground = Color(0xFFE6EDF3),
                    surface = Color(0xFF161B22),
                    onSurface = Color(0xFFE6EDF3),
                ),
            ) {
                // 🎓 과외 (P18) / 📝 회의·칠판 요약 (P19): 모드는 음성(`set_assistant_mode`)·이 화면의 대화상자·
                // 설정 화면에서 바뀔 수 있어 700 ms 마다 다시 읽는다.
                var tutorActive by remember {
                    mutableStateOf(AssistantSecretary.mode(activity) == AssistantMode.TUTOR_COACH)
                }
                var meetingActive by remember {
                    mutableStateOf(AssistantSecretary.mode(activity) == AssistantMode.MEETING_SUMMARY)
                }
                LaunchedEffect(Unit) {
                    while (true) {
                        val mode = AssistantSecretary.mode(activity)
                        tutorActive = mode == AssistantMode.TUTOR_COACH
                        meetingActive = mode == AssistantMode.MEETING_SUMMARY
                        activity.updateModeButtons()
                        delay(700L)
                    }
                }
                val tutorState by TutorSessionState.state.collectAsState()
                val meetingState by MeetingSummaryState.state.collectAsState()
                // 🛡️ 세션 시간·요금 가드: 1분이 지났거나 제한에 다가가면 한 줄로 알린다.
                val liveGuard by activity.guardLine.collectAsState()
                if (liveGuard.isNotBlank()) LiveGuardChip(liveGuard)
                // 📋 텍스트·표 복사: 복사 직후 몇 초간만 결과 칩을 보여 준다.
                val copiedLine by ClipboardCopy.last.collectAsState()
                LaunchedEffect(copiedLine) {
                    if (copiedLine.isNotBlank()) {
                        delay(8_000L)
                        ClipboardCopy.clear()
                    }
                }
                if (copiedLine.isNotBlank()) LiveGuardChip(copiedLine)
                if (tutorActive) {
                    TutorStudyPanel(
                        state = tutorState,
                        onHint = { sendTutorHint() },
                        onEasy = { sendTutorEasy() },
                        onAnswer = { sendTutorAnswer() },
                        onSave = { sendTutorSave() },
                        onSubject = { cycleTutorSubject() },
                        onExamScan = { askExamScan() },
                        onMockExam = { buildMockExam() },
                    )
                } else if (meetingActive) {
                    MeetingSummaryPanel(
                        state = meetingState,
                        onRequest = { askMeetingSummary() },
                        onShare = {
                            if (W630NoteShare.shareText(activity, meetingState.title, meetingState.plainText)) {
                                Toast.makeText(activity, "공유할 앱을 고르세요", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(activity, "공유할 내용이 아직 없습니다", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onCopy = {
                            val copied = W630NoteShare.copyText(activity, meetingState.plainText)
                            Toast.makeText(
                                activity,
                                if (copied) "회의 요약을 복사했습니다" else "복사할 내용이 아직 없습니다",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onOpenFolder = {
                            if (!W630StorageActions.openFolder(activity, W630Folder.MEMOS)) {
                                Toast.makeText(activity, "파일 앱을 열지 못했습니다", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }
        }
        updateModeButtons()
        lifecycleScope.launch {
            viewModel.state.collect { state ->
                // The shared ViewModel writes these lines in English (the iOS app reads the same
                // strings), so the W630 screen shows them in Korean (#2098).
                state.status?.let { status.text = W630KoreanUi.line(it) }
                state.elapsed?.let { elapsed.text = W630KoreanUi.elapsed(it) }
                state.network?.let { network.text = W630KoreanUi.line(it) }
                indicators.text = W630KoreanUi.indicators(state.indicators)
                sessionActive = state.active
                startButton.visibility = if (state.active) View.GONE else View.VISIBLE
                stopButton.visibility = if (state.active) View.VISIBLE else View.GONE
                if (state.active && PhoneCameraLive.shouldUse(this@GeminiLiveDestination) &&
                    !screenShareActive && !isVoiceOnlyMode() && !ListenMode.isActive()
                ) {
                    val wasHidden = cameraCard.visibility != View.VISIBLE
                    cameraCard.visibility = View.VISIBLE
                    cameraButtonsRow.visibility = View.VISIBLE
                    // v3: 카드가 처음 보일 때 지금 남는 세로 공간(헤더·패널·하단 독 제외)에 맞춰 미리보기를 키운다.
                    if (wasHidden) {
                        growCameraPreview()
                        liveScroll.post { growCameraPreview() }
                    }
                    startPhoneCamera()
                } else {
                    if (cameraCard.visibility == View.VISIBLE) cameraCard.visibility = View.GONE
                    if (cameraButtonsRow.visibility == View.VISIBLE) cameraButtonsRow.visibility = View.GONE
                    if (!state.active && phoneCameraStarted) {
                        phoneCamera.stop()
                        phoneCameraStarted = false
                    }
                }
            }
        }
        // The shared effects (dialog, toasts) are English too; show them in Korean.
        lifecycleScope.launch {
            viewModel.effectFlow.collect { effect ->
                when (effect) {
                    is ShowMessage -> {
                        val message = W630KoreanUi.message(effect.message)
                        Toast.makeText(
                            this@GeminiLiveDestination,
                            message.text,
                            if (message.long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT,
                        ).show()
                    }
                    is ScreenDialog -> activity.showScreenDialog(W630KoreanUi.dialog(effect))
                    is CloseScreen -> finish()
                    LiveIdleSleepNotice -> {
                        // 🔋 무발화 자동 절전: the session closed itself after silence.
                        statusView.text = "🔋 ${LiveIdleSleep.NOTICE}"
                        Toast.makeText(this@GeminiLiveDestination, "🔋 ${LiveIdleSleep.NOTICE}", Toast.LENGTH_LONG).show()
                    }
                    RequestMicrophone -> microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                    else -> {}
                }
            }
        }
        // Opened from the quick 🌐 launch on the Direct Gemini screen: start in interpreter mode.
        if (intent.getBooleanExtra(EXTRA_INTERPRETER, false)) {
            InterpreterMode.activate(
                this,
                InterpreterLanguage.fromId(
                    intent.getStringExtra(EXTRA_INTERPRETER_LANGUAGE),
                    fallback = InterpreterMode.language(this),
                ),
            )
        }
        // 🎧 홈의 동시통역 듣기 카드·위젯에서 열렸으면 그 모드로 시작한다.
        if (intent.getBooleanExtra(EXTRA_LISTEN, false)) {
            ListenMode.activate(
                this,
                InterpreterLanguage.fromId(
                    intent.getStringExtra(EXTRA_LISTEN_LANGUAGE),
                    fallback = ListenMode.language(this),
                ),
            )
        }
        viewModel.setIdleSleepMs(AssistantSecretary.idleSleepMinutes(this) * 60_000L)
        // 📺 화면 공유 코치로 열렸으면: 세션의 눈을 화면으로 잡고, 승인 창을 바로 띄운다.
        val openForScreenShare = intent.getBooleanExtra(EXTRA_SCREEN_SHARE, false)
        if (openForScreenShare && !ScreenShareCoach.isActive()) {
            session?.enterScreenShare()
            requestScreenShare()
        }
        viewModel.onCreate(autoStart = intent.getBooleanExtra(EXTRA_AUTO_START, false))
    }

    /**
     * 🌐 실시간 통역: enters the interpreter and, when no session is running yet, starts one the same
     * way the auto-start screen does (the mode's instruction becomes its first turn).
     */
    private fun startInterpreterMode() {
        val language = InterpreterMode.language(this)
        InterpreterMode.activate(this, language)
        if (sessionActive) {
            liveSession?.enterInterpreter(language)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.onMicrophoneResult(granted = true)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /**
     * 🎧 v10 동시통역 듣기: the panel opens at once and, when no session is running yet, Live starts
     * the same way the auto-start screen does (the mode's instruction becomes its first turn).
     */
    private fun startListenMode() {
        val language = ListenMode.language(this)
        ListenMode.activate(this, language)
        // 듣기 모드는 카메라를 쓰지 않는다(영화·강단을 비출 필요가 없고, 화면 프레임은 통역을 방해한다).
        runCatching {
            if (phoneCameraStarted) {
                phoneCamera.stop()
                phoneCameraStarted = false
            }
            if (::cameraCard.isInitialized) cameraCard.visibility = View.GONE
            if (::cameraButtonsRow.isInitialized) cameraButtonsRow.visibility = View.GONE
        }
        if (sessionActive) {
            liveSession?.enterListen(language)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.onMicrophoneResult(granted = true)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /**
     * 📖 대화 모드: the Live screen's own switch, so a walk or a reading session never needs the
     * settings screen. A running session is told the new mode's rules at once.
     */
    private fun chooseAssistantMode() {
        // 📌 고정한 모드가 목록 맨 앞에 오고, 나머지는 원래 순서대로 (#2098).
        val modes = AssistantSecretary.orderedModes(this)
        val current = AssistantSecretary.mode(this)
        val pinned = AssistantSecretary.pinnedModes(this)
        val labels = Array<CharSequence>(modes.size) { index ->
            val mode = modes[index]
            val mark = if (mode == current) "✓ " else "\u3000"
            val pin = if (mode in pinned) AssistantSecretary.PIN_MARK else ""
            "$mark$pin${mode.label} — ${mode.help}"
        }
        AlertDialog.Builder(this)
            .setTitle("대화 모드")
            .setItems(labels) { _, index ->
                val mode = modes.getOrElse(index) { AssistantMode.DEFAULT }
                AssistantSecretary.setEnabled(this, true)
                AssistantSecretary.setMode(this, mode)
                updateModeButtons()
                statusView.text = "모드: ${mode.label}"
                Toast.makeText(this, "${mode.label}로 전환했습니다", Toast.LENGTH_SHORT).show()
                session?.sendPromptTurn(AssistantModeSwitch.instruction(mode))
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    /**
     * Shows the mode on the button and puts the current mode's action button in the fixed bottom dock:
     * 🎧 whisper, 📚 study, 🎨 docent, 🎓 tutor or 📝 meeting. The dock stays outside the scroll view so the
     * action is always visible and tappable above the system navigation bar.
     */
    private fun updateModeButtons() {
        if (!::modeButton.isInitialized) return
        val mode = AssistantSecretary.mode(this)
        if (shownMode == mode) return
        shownMode = mode
        modeButton.text = "📖 모드 · ${mode.shortLabel}"
        whisperButton.visibility = if (mode == AssistantMode.WHISPER_FACT_CHECK) View.VISIBLE else View.GONE
        if (::studyButton.isInitialized) {
            studyButton.visibility = if (mode == AssistantMode.STUDY_TUTOR) View.VISIBLE else View.GONE
        }
        if (::docentButton.isInitialized) {
            docentButton.visibility = if (mode == AssistantMode.ART_DOCENT) View.VISIBLE else View.GONE
        }
        if (::tutorButton.isInitialized) {
            tutorButton.visibility = if (mode == AssistantMode.TUTOR_COACH) View.VISIBLE else View.GONE
        }
        if (::meetingButton.isInitialized) {
            meetingButton.visibility = if (mode == AssistantMode.MEETING_SUMMARY) View.VISIBLE else View.GONE
        }
        if (::speakingButton.isInitialized) {
            speakingButton.visibility = if (mode == AssistantMode.SPEAKING_COACH) View.VISIBLE else View.GONE
        }
        if (::menuButton2.isInitialized) {
            menuButton2.visibility = if (mode == AssistantMode.MENU_ORDER) View.VISIBLE else View.GONE
        }
        if (::copyButton.isInitialized) {
            copyButton.visibility = if (mode == AssistantMode.TEXT_COPY) View.VISIBLE else View.GONE
        }
        if (mode != AssistantMode.MENU_ORDER) MenuOrderState.dismiss()
        // 🎙️ 영어·면접 · 📻 복습 라디오는 카메라가 필요 없고, 📺 화면 공유 중에는 화면이 눈이다.
        applyVisionSourceForMode(mode)
        if (::modeActionBar.isInitialized) {
            val anyVisible = (::whisperButton.isInitialized && whisperButton.visibility == View.VISIBLE) ||
                (::studyButton.isInitialized && studyButton.visibility == View.VISIBLE) ||
                (::docentButton.isInitialized && docentButton.visibility == View.VISIBLE) ||
                (::tutorButton.isInitialized && tutorButton.visibility == View.VISIBLE) ||
                (::meetingButton.isInitialized && meetingButton.visibility == View.VISIBLE) ||
                (::speakingButton.isInitialized && speakingButton.visibility == View.VISIBLE) ||
                (::menuButton2.isInitialized && menuButton2.visibility == View.VISIBLE) ||
                (::copyButton.isInitialized && copyButton.visibility == View.VISIBLE)
            modeActionBar.visibility = if (anyVisible) View.VISIBLE else View.GONE
        }
    }

    /** 🎙️ 스피킹 · 📻 복습 라디오 (v5): 마이크만 쓰는 모드 — 카메라 카드를 띄우지 않는다. */
    private fun isVoiceOnlyMode(): Boolean {
        val mode = AssistantSecretary.mode(this)
        return mode == AssistantMode.SPEAKING_COACH || mode == AssistantMode.REVIEW_RADIO
    }

    /**
     * 🎙️ 영어·면접 · 📻 복습 라디오는 마이크만 쓰고, 📺 화면 공유는 카메라 대신 공유 화면을 쓴다.
     * 모드가 바뀌면 그 자리에서 프레임 소스를 바꾸고 카메라 카드도 감춘다.
     */
    private fun applyVisionSourceForMode(mode: AssistantMode) {
        val voiceOnly = mode == AssistantMode.SPEAKING_COACH || mode == AssistantMode.REVIEW_RADIO
        // 🎧 v10 동시통역 듣기: 화면을 비출 일이 없다(세미나·영화를 들으며 자막만 본다). 카메라를 끈다.
        if (ListenMode.isActive()) {
            if (phoneCameraStarted) {
                phoneCamera.stop()
                phoneCameraStarted = false
            }
            if (::cameraCard.isInitialized && cameraCard.visibility == View.VISIBLE) cameraCard.visibility = View.GONE
            if (::cameraButtonsRow.isInitialized && cameraButtonsRow.visibility == View.VISIBLE) cameraButtonsRow.visibility = View.GONE
            session?.stopVisionForVoiceOnly()
            return
        }
        if (screenShareActive || ScreenShareCoach.isActive()) {
            if (phoneCameraStarted) {
                phoneCamera.stop()
                phoneCameraStarted = false
            }
            if (::cameraCard.isInitialized && cameraCard.visibility == View.VISIBLE) cameraCard.visibility = View.GONE
            if (::cameraButtonsRow.isInitialized && cameraButtonsRow.visibility == View.VISIBLE) cameraButtonsRow.visibility = View.GONE
            return
        }
        if (voiceOnly) {
            if (phoneCameraStarted) {
                phoneCamera.stop()
                phoneCameraStarted = false
            }
            if (::cameraCard.isInitialized && cameraCard.visibility == View.VISIBLE) cameraCard.visibility = View.GONE
            if (::cameraButtonsRow.isInitialized && cameraButtonsRow.visibility == View.VISIBLE) cameraButtonsRow.visibility = View.GONE
            session?.stopVisionForVoiceOnly()
            return
        }
        if (sessionActive && PhoneCameraLive.shouldUse(this) && !phoneCameraStarted) {
            if (::cameraCard.isInitialized && cameraCard.visibility != View.VISIBLE) cameraCard.visibility = View.VISIBLE
            if (::cameraButtonsRow.isInitialized && cameraButtonsRow.visibility != View.VISIBLE) cameraButtonsRow.visibility = View.VISIBLE
            growCameraPreview()
            startPhoneCamera()
        }
    }

    /**
     * 📚 문제 풀이: one tap sends the same `[GAZE_FIXED_STUDY]` request the 2.5 s gaze check sends, so a
     * problem can also be solved on demand (or when the page is held only briefly).
     */
    private fun askStudySolution() {
        val prompt = GazeFixText.REQUEST_STUDY
        val running = session
        if (sessionActive && running != null) {
            running.sendPromptTurn(prompt)
            GazeFixStatus.triggered(status = GazeFixText.STATUS_STUDY)
            statusView.text = GazeFixText.STATUS_STUDY
            return
        }
        if (running == null) {
            Toast.makeText(this, "Live를 먼저 시작한 뒤 다시 눌러 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        running.pendingPrompt = prompt
        statusView.text = "📚 Live를 시작하고 문제를 풉니다"
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.onMicrophoneResult(granted = true)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /**
     * 🎨 그림 도슨트: one tap sends the same `[GAZE_FIXED_DOCENT]` request the 3 s gaze check sends, so a
     * work can also be narrated on demand (or when it is held only briefly).
     */
    private fun askDocentNarration() {
        val prompt = GazeFixText.REQUEST_DOCENT
        val running = session
        if (sessionActive && running != null) {
            running.sendPromptTurn(prompt)
            GazeFixStatus.triggered(status = GazeFixText.STATUS_DOCENT)
            statusView.text = GazeFixText.STATUS_DOCENT
            return
        }
        if (running == null) {
            Toast.makeText(this, "Live를 먼저 시작한 뒤 다시 눌러 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        running.pendingPrompt = prompt
        statusView.text = "🎨 Live를 시작하고 작품을 해설합니다"
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.onMicrophoneResult(granted = true)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /**
     * 🎓 과외: one tap sends the same `[TUTOR_MARK_CHECK]` request the 1.5 s pen-mark check sends, so a
     * marked word can be explained on demand (or when the hold is hard to keep).
     */
    private fun askTutorMark() {
        val prompt = TutorMarkText.REQUEST_MARK
        // 🎓 P18: a new mark is a new problem — the panel's ladder restarts at 1단계 with this frame.
        TutorSessionState.onNewProblem()
        val running = session
        if (sessionActive && running != null) {
            running.sendPromptTurn(prompt)
            GazeFixStatus.triggered(status = TutorMarkText.STATUS_MARK)
            statusView.text = TutorMarkText.STATUS_MARK
            return
        }
        if (running == null) {
            Toast.makeText(this, "Live를 먼저 시작한 뒤 다시 눌러 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        running.pendingPrompt = prompt
        statusView.text = "🎓 Live를 시작하고 표시한 부분을 설명합니다"
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.onMicrophoneResult(granted = true)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // ── 🎓 과외 Study Panel (P18) ───────────────────────────────────────────────

    /**
     * Sends one Study Panel request to the running session, or starts Live with it as the first turn
     * (the same path the 🎓 과외 button uses). Used by all four chips so screen and voice stay in step.
     */
    private fun pushTutorTurn(prompt: String, status: String) {
        val running = session
        if (sessionActive && running != null) {
            running.sendPromptTurn(prompt)
            statusView.text = status
            return
        }
        if (running == null) {
            Toast.makeText(this, "Live를 먼저 시작한 뒤 다시 눌러 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        running.pendingPrompt = prompt
        statusView.text = status
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.onMicrophoneResult(granted = true)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /** `[💡 힌트 더]`: 방향 → 핵심 식/구문 → 결정적 힌트, and the first press after a new problem asks for the mark. */
    private fun sendTutorHint() {
        val before = TutorSessionState.state.value.hintStep
        val step = TutorSessionState.nextHint()
        if (before < TutorSessionState.HINT_FIRST) {
            pushTutorTurn(TutorMarkText.REQUEST_MARK, "🎓 표시한 부분을 찾는 중 · 1/3")
            return
        }
        if (step >= TutorSessionState.HINT_ANSWER) {
            // Already at 정답 공개: the answer is explained once more instead of stepping backwards.
            pushTutorTurn(SpecializedModePrompts.tutorAnswerRequest(), "✅ 정답·해설 공개")
            return
        }
        pushTutorTurn(SpecializedModePrompts.tutorHintRequest(step), "🎓 힌트 $step/${TutorSessionState.HINT_LAST}")
    }

    /** `[🐣 쉬운 말로]`: switches the easy explanation on (a second tap switches it off). */
    private fun sendTutorEasy() {
        val on = TutorSessionState.toggleEasyMode()
        if (!on) {
            Toast.makeText(this, "쉬운 설명을 껐습니다", Toast.LENGTH_SHORT).show()
            return
        }
        pushTutorTurn(SpecializedModePrompts.tutorEasyRequest(), "🐣 쉬운 설명으로 다시")
    }

    /** `[✅ 정답 보기]`: step 4 — the answer and why, after the student has tried. */
    private fun sendTutorAnswer() {
        TutorSessionState.showAnswer()
        pushTutorTurn(SpecializedModePrompts.tutorAnswerRequest(), "✅ 정답·해설 공개")
    }

    /** `[📌 오답 저장]`: the explanation becomes a structured record in the 🎓 과외 노트. */
    private fun sendTutorSave() {
        pushTutorTurn(SpecializedModePrompts.tutorSaveRequest(), "📌 과외 노트에 저장 요청")
    }

    /** The subject chip: 자동 → 영어 → 수학 → 자동, and the tutor is told which subject to work on. */
    private fun cycleTutorSubject() {
        val subject = TutorSessionState.cycleSubject()
        Toast.makeText(this, "과목: ${subject.label}", Toast.LENGTH_SHORT).show()
        if (sessionActive) pushTutorTurn(SpecializedModePrompts.tutorSubjectRequest(subject), "🎓 과목: ${subject.chipLabel}")
    }

    /**
     * The 🎓 Study Panel: status badge (`🎓 1:1 과외 · 힌트 1/3`, `· 정답 공개`, `· 🐣 쉬운 설명 ON`), the
     * frame of the problem the tutor just read (tap to enlarge), and the four one-touch chips. It is
     * shown only in [AssistantMode.TUTOR_COACH] and can be folded to its badge line.
     */
    @Composable
    private fun TutorStudyPanel(
        state: TutorSessionUi,
        onHint: () -> Unit,
        onEasy: () -> Unit,
        onAnswer: () -> Unit,
        onSave: () -> Unit,
        onSubject: () -> Unit,
        onExamScan: () -> Unit,
        onMockExam: () -> Unit,
    ) {
        var collapsed by remember { mutableStateOf(false) }
        var zoom by remember { mutableStateOf(false) }
        var thumbnail by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
        LaunchedEffect(state.thumbnailJpeg) {
            val jpeg = state.thumbnailJpeg
            thumbnail = withContext(Dispatchers.Default) {
                TutorSessionState.thumbnailBitmap(jpeg)?.asImageBitmap()
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = Color(0xF2111619),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.badge,
                        color = Color(0xFF8EF1FF),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    TutorPanelChip("🎓 ${state.subject.chipLabel}", Modifier.width(64.dp), onSubject)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (collapsed) "▲" else "▼",
                        color = Color(0xFF9FB3BC),
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clickable { collapsed = !collapsed }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
                if (!collapsed) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .background(Color(0xFF1E252B), RoundedCornerShape(8.dp))
                                .clickable(enabled = thumbnail != null) { zoom = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            val bitmap = thumbnail
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap,
                                    contentDescription = "방금 비춘 문제",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text("문제\n없음", color = Color(0xFF6C7A82), fontSize = 10.sp)
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("방금 비춘 문제", color = Color(0xFF9FB3BC), fontSize = 11.sp)
                            Text(
                                state.lastTerm.ifBlank { "표시하면 자동으로 잡힙니다" },
                                color = Color(0xFFE6F7FB),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TutorPanelChip("💡 힌트 더", Modifier.weight(1f), onHint)
                        TutorPanelChip("🐣 쉬운 말로", Modifier.weight(1f), onEasy)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TutorPanelChip("✅ 정답 보기", Modifier.weight(1f), onAnswer)
                        TutorPanelChip("📌 오답 저장", Modifier.weight(1f), onSave)
                    }
                    Spacer(Modifier.height(6.dp))
                    // 📄 시험지 통째 스캔 · 🧪 쌓인 내 오답 5문항 모의고사 PDF (v5).
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TutorPanelChip("📄 오답 스캔", Modifier.weight(1f), onExamScan)
                        TutorPanelChip("🧪 5문항 모의고사", Modifier.weight(1f), onMockExam)
                    }
                }
            }
        }
        if (zoom) {
            Dialog(
                onDismissRequest = { zoom = false },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF05080A)) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Text(
                                "닫기",
                                color = Color(0xFF8EF1FF),
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .clickable { zoom = false }
                                    .padding(8.dp),
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            thumbnail?.let {
                                Image(
                                    bitmap = it,
                                    contentDescription = "방금 비춘 문제 크게 보기",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** One chip of the Study Panel: dark rounded box, one line, whole box tappable. */
    @Composable
    private fun TutorPanelChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
        Box(
            modifier = modifier
                .background(Color(0xFF1B2A31), RoundedCornerShape(10.dp))
                .clickable(onClick = onClick)
                .padding(vertical = 10.dp, horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                color = Color(0xFFDDF8FF),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }

    // ── 📝 회의·칠판 요약 panel (P19) ─────────────────────────────────

    /**
     * The 📝 panel under the Live screen: the summary just saved as plain text (the exact text the
     * share sheet sends), one-touch 📤 공유 / 📋 복사, a ✍️ 지금 요약 request and the memo folder.
     * Shown only in [AssistantMode.MEETING_SUMMARY]; it can be folded to its badge line.
     */
    @Composable
    private fun MeetingSummaryPanel(
        state: MeetingSummaryUi,
        onRequest: () -> Unit,
        onShare: () -> Unit,
        onCopy: () -> Unit,
        onOpenFolder: () -> Unit,
    ) {
        var collapsed by remember { mutableStateOf(false) }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = Color(0xF2111619),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        state.badge,
                        color = Color(0xFFFFE28A),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (collapsed) "▲" else "▼",
                        color = Color(0xFF9FB3BC),
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clickable { collapsed = !collapsed }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
                if (!collapsed) {
                    Spacer(Modifier.height(6.dp))
                    if (state.ready) {
                        Text(
                            state.plainText,
                            color = Color(0xFFE6F7FB),
                            fontSize = 12.sp,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            "회의·칠판·안건을 화면에 담고 '회의 요약'이라고 말하거나 ✍️ 지금 요약을 누르세요. " +
                                "핵심 안건·결정사항·할 일로 정리해 저장합니다.",
                            color = Color(0xFF9FB3BC),
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TutorPanelChip("📤 공유", Modifier.weight(1f), onShare)
                        TutorPanelChip("📋 복사", Modifier.weight(1f), onCopy)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TutorPanelChip("✍️ 지금 요약", Modifier.weight(1f), onRequest)
                        TutorPanelChip("📂 메모 폴더", Modifier.weight(1f), onOpenFolder)
                    }
                }
            }
        }
    }

    /**
     * 📝 회의·칠판 요약 (P19): one tap sends `[MEETING_SUMMARY_REQUEST]` for the meeting, whiteboard or
     * document in front of the camera — the same request the mode's voice command makes.
     */
    private fun askMeetingSummary() {
        val prompt = SpecializedModePrompts.meetingSummaryRequest(MeetingKind.MEETING)
        val running = session
        if (sessionActive && running != null) {
            running.sendPromptTurn(prompt)
            statusView.text = "📝 회의·칠판을 읽고 정리하는 중"
            return
        }
        if (running == null) {
            Toast.makeText(this, "Live를 먼저 시작한 뒤 다시 눌러 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        running.pendingPrompt = prompt
        statusView.text = "📝 Live를 시작하고 회의·칠판을 정리합니다"
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.onMicrophoneResult(granted = true)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // ── 📺 화면 공유 코치 (v5) ───────────────────────────────────────────────────────

    /** 📺 화면 공유 시작/중지: the system consent dialog decides, and the service mirrors the screen. */
    private fun requestScreenShare() {
        if (screenShareActive || ScreenShareCoach.isActive()) {
            stopScreenShare()
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (manager == null) {
            Toast.makeText(this, "이 기기에서는 화면 공유를 지원하지 않습니다", Toast.LENGTH_LONG).show()
            return
        }
        statusView.text = "📺 화면 공유 승인 창을 기다리는 중…"
        runCatching { screenShareConsent.launch(manager.createScreenCaptureIntent()) }
            .onFailure {
                statusView.text = "📺 화면 공유 승인 창을 열지 못했습니다"
                Toast.makeText(this, "화면 공유 승인 창을 열지 못했습니다", Toast.LENGTH_LONG).show()
            }
    }

    /** The consent came back: the service starts, the session switches to the screen as its eyes. */
    private fun startScreenShareNow(resultCode: Int, data: Intent) {
        screenShareActive = true
        AssistantSecretary.setEnabled(this, true)
        ScreenShareCoach.frameSink = { jpeg, atMs -> session?.onScreenFrame(jpeg, atMs) }
        val running = session
        running?.enterScreenShare()
        ScreenShareCoach.start(this, resultCode, data)
        updateScreenShareButton()
        statusView.text = ScreenShareCoach.STATUS
        if (running == null) {
            Toast.makeText(this, "Live 세션을 만들지 못해 화면 공유를 시작할 수 없습니다", Toast.LENGTH_LONG).show()
            stopScreenShare()
            return
        }
        if (!sessionActive) {
            // No session yet: Live starts with the screen-share instruction as its first turn.
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                viewModel.onMicrophoneResult(granted = true)
            } else {
                microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    /** 📺 중지: the projection is released and the session goes back to voice. */
    private fun stopScreenShare() {
        screenShareActive = false
        ScreenShareCoach.frameSink = null
        ScreenShareCoach.stop(this)
        session?.exitScreenShare()
        updateScreenShareButton()
        statusView.text = "📺 화면 공유를 마쳤습니다"
    }

    /** The dock button says what a tap will do: start, or stop the share that is running. */
    private fun updateScreenShareButton() {
        if (!::screenShareButton.isInitialized) return
        val on = screenShareActive || ScreenShareCoach.isActive()
        screenShareButton.text = ScreenShareCoach.buttonLabel(on)
    }

    // ── 🎙️ 영어·면접 스피킹 코치 · 📄 오답 스캔 · 🧪 5문항 모의고사 (v5) ───────────────────

    /** 📌 표현 저장: the correction in flight goes into the day's speaking note. */
    private fun askSpeakingSave() {
        pushTutorTurn(SpecializedModePrompts.speakingSaveRequest(), "📌 스피킹 노트에 저장을 요청했습니다")
    }

    /** 🍽️ 주문 카드: the picked menu becomes one local-language sentence in huge letters. */
    private fun askMenuOrderCard() {
        pushTutorTurn(SpecializedModePrompts.menuOrderCardRequest(), "🍽️ 현지어 주문 카드를 만드는 중")
    }

    /** 📋 텍스트·표 복사: read the board/table now and put it on the clipboard. */
    private fun askTextCopy() {
        pushTutorTurn(SpecializedModePrompts.textCopyRequest(), "📋 화면의 글자·표를 복사하는 중")
    }

    // ── 📚 연속 다중 촬영 → 한 번에 요약 (v5) ──────────────────────────────────────────

    /** Buffers the newest camera frame; the pages are summarized together later. */
    private fun captureBatchPage() {
        val jpeg = phoneCamera.latestJpeg?.takeIf { it.isNotEmpty() }
            ?: GeminiLiveFrameArchive.shared.latest()?.jpeg?.takeIf { it.isNotEmpty() }
        if (jpeg == null) {
            Toast.makeText(this, "먼저 Live를 시작해 카메라 화면을 보여 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        if (!BatchScanState.add(jpeg)) {
            Toast.makeText(this, "한 번에 ${BatchScanState.MAX_PAGES}장까지 모을 수 있습니다 · 먼저 요약해 주세요", Toast.LENGTH_LONG).show()
            return
        }
        updateBatchButtons()
        statusView.text = "📚 ${BatchScanState.count()}장 모음 · 다음 장을 찍거나 한 번에 요약을 누르세요"
    }

    /** One multi-image request for every buffered page, saved into W630_Memos/BatchNotes. */
    private fun summarizeBatch() {
        val pages = BatchScanState.frames.value
        if (pages.isEmpty()) {
            Toast.makeText(this, "모인 사진이 없습니다. 📸 연속 촬영으로 2~10장을 먼저 모아 주세요", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "📚 ${pages.size}장을 한 번에 정리하는 중…", Toast.LENGTH_SHORT).show()
        guardLine.value = "📚 ${pages.size}장을 한 번에 정리하는 중…"
        lifecycleScope.launch {
            val result = BatchScan.summarize(applicationContext, pages)
            result.onSuccess { summary ->
                guardLine.value = "📚 ${summary.pages}장 요약 완료 · ${summary.markdownPath}"
                BatchScanState.clear()
                updateBatchButtons()
                Toast.makeText(
                    this@GeminiLiveDestination,
                    "연속 촬영 ${summary.pages}장 요약을 저장했습니다: ${summary.markdownPath}",
                    Toast.LENGTH_LONG,
                ).show()
                W630NoteShare.shareText(this@GeminiLiveDestination, "📚 ${summary.title}", summary.markdown)
            }.onFailure { error ->
                guardLine.value = "📚 요약하지 못했습니다: ${error.message ?: "Gemini API 키를 확인해 주세요"}"
            }
        }
    }

    private fun updateBatchButtons() {
        if (!::batchShotButton.isInitialized) return
        val count = BatchScanState.count()
        batchShotButton.text = "📸 연속 촬영 (${count}/${BatchScanState.MAX_PAGES})"
        batchSummaryButton.isEnabled = count > 0
        batchSummaryButton.text = if (count > 0) "📚 ${count}장 한 번에 요약" else "📚 한 번에 요약"
    }

    /** 📄 오답 스캔: Gemini reads the whole test page and keeps only the wrong/checked problems. */
    private fun askExamScan() {
        TutorSessionState.onNewProblem()
        pushTutorTurn(SpecializedModePrompts.examScanRequest(), "📄 시험지에서 틀린 문제를 추리는 중")
    }

    /** 🧪 내 오답 5문항: the accumulated wrong answers become a PDF with 문제 first, 정답·해설 after. */
    private fun buildMockExam() {
        Toast.makeText(this, "🧪 내 오답으로 모의고사를 만드는 중…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            guardLine.value = "🧪 내 오답으로 5문항 모의고사를 만드는 중…"
            val questions = ExamMock.questions(applicationContext)
            if (questions.isEmpty()) {
                guardLine.value = "🧪 오답 기록이 아직 없습니다 · 🎓 과외 모드에서 문제를 저장하거나 📄 오답 스캔을 먼저 해 두세요"
                return@launch
            }
            val pdf = ExamMock.writePdf(applicationContext, questions)
            if (pdf == null) {
                guardLine.value = "🧪 모의고사 PDF를 만들지 못했습니다"
                return@launch
            }
            guardLine.value = "🧪 ${ExamMock.savedLine(pdf)}"
            if (!ExamMock.share(this@GeminiLiveDestination, pdf, open = false)) {
                Toast.makeText(
                    this@GeminiLiveDestination,
                    "모의고사 PDF를 저장했습니다: ${pdf.documentPath}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    // ── 🛡️ API 과금 가드레일 (v5) ────────────────────────────────────────────────────

    /** Watches the running session's wall clock and turns it into the time guard + the cost estimate. */
    private fun startGuardTicker() {
        lifecycleScope.launch {
            while (!isFinishing) {
                delay(GUARD_TICK_MS)
                if (isFinishing) break
                applySessionGuard()
            }
        }
    }

    private fun applySessionGuard() {
        val snapshot = LiveSessionTelemetry.state.value
        if (!snapshot.active) {
            guardAlertShown = false
            if (guardLine.value.startsWith("🛡️")) guardLine.value = ""
            return
        }
        val seconds = snapshot.elapsedSeconds()
        val state = LiveCostGuard.timeState(seconds, LiveCostGuard.timeLimitMinutes(this))
        when (state.guard) {
            LiveCostGuard.TimeGuard.ALERT -> if (!guardAlertShown) {
                guardAlertShown = true
                guardLine.value = state.line
                statusView.text = state.line
                Toast.makeText(this, state.line, Toast.LENGTH_LONG).show()
                PocketLiveNotifications.show(
                    this,
                    "🛡️ Live ${LiveSessionTelemetry.clock(seconds)} 경과",
                    "${state.line} · ${LiveCostGuard.detailLine(seconds, snapshot.framesSent)}",
                )
            }
            LiveCostGuard.TimeGuard.SOON -> guardLine.value = state.line
            LiveCostGuard.TimeGuard.STOPPED -> {
                guardLine.value = state.line
                Toast.makeText(this, state.line, Toast.LENGTH_LONG).show()
                viewModel.stop()
            }
            LiveCostGuard.TimeGuard.NONE -> if (guardLine.value.startsWith("🛡️")) guardLine.value = ""
        }
    }

    /**
     * 📴 Leaving the app with a session still open: a normal camera/voice session is closed after the
     * chosen minutes (and says so in the ongoing notification), while a 📺 화면 공유 코치 must keep
     * running — that is the whole point of the mode, the user is in another app watching the lesson.
     */
    private fun onBackgroundForGuard() {
        if (!sessionActive) return
        if (screenShareActive || ScreenShareCoach.isActive()) return
        val minutes = LiveCostGuard.backgroundMinutes(this)
        backgroundStopJob?.cancel()
        if (minutes > 0) {
            backgroundStopJob = lifecycleScope.launch {
                delay(minutes * 60_000L)
                if (sessionActive && !screenShareActive) {
                    guardLine.value = "📴 백그라운드 ${minutes}분 자동 종료로 Live를 마쳤습니다"
                    PocketLiveNotifications.cancel(this@GeminiLiveDestination)
                    runCatching { viewModel.stop() }
                }
            }
            PocketLiveNotifications.show(
                this,
                "🎧 Live 진행 중 · ${minutes}분 뒤 자동 종료",
                "돌아오면 그대로 이어집니다 · 알림의 ⏹ 중지로 바로 끌 수 있어요.",
            )
        } else {
            PocketLiveNotifications.show(
                this,
                "🎧 Live 진행 중",
                "화면을 나간 동안에도 세션이 열려 있습니다 · 알림의 ⏹ 중지로 끌 수 있어요.",
            )
        }
    }

    /** Back on the screen: no background clock, no notification. */
    private fun onForegroundForGuard() {
        backgroundStopJob?.cancel()
        backgroundStopJob = null
        PocketLiveNotifications.cancel(this)
    }

    /**
     * 🎧 용어/팩트: one tap asks for the most recent unfamiliar term or claim, one whispered line.
     */
    private fun askWhisperTerm() {
        val prompt = SpecializedModePrompts.whisperQuickRequest()
        val running = session
        if (sessionActive && running != null) {
            running.sendPromptTurn(prompt)
            statusView.text = "🎧 방금 들린 용어·팩트 확인 중"
            return
        }
        if (running == null) {
            Toast.makeText(this, "Live를 먼저 시작한 뒤 다시 눌러 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        running.pendingPrompt = prompt
        statusView.text = "🎧 Live를 시작하고 방금 들린 용어를 묻습니다"
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.onMicrophoneResult(granted = true)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /**
     * 🎬 숏츠 만들기 from the Live screen: the last minute of gated frames (phone camera included)
     * becomes a 9:16 MP4 with Korean subtitles, saved where the 쇼츠 tile lists it.
     */
    private fun buildShorts() {
        if (shortsBusy) {
            Toast.makeText(this, "이미 숏츠를 만드는 중입니다", Toast.LENGTH_SHORT).show()
            return
        }
        shortsBusy = true
        statusView.text = "🎬 숏츠 만드는 중…"
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                ShortsPipeline.build(applicationContext, durationSec = 15) { stage ->
                    runOnUiThread { if (!isFinishing) statusView.text = "🎬 $stage" }
                }
            }
            shortsBusy = false
            statusView.text = if (outcome.ok) "🎬 쇼츠 저장됨 · ${outcome.subtitleCount}줄 자막" else "🎬 쇼츠 실패"
            Toast.makeText(this@GeminiLiveDestination, outcome.message, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 🧭 길안내 from the Live screen's own button: a destination and how the user travels, then the
     * map app and the GPS turns.
     */
    private fun askDestinationAndNavigate() {
        val input = EditText(this).apply {
            hint = "목적지 (예: 사남면 우체국, 홈플러스 사천점)"
            setSingleLine()
        }
        val modes = NavTravelMode.values()
        val modeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@GeminiLiveDestination, android.R.layout.simple_spinner_dropdown_item, modes.map { it.label })
            setSelection(modes.indexOf(NavTravelMode.TRANSIT).coerceAtLeast(0))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 24, 56, 0)
            addView(input)
            addView(modeSpinner)
        }
        AlertDialog.Builder(this)
            .setTitle("🧭 길안내")
            .setMessage("목적지를 적으면 지도 앱을 열고, GPS와 카메라 화면으로 다음 행동을 음성으로 안내합니다.")
            .setView(column)
            .setPositiveButton("안내 시작") { _, _ ->
                val destination = input.text.toString().trim()
                if (destination.isBlank()) {
                    Toast.makeText(this, "목적지를 적어 주세요", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val mode = modes.getOrElse(modeSpinner.selectedItemPosition) { NavTravelMode.TRANSIT }
                val app = NavigationHelper.openRoute(applicationContext, destination, mode)
                if (app != null) Toast.makeText(this, "$app 열었습니다", Toast.LENGTH_SHORT).show()
                startGpsGuidance(destination, mode)
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 🍳 오늘의 레시피: an open session is asked at once, otherwise Live starts on that question. */
    private fun askTodayRecipe() {
        val prompt = RecipeGuide.quickPrompt()
        val running = session
        if (sessionActive && running != null) {
            running.sendPromptTurn(prompt)
            statusView.text = "🍳 오늘의 레시피를 묻는 중"
            return
        }
        if (running == null) {
            Toast.makeText(this, "Live를 먼저 시작한 뒤 다시 눌러 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        running.pendingPrompt = prompt
        statusView.text = "🍳 Live를 시작하고 오늘의 레시피를 묻습니다"
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.onMicrophoneResult(granted = true)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /** The running session, even after a rotation recreated this screen (the ViewModel keeps it). */
    private val session: AndroidGeminiLiveSession?
        get() = liveSession ?: AndroidGeminiLiveSession.current

    // ── 🧭 길안내 bridge (voice tools and [LiveNavigationControl]) ──────────────────────

    override fun startGpsGuidance(destination: String?, mode: NavTravelMode): String {
        if (LiveLocationTracker.hasPermission(this)) {
            startGpsGuidanceNow(destination, mode)
            return "started"
        }
        pendingNavigationDestination = destination
        pendingNavigationMode = mode
        locationPermission.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
        return "needs_permission"
    }

    override fun stopGpsGuidance() = NavigationMode.stop()

    private fun startGpsGuidanceNow(destination: String?, mode: NavTravelMode) {
        val started = NavigationMode.start(this, destination, mode) { text -> session?.sendPromptTurn(text) }
        statusView.text = if (started) "📍 GPS·나침반 길안내" else "GPS를 시작하지 못했습니다(위치 서비스 확인)"
        if (!started) Toast.makeText(this, "GPS를 시작하지 못했습니다. 위치 서비스가 켜져 있는지 확인하세요.", Toast.LENGTH_LONG).show()
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
        updateModeButtons()
        updateScreenShareButton()
        // 🛡️ 화면에 돌아오면 백그라운드 자동 종료 시계와 진행 중 알림을 거둔다.
        onForegroundForGuard()
        LiveNavigationControl.host = this
        // Returning to the screen while Live is still running brings the camera back.
        if (::cameraCard.isInitialized && sessionActive && PhoneCameraLive.shouldUse(this) && !ListenMode.isActive()) {
            startPhoneCamera()
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        viewModel.onPostResume()
    }

    override fun onPause() {
        // The camera belongs to this screen: release it while the app is in the background.
        // (📺 화면 공유 중에는 카메라가 소스가 아니므로 그대로 둔다.)
        if (phoneCameraStarted) {
            phoneCamera.stop()
            phoneCameraStarted = false
        }
        // 🛡️ 일반 모드: 백그라운드 N분 뒤 자동 종료 + 중지 버튼이 있는 진행 중 알림.
        //    📺 화면 공유 코치: 다른 앱(강의·PDF)을 보면서 코칭을 듣는 모드라 백그라운드에서도 유지한다.
        onBackgroundForGuard()
        if (LiveNavigationControl.host === this) LiveNavigationControl.host = null
        viewModel.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        // 화면을 완전히 닫을 때(백 버튼·다른 화면으로 교체): 남은 통역 상태와 세션을 정리한다. 그러지
        // 않으면 다시 들어왔을 때 전체 화면 통역 오버레이가 다른 조작을 모두 가로챈다.
        if (isFinishing) {
            runCatching { unregisterReceiver(liveStopReceiver) }
            // 📺 화면 공유: 화면이 사라지면 프레임을 받을 곳이 없으므로 공유도 함께 마친다.
            backgroundStopJob?.cancel()
            PocketLiveNotifications.cancel(this)
            ScreenShareCoach.frameSink = null
            if (screenShareActive || ScreenShareCoach.isActive()) {
                screenShareActive = false
                ScreenShareCoach.stop(this)
            }
            if (InterpreterMode.isActive()) InterpreterMode.deactivate(this)
            // 🎧 v10: 남은 동시통역 듣기 자막도 함께 닫는다.
            if (ListenMode.isActive()) ListenMode.deactivate(this)
            // 🎓 P18: a closed Live screen ends the study session's ladder (a new session starts at 대기).
            TutorSessionState.reset()
            // 📝 P19: the meeting panel's last summary belongs to this screen.
            MeetingSummaryState.clear()
            if (sessionActive) runCatching { viewModel.stop() }
        }
        if (::cameraCard.isInitialized) {
            if (::cameraPreview.isInitialized) phoneCamera.unbindPreview(cameraPreview)
            runCatching { phoneCamera.close() }
        }
        previewLayoutListener?.let { listener ->
            val observer = findViewById<View>(R.id.gemini_live_scroll)?.viewTreeObserver
            if (observer != null && observer.isAlive) observer.removeOnGlobalLayoutListener(listener)
        }
        previewLayoutListener = null
        if (audioRouteRegistered) {
            audioRouteRegistered = false
            runCatching {
                (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.unregisterAudioDeviceCallback(audioRouteCallback)
            }
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_AUTO_START = "gemini_live_auto_start"
        const val EXTRA_INITIAL_IMAGE_PATH = "gemini_live_initial_image_path"
        const val EXTRA_INITIAL_PROMPT = "gemini_live_initial_prompt"
        /** Opens the screen straight into 🌐 마주보기 실시간 통역 (for the quick launch buttons). */
        const val EXTRA_INTERPRETER = "gemini_live_interpreter"
        /** The interpreter's target language id; the stored choice when absent. */
        const val EXTRA_INTERPRETER_LANGUAGE = "gemini_live_interpreter_language"
        /** 🎧 v10: opens straight into 🎧 동시통역 듣기 (the Pocket home card and the listen button). */
        const val EXTRA_LISTEN = "gemini_live_listen"
        /** The listen mode's target language id; the stored choice when absent. */
        const val EXTRA_LISTEN_LANGUAGE = "gemini_live_listen_language"
        /**
         * v5: opens straight into 📺 화면 공유 코치 — Live starts and the system's screen-share consent
         * dialog appears in the same tap (the Pocket home tile, the home widget, or a voice request).
         */
        const val EXTRA_SCREEN_SHARE = "gemini_live_screen_share"
        /**
         * v4: 폰 카메라 미리보기의 최소 높이. 실제 높이는 「화면 폭 × 프레임 비율(16/9)」로 잡고, 아주 좀은
         * 화면에서만 이 값이 바닥이 된다(412dp 폭 실기 기준 약 733dp).
         */
        const val PREVIEW_MIN_DP = 460
        /** v4: 카메라가 프레임 크기를 알려주기 전에 쓰는 기본 세로/가로 비율(720×1280). */
        const val PREVIEW_FRAME_RATIO = 16f / 9f

        /** 🛡️ 과금 가드레일: how often the elapsed clock turns into a guard check. */
        const val GUARD_TICK_MS = 5_000L
    }
}

/** The Gemini Live client, glasses vision and AI-photo button behind the preview screen. */
private class AndroidGeminiLiveSession(
    context: Context,
    private val initialImagePath: String?,
    private val initialPrompt: String?,
    tokenProvider: GeminiLiveTokenProvider? = null,
) : GeminiLiveSession, GeminiLiveClient.Listener, InterpreterBridge, ListenBridge, NavigationBridge {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val scope: CoroutineScope = MainScope()
    private lateinit var viewModel: GeminiLiveViewModel
    private val client = GeminiLiveClient(this.context, this, tokenProvider = tokenProvider)
    private val assistantTools: AssistantToolRunner by lazy(LazyThreadSafetyMode.NONE) {
        AssistantToolRunner(
            this.context,
            interpreter = this,
            listen = this,
            navigation = this,
            // A mode change by voice reaches the running session the same way the screen's dialog does.
            onModeSwitched = { mode -> if (setupDone) client.sendTextTurn(AssistantModeSwitch.instruction(mode)) },
        )
    }
    private val visionController = GeminiLiveVisionController(this.context, client) { message ->
        onMain { viewModel.onVisionStatus(message) }
    }
    private var imageButtonRegistered = false
    /** Set by Gemini's end_session call; main thread only. */
    private var endRequested = false
    private var endTimeoutJob: Job? = null
    /** True once Gemini's setup completed for the current socket (the interpreter turn needs it). */
    @Volatile
    private var setupDone = false
    private val imageButtonHandler: (ManualGlassesPhoto) -> Unit = { photo ->
        scope.launch(Dispatchers.Main) { viewModel.onImageButton(ImageRequest(photo)) }
    }

    fun attach(viewModel: GeminiLiveViewModel) {
        this.viewModel = viewModel
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    override fun microphoneGranted() = granted(Manifest.permission.RECORD_AUDIO)

    override fun notificationsGranted() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(Manifest.permission.POST_NOTIFICATIONS)

    override fun start() {
        val language = AppLanguagePreferences.selected(context).languageTag.ifBlank { Locale.getDefault().toLanguageTag() }
        // Base question without strict language lock: Live's system handles 97-language switching permissively.
        val defaultImageQuestion = ImageQuestionPromptResolver.baseQuestion(
            settings = ImageQuestionPreferences.get(context),
            userQuestion = null,
        )
        // 제미나이 포켓: the phone camera is always this session's vision source — this edition has no
        // glasses camera, no BLE thumbnail and no hotspot, so the glasses stream/still path never starts.
        // v5: 📺 화면 공유는 공유한 화면이 눈이고, 🎙️ 스피킹 · 📻 복습 라디오는 마이크만 쓰는 음성 모드다.
        when {
            screenShareActive -> visionController.startScreenShareSource()
            voiceOnlyMode() -> Unit
            else -> visionController.startPhoneCameraSource()
        }
        client.start(language, defaultImageQuestion)
    }

    /**
     * 📺 화면 공유 코치 (v5): the session's vision source becomes the shared screen and the opening turn
     * tells the model what it is looking at. Nothing else about the session changes.
     */
    fun enterScreenShare() {
        screenShareActive = true
        visionController.startScreenShareSource()
        if (setupDone) {
            client.sendTextTurn(SpecializedModePrompts.screenShareStartRequest())
        } else {
            pendingPrompt = SpecializedModePrompts.screenShareStartRequest()
        }
    }

    /** 📺 공유 종료: frames stop, and the session is told the camera is not there any more. */
    fun exitScreenShare() {
        screenShareActive = false
        visionController.stop()
        if (setupDone) {
            client.sendTextTurn(
                "[SCREEN_SHARE_STOP] 화면 공유가 끝났습니다. 이제부터는 화면을 볼 수 없으니 음성으로만 대화하십시오.",
            )
        }
    }

    /** One JPEG of the shared screen (from [ScreenShareCoachService]) into the ordinary frame gate. */
    fun onScreenFrame(jpeg: ByteArray, atMs: Long) = visionController.onScreenFrame(jpeg, atMs)

    /** 🎙️ 스피킹 · 📻 복습 라디오: no camera, so the vision controller stays idle. */
    fun stopVisionForVoiceOnly() = visionController.stop()

    private fun voiceOnlyMode(): Boolean {
        val mode = AssistantSecretary.mode(context)
        return mode == AssistantMode.SPEAKING_COACH || mode == AssistantMode.REVIEW_RADIO || ListenMode.isActive()
    }

    /** 🌐 마주보기 실시간 통역: turns the split screen on and tells the running session at once. */
    fun enterInterpreter(language: InterpreterLanguage) {
        InterpreterMode.activate(context, language)
        sendInterpreterInstruction(language)
    }

    override fun sendInterpreterInstruction(language: InterpreterLanguage) {
        if (setupDone) client.sendTextTurn(InterpreterPrompt.instruction(language))
    }

    override fun sendInterpreterExitInstruction() {
        if (setupDone) client.sendTextTurn(InterpreterPrompt.exitInstruction())
    }

    /** 🎧 v10 동시통역 듣기: turns the subtitle panel on and tells the running session at once. */
    fun enterListen(language: InterpreterLanguage) {
        ListenMode.activate(context, language)
        sendListenInstruction(language)
    }

    override fun sendListenInstruction(language: InterpreterLanguage) {
        if (setupDone) client.sendTextTurn(ListenPrompt.instruction(language))
    }

    override fun sendListenExitInstruction() {
        if (setupDone) client.sendTextTurn(ListenPrompt.exitInstruction())
    }

    /** Leaves 🎧 동시통역 듣기 and hands the session back to the secretary prompt. */
    fun exitListen() {
        ListenMode.deactivate(context)
        sendListenExitInstruction()
    }

    /** Leaves the interpreter and hands the session back to the secretary prompt. */
    fun exitInterpreter() {
        InterpreterMode.deactivate(context)
        sendInterpreterExitInstruction()
    }

    /** 📝 요약 저장: 통역을 끝내지 않고 지금까지의 녹음·기록·요약을 W630_Memos 에 남긴다. */
    fun saveInterpreterSummary() {
        InterpreterMode.saveSummary(context)
    }

    /** 조용한 통역: Gemini still translates, but nothing plays through the speaker. */
    fun toggleInterpreterQuiet() {
        InterpreterMode.setQuiet(context, !InterpreterMode.state.value.quiet)
    }

    /** 폰 마이크 우선: reopens the microphone so the new route takes effect immediately. */
    fun toggleInterpreterPhoneMic() {
        InterpreterMode.setPhoneMicFirst(context, !InterpreterMode.state.value.phoneMicFirst)
        client.restartAudioInput()
    }

    /** One encoded frame from the Live screen's phone camera. */
    fun onPhoneFrame(jpeg: ByteArray, atMs: Long) = visionController.onPhoneCameraFrame(jpeg, atMs)

    /** 🧭 길안내: one GPS/progress line from [NavigationMode] into the running session. */
    fun sendPromptTurn(text: String) {
        if (text.isNotBlank()) client.sendTextTurn(text)
    }

    /** A prompt the screen queued before the session finished its setup (🍳 오늘의 레시피). */
    var pendingPrompt: String? = null

    /**
     * 🧭 길안내 from a voice tool: the screen asks for the location permission when it has to, and
     * [NavigationMode] streams the GPS turns through [sendNavigationText].
     */
    override fun startGpsGuidance(destination: String?, mode: NavTravelMode): String {
        LiveNavigationControl.host?.let { return it.startGpsGuidance(destination, mode) }
        return if (NavigationMode.start(context, destination, mode, ::sendPromptTurn)) "started" else "needs_permission"
    }

    override fun stopGpsGuidance() = NavigationMode.stop()

    override fun stop() {
        setupDone = false
        LiveSessionTelemetry.stop()
        // 📺 화면 공유는 세션의 눈이다: 세션이 끝나면 공유도 함께 마친다(서비스·투사 해제).
        if (screenShareActive || ScreenShareCoach.isActive()) {
            screenShareActive = false
            ScreenShareCoach.frameSink = null
            ScreenShareCoach.stop(context)
        }
        // The split screen belongs to the session: when it ends the ordinary Live screen returns.
        if (InterpreterMode.isActive()) InterpreterMode.deactivate(context)
        // 🎧 동시통역 듣기도 세션에 속한다: 세션이 끝나면 자막 패널을 닫는다.
        if (ListenMode.isActive()) ListenMode.deactivate(context)
        // 🧭 길안내's GPS turns belong to the session too; nothing keeps tracking after it.
        if (NavigationMode.isActive()) NavigationMode.stop(notifySession = false)
        client.stop()
    }
    override fun startVision() {
        when {
            screenShareActive -> visionController.startScreenShareSource()
            voiceOnlyMode() -> Unit
            else -> visionController.startPhoneCameraSource()
        }
    }

    /** 📺 화면 공유 중에는 백그라운드로 내려가도 프레임과 마이크를 그대로 쓴다(모드의 존재 이유). */
    override fun stopVision() {
        if (screenShareActive) return
        visionController.stop()
    }

    override fun pause() {
        if (screenShareActive) return
        client.pauseForBackground()
    }

    override fun resume() = client.resumeAfterForeground()

    /** True while the MediaProjection service is feeding this session. */
    private var screenShareActive = false

    override fun setImageButtonEnabled(enabled: Boolean) {
        if (enabled && !imageButtonRegistered) {
            GeminiLiveImageButtonRouter.register(DeviceProfileStore.selectedClass(context), imageButtonHandler)
            imageButtonRegistered = true
        } else if (!enabled && imageButtonRegistered) {
            GeminiLiveImageButtonRouter.unregister(imageButtonHandler)
            imageButtonRegistered = false
        }
    }

    override fun sendInitialTurn() {
        android.util.Log.i(TAG, "Sending initial Live turn image=${!initialImagePath.isNullOrBlank()} prompt=${!initialPrompt.isNullOrBlank()}")
        initialImagePath?.let { path ->
            scope.launch(Dispatchers.IO) {
                val image = runCatching { File(path).readBytes() }.getOrNull()
                if (image != null && image.isNotEmpty()) {
                    // The frame first, the prompt once it has landed (see GeminiLiveClient.sendImageQuestion).
                    if (client.sendImageQuestion(image, initialPrompt)) visionController.onVisualContextSent()
                } else {
                    initialPrompt?.let(client::sendTextTurn)
                }
            }
        } ?: initialPrompt?.let(client::sendTextTurn)
    }

    override fun close() {
        if (current === this) current = null
        visionController.close()
        assistantTools.close()
        client.close()
        scope.cancel()
    }

    override fun onStateChanged(state: GeminiLiveState, detail: String) = onMain {
        // 🎧 v11: 듣기 모드 배지가 연결 단계를 그대로 보여 준다(연결 중 / 듣는 중 / 오류 사유).
        ListenMode.onLiveState(state, detail)
        // ⏱🖼 텔레메트리: the pill is alive from the first listening event to the stop.
        when (state) {
            GeminiLiveState.LISTENING -> LiveSessionTelemetry.start()
            GeminiLiveState.STOPPED, GeminiLiveState.ERROR -> LiveSessionTelemetry.stop()
            else -> Unit
        }
        viewModel.onStateChanged(state, detail)
    }
    override fun onInterrupted() = onMain { viewModel.onInterrupted() }
    override fun onNetworkChanged(available: Boolean) = onMain { viewModel.onNetworkChanged(available) }
    override fun onModelOutputStarted() = onMain { viewModel.onActivity() }
    override fun onModelTurnComplete() = onMain {
        // The interpreter keeps the finished exchange above the new empty pane.
        InterpreterMode.onTurnComplete()
        // 🎧 동시통역 듣기는 끝난 문장을 자막 목록으로 내린다.
        ListenMode.onTurnComplete()
        if (!endAfterGoodbye("goodbye spoken")) viewModel.onModelTurnComplete()
    }

    /** The screen session honours end_session like the glasses-button service; phone tasks stay there. */
    override fun liveTools(): List<String> = buildList {
        add(GeminiLiveTools.END_SESSION)
        addAll(GeminiLiveTools.INTERPRETER_TOOLS)
        // 🧭 길안내 works on every route, the map app and the GPS need no model cooperation.
        addAll(GeminiLiveTools.NAVIGATION_TOOLS)
        // 🧠 개인 기억 (P19): asking about the user's own notes works in every mode.
        if (PersonalMemory.isEnabled(context)) addAll(GeminiLiveTools.PERSONAL_MEMORY_TOOLS)
        if (AssistantSecretary.isEnabled(context)) addAll(GeminiLiveTools.ASSISTANT_TOOLS)
    }

    override fun onToolCall(id: String, name: String, args: JSONObject) = onMain {
        val sessionClient = client
        // AI 비서관: memo / shorts / mode switching are answered by the shared runner.
        if (assistantTools.handle(name, args) { body -> sessionClient.sendToolResponse(id, name, body) }) return@onMain
        if (name != GeminiLiveTools.END_SESSION) {
            sessionClient.sendToolResponse(id, name, JSONObject().put("result", "error").put("message", "Unknown tool"))
            return@onMain
        }
        sessionClient.sendToolResponse(id, name, JSONObject().put("result", "ending"))
        // Gemini says its goodbye after the tool response; stop when that turn completes.
        endRequested = true
        endTimeoutJob?.cancel()
        endTimeoutJob = scope.launch {
            delay(END_AFTER_REPLY_TIMEOUT_MS)
            endAfterGoodbye("no reply after the tool call")
        }
    }

    /** Stops the session if Gemini asked to end it; false when no end was requested. */
    private fun endAfterGoodbye(reason: String): Boolean {
        if (!endRequested) return false
        endRequested = false
        endTimeoutJob?.cancel()
        endTimeoutJob = null
        android.util.Log.i(TAG, "Ending Live after end_session: $reason")
        viewModel.stop()
        return true
    }
    override fun onSetupComplete() {
        setupDone = true
        viewModel.onSetupComplete()
        // A session that begins while the interpreter is on: the instruction is its first turn.
        if (InterpreterMode.isActive()) sendInterpreterInstruction(InterpreterMode.language(context))
        // 🎧 동시통역 듣기로 시작한 세션도 같은 방식으로 첫 턴에 지시를 넣는다.
        if (ListenMode.isActive()) sendListenInstruction(ListenMode.language(context))
        // A prompt the screen queued before the session was ready (🍳 오늘의 레시피).
        val queued = pendingPrompt?.also { pendingPrompt = null }
        queued?.let { client.sendTextTurn(it) }
        // 🧠 개인 기억 (P19): one silent turn with the newest notes this app stored, so
        // "내가 아까 찍은 메모 뭐였지" / "지난 회의 결정사항" can be answered from real records.
        if (PersonalMemory.isEnabled(context)) {
            scope.launch {
                val digest = runCatching { PersonalMemory.digest(context) }.getOrDefault("")
                if (digest.isNotBlank()) client.sendTextTurn(PersonalMemory.digestTurn(digest))
            }
        }
        // 🍳 오늘의 추천 레시피: once a day, the first thing the session says — unless the user
        // already opened Live with a question of their own.
        if (queued == null && initialPrompt.isNullOrBlank() && initialImagePath.isNullOrBlank() &&
            !InterpreterMode.isActive() && RecipeGuide.shouldAnnounceToday(context)
        ) {
            RecipeGuide.markAnnouncedToday(context)
            client.sendTextTurn(RecipeGuide.dailyPrompt(context))
        }
        // 📻 5분 복습 라디오 (v5): the session opens with today's review list as its first turn, so one
        // tap on the earphones starts a 3~5 minute show about the user's own wrong answers.
        if (queued == null && initialPrompt.isNullOrBlank() && initialImagePath.isNullOrBlank() &&
            !screenShareActive && AssistantSecretary.mode(context) == AssistantMode.REVIEW_RADIO
        ) {
            scope.launch {
                val digest = runCatching { ReviewRadio.digest(context) }.getOrDefault("")
                client.sendTextTurn(SpecializedModePrompts.reviewRadioPrompt(digest))
            }
        }
    }

    override fun onUserSpeechActivity(active: Boolean) {
        visionController.onSpeechActivity(active)
        if (active) onMain { viewModel.onActivity() }
    }

    override fun onTranscription(input: Boolean, text: String) {
        // Transcription is parallel metadata, never on the audio -> Gemini -> native-audio path.
        if (input && text.isNotBlank()) onMain { viewModel.onActivity() }
        // 🌐 마주보기 통역: the two panes are built from these fragments (input = microphone side,
        // output = Gemini's translation). Ignored while the mode is off.
        InterpreterMode.onTranscript(input, text)
        // 🎧 동시통역 듣기: 원문(입력)과 한국어 통역(출력)을 자막 패널에 쌓는다. 모드가 꺼져 있으면 무시.
        ListenMode.onTranscript(input, text)
        if (text.isNotBlank()) android.util.Log.d(TAG, "${if (input) "User" else "Gemini"} transcription chars=${text.length}")
    }

    private inner class ImageRequest(private val photo: ManualGlassesPhoto) : LiveImageRequest {
        private var captured = false
        private var error: Throwable? = null

        override suspend fun captureAndSend(): Result<Boolean> {
            client.recordVisionCaptureStarted()
            val result = withContext(Dispatchers.IO) {
                runCatching { GeminiLiveGlassesImageCapture(context).captureFromHardwareButton(photo) }
            }
            return result.map { image ->
                captured = true
                client.sendImage(image).also { queued -> if (queued) visionController.onVisualContextSent() }
            }.onFailure { error = it }
        }

        override fun finish() {
            client.recordVisionCaptureFinished(captured, error)
            photo.acquisition?.cancel()
        }

        override fun cancel() {
            photo.acquisition?.cancel()
        }
    }

    companion object {
        const val TAG = "GeminiLiveActivity"
        /** Same wait as GeminiLiveForegroundService: stop even if the goodbye never completes. */
        const val END_AFTER_REPLY_TIMEOUT_MS = 8_000L

        /** The running screen session, so a screen recreated by rotation can still reach it. */
        @Volatile
        var current: AndroidGeminiLiveSession? = null
    }

    init {
        current = this
    }
}

/**
 * 🌿 시선 고정 감지 · 해설 요청 / 📚 시선 고정 · 문제 풀이 요청 / 🎨 시선 고정 · 그림 해설 요청 — the
 * subtle chip shown for a few seconds when the client-side detector sends `[GAZE_FIXED]` (🌿 말없는
 * 동행자), `[GAZE_FIXED_STUDY]` (📚 수학·영어 문제 풀이) or `[GAZE_FIXED_DOCENT]` (🎨 그림 도슨트).
 */
@Composable
private fun GazeFixStatusChip() {
    val triggeredAt by GazeFixStatus.lastTriggeredAtMs.collectAsState()
    val statusText by GazeFixStatus.lastStatus.collectAsState()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(triggeredAt) {
        if (triggeredAt <= 0L) return@LaunchedEffect
        visible = true
        delay(GazeFixStatus.SHOW_MS)
        visible = false
    }
    if (!visible) return
    Surface(
        color = Color(0xCC0B2A14),
        shape = RoundedCornerShape(50),
        modifier = Modifier.padding(horizontal = 12.dp),
    ) {
        Text(
            text = statusText,
            color = Color(0xFF7CFFB2),
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/**
 * 🛡️ 세션 시간·요금 가드 칩 (v5): `🛡️ 10분이 지났습니다 · ≈₩41 추정 · …`, or the auto-stop countdown.
 * Compose only, so the XML Live layout keeps its shape and the chip is absent while there is nothing
 * to say.
 */
@Composable
private fun LiveGuardChip(line: String) {
    Surface(
        color = Color(0xCC3A2A08),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            text = line,
            color = Color(0xFFFFD98A),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

/**
 * ⏱🖼 API·배터리 텔레메트리 칩 (#2098): `⏱ 01:23 · 🖼 12장` — how long this session has run and how
 * many camera frames it has sent. Hidden while no session is listening, so the screen is unchanged
 * outside a session.
 */
@Composable
private fun LiveTelemetryBadge() {
    val snapshot by LiveSessionTelemetry.state.collectAsState()
    if (!snapshot.active) return
    var nowMs by remember(snapshot.startedAtMs) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(snapshot.startedAtMs) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    Surface(
        color = Color(0xB3000000),
        shape = RoundedCornerShape(50),
        modifier = Modifier.padding(horizontal = 12.dp),
    ) {
        Text(
            text = LiveCostGuard.badge(snapshot.elapsedSeconds(nowMs), snapshot.framesSent),
            color = Color(0xFF9FE8FF),
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/**
 * 🧭 귀로 듣는 길안내 (P19) 동안의 다음 회전 칩: `↱ 80m 뒤 우회전 · 1.2킬로미터 남음`. Compose only, so the
 * XML Live layout keeps its shape and the chip is absent while no route is being followed.
 */
@Composable
private fun NavGuideChip(line: String) {
    Surface(
        color = Color(0xCC0B1A12),
        shape = RoundedCornerShape(50),
        modifier = Modifier.padding(horizontal = 12.dp),
    ) {
        Text(
            text = line,
            color = Color(0xFF7CFFB2),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

/**
 * 🧭 길안내 중의 한 줄 상태 칩: "📍 사천시 사남면 · 북동쪽". Compose only, so the XML Live layout keeps
 * its shape and the chip is simply absent when no navigation is running.
 */
@Composable
private fun NavigationStatusChip(line: String) {
    Surface(
        color = Color(0xCC0B0F14),
        shape = RoundedCornerShape(50),
        modifier = Modifier.padding(horizontal = 12.dp),
    ) {
        Text(
            text = "📍 $line",
            color = Color(0xFF35E0FF),
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}
