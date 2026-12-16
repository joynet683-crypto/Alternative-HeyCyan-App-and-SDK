# 제미나이 포켓 (Gemini Pocket) — 폰 + 블루투스 이어폰 에디션

2026-12-16. W630 안경 빌드(v60, 브랜치 `w630-v60`)에서 갈라져 나온 별도 앱입니다.
안경 연결을 전부 배제하고, 폰 카메라와 블루투스 이어폰(마이크·스피커)만으로 P1~P27의
모든 AI 모드를 쓰는 것을 목표로 합니다.

## 정체성

| 항목 | 값 |
| --- | --- |
| applicationId | `com.joynet.geminipocket` (안경 빌드 `com.joynet.w630gemini`와 별도 앱으로 공존 설치) |
| 앱 이름 | 영문 `Gemini Pocket` · 한국어 `제미나이 포켓` (`values/strings.xml`, `values-ko/strings.xml`) |
| versionCode / versionName | `2` / `1.0.1` (v2, 2026-12-16) |
| namespace | `com.fersaiyan.cyanbridge` (그대로 — 클래스 경로·BuildConfig 참조 유지) |
| 서명 | `ci/w630-debug.p12` 고정 디버그 키 (SHA-256 `acd8de4a…3a6295`) |
| 런처 | `com.joynet.geminipocket/.ui.WelcomeActivity` → `.ui.pocket.PocketHomeActivity` |

## 첫 화면: 제미나이 포켓 홈

`.ui.pocket.PocketHomeActivity` (Compose, Material 3)가 런처입니다. 안경 대시보드(기기 스캔·
페어링·안경 배터리·Wi-Fi P2P·핫스팟·갤러리 동기화·"안경 미연결" 경고)는 이 에디션의 진입점에서
사라졌습니다.

- 상단: 오디오 경로 칩 — `🎧 <이어폰 이름> · 이어폰 마이크` 또는 `📱 폰 스피커 · 폰 마이크`
  (`AudioDeviceCallback`으로 이어폰 연결/해제 시 즉시 갱신)
- `▶ Gemini Live 시작` — 바로 Live 세션
- 12가지 AI 모드 타일: AI 비서관 · 초서 & 사색 · 말없는 동행자 · 분실물 기억 · 팩트체크 귓속말 ·
  마주보기 통역(`EXTRA_INTERPRETER`) · 수학·영어 풀이 · 그림 도슨트 · 고등학생 과외 ·
  회의·칠판 요약 · 턴바이턴 길안내 · 개인 기억
- 보관함: `W630_Memos` / `W630_Photos` / `W630_Videos`·`W630_Shorts` 파일 수와 폴더 열기,
  전체 기록(녹음·통역·노트)
- `🔑 Gemini 직접 연결` — API 키·모델·연결 시험 화면

모드 타일은 `AssistantSecretary.setMode()`로 모드를 저장한 뒤 `AppRoute.GEMINI_LIVE` 인텐트에
`EXTRA_AUTO_START`(+ 통역은 `EXTRA_INTERPRETER`)를 붙여 엽니다. 인텐트에는
`MainActivity.EXTRA_POCKET_NO_ROOT`가 함께 실려 `AppNavigator.startWithoutRoot()`로 열리므로,
Live 아래에 안경 대시보드가 깔리지 않고 뒤로 가면 포켓 홈으로 돌아옵니다.

## 폰 카메라 고정

`GeminiLiveVisionController.start()`는 폰 카메라(`startPhoneCameraSource()`)만 시작합니다.
원래의 안경 경로(BLE `0xFD` 썸네일·핫스팟 폴백·Meta DAT 스트림·벤더 라이브 영상)는
`startGlassesVision()`으로 옮겨 두고 아무도 호출하지 않습니다. 이어폰은 통화(SCO) 라우트로
쓰이므로 2.4GHz 간섭도 없습니다.

## 오디오

- 마이크: `GeminiLiveInput.PHONE_HEADSET` — 일반 블루투스 이어폰/헤드셋이 연결되면
  `AudioSessionCoordinator`/`BluetoothCommunicationRoute`가 SCO(또는 Android 12+ 통신 기기)로
  자동 라우팅합니다. 안경 BLE 연결 여부와 무관합니다.
- Live 화면 상단에도 `🎧/📱` 오디오 경로 칩을 두어 세션 중에도 확인할 수 있습니다.

## 크기

- `:llama-runtime`(CMake+NDK: libllama·libmtmd·libggml, ABI당 ≈13MB)을 빌드에서 뺐습니다.
  GGUF 로컬 모델 엔진은 `llama/LlamaRuntimeStub.kt`의 Kotlin 스텁으로 컴파일만 되고
  `load()`가 0을 돌려주어 "엔진 없음"으로 실패합니다(Gemini Live/직접 연결로 대체).
- `settings.gradle.kts`에서 `include(":llama-runtime")`을 주석 처리했고
  `app/build.gradle`의 `implementation project(":llama-runtime")`도 제거했습니다.
