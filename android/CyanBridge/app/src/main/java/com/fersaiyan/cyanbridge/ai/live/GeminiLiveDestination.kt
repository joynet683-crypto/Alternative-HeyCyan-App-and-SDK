package com.fersaiyan.cyanbridge.ai.live

import com.fersaiyan.cyanbridge.ui.nav.NavScreen
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.TextureView
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.fersaiyan.cyanbridge.ui.nav.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.fersaiyan.cyanbridge.R
import com.fersaiyan.cyanbridge.agent.AndroidProAccountPlatform
import com.fersaiyan.cyanbridge.ai.vision.ImageQuestionPreferences
import com.fersaiyan.cyanbridge.ai.vision.ImageQuestionPromptResolver
import com.fersaiyan.cyanbridge.devices.DeviceProfileStore
import com.fersaiyan.cyanbridge.shared.billing.hasPaidPlan
import com.fersaiyan.cyanbridge.shared.live.GeminiLiveSession
import com.fersaiyan.cyanbridge.shared.live.GeminiLiveViewModel
import com.fersaiyan.cyanbridge.shared.live.LiveImageRequest
import com.fersaiyan.cyanbridge.shared.live.RequestMicrophone
import com.fersaiyan.cyanbridge.ui.collectScreenEffects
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Visible Gemini Live session; [GeminiLiveViewModel] owns its state and timers.
 *
 * Opening/using other Pro models never starts this Activity or its audio/vision controllers.
 */
class GeminiLiveDestination : NavScreen() {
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

