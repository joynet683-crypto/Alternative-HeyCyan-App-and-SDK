package org.videolan.libvlc.util

import android.content.Context
import android.widget.FrameLayout

/**
 * 제미나이 포켓 v2 — LibVLC 영상 출력 레이아웃 스텁.
 *
 * 실제 LibVLC AAR은 TextureView를 만들고 네이티브가 그 Surface에 직접 그립니다. 이 에디션에는
 * 안경 라이브 영상 엔진이 없으므로, 코드가 컴파일되도록 검은 빈 레이아웃만 제공합니다.
 */
class VLCVideoLayout(context: Context) : FrameLayout(context) {
    /** 벤더 앱이 쓰는 90도 회전 값 — 스텁은 화면을 돌리지 않습니다. */
    var rotation: Float = 0f
}
