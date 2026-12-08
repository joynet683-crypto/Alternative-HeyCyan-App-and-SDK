package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.fersaiyan.cyanbridge.ai.direct.DirectGeminiClient
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 🌐 마주보기 실시간 통역의 **녹음 · 기록 · 요약**.
 *
 * 통역 모드가 켜지면 세 가지를 한 세션으로 묶어 남깁니다.
 *
 * 1. **음성** — Live 가 이미 Gemini 로 보내고 있는 16 kHz 모노 PCM16LE 프레임을 그대로 받아
 *    `Documents/W630_Memos/통역_<YYYYMMDD_HHmmss>.wav` 로 씁니다. 마이크를 다시 열지 않습니다
 *    (`AudioRecord` 를 두 개 열면 Live 의 입력과 싸웁니다). 폰을 탁자에 두고 쓰는 모드라 이 마이크
 *    한 줄에 두 사람의 목소리와 스피커로 나간 통역음이 함께 담깁니다.
 * 2. **대화 기록** — 끝난 모든 턴(화자·한국어·상대 언어)을 시각과 함께
 *    `Documents/W630_Memos/<YYYY-MM-DD_HHmmss>_통역기록.md` 로 남깁니다. 화면은 최근 4턴만
 *    그리지만 기록은 세션 전체를 담습니다.
 * 3. **요약** — 세션이 끝나거나 `📝 요약 저장`을 누르면 전체 기록을 개인 Gemini 키
 *    ([DirectGeminiClient])로 보내 `핵심 요약`·`주요 결정·약속·체크사항`을 만들어 같은 .md 에
 *    덧붙입니다. 키가 없거나 오프라인이면 원문·음성만 남기고 이유를 적습니다.
 *
 * 쓰기는 전용 스레드 하나가 맡고(마이크 콜백을 막지 않도록), WAV 헤더는 8초마다 다시 써서
 * 세션이 도중에 끊겨도 그때까지의 파일이 재생 가능하게 남습니다.
 */
object InterpreterRecording {
    private const val TAG = "InterpreterRecording"
    const val SAMPLE_RATE_HZ = 16_000
    private const val MARKDOWN_MIME = "text/markdown"
    private const val WAV_MIME = "audio/wav"

    /** 큐에 설 수 있는 40 ms 프레임 수(약 80초). 넘치면 그 프레임만 버립니다. */
    private const val MAX_QUEUED_FRAMES = 2_000

    /** 큐가 찼다는 뜻의 정지 신호(0바이트 배열). 실제 프레임은 비어 있지 않습니다. */
    private val STOP = ByteArray(0)

    /** 이만큼 쌓일 때마다 WAV 헤더를 다시 씁니다(약 8초). */
    private const val HEADER_PATCH_BYTES = 256 * 1024L

    private const val MAX_ENTRIES = 2_000
    private const val SUMMARY_TRANSCRIPT_CHARS = 7_000

    /** 통역이 길어져도 잃지 않도록 5분마다 원문·음성을 자동 저장합니다(요약은 만들지 않음). */
    private const val AUTOSAVE_INTERVAL_MS = 5 * 60 * 1_000L

    private const val SUMMARY_SYSTEM =
        "당신은 통역 대화 기록을 정리하는 비서입니다. 주어진 기록만 근거로 삼아 한국어로 간결하게 " +
            "정리하고, 요청받은 두 표시([요약], [결정])와 형식을 정확히 지키십시오. 인사말이나 " +
            "덧붙이는 말은 쓰지 마십시오."

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private class Session(
        val context: Context,
        @Volatile var language: InterpreterLanguage,
        val startedAtMs: Long,
        val baseName: String,
        val voiceName: String,
        val wav: File,
    ) {
        val recordName: String get() = "${baseName}_통역기록.md"
        val queue = LinkedBlockingQueue<ByteArray>(MAX_QUEUED_FRAMES)
        private val lock = Any()
        private val entries = mutableListOf<InterpreterRecordEntry>()

        @Volatile
        var writer: Thread? = null

        /** 5분마다 도는 자동 저장 작업. 통역이 끝나면 취소합니다. */
        @Volatile
        var autosaveJob: Job? = null

        @Volatile
        var writtenBytes: Long = 0L

        fun addEntry(korean: String, foreign: String, speaker: InterpreterSpeaker) {
            if (korean.isBlank() && foreign.isBlank()) return
            synchronized(lock) {
                if (entries.size >= MAX_ENTRIES) entries.removeAt(0)
                entries.add(
                    InterpreterRecordEntry(System.currentTimeMillis() - startedAtMs, speaker, korean, foreign),
                )
            }
        }

        fun snapshotEntries(): List<InterpreterRecordEntry> = synchronized(lock) { entries.toList() }

        /** 지금까지 쓴 음성의 재생 길이. */
        fun voiceDurationMs(): Long = writtenBytes * 1_000L / (SAMPLE_RATE_HZ * 2L)
    }

