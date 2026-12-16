package org.videolan.libvlc.util

import android.content.Context
import android.widget.FrameLayout

/**
 * 제미나이 포켓 v2 — LibVLC 영상 출력 레이아웃 스텁.
 *
 * 실제 LibVLC AAR은 TextureView를 만들고 네이티브가 그 Surface에 직접 그립니다. 이 에디션에는
 * 안경 라이브 영상 엔진이 없으므로, 코드가 컴파일되도록 빈 레이아웃만 제공합니다.
 *
 * 회전은 원본 AAR도 `View.setRotation(float)`(프레임워크 API)을 그대로 썼으므로 여기서 따로
 * 선언하지 않습니다 — `rotation = -90f` 는 [android.view.View.setRotation] 으로 해석됩니다.
 */
class VLCVideoLayout(context: Context) : FrameLayout(context)