    private lateinit var cameraCard: View
    private lateinit var cameraPreview: TextureView
    private lateinit var cameraLabel: TextView
    private lateinit var statusView: TextView
    private var phoneCameraStarted = false
    private var sessionActive = false
    private var shortsBusy = false
    /** The camera behind the preview card; it hands its frames to the Live session's vision gate. */
    private val phoneCamera: PhoneCameraSource by lazy {
        PhoneCameraSource(
            context = applicationContext,
            onFrame = { jpeg, atMs -> liveSession?.onPhoneFrame(jpeg, atMs) },
            onStatus = { message -> runOnUiThread { if (!isFinishing) statusView.text = message } },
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

    /** Saves the newest phone-camera frame into `Pictures/W630_Photos`. */
    private fun savePhoneCameraStill() {
        val jpeg = phoneCamera.latestJpeg
        if (jpeg == null || jpeg.isEmpty()) {
            Toast.makeText(this, "아직 카메라 화면이 없습니다", Toast.LENGTH_SHORT).show()
            return
        }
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
                Toast.makeText(this@GeminiLiveDestination, "사진 저장: $path", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                Toast.makeText(this@GeminiLiveDestination, "사진 저장 실패: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Warm DNS + TLS for the direct host before the user presses Start (no-op on the relay route).
        GeminiDirectWarmup.warm(applicationContext)
        // 화면이 보이기 전에 저장된 통역 언어·토글을 읽어 칩이 실제 값으로 뜨게 한다.
        InterpreterMode.refreshFromStore(this)
        val layout = LayoutInflater.from(this).inflate(R.layout.activity_gemini_live, null, false)
        setContentView(layout)
        // 🌐 마주보기 실시간 통역 draws over the Live screen and leaves it untouched when the mode is off.
        setContent {
            Box(Modifier.fillMaxSize()) {
                AndroidView(factory = { layout }, modifier = Modifier.fillMaxSize())
                val interpreterState by InterpreterMode.state.collectAsState()
                InterpreterOverlay(
                    state = interpreterState,
                    onSelectLanguage = { language -> liveSession?.enterInterpreter(language) },
                    onToggleRotation = { InterpreterMode.togglePartnerRotation(this@GeminiLiveDestination) },
                    onTogglePhoneMic = { liveSession?.toggleInterpreterPhoneMic() },
                    onToggleQuiet = { liveSession?.toggleInterpreterQuiet() },
                    onExit = { liveSession?.exitInterpreter() },
                )
            }
        }
        // A face-to-face interpreter keeps the phone awake on the table between two people.
        keepScreenOnWhile(InterpreterMode.state.map { it.active })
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
        // The view's surface is the camera's own output: bind it now, the session rebuilds when the
        // card becomes visible. Nothing is decoded or scaled on the CPU for the preview any more.
        phoneCamera.bindPreview(cameraPreview)
        findViewById<View>(R.id.gemini_live_camera_switch).setOnClickListener {
            phoneCamera.switchLens()
            cameraLabel.text = "폰 카메라 · ${PhoneCameraLive.lensLabel(phoneCamera.isFront)} · 안경 미연결"
        }
        findViewById<View>(R.id.gemini_live_camera_shot).setOnClickListener { savePhoneCameraStill() }

        startButton.setOnClickListener { viewModel.requestStart() }
        stopButton.setOnClickListener { viewModel.stop() }
        findViewById<MaterialButton>(R.id.gemini_live_interpreter).setOnClickListener { startInterpreterMode() }
        findViewById<MaterialButton>(R.id.gemini_live_shorts).setOnClickListener { buildShorts() }
        lifecycleScope.launch {
            viewModel.state.collect { state ->
                state.status?.let { status.text = it }
                state.elapsed?.let { elapsed.text = it }
                state.network?.let { network.text = it }
                indicators.text = state.indicators
                sessionActive = state.active
                startButton.visibility = if (state.active) View.GONE else View.VISIBLE
                stopButton.visibility = if (state.active) View.VISIBLE else View.GONE
                if (state.active && PhoneCameraLive.shouldUse(this@GeminiLiveDestination)) {
                    cameraCard.visibility = View.VISIBLE
                    startPhoneCamera()
                } else if (!state.active) {
                    cameraCard.visibility = View.GONE
                    if (phoneCameraStarted) {
                        phoneCamera.stop()
                        phoneCameraStarted = false
                    }
                }
            }
        }
        collectScreenEffects(viewModel.effectFlow) { effect ->
            if (effect == RequestMicrophone) microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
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

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
        // Returning to the screen while Live is still running brings the camera back.
        if (::cameraCard.isInitialized && sessionActive && PhoneCameraLive.shouldUse(this)) {
            startPhoneCamera()
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        viewModel.onPostResume()
    }

    override fun onPause() {
        // The camera belongs to this screen: release it while the app is in the background.
        if (phoneCameraStarted) {
            phoneCamera.stop()
            phoneCameraStarted = false
        }
        viewModel.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (::cameraCard.isInitialized) {
            if (::cameraPreview.isInitialized) phoneCamera.unbindPreview(cameraPreview)
            runCatching { phoneCamera.close() }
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
    }
}

/** The Gemini Live client, glasses vision and AI-photo button behind the preview screen. */
private class AndroidGeminiLiveSession(
    context: Context,
    private val initialImagePath: String?,
    private val initialPrompt: String?,
    tokenProvider: GeminiLiveTokenProvider? = null,
) : GeminiLiveSession, GeminiLiveClient.Listener, InterpreterBridge {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val scope: CoroutineScope = MainScope()
    private lateinit var viewModel: GeminiLiveViewModel
    private val client = GeminiLiveClient(this.context, this, tokenProvider = tokenProvider)
    private val assistantTools: AssistantToolRunner by lazy(LazyThreadSafetyMode.NONE) {
        AssistantToolRunner(this.context, interpreter = this)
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
        // No glasses connected: the phone camera is this session's vision source (its frames arrive
        // through [onPhoneFrame]). With glasses connected, the glasses keep their own capture path.
        if (PhoneCameraLive.shouldUse(context)) {
            visionController.startPhoneCameraSource()
        } else {
            visionController.start()
        }
        client.start(language, defaultImageQuestion)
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

    /** Leaves the interpreter and hands the session back to the secretary prompt. */
    fun exitInterpreter() {
        InterpreterMode.deactivate(context)
        sendInterpreterExitInstruction()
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

    override fun stop() {
        setupDone = false
        // The split screen belongs to the session: when it ends the ordinary Live screen returns.
        if (InterpreterMode.isActive()) InterpreterMode.deactivate(context)
        client.stop()
    }
    override fun startVision() = visionController.start()
    override fun stopVision() = visionController.stop()
    override fun pause() = client.pauseForBackground()
    override fun resume() = client.resumeAfterForeground()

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
        visionController.close()
        assistantTools.close()
        client.close()
        scope.cancel()
    }

    override fun onStateChanged(state: GeminiLiveState, detail: String) = onMain { viewModel.onStateChanged(state, detail) }
    override fun onInterrupted() = onMain { viewModel.onInterrupted() }
    override fun onNetworkChanged(available: Boolean) = onMain { viewModel.onNetworkChanged(available) }
    override fun onModelOutputStarted() = onMain { viewModel.onActivity() }
    override fun onModelTurnComplete() = onMain {
        // The interpreter keeps the finished exchange above the new empty pane.
        InterpreterMode.onTurnComplete()
        if (!endAfterGoodbye("goodbye spoken")) viewModel.onModelTurnComplete()
    }

    /** The screen session honours end_session like the glasses-button service; phone tasks stay there. */
    override fun liveTools(): List<String> = buildList {
        add(GeminiLiveTools.END_SESSION)
        addAll(GeminiLiveTools.INTERPRETER_TOOLS)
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

    private companion object {
        const val TAG = "GeminiLiveActivity"
        /** Same wait as GeminiLiveForegroundService: stop even if the goodbye never completes. */
        const val END_AFTER_REPLY_TIMEOUT_MS = 8_000L
    }
}