- 나머지 덩치(디버그 dex 110MB, libLiteRt·liblitertlm·Meta DAT·Mentra·Oudmon 등
  로컬모델/안경 잔여 스택)는 후속 경량화 대상입니다.

## v2 (2026-12-16) — 미리보기 확대 · 안경 설정 정리 · 벤더 SDK 2차 제거

### 1) Gemini Live 폰 카메라 미리보기 최대 확대

- `activity_gemini_live.xml`: 제목과 `🎧 오디오 경로` 칩을 한 줄로 합치고, 카메라 카드를
  화면 폭 전체(카드 모서리 0dp, 가장자리까지)로 바꿨습니다. 미리보기 박스의 최소 높이는 420dp.
- `GeminiLiveDestination.growCameraPreview()`: 앱이 그려진 뒤 미리보기 높이를 최소값으로 두고
  내용 전체를 다시 재어, 스크롤 뷰포트에서 **남는 세로 공간을 전부** 미리보기에 더합니다.
  그래서 화면이 클수록 미리보기가 커지고, 위(오디오 칩)·아래(전·후면 전환·사진 저장·시작·중지)
  조작은 한 화면에 그대로 남습니다. 박스가 커지면 `TextureView` 크기 변경 콜백이
  `PhoneCameraSource.applyPreviewTransform()`을 다시 돌려 **center-fit**(제미나이에 보내는
  720×1280 프레임 전체가 보이는 화각 일치)이 새 크기에 맞춰 유지됩니다.
- 안경이 보낸 사진 카드(72dp 썸네일)와 `W630GlassesPhotoSaver` 배선은 Live 화면에서 제거.

### 2) 안경 벤더 SDK 2차 제거 (경량화)

빌드에서 완전히 걷어낸 것:

| 대상 | 제거 내용 | 크기 |
| --- | --- | --- |
| LibVLC (EyeVue/TuneBuds/HeyCyan/Mentra 라이브 영상) | `libvlc-cyan-3.7.7.aar`(arm64 `libvlc.so` 5.8MB)와 STL 변환 플러그인 제거. `org.videolan.libvlc.*` 무동작 스텁만 남김 | -5.8MB 네이티브 |
| Meizu MYVU | `devices/meizumyvu`, MYVU 어댑터·UI 컨트롤러, `myvu-upstream` 서브모듈/.gitmodules, CI 서브모듈 단계 | -0.35MB dex |
| MoYoung / W620 | `devices/moyoung`, 어댑터, W620 미디어 동기화·Wi-Fi 자격증명 UI, `moyoung_glasses_sdk` AAR, MoYoung 전용 `protobuf-java` | -0.6MB dex + AAR |

- 제거한 가족은 `AndroidGlassesDevices` 기기표에서 `LegacySdkGlasses`(비활성)로 대체해
  `check(keys == DeviceClass.entries)`를 유지합니다. 기기 연결·자동 페어링·진단·바인드 화면에는
  연결 경로 대신 "이 에디션은 지원하지 않습니다" 안내만 남겼습니다.
- **추가 검증 필요**: LibVLC 스텁은 네이티브를 부르지 않으므로 안경 라이브 미리보기를 누르면
  아무 것도 그려지지 않습니다(크래시 없음). 폰 카메라 Live·12모드·통역·보관함은 영향이 없습니다.

남은 안경/로컬 스택(다음 차수 후보): Meta DAT(`mwdat-*`, 네이티브 ≈3MB), Mentra SDK + lc3 +
QuickJS(≈1MB), HeyCyan/Oudmon `glasses_sdk`(0.44MB, 앱의 45개 파일이 직접 사용), LiteRT/LiteRT-LM
(≈20MB, 로컬 모델 엔진).

### 3) W630 안경 카메라 설정 정리

- `Gemini 직접 연결` 화면에서 **👁 안경 시야 모드**(실시간 영상/말할 때마다) 섹션과
  **안경 연결 시에도 폰 카메라로 보기** 토글, 안경 연결 상태 문구를 제거했습니다.
  남은 것은 `폰 카메라 Live` 스위치와 폰 카메라 기준 설명입니다.
- Live 화면 상태 표시의 `👁 안경 시야` → `👁 시야`, 시작 대화상자의 "안경 이미지" → "카메라 영상".
- API 키·Live 모델(`Gemini 3.8 Live`)·통역 자동 저장·무발화 절전·개인 기억·음성 길안내·요리 안내·
  12모드·보관함 설정은 그대로 둡니다.

## 빌드

`ci/build-w630-apk.sh` 그대로: `Build W630 debug APK` 워크플로가 `main` 푸시에서 실행되고
`android/CyanBridge/app/build/outputs/apk/debug/*.apk`를 아티팩트로 올립니다(14일 보관).
스크립트의 13종 민감 권한 금지 검사와 고정 인증서 지문 대조는 이 에디션에도 그대로 적용됩니다.