    @Volatile
    private var current: Session? = null

    fun isRecording(): Boolean = current != null

    /**
     * 통역 모드 시작: 새 세션을 열고, 지난 세션이 남아 있으면 먼저 저장합니다.
     * [Context] 는 애플리케이션 컨텍스트로 줄여 보관합니다.
     */
    @Synchronized
    fun start(context: Context, language: InterpreterLanguage) {
        val app = context.applicationContext
        val previous = synchronized(this) { current.also { current = null } }
        if (previous != null) finishSession(previous, "", "", null)

        // 앱이 도중에 죽어 캐시에만 남은 녹음은 메모 폴더로 옮겨 준다(기록 .md 는 없을 수 있음).
        val leftovers = File(app.cacheDir, "interpreter")
            .listFiles()
            ?.filter { it.isFile && it.name.endsWith(".wav") }
            .orEmpty()

        val startedAt = System.currentTimeMillis()
        val base = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date(startedAt))
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startedAt))
        val dir = File(app.cacheDir, "interpreter")
        runCatching { dir.mkdirs() }
        val session = Session(
            context = app,
            language = language,
            startedAtMs = startedAt,
            baseName = base,
            voiceName = "통역_$stamp.wav",
            wav = File(dir, "통역_$stamp.wav"),
        )
        current = session
        startWriter(session)
        session.autosaveJob = scope.launch {
            while (true) {
                delay(AUTOSAVE_INTERVAL_MS)
                runCatching { build(session, final = false, summarize = false) }
                    .onFailure { error -> Log.w(TAG, "통역 자동 저장 실패: ${error.message}") }
            }
        }
        if (leftovers.isNotEmpty()) recover(app, leftovers)
        Log.i(TAG, "통역 녹음·기록 시작 voice=${session.voiceName}")
    }

    /** 앱이 중간에 종료되어 캐시에 남은 녹음을 `Documents/W630_Memos` 로 옮깁니다. */
    private fun recover(context: Context, leftovers: List<File>) {
        scope.launch {
            val store = W630DocumentStore(context)
            leftovers.forEach { file ->
                if (!file.isFile || file.length() <= WavHeader.HEADER_BYTES) {
                    runCatching { file.delete() }
                    return@forEach
                }
                runCatching { store.publishFile(W630Folder.MEMOS, file.name, WAV_MIME, file) }
                    .onSuccess { path ->
                        Log.i(TAG, "이전 통역 녹음 복구 $path")
                        InterpreterMode.notice("이전 통역 녹음을 복구했습니다: $path")
                        runCatching { file.delete() }
                    }
                    .onFailure { error -> Log.w(TAG, "통역 녹음 복구 실패: ${error.message}") }
            }
        }
    }

    /**
     * Live 가 Gemini 로 보내는 16 kHz 모노 PCM16LE 프레임 한 덩어리. 녹음 중이 아니면 아무 일도
     * 하지 않으므로 통역 모드 밖의 세션에는 영향이 없습니다.
     */
    fun onMicPcm(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val session = current ?: return
        // 큐가 찼으면 그 프레임은 버립니다: 마이크 스레드를 세우지 않는 쪽이 낫습니다.
        session.queue.offer(pcm)
    }

    /** 끝난 턴 하나. 화면의 4턴 제한과 달리 세션 전체가 기록됩니다. */
    fun onTurn(turn: InterpreterTurn) {
        val session = current ?: return
        session.addEntry(turn.korean, turn.foreign, turn.speaker)
    }

    /** 통역 중 언어를 바꾸면 같은 세션의 기록에 새 언어를 적습니다(녹음을 끊지 않습니다). */
    fun updateLanguage(language: InterpreterLanguage) {
        current?.language = language
    }

    /**
     * 통역 모드 종료: 남은 음성을 마무리하고 기록·요약을 저장합니다(백그라운드).
     * [liveKorean]·[liveForeign] 은 아직 끝나지 않은 교환으로, 있으면 마지막 턴으로 덧붙입니다.
     */
    fun finish(
        context: Context,
        liveKorean: String = "",
        liveForeign: String = "",
        speaker: InterpreterSpeaker? = null,
    ) {
        val session = synchronized(this) { current.also { current = null } } ?: return
        finishSession(session, liveKorean, liveForeign, speaker)
    }

    /** 📝 요약 저장: 세션은 계속 두고 지금까지의 기록·음성·요약을 지금 저장합니다. */
    fun saveNow(context: Context) {
        val session = current ?: return
        Log.i(TAG, "통역 기록 중간 저장 요청")
        publish(session, final = false)
    }

    // ── 쓰기 스레드 ─────────────────────────────────────────────────────────────

    private fun startWriter(session: Session) {
        val thread = Thread({
            var written = 0L
            var handle: RandomAccessFile? = null
            try {
                val file = RandomAccessFile(session.wav, "rw")
                handle = file
                file.setLength(0)
                file.write(WavHeader.build(0L, SAMPLE_RATE_HZ))
                var sincePatch = 0L
                while (true) {
                    val chunk = session.queue.take()
                    if (chunk.isEmpty()) break
                    file.write(chunk)
                    written += chunk.size
                    sincePatch += chunk.size
                    if (sincePatch >= HEADER_PATCH_BYTES) {
                        sincePatch = 0L
                        file.seek(0)
                        file.write(WavHeader.build(written, SAMPLE_RATE_HZ))
                        file.seek(file.length())
                    }
                }
            } catch (interrupted: InterruptedException) {
                // 정지 요청으로 깨어났습니다: 아래 finally 가 헤더를 마무리합니다.
            } catch (error: Exception) {
                Log.w(TAG, "통역 녹음 쓰기 실패: ${error.javaClass.simpleName} ${error.message}")
            } finally {
                session.writtenBytes = written
                runCatching {
                    handle?.let { file ->
                        runCatching {
                            file.seek(0)
                            file.write(WavHeader.build(written, SAMPLE_RATE_HZ))
                        }
                        file.close()
                    }
                }
            }
        }, "w630-interpreter-voice")
        thread.isDaemon = true
        session.writer = thread
        thread.start()
    }

    private fun finishSession(
        session: Session,
        liveKorean: String,
        liveForeign: String,
        speaker: InterpreterSpeaker?,
    ) {
        if (liveKorean.isNotBlank() || liveForeign.isNotBlank()) {
            session.addEntry(liveKorean, liveForeign, speaker ?: InterpreterSpeaker.ME)
        }
        session.autosaveJob?.cancel()
        session.autosaveJob = null
        if (!session.queue.offer(STOP)) {
            // 큐가 가득 찼습니다: 쓰레드를 깨워 남은 프레임은 포기하고 파일을 닫게 합니다.
            runCatching { session.writer?.interrupt() }
        }
        publish(session, final = true)
    }

    // ── 저장 ───────────────────────────────────────────────────────────────────

    private fun publish(session: Session, final: Boolean) {
        scope.launch {
            runCatching { build(session, final) }.onFailure { error ->
                Log.w(TAG, "통역 기록 저장 실패: ${error.javaClass.simpleName} ${error.message}")
                InterpreterMode.notice("통역 기록 저장 실패: ${error.message ?: "알 수 없는 오류"}")
                toast(session.context, "통역 기록을 저장하지 못했습니다: ${error.message ?: "알 수 없는 오류"}")
            }
        }
    }

    private suspend fun build(session: Session, final: Boolean, summarize: Boolean = true) {
        // 마무리 저장이면 쓰기 스레드가 파일을 닫을 때까지 기다립니다(중간 저장은 그냥 복사).
        if (final) runCatching { session.writer?.join(5_000) }
        val entries = session.snapshotEntries()
        val store = W630DocumentStore(session.context)
        val voice = publishVoice(store, session, final)
        if (entries.isEmpty() && voice == null) {
            Log.i(TAG, "통역 기록이 비어 있어 저장하지 않습니다")
            if (final) runCatching { session.wav.delete() }
            return
        }
        val endedAt = if (final) System.currentTimeMillis() else session.startedAtMs + session.voiceDurationMs()
        val first = InterpreterTranscript.Record(
            language = session.language,
            startedAtMs = session.startedAtMs,
            endedAtMs = endedAt,
            entries = entries,
            voice = voice,
            summary = null,
            decisions = null,
            summaryNote = if (summarize) "요약을 만드는 중입니다."
            else "요약은 통역이 끝나거나 📝 요약 저장을 누를 때 만들어집니다.",
        )
        // 요약이 실패해도 대화와 음성은 남도록, 원문 기록을 먼저 저장합니다.
        val path = runCatching {
            store.replace(
                folder = W630Folder.MEMOS,
                displayName = session.recordName,
                mimeType = MARKDOWN_MIME,
                bytes = InterpreterTranscript.markdown(first).toByteArray(Charsets.UTF_8),
            )
        }.getOrElse { error ->
            Log.w(TAG, "통역 기록 파일 저장 실패: ${error.message}")
            InterpreterMode.notice("통역 기록 저장 실패: ${error.message}")
            return
        }
        Log.i(TAG, "통역 기록 저장 $path turns=${entries.size} final=$final")
        if (!summarize) {
            // 5분 자동 저장: 원문·음성만 새로 쓰고 요약(토큰 사용)은 만들지 않습니다.
            InterpreterMode.notice("통역 기록 자동 저장: $path")
            return
        }
        InterpreterMode.notice("통역 기록 저장: $path")

        val summary = askSummary(session, entries)
        val sections = summary.getOrNull()?.let { InterpreterTranscript.summarySections(it) }
        val second = first.copy(
            summary = sections?.first,
            decisions = sections?.second,
            summaryNote = summary.exceptionOrNull()?.let { InterpreterTranscript.summaryFailureNote(it) },
        )
        val finalPath = runCatching {
            store.replace(
                folder = W630Folder.MEMOS,
                displayName = session.recordName,
                mimeType = MARKDOWN_MIME,
                bytes = InterpreterTranscript.markdown(second).toByteArray(Charsets.UTF_8),
            )
        }.getOrElse { error ->
            Log.w(TAG, "통역 요약 저장 실패: ${error.message}")
            path
        }
        val saved = if (sections?.first?.isNotBlank() == true) {
            "통역 기록·녹음·요약 저장: $finalPath"
        } else {
            "통역 기록·녹음 저장(요약 없음): $finalPath"
        }
        Log.i(TAG, saved)
        InterpreterMode.notice(saved)
        toast(session.context, saved)
        // 앱 캐시의 녹음은 Documents 로 옮겼으니 지웁니다.
        if (final) runCatching { session.wav.delete() }
    }

    /** 녹음이 있으면 `Documents/W630_Memos` 로 옮기고 이름·크기를 돌려줍니다. */
    private fun publishVoice(
        store: W630DocumentStore,
        session: Session,
        final: Boolean,
    ): InterpreterTranscript.Voice? {
        val file = session.wav
        if (!file.isFile || file.length() <= WavHeader.HEADER_BYTES) return null
        val pathLabel = runCatching {
            store.publishFile(W630Folder.MEMOS, session.voiceName, WAV_MIME, file)
        }.getOrElse { error ->
            Log.w(TAG, "통역 녹음 저장 실패: ${error.message}")
            return null
        }
        Log.i(TAG, "통역 녹음 저장 $pathLabel (${file.length()} bytes, final=$final)")
        return InterpreterTranscript.Voice(
            fileName = session.voiceName,
            pathLabel = pathLabel,
            sizeBytes = file.length(),
            durationMs = session.voiceDurationMs(),
        )
    }

    private suspend fun askSummary(
        session: Session,
        entries: List<InterpreterRecordEntry>,
    ): Result<String> {
        if (entries.isEmpty()) return Result.failure(IllegalStateException("기록된 대화가 없습니다"))
        val prompt = InterpreterTranscript.prompt(session.language, entries, SUMMARY_TRANSCRIPT_CHARS)
        return DirectGeminiClient.text(
            context = session.context,
            prompt = prompt,
            systemInstruction = SUMMARY_SYSTEM,
        ).onFailure { error ->
            Log.w(TAG, "통역 요약 실패: ${error.javaClass.simpleName} ${error.message}")
        }
    }

    private fun toast(context: Context, message: String) {
        mainHandler.post {
            runCatching { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
        }
    }
}

