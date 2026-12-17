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
     * 🌐 통역 출력 트랙(USAGE_MEDIA). 통신(VOICE_COMMUNICATION) 트랙은 통신 장치(이어폰 SCO)로
     * 고정되기 때문에, 방향별로 스피커·이어폰을 나누려면 미디어 트랙에 setPreferredDevice 를 건다.
     */
    private var speakerTrack: AudioTrack? = null
    private var speakerTrackDeviceId = -1
    private var earphoneTrack: AudioTrack? = null
    private var earphoneTrackDeviceId = -1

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
        startPlayback(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        val owner = session
        // 🌐 통역(폰 마이크 우선): 통신 장치가 이어폰을 잡고 있어도 폰 내장 마이크로 탁자 건너편
        // 목소리를 듣도록 입력 장치를 못박는다(선택이 거부되면 플랫폼 기본 입력으로 그대로 동작).
        val interpreterPhoneMic = InterpreterMode.isActive() && InterpreterMode.phoneMicFirstOutput
        val newRecorder = try {
            checkNotNull(owner) { "Live audio session is not open" }.openRecorder(
                source = MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRateHz = INPUT_SAMPLE_RATE_HZ,
                bufferBytes = { minBuffer -> maxOf(minBuffer, INPUT_CHUNK_BYTES * 4) },
                preferredDevice = if (interpreterPhoneMic) builtinMicrophone() else null,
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
                    onPcm(if (interpreterPhoneMic) speakerEchoGate.filter(packet) else packet)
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
        // 조용한 통역: keep the metering honest without touching the speaker.
        if (playbackMuted) {
            onWritten(bytes.size)
            return
        }
        // 🌐 통역 v6: 내 번역(외국어)은 상대가 듣도록 폰 스피커, 상대 번역(한국어)은 나에게 이어폰.
        when (interpreterOutput()) {
            InterpreterOutputDevice.SPEAKER -> interpreterTrack(speaker = true)?.let { track ->
                writeTo(track, bytes, onWritten, speakerOutput = true)
                return
            }
            InterpreterOutputDevice.EARPHONE -> interpreterTrack(speaker = false)?.let { track ->
                writeTo(track, bytes, onWritten, speakerOutput = false)
                return
            }
            null -> Unit
        }
        // 일반 Live·다른 모드, 또는 통역 트랙을 만들 수 없을 때: 기존 통신 오디오 경로 그대로.
        if (playback == null) startPlayback()
        setMentraOwnAudioPlaying(true)
        val track = playback ?: return
        writeTo(track, bytes, onWritten, speakerOutput = false)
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
     * The interpreter's media track for [speaker] (phone speaker) or the earphone, rebuilt when the
     * device changed. A media track with an explicit preferred device is what actually moves audio
     * off the communication device — setPreferredDevice on a USAGE_VOICE_COMMUNICATION track is
     * ignored by the communication strategy on Samsung and most other devices.
     */
    private fun interpreterTrack(speaker: Boolean): AudioTrack? {
        val device = (if (speaker) builtinSpeaker() else earphoneOutput()) ?: run {
            Log.w(TAG, "Interpreter output: no ${if (speaker) "builtin speaker" else "earphone"} device")
            return null
        }
        val existing = if (speaker) speakerTrack else earphoneTrack
        val existingId = if (speaker) speakerTrackDeviceId else earphoneTrackDeviceId
        if (existing != null && existingId == device.id) return existing
        existing?.let { old ->
            runCatching { old.pause() }
            runCatching { old.flush() }
            runCatching { old.release() }
        }
        val track = buildMediaTrack() ?: return null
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

    /** A USAGE_MEDIA speech track: routed by its preferred device instead of the communication device. */
    private fun buildMediaTrack(): AudioTrack? = runCatching {
        val minBuffer = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(OUTPUT_SAMPLE_RATE_HZ / 5)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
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
    }.onFailure { Log.w(TAG, "Interpreter media track could not be created", it) }.getOrNull()

    /** Drops queued model speech after a server interruption; the track stays allocated. */
    fun interruptPlayback() {
        echoGate.onPlaybackFlushed()
        speakerEchoGate.onPlaybackFlushed()
        playback?.let { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
        }
        listOfNotNull(speakerTrack, earphoneTrack).forEach { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
        }
    }

    /**
     * The reply ended: on A2DP, pause the track once it has played out, so the Bluetooth output
     * can go to standby instead of streaming silence while a per-turn photo arrives over BLE.
     */
    fun idlePlayback() {
        if (playbackUsage != AudioAttributes.USAGE_MEDIA && speakerTrack == null && earphoneTrack == null) return
        playbackIdleJob?.cancel()
        playbackIdleJob = scope.launch {
            delay((echoGate.playbackEndsAt() - SystemClock.elapsedRealtime()).coerceAtLeast(0) + PLAYBACK_IDLE_MARGIN_MS)
            if (playbackUsage == AudioAttributes.USAGE_MEDIA) playback?.let { track -> runCatching { track.pause() } }
            // 통역 트랙도 한 번 재생이 끝나면 idle 로 되돌려 둔다(다음 덩어리에서 다시 재생).
            speakerTrack?.let { track -> runCatching { track.pause() } }
            earphoneTrack?.let { track -> runCatching { track.pause() } }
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
    }

    /**
     * 🌐 통역 모드는 통신 라우트(SCO)를 잡지 않는다: SCO 가 잡히면 레코더가 이어폰 마이크로 붙어
     * 탁자 건너편 목소리를 못 듣고, 폰 스피커·이어폰을 방향별로 나누기도 어렵다. 통역이 꺼지면
     * 다시 통신 라우트로 돌아간다(다른 17개 모드·일반 Live 는 이전과 똑같다).
     */
    private fun configureAudioRoute() {
        if (InterpreterMode.isActive()) {
            leaveCommunicationRoute()
            if (!liveAudioRouteConfigured) {
                liveAudioRouteConfigured = true
                Log.i(TAG, "Live audio route PHONE (통역: 폰 마이크 + 폰 스피커/이어폰 분리 출력)")
            }
            return
        }
        if (liveAudioRouteConfigured) return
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
    }
}
