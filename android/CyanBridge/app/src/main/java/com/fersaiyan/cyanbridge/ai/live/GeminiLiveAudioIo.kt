package com.fersaiyan.cyanbridge.ai.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.fersaiyan.cyanbridge.ai.live.GeminiLiveProtocol.INPUT_SAMPLE_RATE_HZ
import com.fersaiyan.cyanbridge.ai.live.GeminiLiveProtocol.OUTPUT_SAMPLE_RATE_HZ
import com.fersaiyan.cyanbridge.audio.AudioFocusChange
import com.fersaiyan.cyanbridge.audio.AudioSessionCoordinator
import com.fersaiyan.cyanbridge.audio.AudioSessionGrant
import com.fersaiyan.cyanbridge.audio.AudioSessionHandle
import com.fersaiyan.cyanbridge.audio.AudioSessionListener
import com.fersaiyan.cyanbridge.audio.PcmRecorder
import com.fersaiyan.cyanbridge.devices.DeviceProfileStore
import com.fersaiyan.cyanbridge.devices.eyevue.EyevueBleMicrophone
import com.fersaiyan.cyanbridge.devices.heycyan.HeyCyanBleMicrophone
import com.fersaiyan.cyanbridge.audio.VendorPcmMicrophone
import com.fersaiyan.cyanbridge.shared.devices.DeviceClass
import com.fersaiyan.cyanbridge.devices.eyevue.EyevueManager
import com.fersaiyan.cyanbridge.devices.mentra.MentraLiveManager
import com.fersaiyan.cyanbridge.shared.audio.AudioRoutePolicy
import com.fersaiyan.cyanbridge.shared.audio.AudioRoutePreference
import com.fersaiyan.cyanbridge.shared.audio.AudioSessionRequest
import com.fersaiyan.cyanbridge.shared.devices.GlassesFamilyProfiles
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Gemini Live audio I/O: microphone capture (phone AudioRecord, Mentra SDK PCM or EyeVue's BLE
 * Opus stream, see [GeminiLiveInputRoute]), model speech
 * playback, and the Live [AudioSessionRequest.Conversation] session that owns communication
 * routing, audio focus and the microphone slot. Session decisions stay in [GeminiLiveClient];
 * this component reports back only through the constructor callbacks.
 *
 * A spoken prompt (approval, voice question) suspends the conversation like a transient focus
 * loss: [onFocusLostTransiently] pauses capture and [onFocusGained] resumes it afterwards.
 */