/** 16 kHz 모노 PCM16LE 을 담는 44바이트 WAV 헤더. 순수 함수라 단위 테스트로 확인합니다. */
object WavHeader {
    const val HEADER_BYTES = 44

    fun build(
        dataBytes: Long,
        sampleRateHz: Int = InterpreterRecording.SAMPLE_RATE_HZ,
        channels: Int = 1,
        bitsPerSample: Int = 16,
    ): ByteArray {
        val blockAlign = channels * bitsPerSample / 8
        val byteRate = sampleRateHz.toLong() * blockAlign
        val out = ByteArray(HEADER_BYTES)

        fun ascii(offset: Int, value: String) {
            value.forEachIndexed { index, char -> out[offset + index] = char.code.toByte() }
        }

        fun le32(offset: Int, value: Long) {
            out[offset] = (value and 0xFF).toByte()
            out[offset + 1] = ((value shr 8) and 0xFF).toByte()
            out[offset + 2] = ((value shr 16) and 0xFF).toByte()
            out[offset + 3] = ((value shr 24) and 0xFF).toByte()
        }

        fun le16(offset: Int, value: Int) {
            out[offset] = (value and 0xFF).toByte()
            out[offset + 1] = ((value shr 8) and 0xFF).toByte()
        }

        ascii(0, "RIFF")
        le32(4, 36 + dataBytes)
        ascii(8, "WAVE")
        ascii(12, "fmt ")
        le32(16, 16) // fmt 청크 크기
        le16(20, 1) // PCM
        le16(22, channels)
        le32(24, sampleRateHz.toLong())
        le32(28, byteRate)
        le16(32, blockAlign)
        le16(34, bitsPerSample)
        ascii(36, "data")
        le32(40, dataBytes)
        return out
    }
}

