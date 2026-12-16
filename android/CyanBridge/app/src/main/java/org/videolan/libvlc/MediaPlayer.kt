package org.videolan.libvlc

import android.view.Surface
import android.view.SurfaceHolder
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * 제미나이 포켓 v2 — LibVLC [MediaPlayer] 스텁 (실제 네이티브 재생 없음).
 *
 * 안경 라이브 영상 코드가 쓰는 API만 같은 시그니처로 제공합니다. 모든 재생 관련 호출은
 * 무동작이고, 이벤트는 하나도 보내지 않습니다(라이브 미리보기는 "재생되지 않음"으로 남습니다).
 */
class MediaPlayer(vlc: LibVLC) {
    init {
        @Suppress("UNUSED_EXPRESSION")
        vlc
    }

    var media: Media? = null

    /** LibVLC는 release 후에도 객체가 남습니다. 스텁도 같은 규칙으로 봅니다. */
    var isReleased: Boolean = false
        private set

    /** 영상 출력 창(네이티브 없음). */
    val vlcVout: IVLCVout = StubVlcVout()

    fun play(): Boolean = false

    fun pause(): Boolean = false

    fun stop() = Unit

    fun setVolume(volume: Int): Boolean {
        @Suppress("UNUSED_EXPRESSION")
        volume
        return false
    }

    fun setEventListener(listener: EventListener?) {
        @Suppress("UNUSED_EXPRESSION")
        listener
    }

    fun attachViews(videoLayout: VLCVideoLayout, display: Any?, subtitles: Boolean, texture: Boolean) {
        @Suppress("UNUSED_EXPRESSION")
        videoLayout
        @Suppress("UNUSED_EXPRESSION")
        display
        @Suppress("UNUSED_EXPRESSION")
        subtitles
        @Suppress("UNUSED_EXPRESSION")
        texture
    }

    fun detachViews() = Unit

    fun setVideoScale(scale: ScaleType) {
        @Suppress("UNUSED_EXPRESSION")
        scale
    }

    fun setUseOrientationFromBounds(enabled: Boolean) {
        @Suppress("UNUSED_EXPRESSION")
        enabled
    }

    fun updateVideoSurfaces() = Unit

    /** 재생 중인 영상 트랙 — 스텁은 항상 null. */
    val currentVideoTrack: Track? = null

    val audioTracksCount: Int = 0

    fun release() {
        isReleased = true
    }

    /** 화면 비율 맞춤 방식. */
    enum class ScaleType {
        SURFACE_BEST_FIT,
        SURFACE_FIT_SCREEN,
        SURFACE_FILL,
        SURFACE_16_9,
        SURFACE_4_3,
        SURFACE_1_1,
    }

    /** 미디어 트랙(해상도). */
    class Track(val width: Int = 0, val height: Int = 0)

    /** 플레이어 이벤트. 스텁은 이벤트를 보내지 않지만 타입·상수는 그대로 둡니다. */
    class Event(val type: Int = 0, val buffering: Float = 0f, val voutCount: Int = 0) {
        companion object {
            const val MediaChanged = 0x100
            const val Opening = 0x102
            const val Buffering = 0x103
            const val Playing = 0x104
            const val Paused = 0x105
            const val Stopped = 0x106
            const val EndReached = 0x109
            const val EncounteredError = 0x10a
            const val Vout = 0x10c
        }
    }

    fun interface EventListener {
        fun onEvent(event: Event)
    }
}

/** LibVLC의 IVLCVout — Surface/창을 붙이고 떼는 자리. 스텁은 아무 것도 하지 않습니다. */
interface IVLCVout {
    fun setVideoSurface(surface: Surface?, holder: SurfaceHolder?)
    fun setWindowSize(width: Int, height: Int)
    fun attachViews()
    fun detachViews()
}

private class StubVlcVout : IVLCVout {
    override fun setVideoSurface(surface: Surface?, holder: SurfaceHolder?) = Unit
    override fun setWindowSize(width: Int, height: Int) = Unit
    override fun attachViews() = Unit
    override fun detachViews() = Unit
}
