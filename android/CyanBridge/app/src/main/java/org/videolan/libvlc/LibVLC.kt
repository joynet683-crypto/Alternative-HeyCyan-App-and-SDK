package org.videolan.libvlc

import android.content.Context
import android.net.Uri

/**
 * 제미나이 포켓 v2 (2026-12-16) — LibVLC **스텁**.
 *
 * 이 에디션은 폰 카메라(Camera2)만 쓰므로 안경 라이브 영상(RTSP/RTMP → LibVLC) 경로를 실행하지 않습니다.
 * 안경 벤더 라이브 엔진(libvlc-cyan 3.7.7 AAR, arm64 libvlc.so 5.8MB)을 빌드에서 걷어내면서,
 * 그 라이브 영상 코드(EyeVue/TuneBuds/HeyCyan/Mentra 라이브 미리보기)가 **컴파일만** 되도록
 * LibVLC 공개 API와 같은 패키지·시그니처의 무동작 스텁을 둡니다.
 *
 * 원칙:
 * - 네이티브를 부르지 않고, 예외를 던지지 않습니다. (예전 LibVLC는 네이티브 로드 실패 시
 *   System.exit(1)로 프로세스를 죽였습니다 — 스텁은 그런 일을 하지 않습니다.)
 * - 재생/중지/릴리스는 모두 무동작이고 상태는 "재생되지 않음"으로만 남습니다.
 * - 안경 라이브 미리보기를 누르면 화면만 비어 있고 폰 기능(폰 카메라 Live·Gemini Live·모드)은
 *   전혀 영향을 받지 않습니다.
 */
class LibVLC(context: Context, options: List<String> = emptyList()) {
    init {
        @Suppress("UNUSED_EXPRESSION")
        context
        @Suppress("UNUSED_EXPRESSION")
        options
    }

    /** 폰트 캐시 생성 — 스텁은 할 일이 없어 false(만들지 못함)를 돌려줍니다. */
    fun buildFontCache(): Boolean = false

    fun release() = Unit

    companion object {
        const val VERSION = "3.7.7-stub"
    }
}

/** LibVLC 미디어(RTSP/RTMP 주소). 옵션은 기록만 하고 쓰지 않습니다. */
class Media(vlc: LibVLC, uri: Uri) {
    init {
        @Suppress("UNUSED_EXPRESSION")
        vlc
        @Suppress("UNUSED_EXPRESSION")
        uri
    }

    fun addOption(option: String): Boolean {
        @Suppress("UNUSED_EXPRESSION")
        option
        return false
    }

    fun release() = Unit
}