/** 기록에 남는 한 턴. [atMs] 는 세션 시작부터 흐른 시간. */
data class InterpreterRecordEntry(
    val atMs: Long,
    val speaker: InterpreterSpeaker,
    val korean: String,
    val foreign: String,
)

/**
 * 통역 기록 .md 문서의 내용과, 그 문서에 넣을 요약 프롬프트. Android 타입을 쓰지 않으므로
 * 단위 테스트로 문장과 구획을 확인합니다.
 */
object InterpreterTranscript {

    /** 저장된 녹음 파일의 요약 정보. */
    data class Voice(
        val fileName: String,
        val pathLabel: String,
        val sizeBytes: Long,
        val durationMs: Long,
    )

    data class Record(
        val language: InterpreterLanguage,
        val startedAtMs: Long,
        val endedAtMs: Long,
        val entries: List<InterpreterRecordEntry>,
        val voice: Voice?,
        val summary: String?,
        val decisions: String?,
        val summaryNote: String?,
    )

    fun markdown(record: Record): String = buildString {
        appendLine("# 🌐 마주보기 통역 기록 · ${stamp(record.startedAtMs)}")
        appendLine()
        appendLine("- 언어: 한국어 ↔ ${record.language.label} (${record.language.nativeName})")
        appendLine("- 일시: ${stamp(record.startedAtMs)} ~ ${stamp(record.endedAtMs)} (${duration(record.endedAtMs - record.startedAtMs)})")
        appendLine("- 대화: ${record.entries.size}턴")
        val voice = record.voice
        if (voice != null) {
            appendLine(
                "- 음성: `${voice.pathLabel}` · 16 kHz 모노 WAV · ${size(voice.sizeBytes)} · ${duration(voice.durationMs)}",
            )
        } else {
            appendLine("- 음성: 없음 (마이크 입력이 기록되지 않았습니다)")
        }
        appendLine()
        appendLine("## 📌 핵심 요약")
        if (record.summary.isNullOrBlank()) {
            appendLine("- ${record.summaryNote ?: "요약이 없습니다."}")
        } else {
            appendLine(record.summary.trim())
        }
        appendLine()
        appendLine("## ✅ 주요 결정·약속·체크사항")
        if (record.decisions.isNullOrBlank()) {
            if (record.summary.isNullOrBlank()) appendLine("- 요약이 없어 정리하지 못했습니다.")
            else appendLine("- 기록에서 확인된 결정·약속이 없습니다.")
        } else {
            appendLine(record.decisions.trim())
        }
        appendLine()
        appendLine("## 💬 전체 대화 원문 및 번역")
        appendLine()
        if (record.entries.isEmpty()) {
            appendLine("(기록된 대화가 없습니다.)")
        }
        record.entries.forEach { entry ->
            val mine = entry.speaker == InterpreterSpeaker.ME
            appendLine("### ${clock(entry.atMs)} · ${if (mine) "나" else "상대방"}")
            appendLine("- **${if (mine) "한국어 원문" else "${record.language.nativeName} 원문"}**: ${oneLine(if (mine) entry.korean else entry.foreign)}")
            appendLine("- **${if (mine) "${record.language.nativeName} 번역" else "한국어 번역"}**: ${oneLine(if (mine) entry.foreign else entry.korean)}")
            appendLine()
        }
    }