internal class GeminiLiveAudioIo(
    context: Context,
    private val scope: CoroutineScope,
    private val onFocusLost: () -> Unit,
    private val onFocusLostTransiently: () -> Unit,
    private val onFocusGained: () -> Unit,
    private val onRouteChanged: () -> Unit,
    private val onCaptureError: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** True while microphone input should be forwarded to Gemini. */
    val captureEnabled = AtomicBoolean(false)

    /**
     * 🌐 마주보기 실시간 통역의 조용한 통역: reply audio is drained instead of played, so only the
     * screen speaks. Nothing is queued on the track, and the microphone is not gated for an echo
     * that never happens.
     */
    @Volatile
    var playbackMuted = false

    /** True while the Mentra SDK microphone is the PCM source. */
    @Volatile var mentraMicActive = false
        private set

    /** True while EyeVue's BLE Opus microphone is (or is becoming) the PCM source. */
    @Volatile var glassesMicActive = false
        private set
    private var glassesMic: VendorPcmMicrophone? = null
    private var glassesMicJob: Job? = null

    /**
     * EyeVue's BLE microphone has no echo canceller and the reply plays over A2DP: Gemini's voice
     * is kept out of the microphone stream while it plays ([PlaybackEchoGate]).
     */
    val echoGate = PlaybackEchoGate(SystemClock::elapsedRealtime)

    /**
     * 🌐 통역 v6: 내 한국어의 번역이 옆자리 상대에게 들리도록 **폰 스피커**로 나간다. 그 소리는 바로
     * 아래 폰 마이크에 되들어오므로(폰이 탁자 위에 있다), 스피커로 나가는 동안만 마이크를 막는다.
     * 이어폰으로 가는 상대 번역에는 쓰지 않는다(이어폰 소리는 마이크에 거의 새지 않는다).
     */
    val speakerEchoGate = PlaybackEchoGate(
        clock = SystemClock::elapsedRealtime,
        tailMs = INTERPRETER_ECHO_TAIL_MS,
        // 내 번역이 스피커로 나는 동안의 폰 마이크는 통째로 막는다(되들어온 영어를 다시 번역하는 고리 방지).
        minBargeInRms = Double.MAX_VALUE,
    )

    /**
     * 🌐 v8: 화자(ME/PARTNER)가 확정되기 전의 번역 덩어리를 잠깐 모아 두는 버퍼.
     * 그냥 폰 스피커로 내보내면 상대가 영어로 말한 경우의 한국어 번역마저 폰 스피커로 새어 나간다.
     * 🌐 v9: 상한을 600ms → **2.5초**로 늘렸다(전사가 번역 오디오보다 0.7~1.5초 늦게 오는 발화에서
     * 600ms 폴백이 먼저 터져 스피커폰이 켜지던 v8 실기 증상). 화자가 확정되면 기다리지 않고 즉시 flush.
     */
    private val pendingInterpreterAudio = InterpreterAudioHold()

    /** 대기 버퍼와 2.5초 타이머를 함께 다루는 잠금(소켓 스레드·타이머 경쟁 방지). */
    private val interpreterPendingLock = Any()

    /** 화자를 기다리는 동안의 2.5초 안전 폴백 타이머. */
    private var pendingFlushJob: Job? = null

    /** 대기 버퍼에 담은 덩어리의 [play] 콜백(출력 오디오 미터). 나중에 flush 할 때 그대로 쓴다. */
    @Volatile private var pendingOnWritten: ((Int) -> Unit)? = null

    /** 통역 트랙 쓰기 순서를 지키는 잠금(소켓 스레드와 2.5초 타이머가 동시에 쓸 수 있다). */
    private val interpreterWriteLock = Any()

    /**
     * 🌐 v8: [InterpreterMode] 가 부르는 화자 확정 대기 버퍼 훅. [GeminiLiveClient] 가 세션 동안
     * `InterpreterMode.audioHoldListener` 에 등록한다.
     */
    val interpreterAudioHooks = object : InterpreterMode.InterpreterAudioHooks {
        override fun onSpeakerResolved(speaker: InterpreterSpeaker) {
            // 🌐 v9: 같은 턴에서 대기 상한(2.5초) 폴백이 먼저 폰 스피커로 나갔더라도, 뒤늦게 PARTNER 가
            // 확정되면 남은 스피커 재생을 즉시 끊고 스피커폰 경로를 풀어 이어폰으로 넘긴다.
            if (speaker == InterpreterSpeaker.PARTNER) cutSpeakerResidueForEarphone()
            // 입력 전사가 화자를 확정했다: 모아 둔 번역을 확정된 방향(상대 → 이어폰)으로 바로 내보낸다.
            flushPendingInterpreter(InterpreterAudioHold.Reason.SPEAKER_RESOLVED)
        }

        override fun onTurnComplete(fallbackSpeaker: InterpreterSpeaker?) {
            // 모델 턴이 끝났는데 화자를 끝내 몰라 버퍼가 남았다: 지금까지의 화자(없으면 폰 스피커)로 내보낸 뒤 비운다.
            if (!pendingInterpreterAudio.holding) return
            // 메인 스레드(서비스·화면 콜백)를 막지 않게 오디오 IO 쪽에서 내보낸다.
            scope.launch {
                flushPendingInterpreter(InterpreterAudioHold.Reason.TURN_COMPLETE, fallbackSpeaker)
                // 폰 스피커로 내보냈을 수 있으니 스피커폰 경로가 남지 않게 꼬리 뒤에 푼다.
                releaseSpeakerphoneAfterTail()
            }
        }

        override fun onDeactivated() {
            discardPendingInterpreter(InterpreterAudioHold.Reason.DEACTIVATED)
        }
    }

    /**
     * 🌐 통역 출력 트랙. 폰 스피커 덩어리는 통화(USAGE_VOICE_COMMUNICATION) 트랙, 이어폰 덩어리는
     * 미디어(USAGE_MEDIA) 트랙으로 나눠 내보낸다(아래 [engageSpeakerphone] 참고).
     */
    private var speakerTrack: AudioTrack? = null
    private var speakerTrackDeviceId = -1
    private var earphoneTrack: AudioTrack? = null
    private var earphoneTrackDeviceId = -1

    /**
     * 🌐 통역 v7: 폰 스피커 강제 출력 상태. A2DP 이어폰이 붙은 삼성 갤럭시(One UI)에서
     * `setPreferredDevice(폰 스피커)` 만 걸면 `AudioPolicyManager` 가 무시하고 이어폰으로 보내 버린다
     * (v6 실기 제보: "내말 번역이 여전히 이어폰으로 들림"). 그래서 폰 스피커로 내보낼 때는 OS 의
     * **통화 스피커폰 경로**(`MODE_IN_COMMUNICATION` + `setCommunicationDevice(TYPE_BUILTIN_SPEAKER)` +
     * `isSpeakerphoneOn = true`)를 잡는다 — 통화 중 스피커폰을 켠 것과 같은 최상위 경로다.
     */
    @Volatile private var speakerphoneEngaged = false
    private var speakerphonePreviousMode = AudioManager.MODE_NORMAL
    private var speakerphoneReleaseJob: Job? = null
    private var lastSpeakerphoneLogState = ""

    /** OS 가 스피커 덩어리를 폰 스피커가 아닌 곳으로 보냈을 때 다음 덩어리에서 다시 잡게 하는 표시. */
    @Volatile private var speakerRouteNeedsReassert = false

    /** 🎧 v10 동시통역 듣기의 출력 장치 로그(바뀔 때만). */
    private var lastListenRouteLogState = ""

    /**
     * 🌐 v9: 이어폰(상대 번역) 덩어리가 실제로는 폰 스피커로 잡혔을 때, 다음 이어폰 덩어리에서 트랙을
     * 새로 만들어 경로를 다시 잡게 하는 표시(선호 장치 재적용이 OS 라우팅을 못 바꿨을 때의 복구).
     */
    @Volatile private var earphoneRouteNeedsRebuild = false

    /** 이어폰 경로를 연속으로 몇 번 복구했는지(같은 세션에서 트랙 재생성 폭주 방지). */
    private var earphoneRouteRecoveries = 0

    /** 실제로 어느 장치로 나갔는지(OS 결정)를 바뀔 때만 로그에 남기기 위한 마지막 값. */
    private var loggedSpeakerRoute = -1
    private var loggedEarphoneRoute = -1

    /** True while this session holds the shared Bluetooth communication route. */
    private var routeJoined = false

    /** 통역 출력 장치 캐시(1초) — 매 덩어리마다 getDevices 를 부르지 않게. */
    @Volatile private var outputDevicesCachedAt = 0L
    @Volatile private var speakerDeviceCached: AudioDeviceInfo? = null
    @Volatile private var earphoneDeviceCached: AudioDeviceInfo? = null

    /** Usage of the current [playback] track (voice communication on SCO, media on A2DP). */
    private var playbackUsage = AudioAttributes.USAGE_VOICE_COMMUNICATION
    private var playbackIdleJob: Job? = null

    private var recorder: PcmRecorder? = null
    private var recorderJob: Job? = null
    private var playback: AudioTrack? = null

    @Volatile
    private var session: AudioSessionHandle? = null
    private var liveAudioRouteConfigured = false

    private val sessionListener = object : AudioSessionListener {
        override fun onSuspended() {
            Log.i(TAG, "Live microphone suspended for another audio session")
            onFocusLostTransiently()
        }

        override fun onResumed() {
            Log.i(TAG, "Live microphone available again")
            onFocusGained()
        }

        override fun onEnded() = onFocusLost()
    }

    private fun onFocusChange(change: AudioFocusChange) = when (change) {
        AudioFocusChange.LOST -> onFocusLost()
        AudioFocusChange.LOST_TRANSIENTLY -> onFocusLostTransiently()
        AudioFocusChange.GAINED -> onFocusGained()
    }

    /** False while another audio session holds the microphone (capture must wait). */
    val microphoneAvailable: Boolean get() = session?.isActive == true

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = invalidateOutputDevices()

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = invalidateOutputDevices()

        /** 이어폰 연결·해제: 다음 번역 덩어리가 새 장치로 나가게 캐시를 비운다. */
        private fun invalidateOutputDevices() {
            outputDevicesCachedAt = 0L
            // 🌐 v9: 이어폰이 새로 붙거나 빠졌다 — 경로 복구 한도를 새로 센다.
            earphoneRouteRecoveries = 0
            onRouteChanged()
        }
    }

    fun registerDeviceCallback() {
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, null)
    }

    fun unregisterDeviceCallback() {
        audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
    }

    fun hasRecordPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun deviceAudio() = GlassesFamilyProfiles.forClass(DeviceProfileStore.selectedClass(appContext)).audio

    /** True when the selected glasses stream microphone PCM through their SDK (Mentra Live). */
    fun usesVendorPcmInput(): Boolean =
        AudioRoutePolicy.forDevice(AudioRoutePreference.COMMUNICATION_BLUETOOTH_PREFERRED, deviceAudio()) ==
            AudioRoutePreference.DEVICE_SDK

    /** Where Live takes its microphone from now (the vision mode decides for EyeVue). */
    /** Debug builds only: `adb shell setprop debug.cyanbridge.live_mic ble|sco` forces the Live microphone. */
    private fun liveMicOverride(): String {
        if (!com.fersaiyan.cyanbridge.BuildConfig.DEBUG) return ""
        return runCatching {
            Runtime.getRuntime().exec(arrayOf("getprop", "debug.cyanbridge.live_mic"))
                .inputStream.bufferedReader().use { it.readText() }.trim()
        }.getOrDefault("")
    }

    fun inputRoute(): GeminiLiveInput {
        val deviceClass = DeviceProfileStore.selectedClass(appContext)
        // 🎧 v10 동시통역 듣기: 세미나·회의·영화 소리는 폰을 탁자에 두고 듣는다. 언제나 폰 내장
        // 마이크로 받는다(이어폰 마이크·안경 마이크로 가면 강단·스피커 소리가 멀어진다).
        if (ListenMode.isActive()) {
            Log.i(TAG, "Live input route=PHONE_HEADSET (simultaneous listen: phone microphone)")
            return GeminiLiveInput.PHONE_HEADSET
        }
        // Interpreter mode defaults to the phone's own microphone: the phone lies on the table and
        // must hear the person across it, while the glasses mic sits on the user's head.
        if (InterpreterMode.isActive() && InterpreterMode.phoneMicFirstOutput) {
            Log.i(TAG, "Live input route=PHONE_HEADSET (interpreter: phone microphone first)")
            return GeminiLiveInput.PHONE_HEADSET
        }
        val route = GeminiLiveInputRoute.select(
            deviceClass,
            GeminiLiveVisionPreferences.imageDelaySeconds(appContext),
            vendorPcm = usesVendorPcmInput(),
            override = liveMicOverride(),
        )
        val connected = when (deviceClass) {
            DeviceClass.EYEVUE -> EyevueManager.instanceOrNull()?.isConnected() == true
            DeviceClass.HEY_CYAN -> com.oudmon.ble.base.bluetooth.BleOperateManager.getInstance().isConnected
            DeviceClass.TUNEBUDS -> com.fersaiyan.cyanbridge.devices.tunebuds.TuneBudsManager.getInstance(appContext).isConnected()
            else -> false
        }
        val chosen = if (route == GeminiLiveInput.GLASSES_BLE_MIC && !connected) GeminiLiveInput.PHONE_HEADSET else route
        Log.i(TAG, "Live input route=$chosen class=$deviceClass")
        return chosen
    }

    /**
     * EyeVue's BLE Opus microphone as the ONLY input: no SCO and no AudioRecord, so the radio stays
     * free for per-turn AI photos. The reply plays as media (A2DP). When no 0x46 frame arrives
     * within a second, [onUnavailable] runs so the caller can fall back to the headset route.
     */
    fun startGlassesMicInput(onPcm: (ByteArray) -> Unit, onUnavailable: () -> Unit) {
        val microphone: VendorPcmMicrophone = when (DeviceProfileStore.selectedClass(appContext)) {
            DeviceClass.HEY_CYAN -> HeyCyanBleMicrophone()
            DeviceClass.TUNEBUDS -> com.fersaiyan.cyanbridge.devices.tunebuds.TuneBudsSppMicrophone(
                com.fersaiyan.cyanbridge.devices.tunebuds.TuneBudsManager.getInstance(appContext),
            )
            else -> EyevueBleMicrophone(EyevueManager.instanceOrNull() ?: return onUnavailable())
        }
        glassesMicOpened = kotlinx.coroutines.CompletableDeferred()
        startPlayback(AudioAttributes.USAGE_MEDIA)
        glassesMic = microphone
        glassesMicActive = true
        glassesMicJob = scope.launch {
            try {
                microphone.open(EYEVUE_OWNER, onPcm)
                glassesMicOpened?.complete(true)
                Log.i(TAG, "Live input: glasses BLE Opus microphone (no SCO); reply audio over A2DP")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                glassesMicOpened?.complete(false)
                Log.w(TAG, "Glasses BLE microphone unavailable (${error.message}); Live falls back to the headset (SCO) route")
                microphone.close(EYEVUE_OWNER)
                if (glassesMic === microphone) {
                    glassesMic = null
                    glassesMicActive = false
                    onUnavailable()
                }
            }
        }
    }

    /** Completes when the glasses mic streams (true) or failed (false); null before it was started. */
    @Volatile var glassesMicOpened: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    fun stopGlassesMicInput() {
        glassesMicJob?.cancel()
        glassesMicJob = null
        glassesMic?.close(EYEVUE_OWNER)
        glassesMic = null
        glassesMicActive = false
    }

    /** Waits (up to [maxMs]) until queued reply audio has played out, before a per-turn photo. */
    suspend fun awaitPlaybackDrained(maxMs: Long) {
        val wait = (echoGate.playbackEndsAt() - SystemClock.elapsedRealtime()).coerceIn(0, maxMs)
        if (wait > 0) {
            Log.i(TAG, "Per-turn photo waits $wait ms for the reply audio to finish")
            delay(wait)
        }
    }

    /**
     * Uses Mentra SDK PCM as the ONLY input. SCO and a second AudioRecord can duplicate audio
     * and force output away from Mentra's Bluetooth media profile.
     */
    fun startMentraInput(onPcm: (ByteArray) -> Unit) {
        val manager = MentraLiveManager.getInstance(appContext)
        if (!manager.connected || !manager.ready) {
            captureEnabled.set(false)
            onCaptureError("Mentra Live is not ready")
            return
        }
        startPlayback()
        mentraMicActive = true
        runCatching { manager.openMicrophone(TAG, onPcm) }.onFailure { error ->
            runCatching { manager.closeMicrophone(TAG) }
            mentraMicActive = false
            captureEnabled.set(false)
            onCaptureError(error.message ?: "Mentra microphone failed")
        }
    }

    /**
     * Mute the headset mic while Gemini's reply plays: HeyCyan's headset link has no working echo
     * cancellation, so Gemini heard itself and answered its own voice (field test 2026-12-01).
     * Debug builds: `debug.cyanbridge.live_echo_gate` = 1 forces it on, 0 off.
     */
    fun headsetEchoGate(): Boolean {
        val override = if (com.fersaiyan.cyanbridge.BuildConfig.DEBUG) runCatching {
            Runtime.getRuntime().exec(arrayOf("getprop", "debug.cyanbridge.live_echo_gate"))
                .inputStream.bufferedReader().use { it.readText() }.trim()
        }.getOrDefault("") else ""
        return when (override) {
            "1" -> true
            "0" -> false
            else -> DeviceProfileStore.selectedClass(appContext) == DeviceClass.HEY_CYAN
        }
    }

    /** Debug builds only: `adb shell setprop debug.cyanbridge.<name> 1`. */
    fun debugSwitch(name: String): Boolean {
        if (!com.fersaiyan.cyanbridge.BuildConfig.DEBUG) return false
        return runCatching {
            Runtime.getRuntime().exec(arrayOf("getprop", "debug.cyanbridge.$name"))
                .inputStream.bufferedReader().use { it.readText() }.trim()
        }.getOrDefault("") == "1"
    }

    /** Android's own echo canceller and noise suppressor on the Live microphone (headset route). */
    private var echoEffects: List<android.media.audiofx.AudioEffect> = emptyList()

    private fun attachEchoCanceller(sessionId: Int) {
        echoEffects.forEach { runCatching { it.release() } }
        val aec = if (android.media.audiofx.AcousticEchoCanceler.isAvailable())
            runCatching { android.media.audiofx.AcousticEchoCanceler.create(sessionId) }.getOrNull() else null
        val ns = if (android.media.audiofx.NoiseSuppressor.isAvailable())
            runCatching { android.media.audiofx.NoiseSuppressor.create(sessionId) }.getOrNull() else null
        listOfNotNull(aec, ns).forEach { runCatching { it.enabled = true } }
        echoEffects = listOfNotNull(aec, ns)
        Log.i(TAG, "Live echo canceller available=${android.media.audiofx.AcousticEchoCanceler.isAvailable()} " +
            "aec=${aec?.enabled} ns=${ns?.enabled}")
    }

    /**
     * Routes to communication audio and reads 40 ms packets while [keepRunning] and capture are on.
     * [onError] reports a microphone that could not be opened (default: the session's capture error).
     */
    @Synchronized
    fun startPhoneInput(keepRunning: () -> Boolean, onPcm: (ByteArray) -> Unit, onError: (String) -> Unit = onCaptureError) {
        configureAudioRoute()
        // 🎧 v11 동시통역 듣기: 통신(VOICE_COMMUNICATION) 재생 트랙을 함께 열지 않는다. 듣기 모드의
        // 소리는 오직 이어폰 트랙(USAGE_MEDIA, [playListenChunk])으로만 나간다. 통신 사용량 트랙을
        // 같이 열면 OS 가 통화 오디오 경로를 잡아 A2DP 이어폰 라우팅과 폰 내장 마이크 경로를 흔들어,
        // 소리·자막이 함께 멈추는 원인이 된다.
        if (!ListenMode.isActive()) {
            startPlayback(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        } else {
            Log.i(TAG, "Live listen input: no communication playback track (earphone media track only)")
        }
        val owner = session
        // 🌐 통역(폰 마이크 우선): 통신 장치가 이어폰을 잡고 있어도 폰 내장 마이크로 탁자 건너편
        // 목소리를 듣도록 입력 장치를 못박는다(선택이 거부되면 플랫폼 기본 입력으로 그대로 동작).
        val interpreterPhoneMic = InterpreterMode.isActive() && InterpreterMode.phoneMicFirstOutput
        // 🎧 v10 동시통역 듣기: 같은 이유로 폰 내장 마이크를 고정한다(VOICE_RECOGNITION + TYPE_BUILTIN_MIC).
        val listenPhoneMic = ListenMode.isActive()
        val phoneMicPinned = interpreterPhoneMic || listenPhoneMic
        // 🌐 통역 v7: 통화 스피커폰 경로를 잡았다 놓았다 해도 폰 내장 마이크에 붙어 있도록
        // VOICE_RECOGNITION 으로 열고 preferredDevice(TYPE_BUILTIN_MIC)를 함께 건다.
        // (VOICE_COMMUNICATION 은 통신 장치·통신 모드에 따라 이어폰 마이크로 끌려갈 수 있다.)
        val source = if (phoneMicPinned) {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        } else {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        }
        val newRecorder = try {
            checkNotNull(owner) { "Live audio session is not open" }.openRecorder(
                source = source,
                sampleRateHz = INPUT_SAMPLE_RATE_HZ,
                bufferBytes = { minBuffer -> maxOf(minBuffer, INPUT_CHUNK_BYTES * 4) },
                preferredDevice = if (phoneMicPinned) builtinMicrophone() else null,
            )
        } catch (error: PcmRecorder.OpenException) {
            captureEnabled.set(false)
            onError(
                if (error.failure == PcmRecorder.Failure.NO_BUFFER) "Microphone is unavailable"
                else "Microphone could not be initialized",
            )
            return
        } catch (error: IllegalStateException) {
            captureEnabled.set(false)
            onError("Microphone could not be initialized")
            return
        }
        if (!captureEnabled.get()) {
            // Capture was paused while the recorder opened (stopPhoneInput waits for this method).
            owner.closeRecorder(newRecorder)
            return
        }
        recorder = newRecorder
        if (debugSwitch("live_aec")) attachEchoCanceller(newRecorder.audioSessionId)
        recorderJob = scope.launch {
            val buffer = ByteArray(INPUT_CHUNK_BYTES)
            newRecorder.start()
            while (keepRunning() && captureEnabled.get()) {
                val count = newRecorder.read(buffer, 0, buffer.size, blocking = true)
                if (count > 0) {
                    val packet = if (count == buffer.size) buffer else buffer.copyOf(count)
                    // 🌐 통역 녹음: Gemini 로 가는 같은 프레임을 그대로 받아 적는다(마이크를 다시 열지 않음).
                    InterpreterRecording.onMicPcm(packet)
                    // 🎙 음성 북마크: "방금 거 저장"에 대비해 지난 30초를 링 버퍼에 돌려 둔다.
                    VoiceBookmarkRing.offer(packet)
                    // 🌐 통역: 폰 스피커로 나가는 내 번역이 폰 마이크에 되들어가지 않게 한다.
                    // 🎧 동시통역 듣기: 폰 스피커는 기본으로 아예 쓰지 않고(스피커 허용일 때만), 그때도
                    // 되들어간 한국어를 다시 통역하지 않게 같은 게이트를 건다.
                    onPcm(if (phoneMicPinned) speakerEchoGate.filter(packet) else packet)
                }
            }
        }
    }

    fun stopMentraInput() {
        if (mentraMicActive) {
            mentraMicActive = false
            runCatching {
                MentraLiveManager.getInstance(appContext).apply {
                    closeMicrophone(TAG)
                    setOwnAudioPlaying(false)
                }
            }
        }
    }

    @Synchronized
    fun stopPhoneInput() {
        recorderJob?.cancel()
        recorderJob = null
        recorder?.let { active -> session?.closeRecorder(active) ?: active.close() }
        recorder = null
    }

    private fun startPlayback(usage: Int = playbackUsage) {
        if (playback != null && usage == playbackUsage) return
        if (playback != null) {
            // The input route changed (EyeVue BLE <-> SCO): rebuild so the reply follows it.
            Log.i(TAG, "Live playback usage $playbackUsage -> $usage")
            releasePlayback()
        }
        playbackUsage = usage
        val minBuffer = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(OUTPUT_SAMPLE_RATE_HZ / 5)
        playback = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(OUTPUT_SAMPLE_RATE_HZ)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setBufferSizeInBytes(minBuffer * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also { it.play() }
    }

    /** Blocking write of 24 kHz PCM16; [onWritten] receives each successful write's byte count. */
    fun play(bytes: ByteArray, onWritten: (Int) -> Unit) {
        // 🎧 v10 동시통역 듣기: 화자를 기다릴 필요가 없다(일방향). 들어오는 즉시 이어폰으로 내보낸다.
        // (조용한 통역의 playbackMuted 보다 먼저 본다: 듣기 모드의 음소거는 ListenMode.mutedOutput 이다.)
        if (ListenMode.isActive()) {
            playListenChunk(bytes, onWritten)
            return
        }
        // 조용한 통역: keep the metering honest without touching the speaker.
        if (playbackMuted) {
            discardPendingInterpreter(InterpreterAudioHold.Reason.STOPPED)
            onWritten(bytes.size)
            return
        }
        // 🌐 통역 v8: 화자를 아직 모를 때는 이 덩어리를 잠깐 붙잡아 둔다(최대 600ms).
        // 그냥 폰 스피커로 내보내면 상대가 영어로 말한 경우의 한국어 번역마저 폰 스피커로 새어 나간다.
        if (holdInterpreterChunkUntilSpeakerKnown(bytes, onWritten)) return
        // 🌐 통역 v6·v7: 내 번역(외국어)은 상대가 듣도록 폰 스피커, 상대 번역(한국어)은 나에게 이어폰.
        if (writeInterpreterChunk(bytes, onWritten)) return
        // 일반 Live·다른 모드, 또는 통역 트랙을 만들 수 없을 때: 기존 통신 오디오 경로 그대로.
        if (playback == null) startPlayback()
        setMentraOwnAudioPlaying(true)
        val track = playback ?: return
        writeTo(track, bytes, onWritten, speakerOutput = false)
    }

    /**
     * 🌐 v8: 화자가 확정되기 전의 통역 덩어리를 [pendingInterpreterAudio] 에 붙잡아 둔다.
     * 붙잡았으면 true(재생하지 않고 돌아감), 그대로 내보낼 때는 false.
     *
     * - `AUTO` + 이어폰 연결 + 화자 미확정([InterpreterOutputRouting.waitsForSpeaker])일 때만 붙잡는다.
     * - 붙잡은 첫 덩어리에서 2.5초 타이머를 걸어, 화자가 끝내 안 정해지면 지금까지 아는 방향(폴백)으로 내보낸다.
     * - 화자가 확정된 뒤 들어온 덩어리는 모아 둔 것을 먼저 확정된 방향으로 내보내고 자기 자신도 그 방향으로 간다.
     */
    private fun holdInterpreterChunkUntilSpeakerKnown(bytes: ByteArray, onWritten: (Int) -> Unit): Boolean {
        if (!InterpreterMode.isActive()) {
            discardPendingInterpreter(InterpreterAudioHold.Reason.DEACTIVATED)
            return false
        }
        val earphone = earphoneOutput()
        InterpreterMode.setHeadsetConnected(earphone != null)
        val waits = InterpreterOutputRouting.waitsForSpeaker(
            route = InterpreterMode.outputRouteOutput,
            speaker = InterpreterMode.outputSpeakerOutput,
            headsetConnected = earphone != null,
        )
        if (!waits) {
            // 화자가 확정됐다(또는 처음부터 방향이 정해진 경로다): 모아 둔 덩어리를 먼저 내보낸다.
            if (pendingInterpreterAudio.holding) {
                flushPendingInterpreter(InterpreterAudioHold.Reason.SPEAKER_RESOLVED)
            }
            return false
        }
        if (!pendingInterpreterAudio.hold(bytes, SystemClock.elapsedRealtime())) return false
        pendingOnWritten = onWritten
        Log.i(
            TAG,
            "Interpreter audio held until the speaker is known bytes=${bytes.size} " +
                "chunks=${pendingInterpreterAudio.chunkCount} held=${pendingInterpreterAudio.heldByteCount}",
        )
        armPendingInterpreterTimeout()
        return true
    }

    /** 2.5초 안전 폴백 타이머: 화자가 안 정해져도 모아 둔 덩어리를 지금까지 아는 방향으로 내보낸다. */
    private fun armPendingInterpreterTimeout() {
        synchronized(interpreterPendingLock) {
            if (pendingFlushJob != null) return
            pendingFlushJob = scope.launch {
                // 화자가 정해져 버퍼가 비면 할 일이 없고, 새 대기가 시작되면 남은 시간을 다시 잰다.
                while (pendingInterpreterAudio.holding) {
                    val wait = pendingInterpreterAudio.waitMs(SystemClock.elapsedRealtime())
                    if (wait > 0) delay(wait)
                    if (!pendingInterpreterAudio.holding) break
                    if (pendingInterpreterAudio.expired(SystemClock.elapsedRealtime())) {
                        flushPendingInterpreter(InterpreterAudioHold.Reason.TIMEOUT)
                        break
                    }
                }
                synchronized(interpreterPendingLock) { pendingFlushJob = null }
            }
        }
    }

    /**
     * 🌐 v8: 모아 둔 번역 덩어리를 들어온 순서대로 내보내고 버퍼를 비운다. 화자를 기다리던 오디오가
     * 조금 늦게 시작될 뿐, 순서와 내용은 그대로다. [speakerOverride] 는 턴 종료 폴백처럼 화자를
     * [InterpreterMode] 에 묻지 않고 정해진 방향으로 내보내야 할 때 쓴다.
     */
    private fun flushPendingInterpreter(
        reason: InterpreterAudioHold.Reason,
        speakerOverride: InterpreterSpeaker? = null,
    ) {
        val drained = synchronized(interpreterPendingLock) { pendingInterpreterAudio.drain(reason) } ?: return
        val onWritten = pendingOnWritten ?: NO_WRITTEN
        pendingOnWritten = null
        Log.i(
            TAG,
            "Interpreter pending audio flush reason=$reason chunks=${drained.chunks.size} " +
                "bytes=${drained.byteCount} speaker=${speakerOverride ?: InterpreterMode.outputSpeakerOutput}",
        )
        for (chunk in drained.chunks) {
            val played = if (speakerOverride == null) {
                writeInterpreterChunk(chunk, onWritten)
            } else {
                writeInterpreterChunkAs(chunk, speakerOverride, onWritten)
            }
            if (!played) {
                Log.w(TAG, "Interpreter pending chunk dropped reason=$reason bytes=${chunk.size}")
            }
        }
    }

    /** 🌐 v8: 남은 대기 버퍼를 재생하지 않고 비운다(인터럽트·중지·통역 종료). */
    private fun discardPendingInterpreter(reason: InterpreterAudioHold.Reason) {
        // 다른 모드의 덩어리마다(100ms 남짓) 잠금을 잡지 않게, 모아 둔 것이 없으면 바로 돌아간다.
        if (!pendingInterpreterAudio.holding) return
        val drained = synchronized(interpreterPendingLock) { pendingInterpreterAudio.drain(reason) } ?: return
        Log.i(
            TAG,
            "Interpreter pending audio discarded reason=$reason chunks=${drained.chunks.size} bytes=${drained.byteCount}",
        )
    }

    /**
     * 🎧 v10 동시통역 듣기 덩어리 하나를 이어폰으로만 내보낸다.
     *
     * 이 모드의 규칙은 셋입니다: ① 이어폰이 있으면 **언제나 이어폰**(A2DP·유선·USB·BLE, `USAGE_MEDIA`
     * 트랙이라 통화 경로를 잡지 않음) ② 이어폰이 없으면 **아무것도 재생하지 않고** 자막만(폰 스피커로
     * 소리가 새지 않게) ③ 사용자가 `🔊 스피커 허용`을 직접 켰을 때만 폰 스피커. 그래서 세미나장·
     * 영화관에서 폰 스피커로 통역이 흘러나오는 일이 없습니다. `🔇 자막만 보기`는 셋보다 먼저입니다.
     */
    private fun playListenChunk(bytes: ByteArray, onWritten: (Int) -> Unit) {
        // 🎧 v11: 모델이 번역을 보내고 있는지 화면 배지에 보이게 한다(수신 덩어리 수).
        ListenMode.onAudioChunk(bytes.size)
        val earphone = earphoneOutput()
        ListenMode.setHeadsetConnected(earphone != null)
        if (ListenMode.mutedOutput) {
            onWritten(bytes.size)
            return
        }
        val target = ListenAudioRouting.target(
            headsetConnected = earphone != null,
            speakerAllowed = ListenMode.speakerAllowedOutput,
        )
        if (target == ListenOutput.SILENT) {
            // 이어폰도 없고 스피커 허용도 꺼져 있다: 재생하지 않고 미터만 맞춘다(자막은 화면에 그대로).
            onWritten(bytes.size)
            return
        }
        synchronized(interpreterWriteLock) {
            val speaker = target == ListenOutput.SPEAKER
            val track = interpreterTrack(speaker = speaker)
            if (track == null) {
                Log.w(TAG, "Listen chunk dropped: no ${if (speaker) "speaker" else "earphone"} track")
                onWritten(bytes.size)
                return
            }
            writeInterpreter(track, bytes, onWritten, speaker = speaker)
        }
        logListenRoute(target)
    }

    /** 🎧 이 덩어리가 어느 장치로 나갔는지(바뀔 때만) 남긴다 — 실기 점검용. */
    private fun logListenRoute(target: ListenOutput) {
        val routed = when (target) {
            ListenOutput.EARPHONE -> runCatching { earphoneTrack?.routedDevice?.type }.getOrNull()
            ListenOutput.SPEAKER -> runCatching { speakerTrack?.routedDevice?.type }.getOrNull()
            ListenOutput.SILENT -> null
        }
        val state = "${target.name}:${deviceTypeName(routed)}"
        if (state == lastListenRouteLogState) return
        lastListenRouteLogState = state
        Log.i(TAG, "Listen audio routed=${deviceTypeName(routed)} target=${target.name} mode=${audioManager.mode} speakerphone=${speakerphoneOn()}")
    }

    /**
     * 🌐 통역 덩어리 하나를 확정된 방향(폰 스피커/이어폰)의 트랙으로 내보낸다.
     * 통역 모드가 아니거나 트랙을 만들 수 없으면 false(부르는 쪽이 기존 경로로 간다).
     * 재생 스레드(소켓)와 2.5초 타이머가 동시에 쓸 수 있어 [interpreterWriteLock] 으로 순서를 지킨다.
     */
    private fun writeInterpreterChunk(bytes: ByteArray, onWritten: (Int) -> Unit): Boolean =
        synchronized(interpreterWriteLock) {
            when (interpreterOutput()) {
                InterpreterOutputDevice.SPEAKER -> {
                    val track = interpreterTrack(speaker = true) ?: return false
                    writeInterpreter(track, bytes, onWritten, speaker = true)
                    true
                }
                InterpreterOutputDevice.EARPHONE -> {
                    val track = interpreterTrack(speaker = false) ?: return false
                    writeInterpreter(track, bytes, onWritten, speaker = false)
                    true
                }
                null -> false
            }
        }

    /** [speakerOverride] 방향으로 한 덩어리를 내보낸다(턴 종료 폴백: 화면 상태를 거치지 않는다). */
    private fun writeInterpreterChunkAs(
        bytes: ByteArray,
        speaker: InterpreterSpeaker,
        onWritten: (Int) -> Unit,
    ): Boolean = synchronized(interpreterWriteLock) {
        val earphone = earphoneOutput()
        InterpreterMode.setHeadsetConnected(earphone != null)
        val device = InterpreterOutputRouting.device(
            route = InterpreterMode.outputRouteOutput,
            speaker = speaker,
            headsetConnected = earphone != null,
        )
        when (device) {
            InterpreterOutputDevice.SPEAKER -> {
                val track = interpreterTrack(speaker = true) ?: return false
                writeInterpreter(track, bytes, onWritten, speaker = true)
                true
            }
            InterpreterOutputDevice.EARPHONE -> {
                val track = interpreterTrack(speaker = false) ?: return false
                writeInterpreter(track, bytes, onWritten, speaker = false)
                true
            }
        }
    }

    /**
     * 🌐 통역 v7: 한 덩어리를 통역 트랙으로 내보낸다. 폰 스피커 덩어리는 **내보내기 전에** 통화
     * 스피커폰 경로를 잡고(그래야 첫 음절부터 폰 스피커로 나간다), 이어폰 덩어리는 폰 스피커의 남은
     * 버퍼가 다 나간 뒤에 스피커폰을 푼다(바로 풀면 마지막 0.3초가 이어폰으로 튄다).
     */
    private fun writeInterpreter(track: AudioTrack, bytes: ByteArray, onWritten: (Int) -> Unit, speaker: Boolean) {
        if (speaker) engageSpeakerphone() else releaseSpeakerphoneForEarphone()
        writeTo(track, bytes, onWritten, speakerOutput = speaker)
        logRoutedDevice(track, speaker)
    }

    /**
     * 🌐 v9: 상대 번역(이어폰) 덩어리를 보내기 전에 폰 스피커 경로를 **무조건 즉시** 푼다.
     *
     * 이 시점은 이미 상대가 말을 끝내고 번역이 나오는 순간이라, 내 이전 턴의 폰 스피커 재생은 끝났다.
     * v8 은 `speakerEchoGate.playbackEndsAt()` 가 남았다는 이유로 [releaseSpeakerphoneAfterTail] 로
     * 미뤘는데, 그 사이 `MODE_IN_COMMUNICATION + isSpeakerphoneOn = true + 통신 장치(TYPE_BUILTIN_SPEAKER)`
     * 가 살아 있으면 삼성 갤럭시(One UI)가 `USAGE_MEDIA` 이어폰 트랙까지 폰 스피커로 라우팅해 버린다
     * (성종님 v8 제보: "이어폰으로 안들리고 바로 폰 스피커로 들림"). 그래서 꼬리를 기다리지 않고
     * `MODE_NORMAL` + `clearCommunicationDevice()` + `isSpeakerphoneOn = false` 로 지금 푼다.
     * 혹시 아직 폰 스피커 버퍼에 남은 내 번역이 있으면 끊어(flush) 이어폰 음성과 섞이지 않게 한다.
     */
    private fun releaseSpeakerphoneForEarphone() {
        if (SystemClock.elapsedRealtime() < speakerEchoGate.playbackEndsAt()) {
            // 폰 스피커 버퍼·방 울림 꼬리가 아직 남았다: 재생을 끊고 마이크 차단도 함께 푼다.
            speakerTrack?.let { track ->
                runCatching { track.pause() }
                runCatching { track.flush() }
            }
            speakerEchoGate.onPlaybackFlushed()
            Log.i(TAG, "Interpreter earphone chunk cuts the remaining phone-speaker audio")
        }
        // 이미 풀렸으면 바로 돌아간다. 아니면 지금 즉시(꼬리를 기다리지 않고) 푼다.
        releaseSpeakerphone()
    }

    /**
     * 🌐 v9: 상대(PARTNER) 번역이 확정된 순간, 같은 턴의 2.5초 폴백이 먼저 폰 스피커로 내보낸 잔여를
     * 끊고 통화 스피커폰 경로를 푼다. 그래야 바로 뒤따르는 이어폰 덩어리가 폰 스피커로 끌려가지 않는다.
     */
    private fun cutSpeakerResidueForEarphone() {
        if (!speakerphoneEngaged && speakerTrack == null) return
        synchronized(interpreterWriteLock) {
            speakerTrack?.let { track ->
                runCatching { track.pause() }
                runCatching { track.flush() }
            }
            // 끊었으니 마이크 차단(방 울림 대기)도 함께 푼다.
            speakerEchoGate.onPlaybackFlushed()
            releaseSpeakerphone()
        }
        Log.i(TAG, "Interpreter PARTNER confirmed: phone-speaker residue stopped, earphone route taken")
    }

    /** 통역 덩어리가 실제로 어느 장치로 나갔는지 남긴다(바뀔 때만). 폰 스피커를 벗어나면 다음 덩어리에서 다시 잡는다. */
    private fun logRoutedDevice(track: AudioTrack, speaker: Boolean) {
        val routed = runCatching { track.routedDevice?.type }.getOrNull() ?: return
        // 🌐 v9: 이어폰(상대 번역) 덩어리가 실제로는 폰 스피커로 나갔다. 로그(장치가 바뀔 때만)와 상관없이
        // 덩어리마다 확인해 경로를 되돌린다.
        if (!speaker) {
            if (routed == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                recoverEarphoneRoute(track)
            } else {
                earphoneRouteRecoveries = 0
                earphoneRouteNeedsRebuild = false
            }
        }
        if (speaker) {
            if (routed == loggedSpeakerRoute) return
            loggedSpeakerRoute = routed
        } else {
            if (routed == loggedEarphoneRoute) return
            loggedEarphoneRoute = routed
        }
        Log.i(
            TAG,
            "Interpreter ${if (speaker) "SPEAKER" else "EARPHONE"} audio routed=${deviceTypeName(routed)} " +
                "mode=${audioManager.mode} commDevice=${communicationDeviceName()} speakerphone=${speakerphoneOn()}",
        )
        if (speaker && routed != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
            // OS 가 이어폰으로 보냈다: 다음 덩어리에서 통신 장치를 비우고 다시 잡는다.
            Log.w(TAG, "Interpreter speaker chunk left the phone speaker (routed=${deviceTypeName(routed)}); re-asserting")
            speakerRouteNeedsReassert = true
        }
    }

    /**
     * 🌐 v9: 이어폰 덩어리가 폰 스피커로 잡혔을 때의 복구 — 통화 스피커폰 경로를 한 번 더 강제로 풀고,
     * `earphoneTrack` 의 선호 장치를 다시 건다. 그래도 다음 덩어리까지 같은 트랙이 폰 스피커로 잡히면
     * 그 덩어리에서 트랙을 새로 만든다([earphoneRouteNeedsRebuild], 복구 횟수 제한).
     */
    private fun recoverEarphoneRoute(track: AudioTrack) {
        Log.w(
            TAG,
            "Interpreter earphone chunk left for the phone speaker (mode=${audioManager.mode} " +
                "commDevice=${communicationDeviceName()} speakerphone=${speakerphoneOn()}); recovering",
        )
        // 1) 스피커폰 경로를 다시 한 번 강제로 풀다(v9 의 핵심: MODE_IN_COMMUNICATION 이 살아 있으면
        //    USAGE_MEDIA 이어폰 트랙도 폰 스피커로 라우팅된다).
        releaseSpeakerphone()
        // 2) 이어폰 장치로 다시 못박는다. 이어폰이 빠졌으면 복구할 곳이 없다.
        val device = earphoneOutput() ?: return
        val applied = runCatching { track.setPreferredDevice(device) }.getOrDefault(false)
        Log.i(TAG, "Interpreter EARPHONE route re-asserted preferred=$applied device=${deviceTypeName(device.type)}")
        // 3) 선호 장치 재적용만으로는 라우팅이 안 바뀌는 단말도 있다: 다음 이어폰 덩어리에서 트랙을 새로
        //    만든다(트랙 재생성). 무한 재생성을 막게 한 세션에서 몇 번까지만 한다.
        if (earphoneRouteRecoveries >= MAX_EARPHONE_ROUTE_RECOVERIES) return
        earphoneRouteRecoveries++
        earphoneRouteNeedsRebuild = true
    }

    private fun writeTo(track: AudioTrack, bytes: ByteArray, onWritten: (Int) -> Unit, speakerOutput: Boolean) {
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
            runCatching { track.play() }
        }
        playbackIdleJob?.cancel()
        val durationMs = bytes.size * 1_000L / (OUTPUT_SAMPLE_RATE_HZ * 2)
        echoGate.onPlayback(durationMs)
        if (speakerOutput) speakerEchoGate.onPlayback(durationMs)
        var offset = 0
        while (offset < bytes.size) {
            val written = track.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) {
                Log.w(TAG, "Live audio playback write failed result=$written remaining=${bytes.size - offset}")
                break
            }
            offset += written
            onWritten(written)
        }
    }

    /** Which output this chunk wants, or null while the interpreter mode is off. */
    private fun interpreterOutput(): InterpreterOutputDevice? {
        if (!InterpreterMode.isActive()) return null
        val earphone = earphoneOutput()
        InterpreterMode.setHeadsetConnected(earphone != null)
        return InterpreterOutputRouting.device(
            route = InterpreterMode.outputRouteOutput,
            speaker = InterpreterMode.outputSpeakerOutput,
            headsetConnected = earphone != null,
        )
    }

    private fun builtinSpeaker(): AudioDeviceInfo? {
        refreshOutputDevices()
        return speakerDeviceCached
    }

    /**
     * The earphone the partner's Korean translation plays on: Bluetooth A2DP (no SCO delay, full
     * quality), then BLE/USB/wired headsets. SCO-only headsets without A2DP are not used here —
     * that route needs the communication mode this mode deliberately leaves.
     */
    private fun earphoneOutput(): AudioDeviceInfo? {
        refreshOutputDevices()
        return earphoneDeviceCached
    }

    /**
     * 출력 장치 목록은 번역 덩어리마다(=100ms 남짓) 읽지 않고 1초에 한 번만 읽는다. 장치가 붙거나
     * 빠지면 [audioDeviceCallback] 이 즉시 비운다.
     */
    private fun refreshOutputDevices() {
        val now = SystemClock.elapsedRealtime()
        if (now - outputDevicesCachedAt < INTERPRETER_DEVICE_CACHE_MS) return
        val outputs: Array<AudioDeviceInfo> = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrDefault(emptyArray<AudioDeviceInfo>())
        speakerDeviceCached = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        earphoneDeviceCached = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            ?: outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
            }
        outputDevicesCachedAt = now
    }

    private fun builtinMicrophone(): AudioDeviceInfo? = runCatching {
        audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
    }.getOrNull()

    /**
     * 통역 덩어리의 출력 트랙: 폰 스피커는 [buildInterpreterTrack] 의 통화 사용량 트랙,
     * 이어폰은 미디어 트랙을 쓴다. 장치가 바뀌면(이어폰 연결·해제) 다시 만든다.
     */
    private fun interpreterTrack(speaker: Boolean): AudioTrack? {
        // 폰 스피커는 트랙을 만들기 전에 통화 스피커폰 경로를 잡아 둔다(트랙 생성 실패 시의
        // 통신(VOICE_COMMUNICATION) 폴백도 같은 경로로 스피커에 붙는다).
        if (speaker) engageSpeakerphone()
        val device = (if (speaker) builtinSpeaker() else earphoneOutput()) ?: run {
            Log.w(TAG, "Interpreter output: no ${if (speaker) "builtin speaker" else "earphone"} device")
            return null
        }
        val existing = if (speaker) speakerTrack else earphoneTrack
        val existingId = if (speaker) speakerTrackDeviceId else earphoneTrackDeviceId
        // 🌐 v9: 이어폰 덩어리가 폰 스피커로 잡혔던 트랙은 재사용하지 않고 새로 만든다(경로 복구).
        val rebuild = !speaker && earphoneRouteNeedsRebuild
        if (rebuild) earphoneRouteNeedsRebuild = false
        if (existing != null && existingId == device.id && !rebuild) return existing
        existing?.let { old ->
            runCatching { old.pause() }
            runCatching { old.flush() }
            runCatching { old.release() }
        }
        val track = buildInterpreterTrack(speaker) ?: return null
        val preferred = runCatching { track.setPreferredDevice(device) }.getOrDefault(false)
        runCatching { track.play() }
        Log.i(
            TAG,
            "Interpreter output ${if (speaker) "SPEAKER" else "EARPHONE"} preferred=$preferred " +
                "device=${device.type}:${device.productName} routed=${track.routedDevice?.type}",
        )
        if (speaker) {
            speakerTrack = track
            speakerTrackDeviceId = device.id
        } else {
            earphoneTrack = track
            earphoneTrackDeviceId = device.id
        }
        return track
    }

    /**
     * 통역 트랙: 폰 스피커는 **USAGE_VOICE_COMMUNICATION**(통화 스피커폰 경로가 통째로 붙는 사용량),
     * 이어폰은 **USAGE_MEDIA**(A2DP 미디어 경로 — 통신 모드·통신 장치와 무관). 둘 다 setPreferredDevice 도 건다.
     */
    private fun buildInterpreterTrack(speaker: Boolean): AudioTrack? = runCatching {
        val minBuffer = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(OUTPUT_SAMPLE_RATE_HZ / 5)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(
                        if (speaker) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA,
                    )
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(OUTPUT_SAMPLE_RATE_HZ)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setBufferSizeInBytes(minBuffer * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }.onFailure { Log.w(TAG, "Interpreter ${if (speaker) "speaker" else "earphone"} track could not be created", it) }.getOrNull()

    /**
     * 🌐 통역 v7: 폰 스피커를 **무조건** 폰 스피커로 내보내기 위한 통화 스피커폰 경로.
     *
     * 1) `audioManager.mode = MODE_IN_COMMUNICATION` — OS 가 통화 오디오 경로를 연다.
     * 2) Android 12+(API 31+) `setCommunicationDevice(TYPE_BUILTIN_SPEAKER)` — 통화 장치를 폰 스피커로
     *    못박는다. 이전 선택(이어폰 SCO 등)이 남아 있으면 `clearCommunicationDevice()` 후 다시 지정한다.
     *    **블루투스 SCO 는 절대 잡지 않는다**: 통신 장치에 들어가는 것은 오직 폰 스피커다.
     * 3) `isSpeakerphoneOn = true` — 레거시·보조 경로(구형 단말 및 삼성 일부 펌웨어진).
     *
     * 덩어리마다 불러도 이미 잡혀 있으면 비용이 없다. 전화 통화 중이면 건드리지 않는다.
     */
    private fun engageSpeakerphone() {
        if (audioManager.mode == AudioManager.MODE_IN_CALL) {
            Log.w(TAG, "Interpreter speaker: a phone call owns the audio path; leaving it alone")
            return
        }
        speakerphoneReleaseJob?.cancel()
        speakerphoneReleaseJob = null
        if (!speakerphoneEngaged) {
            speakerphonePreviousMode = audioManager.mode
            speakerphoneEngaged = true
        }
        runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
        var applied = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val forced = speakerRouteNeedsReassert
            speakerRouteNeedsReassert = false
            applied = !forced && runCatching {
                audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            }.getOrDefault(false)
            if (!applied) {
                val speaker = communicationSpeakerDevice()
                if (speaker != null) {
                    if (forced) runCatching { audioManager.clearCommunicationDevice() }
                    applied = runCatching { audioManager.setCommunicationDevice(speaker) }.getOrDefault(false)
                    if (!applied) {
                        // 이전 통신 장치가 남아 있으면 한 번 비우고 다시 지정한다.
                        runCatching { audioManager.clearCommunicationDevice() }
                        applied = runCatching { audioManager.setCommunicationDevice(speaker) }.getOrDefault(false)
                    }
                }
                if (!applied) {
                    Log.w(TAG, "Interpreter speaker: setCommunicationDevice(TYPE_BUILTIN_SPEAKER) refused; legacy speakerphone only")
                }
            }
        }
        @Suppress("DEPRECATION")
        runCatching { audioManager.isSpeakerphoneOn = true }
        val state = "mode=${audioManager.mode},comm=${communicationDeviceName()},set=$applied speakerphone=${speakerphoneOn()}"
        if (state != lastSpeakerphoneLogState) {
            lastSpeakerphoneLogState = state
            Log.i(TAG, "Interpreter speaker route engaged → $state")
            // 통신 장치를 바꾼 직후에는 오디오 플링거가 경로를 옮기는 데 잠시 걸린다: 첫 음절을 잃지 않게
            // 이 덩어리만 짧게 기다린다(재생 스레드는 IO 디스패처).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { Thread.sleep(SPEAKER_ROUTE_SETTLE_MS) }
        }
    }

    /**
     * 🌐 v7: 통화 스피커폰 경로를 푼다 — 스피커폰 끄기, 통신 장치 해제, 원래 모드로 복원.
     * 폰 스피커 버퍼가 다 나간 뒤([releaseSpeakerphoneAfterTail])나 통역이 끝날 때만 부른다.
     */
    private fun releaseSpeakerphone() {
        speakerphoneReleaseJob?.cancel()
        speakerphoneReleaseJob = null
        if (!speakerphoneEngaged) return
        speakerphoneEngaged = false
        speakerRouteNeedsReassert = false
        lastSpeakerphoneLogState = ""
        @Suppress("DEPRECATION")
        runCatching { audioManager.isSpeakerphoneOn = false }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audioManager.clearCommunicationDevice() }
        }
        // 통화 중이었던 상태(MODE_IN_CALL)는 우리가 되돌릴 수 없다(복원은 통화 앱의 몫이므로 NORMAL).
        val restore = if (speakerphonePreviousMode == AudioManager.MODE_IN_CALL) {
            AudioManager.MODE_NORMAL
        } else {
            speakerphonePreviousMode
        }
        if (restore != AudioManager.MODE_IN_COMMUNICATION) runCatching { audioManager.mode = restore }
        Log.i(
            TAG,
            "Interpreter speaker route released → mode=${audioManager.mode} commDevice=${communicationDeviceName()}",
        )
    }

    /**
     * 🌐 v7: 마지막 0.3초가 이어폰으로 튀지 않게, 폰 스피커 버퍼(와 방 울림 꼬리)가 끝난 뒤에 푼다.
     * 이어폰 덩어리는 그 사이에도 미디어 트랙(A2DP)으로 그대로 나간다.
     */
    private fun releaseSpeakerphoneAfterTail() {
        if (!speakerphoneEngaged) return
        speakerphoneReleaseJob?.cancel()
        speakerphoneReleaseJob = scope.launch {
            val wait = speakerEchoGate.playbackEndsAt() - SystemClock.elapsedRealtime() + SPEAKER_ROUTE_RELEASE_MARGIN_MS
            if (wait > 0) delay(wait)
            speakerphoneReleaseJob = null
            releaseSpeakerphone()
        }
    }

    /** 통역이 끝났을 때: 마이크를 다시 열지 못하는 경우에도 통화 스피커폰 강제를 원상복구한다. */
    fun releaseInterpreterSpeaker() = releaseSpeakerphone()

    @Suppress("DEPRECATION")
    private fun speakerphoneOn(): Boolean = runCatching { audioManager.isSpeakerphoneOn }.getOrDefault(false)

    /** 통화 장치로 쓸 수 있는 폰 스피커(API 31+). 없으면 출력 목록의 폰 스피커로 대신한다. */
    private fun communicationSpeakerDevice(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val candidates = runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
        return candidates.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: builtinSpeaker()
    }

    private fun communicationDeviceName(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching { audioManager.communicationDevice?.type }.getOrNull()?.let { deviceTypeName(it) } ?: "none"
    } else {
        "unsupported"
    }

    private fun deviceTypeName(type: Int?): String = when (type) {
        null -> "unknown"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "BUILTIN_SPEAKER"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "BUILTIN_EARPIECE"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BLUETOOTH_A2DP"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "WIRED_HEADPHONES"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB_HEADSET"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB_DEVICE"
        else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (type) {
                AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE_HEADSET"
                AudioDeviceInfo.TYPE_BLE_SPEAKER -> "BLE_SPEAKER"
                else -> type.toString()
            }
        } else {
            type.toString()
        }
    }

    /** Drops queued model speech after a server interruption; the track stays allocated. */
    fun interruptPlayback() {
        echoGate.onPlaybackFlushed()
        speakerEchoGate.onPlaybackFlushed()
        // 🌐 v8: 폐기한 턴의 번역 오디오가 나중에 다시 들리지 않게 대기 버퍼도 버린다.
        discardPendingInterpreter(InterpreterAudioHold.Reason.INTERRUPTED)
        playback?.let { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
        }
        listOfNotNull(speakerTrack, earphoneTrack).forEach { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
        }
        // 버퍼를 버렸으니 꼬리를 기다릴 필요 없이 스피커폰 경로를 푼다.
        releaseSpeakerphone()
    }

    /**
     * The reply ended: on A2DP, pause the track once it has played out, so the Bluetooth output
     * can go to standby instead of streaming silence while a per-turn photo arrives over BLE.
     */
    fun idlePlayback() {
        if (playbackUsage != AudioAttributes.USAGE_MEDIA && speakerTrack == null && earphoneTrack == null && !speakerphoneEngaged) return
        playbackIdleJob?.cancel()
        playbackIdleJob = scope.launch {
            delay((echoGate.playbackEndsAt() - SystemClock.elapsedRealtime()).coerceAtLeast(0) + PLAYBACK_IDLE_MARGIN_MS)
            if (playbackUsage == AudioAttributes.USAGE_MEDIA) playback?.let { track -> runCatching { track.pause() } }
            // 통역 트랙도 한 번 재생이 끝나면 idle 로 되돌려 둔다(다음 덩어리에서 다시 재생).
            speakerTrack?.let { track -> runCatching { track.pause() } }
            earphoneTrack?.let { track -> runCatching { track.pause() } }
            // 🌐 v7: 버퍼가 다 나간 뒤에야 통화 스피커폰 경로를 푼다(먼저 풀면 꼬리가 이어폰으로 튄다).
            releaseSpeakerphone()
        }
    }

    /** Tells Mentra glasses whether app audio is playing, when the selected glasses need that signal. */
    fun setMentraOwnAudioPlaying(playing: Boolean) {
        if (AudioRoutePolicy.needsPlaybackSignal(deviceAudio())) {
            runCatching { MentraLiveManager.getInstance(appContext).setOwnAudioPlaying(playing) }
        }
    }

    fun stopPlayback() {
        setMentraOwnAudioPlaying(false)
        releasePlayback()
    }

    private fun releasePlayback() {
        playbackIdleJob?.cancel()
        playbackIdleJob = null
        // 🌐 v8: 재생 트랙을 버리므로 화자를 기다리던 덩어리도 함께 비운다.
        discardPendingInterpreter(InterpreterAudioHold.Reason.STOPPED)
        playback?.let {
            runCatching { it.pause() }
            runCatching { it.flush() }
            it.release()
        }
        playback = null
        listOfNotNull(speakerTrack, earphoneTrack).forEach { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.release() }
        }
        speakerTrack = null
        speakerTrackDeviceId = -1
        earphoneTrack = null
        earphoneTrackDeviceId = -1
        earphoneRouteNeedsRebuild = false
        earphoneRouteRecoveries = 0
        loggedSpeakerRoute = -1
        loggedEarphoneRoute = -1
        // 🌐 v7: 재생 트랙을 모두 버렸으니 통화 스피커폰 경로도 원상복구한다.
        releaseSpeakerphone()
    }

    /**
     * 🌐 통역 모드는 통신 라우트(SCO)를 잡지 않는다: SCO 가 잡히면 레코더가 이어폰 마이크로 붙어
     * 탁자 건너편 목소리를 못 듣고, 폰 스피커·이어폰을 방향별로 나누기도 어렵다. 통역이 꺼지면
     * 다시 통신 라우트로 돌아간다(다른 17개 모드·일반 Live 는 이전과 똑같다).
     */
    private fun configureAudioRoute() {
        // 🎧 동시통역 듣기도 통신 라우트(SCO)를 잡지 않는다: 마이크는 폰 내장, 출력은 A2DP 미디어다.
        if (InterpreterMode.isActive() || ListenMode.isActive()) {
            leaveCommunicationRoute()
            if (!liveAudioRouteConfigured) {
                liveAudioRouteConfigured = true
                Log.i(TAG, "Live audio route PHONE (통역: 폰 마이크 + 폰 스피커/이어폰 분리 출력)")
            }
            return
        }
        if (liveAudioRouteConfigured) return
        // 🌐 v7: 일반 경로로 돌아가기 전에 통역용 통화 스피커폰 강제를 먼저 푼다
        // (그래야 라우트가 이전 모드(MODE_NORMAL)를 제대로 기억한다).
        releaseSpeakerphone()
        val route = session?.connectRouteNow() ?: return
        routeJoined = true
        liveAudioRouteConfigured = true
        Log.i(TAG, "Live audio route selectedBluetooth=${route.bluetoothActive} device=${route.inputDevice?.productName}")
    }

    /** Leaves the Bluetooth communication route while keeping the session (focus, microphone slot). */
    private fun leaveCommunicationRoute() {
        liveAudioRouteConfigured = false
        if (!routeJoined) return
        session?.leaveRoute()
        routeJoined = false
        Log.i(TAG, "Live audio route left Bluetooth communication (통역 분리 출력)")
    }

    /**
     * Opens the Live conversation session on first use and (re)asserts its audio focus. Mentra
     * input leaves phone routing alone. A session that must wait for the microphone reports
     * [microphoneAvailable] false until the blocking session ends.
     */
    fun requestAudioFocus() {
        val current = session ?: synchronized(this) {
            session ?: openSession()?.also { session = it }
        } ?: return
        current.requestFocus(::onFocusChange)
    }

    private fun openSession(): AudioSessionHandle? {
        // 세션은 언제나 같은 요청(통신 라우트 선호)으로 연다. 통역 중에는 [configureAudioRoute] 가
        // 라우트를 잡지 않고(이미 잡혀 있으면 놓고), 통역이 끝나면 같은 요청으로 다시 잡을 수 있다.
        val route = AudioRoutePolicy.forDevice(AudioRoutePreference.COMMUNICATION_BLUETOOTH_PREFERRED, deviceAudio())
        return when (
            val grant = AudioSessionCoordinator.open(appContext, AudioSessionRequest.Conversation(TAG, route), sessionListener)
        ) {
            is AudioSessionGrant.Granted -> grant.handle
            is AudioSessionGrant.Denied -> {
                Log.w(TAG, "Live audio session denied: ${grant.reason}")
                null
            }
        }
    }

    /** Ends the Live session: releases focus, the shared route and the microphone slot. */
    fun endSession() {
        releaseSpeakerphone()
        val ended = synchronized(this) { session.also { session = null } }
        liveAudioRouteConfigured = false
        routeJoined = false
        ended?.close()
    }

    private companion object {
        const val TAG = "GeminiLiveClient"
        const val INPUT_CHUNK_BYTES = 1_280 // 40 ms PCM16 mono at 16 kHz; halves WS message rate vs 20 ms.
        const val EYEVUE_OWNER = "GeminiLive"
        const val PLAYBACK_IDLE_MARGIN_MS = 500L
        /** 통역: 폰 스피커가 멈춘 뒤 이만큼은 마이크를 막아 방 울림까지 지나가게 한다. */
        const val INTERPRETER_ECHO_TAIL_MS = 400L
        /** 통역 출력 장치 목록(스피커·이어폰)을 다시 읽는 최소 간격. */
        const val INTERPRETER_DEVICE_CACHE_MS = 1_000L
        /** 🌐 v9: 이어폰 덩어리가 폰 스피커로 잡혔을 때 트랙을 새로 만드는 복구 횟수 상한. */
        const val MAX_EARPHONE_ROUTE_RECOVERIES = 4
        /** 통화 장치를 폰 스피커로 바꾼 직후 오디오 경로가 옮겨갈 때까지의 짧은 대기(v7). */
        const val SPEAKER_ROUTE_SETTLE_MS = 40L
        /** 폰 스피커 버퍼가 끝난 뒤 스피커폰을 풀기 전에 두는 여유(v7). */
        const val SPEAKER_ROUTE_RELEASE_MARGIN_MS = 120L

        /** 대기 버퍼 flush 때 [play] 콜백이 사라져도 쓰는 빈 콜백. */
        val NO_WRITTEN: (Int) -> Unit = { }
    }
}
