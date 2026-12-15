package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * P22: 안경이 보낸 스틸은 Gemini로 보내는 성공 여부와 상관없이 폰 갤러리에 남긴다.
 *
 * v54 실기에서 `🖼 N장`은 올라가는데 폰 어디에도 사진이 없었습니다 — 안경 스틸은
 * [GeminiLiveFrameArchive](메모리 링 버퍼)에만 들어가고 `Pictures/W630_Photos`에는 저장되지
 * 않았고, 저장 버튼은 폰 카메라 카드 안에 있어 안경 Live 에서는 보이지 않았습니다.
 *
 * 이제 스틸을 받는 즉시(자동 발화 스틸·안경 버튼 사진·썸네일 재요청 모두) 이 객체가
 * `Pictures/W630_Photos/W630_glasses_<날짜_시각_밀리초>.jpg`로 저장하고, Live 화면은
 * [latest]를 구독해 방금 받은 사진을 72dp 썸네일로 바로 보여 준다.
 *
 * 저장은 IO 스레드에서 하므로 BLE 수신·Gemini 전송 경로를 기다리게 하지 않는다.
 */
object W630GlassesPhotoSaver {
    /** The newest still the glasses delivered in this process, for the Live screen's preview. */
    data class Still(val jpeg: ByteArray, val atMs: Long, val savedPath: String?)

    private const val TAG = "W630GlassesPhoto"

    /** Same-millisecond collisions and a refused first name get a numbered retry, not a lost photo. */
    private const val MAX_ATTEMPTS = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _latest = MutableStateFlow<Still?>(null)

    /** 방금 안경이 보낸 사진(저장 경로가 채워지면 갱신된다). Live 화면 썸네일이 구독한다. */
    val latest: StateFlow<Still?> = _latest.asStateFlow()

    private val lock = Any()
    private var lastSavedName: String? = null

    /**
     * Keeps [jpeg] in `Pictures/W630_Photos` without blocking the caller. The preview state is set
     * immediately (so the screen shows the photo at once) and updated with the path once written.
     */
    fun saveAsync(context: Context, jpeg: ByteArray, atMs: Long = System.currentTimeMillis()) {
        if (jpeg.isEmpty()) return
        val appContext = context.applicationContext
        _latest.value = Still(jpeg, atMs, null)
        scope.launch {
            val path = save(appContext, jpeg, atMs)
            // A newer still may have arrived while this one was written; only then keep its state.
            val current = _latest.value
            if (current == null || current.atMs <= atMs) _latest.value = Still(jpeg, atMs, path)
        }
    }

    /** Writes one still and returns the path shown to the user, or null when every attempt failed. */
    fun save(context: Context, jpeg: ByteArray, atMs: Long = System.currentTimeMillis()): String? {
        if (jpeg.isEmpty()) return null
        val store = W630DocumentStore(context.applicationContext)
        var lastError: Throwable? = null
        for (attempt in 0 until MAX_ATTEMPTS) {
            val name = nameFor(atMs, attempt)
            val written = runCatching {
                store.write(W630Folder.PHOTOS, name, "image/jpeg", jpeg)
            }
            written.getOrNull()?.let { path ->
                synchronized(lock) { lastSavedName = name }
                Log.i(TAG, "Glasses still saved: $path (${jpeg.size} bytes)")
                return path
            }
            lastError = written.exceptionOrNull()
            Log.w(TAG, "Glasses still save attempt ${attempt + 1} failed: ${lastError?.message}", lastError)
        }
        return null
    }

    /** `W630_glasses_20261215_223001_123.jpg`, with `_2`/`_3` when the same millisecond repeats. */
    private fun nameFor(atMs: Long, attempt: Int): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(atMs))
        val base = "W630_glasses_$stamp"
        return if (attempt == 0) "$base.jpg" else "${base}_${attempt + 1}.jpg"
    }

    /** The last file name this process wrote (diagnostics only). */
    fun lastSavedFileName(): String? = synchronized(lock) { lastSavedName }
}