    /** Gemini 의 답을 `핵심 요약` 과 `주요 결정` 으로 나눕니다. 표시가 없으면 전체를 요약으로 봅니다. */
    fun summarySections(answer: String): Pair<String, String?> {
        val text = answer.trim()
        if (text.isEmpty()) return "" to null
        val marker = "[결정]"
        val index = text.indexOf(marker)
        if (index < 0) return text.removePrefix("[요약]").trim() to null
        val summary = text.substring(0, index).removePrefix("[요약]").trim()
        val decisions = text.substring(index + marker.length).trim().removePrefix(":").trim()
        return summary to decisions.ifBlank { null }
    }

    /** 요약을 만들지 못했을 때 .md 에 남길 한 줄. */
    fun summaryFailureNote(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            message.contains("API key", ignoreCase = true) ->
                "요약 없음 — 개인 Gemini API 키가 설정되지 않았습니다. 기록과 녹음은 그대로 저장했습니다."
            message.contains("timeout", ignoreCase = true) ||
                message.contains("resolve host", ignoreCase = true) ||
                message.contains("Unable to resolve", ignoreCase = true) ->
                "요약 없음 — 네트워크에 연결하지 못했습니다. 기록과 녹음은 그대로 저장했습니다."
            else -> "요약 없음 — Gemini 요약이 실패했습니다(${message.take(120)}). 기록과 녹음은 그대로 저장했습니다."
        }
    }

    /** 요약 요청 본문: 지시가 잘리지 않도록 지시를 먼저, 기록을 뒤에 둡니다. */
    fun prompt(
        language: InterpreterLanguage,
        entries: List<InterpreterRecordEntry>,
        limitChars: Int = 7_000,
    ): String {
        val body = entries.joinToString("\n") { entry ->
            val mine = entry.speaker == InterpreterSpeaker.ME
            val who = if (mine) "나" else "상대방"
            val pair = if (mine) "${entry.korean} / ${entry.foreign}" else "${entry.foreign} / ${entry.korean}"
            "$who: $pair"
        }
        val fitted = if (body.length <= limitChars) body else "(앞부분 생략)\n" + body.takeLast(limitChars)
        return "다음은 한국어 ↔ ${language.label} 마주보기 통역 대화의 기록입니다. '나'는 한국어로, " +
            "'상대방'은 ${language.label}로 말했고 '/' 뒤가 그 통역입니다.\n" +
            "이 기록에 있는 내용만으로 정리하고, 없는 내용은 만들지 마십시오.\n\n" +
            "정확히 아래 두 표시로만 답하십시오.\n" +
            "[요약]\n" +
            "- (대화의 핵심을 한국어 3~5줄로)\n" +
            "[결정]\n" +
            "- (결정된 일·약속·확인할 일을 짧은 목록으로. 없으면 '- 없음')\n\n" +
            "=== 대화 기록 ===\n$fitted"
    }

    private fun stamp(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))

    /** 세션 안의 시각: 12:03, 한 시간이 넘으면 1:02:03. */
    private fun clock(ms: Long): String {
        val total = (ms / 1_000).coerceAtLeast(0)
        val hours = total / 3_600
        val minutes = (total % 3_600) / 60
        val seconds = total % 60
        return if (hours > 0) String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    private fun duration(ms: Long): String {
        val total = (ms / 1_000).coerceAtLeast(0)
        val hours = total / 3_600
        val minutes = (total % 3_600) / 60
        val seconds = total % 60
        return when {
            hours > 0 -> "${hours}시간 ${minutes}분"
            minutes > 0 -> "${minutes}분 ${seconds}초"
            else -> "${seconds}초"
        }
    }

    private fun size(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "${bytes} B"
    }

    private fun oneLine(text: String): String = text.replace('\n', ' ').replace("\r", " ").trim()
}
