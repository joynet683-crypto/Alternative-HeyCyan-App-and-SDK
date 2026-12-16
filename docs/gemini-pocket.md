# 제미나이 포켓 (Gemini Pocket) — 폰 + 블루투스 이어폰 에디션

2026-12-16. W630 안경 빌드(v60, 브랜치 `w630-v60`)에서 갈라져 나온 별도 앱입니다.
안경 연결을 전부 배제하고, 폰 카메라와 블루투스 이어폰(마이크·스피커)만으로 P1~P27의
모든 AI 모드를 쓰는 것을 목표로 합니다.

## 정체성

| 항목 | 값 |
| --- | --- |
| applicationId | `com.joynet.geminipocket` (안경 빌드 `com.joynet.w630gemini`와 별도 앱으로 공존 설치) |
| 앱 이름 | 영문 `Gemini Pocket` · 한국어 `제미나이 포켓` (`values/strings.xml`, `values-ko/strings.xml`) |
| versionCode / versionName | `3` / `1.0.2` (v3, 2026-12-16) |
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
- 11가지 AI 모드 타일: AI 비서관 · 초서 & 사색 · 말없는 동행자 · 팩트체크 귓속말 ·
  마주보기 통역(`EXTRA_INTERPRETER`) · 수학·영어 풀이 · 그림 도슨트 · 고등학생 과외 ·
  회의·칠판 요약 · 턴바이턴 길안내 · 개인 기억 (v3에서 분실물 기억 제거)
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
  아무 것도 그려지지 않습니다(크래시 없음). 폰 카메라 Live·11모드·통역·보관함은 영향이 없습니다.

남은 안경/로컬 스택(다음 차수 후보): Meta DAT(`mwdat-*`, 네이티브 ≈3MB), Mentra SDK + lc3 +
QuickJS(≈1MB), HeyCyan/Oudmon `glasses_sdk`(0.44MB, 앱의 45개 파일이 직접 사용), LiteRT/LiteRT-LM
(≈20MB, 로컬 모델 엔진).

### 3) W630 안경 카메라 설정 정리

- `Gemini 직접 연결` 화면에서 **👁 안경 시야 모드**(실시간 영상/말할 때마다) 섹션과
  **안경 연결 시에도 폰 카메라로 보기** 토글, 안경 연결 상태 문구를 제거했습니다.
  남은 것은 `폰 카메라 Live` 스위치와 폰 카메라 기준 설명입니다.
- Live 화면 상태 표시의 `👁 안경 시야` → `👁 시야`, 시작 대화상자의 "안경 이미지" → "카메라 영상".
- API 키·Live 모델(`Gemini 3.8 Live`)·통역 자동 저장·무발화 절전·개인 기억·음성 길안내·요리 안내·
  11모드·보관함 설정은 그대로 둡니다. (v2 당시 12모드였고 v3에서 분실물 기억을 빼 11모드가 됐습니다.)

## v3 (2026-12-16) — 시스템 바 인셋·하단 고정 독·모드 패널 수정 · 분실물 기억 제거 · 보관함 개수/디자인 개선

### 1) 상·하단 가림(Edge-to-Edge) 완전 해결

- `GeminiLiveDestination`의 Compose 루트를 `WindowInsets.safeDrawing` 안쪽으로 패딩해 상태바·내비게이션 바(3버튼·제스처 모두)·컷아웃에 헤더나 버튼이 겹치지 않습니다.
- `activity_gemini_live.xml`을 **① 고정 헤더(제목 줄 + 🎧 오디오 경로 두 줄) ② 가중치 ScrollView 본문 ③ 모드 패널 ComposeView(과외·회의일 때만) ④ 고정 하단 독** 으로 재구성했습니다. `Start`/`Stop`, `전·후면 전환`, `사진 저장`, 모드별 액션(🎧 용어/팩트·📚 문제 풀이·🎨 도슨트·🎓 과외·📝 회의 요약)이 스크롤 밖 하단 독에 있어 어떤 모드에서도 화면 안에서 바로 누를 수 있습니다.
- `growCameraPreview()`는 v2의 고정 420dp 최소값·부분 높이 합산 대신, 헤더·모드 패널·하단 독을 뺀 **실제 ScrollView 높이**에서 본문 위 패딩과 여백만 빼 미리보기 높이를 계산합니다(최소 200dp). 패널·독 높이가 바뀔 때마다 `OnLayoutChangeListener`로 다시 계산하고, 720×1280 프레임의 center-fit 화각 일치는 그대로입니다.
- 상단 텔레메트리(`⏱ 00:05 · 🖼 0장`)는 헤더 첫 줄 오른쪽에 자리를 비워 겹치지 않게 하고, 위치·시선 고정 칩은 헤더 아래 미리보기 위쪽에 배치했습니다.
- `PocketHomeActivity`는 `statusBarsPadding()`·`navigationBarsPadding()`을 유지합니다. `GeminiDirectDestination`·`W630HelpDestination`은 Material3 `Scaffold`/`TopAppBar` 인셋을 쓰고, 전체 기록(`RecordingsScreen`)은 `WindowInsets.safeDrawing` Scaffold 그대로입니다.

### 2) 분실물 기억 제거 (12모드 → 11모드)

- 포켓 홈의 `분실물 기억` 타일, `GeminiLiveTools`의 `save_item_location`·`find_item_location` 도구와 선언, `AssistantToolRunner` 처리부, `AssistantPrompt`/초서 프롬프트의 위치 기억 규칙, `W630MemoFilter`의 `🔍 분실물` 칩, 도움말의 분실물·열쇠 위치 안내를 제거하고 `ItemLocationTracker.kt`를 삭제했습니다.
- 예전 prefs/도구 호출에 남은 `LOST_ITEM`·`ITEM_LOCATION`·`분실물 기억` 등의 id/이름은 `AssistantMode.fromId()`가 `DEFAULT`(기본 모드)로 안전하게 폴백합니다.
- 포켓 홈 문구는 `11가지 AI 모드`로 맞췄습니다.

### 3) 보관함 폴더별 파일 개수

- `W630DocumentStore.files()`가 ① `MediaStore.Files`(+ 사진은 `MediaStore.Images`, 영상은 `MediaStore.Video` 컬렉션) ② 공용 폴더(`Documents/W630_Memos`, `Pictures/W630_Photos`, `Movies/W630_Videos`·`W630_Shorts`, `Documents/W630_Shorts`) 직접 탐색 ③ 앱 외부 저장소 fallback 폴더를 모두 합쳐 중복 없이 셉니다. `RELATIVE_PATH LIKE`가 기기에서 걸리지 않으면 전체 행을 받아 Kotlin에서 판별합니다.
- `PocketHomeActivity`는 `onCreate`·`onResume`마다 IO 스레드에서 개수를 다시 세어 상태에 반영하고, 보관함 요약 줄과 **각 카드 안(`N개`)** 에 표시합니다. 사진 저장 후 Live에서 돌아오면 즉시 늘어난 개수가 보입니다.
- 보관함의 `메모·과외·통역`·`사진`·`영상·쇼츠` 카드는 외부 파일 앱 호출 대신 `GeminiDirectDestination`의 해당 폴더 목록 다이얼로그(`EXTRA_OPEN_FOLDER`)를 바로 열어 앱 안에서 파일 열기·공유·삭제를 할 수 있습니다.

### 4) 포켓 홈 디자인 정리

- AI 모드 2열 카드와 보관함 카드 행에 `IntrinsicSize.Min`·`fillMaxHeight()`를 적용해 같은 행의 카드가 항상 같은 높이입니다. 제목 13sp·패딩 12dp로 줄여 `턴바이턴 길안내` 같은 제목이 잘리지 않고, `고등학생 과외` 부제는 `펜 표시 해설 · 학습 패널`로 다듬었습니다.
- `🔑 Gemini 직접 연결` 제목은 12sp로 줄여 온전히 들어가고, `🎧 오디오 경로` 카드와 같은 높이로 정렬됩니다.

### v3 빌드 기록

- run [49740708959](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49740708959) **success** (빌드 스텝 07:06:39Z → 07:14:17Z, 7분 38초), 코드 `5ad9d6fb`, versionCode **3**, versionName **1.0.2**.
- APK `downloads/gemini-pocket/app-debug-v3.apk`, **152,653,673 bytes (145.6 MB)**, SHA256 `de64b52733126e6308b953df06603793734b6eb9727cb0b7283ec255a1cc4e1d`.
- `python3 work/pocket-verify.py` **PASS**: 패키지 `com.joynet.geminipocket`, versionCode 3 / versionName 1.0.2, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**, 권한 31개·**민감 권한 0건**, 네이티브 31개 24.7MB(llama·vlc 0개), 시크릿 prefs 4/4 제외, DEX `11가지 AI 모드`·`PocketHomeActivity`·`pocket_no_root` 등 확인. `aapt2`: `application-label:'Gemini Pocket'`, `application-label-ko:'제미나이 포켓'`, `launchable-activity: …ui.pocket.PocketHomeActivity`, 컴파일된 `activity_gemini_live.xml`에 고정 헤더·ScrollView·ComposeView·하단 독 구조 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-30T07:14:17Z**. 직전 run 49739581087은 `W630HelpDestination` 문자열 연결 `+` 누락으로 컴파일 실패(`5ad9d6fb`에서 수정).

## v4 (2026-12-16) — Live 카메라 미리보기 크기 복원(폭 꽉 채움) · 마주보기 통역 줄간격

성종님이 v3를 실기 확인한 뒤 "제미나이 포켓앱내 미리보기 다시 작아짐 적당한 크기로 재 수정해줘요", 이어 "마주보기 통역 기능에서 줄간격 적당하게 조정해줘요 현재 너무 붙어있음"이라고 요청했습니다. v3의 가림 방지 구조(시스템 바 인셋·고정 하단 독·모드 패널)는 그대로 두고 크기와 읽기 편의만 손봤습니다.

### 1) 미리보기가 작아진 원인

v3는 미리보기 박스 높이를 `스크롤 뷰포트 − 본문 위 패딩 − 8dp`로 계산했습니다. 그런데 v60(P27)부터 `PhoneCameraLive.applyPreviewTransform()`이 제미나이에 보내는 **720×1280 프레임 전체**를 잘림 없이 그리는 **center-fit**이라, 박스 높이가 `폭 × 16/9`보다 작아지는 만큼 그림이 통째로 작아지고 좌우에 어두운 여백이 생깁니다. 실기(412dp 폭)에서 v3 박스는 약 600dp(그림 폭 약 350dp = 화면의 85%)였고, 과외·회의 패널이 뜨면 박스가 300dp대로 줄어 그림 폭이 약 180dp(43%)까지 쪼그라들었습니다. v2가 크게 보였던 것은 당시 center-**crop**이라 프레임을 잘라내고 폭을 꽉 채웠기 때문입니다.

### 2) v4 미리보기 크기 계산 (`GeminiLiveDestination.growCameraPreview()`)

- 높이 = **미리보기 폭 × 프레임 세로/가로 비율**. 비율은 새로 추가한 `PhoneCameraSource.previewAspectRatio`(720×1280 → 16/9 ≈ 1.78, 카메라가 4:3 등 다른 크기를 고르면 그 비율)을 씁니다. 즉 박스가 정확히 그림 비율이 되어 9:16 영상이 한 픽셀도 잘리지 않고 **화면 폭을 100%** 채웁니다(412dp 폭 실기 기준 약 733dp).
- 최소 460dp, 가로 화면처럼 창이 더 낮을 때만 창 높이를 상한·바닥으로 씁니다. 카메라가 실제 프레임 크기를 보고하면 높이를 한 번 더 계산합니다(`onStatus` → `growCameraPreview()`).
- 박스가 뷰포트보다 커질 수 있지만 미리보기는 스크롤 본문 안에 있어, 아래쪽 상태 문구·통역/숏츠/길안내/레시피/모드 버튼은 스크롤로 내려 보면 됩니다. **v3의 고정 헤더·모드 패널·고정 하단 독은 그대로**라 `Start`/`Stop`·`전·후면 전환`·`사진 저장`·모드 액션은 어떤 모드에서도 화면 안에 있고 가려지지 않습니다. 프레임 전체가 그려지므로 화면 = 제미나이 인식 화각 1:1도 유지됩니다.
- `activity_gemini_live.xml`의 미리보기 기본 높이는 320dp → 480dp(첫 측정 전 임시값).

### 3) 마주보기 통역 줄간격 (`InterpreterOverlay.kt`)

- 지금 말(30sp) `lineHeight` **42sp**(1.4배), 지난 교환(16sp) **23sp**, 안내 문구(15sp) **23sp**, 라벨 **16sp** 로 행간을 지정했습니다(기본 폰트 행간 ≈1.2배에서 늘림).
- 지난 교환 사이 여백 6dp → **10dp**, 라벨과 본문 사이 8dp → **10dp**, 패널 세로 패딩 12dp → **16dp**. 본문 `Text` 는 `fillMaxWidth()` 로 폭을 고정해 줄바꿈·가운데 정렬이 일정합니다.

### v4 빌드 기록

- run [49820985261](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49820985261) **success** (빌드 스텝 14:34:22Z → 14:40:32Z, 6분 10초), 코드 `d21fc832`, versionCode **4**, versionName **1.0.3**.
- APK `downloads/gemini-pocket/app-debug-v4.apk`, **152,653,669 bytes (145.6 MB)**, SHA256 `15ff4cf5196b055c86e4e62834184abe33581c6f5c8852ece3ca08852c890b6c`.
- `python3 work/pocket-verify.py` **PASS**: 패키지 `com.joynet.geminipocket`, versionCode 4 / versionName 1.0.3, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**, 권한 31개·**민감 권한 0건**, 네이티브 31개 24.7MB(llama·vlc 0개), 백업 제외 7/14·시크릿 prefs 4/4, DEX `11가지 AI 모드`·`PocketHomeActivity`·`pocket_no_root` 등 확인. 컴파일된 `res/layout/activity_gemini_live.xml`에서 미리보기 `FrameLayout` 높이 **480.000000dip**, 헤더·ScrollView·ComposeView·하단 독 구조 유지 확인. DEX 에 v4 코드(`previewAspectRatio`·`PREVIEW_FRAME_RATIO`·`growCameraPreview`·`PaneContent`) 존재 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-30T14:40:36Z**.
- 실기 미검증: ① Live 시작 시 미리보기가 화면 폭을 꽉 채우는지(과외/회의 패널을 켰을 때도 같은 크기인지) ② 미리보기 아래 상태 문구가 스크롤로 잘 내려가는지, 하단 독이 그대로 눌리는지 ③ 마주보기 통역에서 여러 줄 문장의 행간이 읽기 편한지.

## 빌드

`ci/build-w630-apk.sh` 그대로: `Build W630 debug APK` 워크플로가 `main` 푸시에서 실행되고
`android/CyanBridge/app/build/outputs/apk/debug/*.apk`를 아티팩트로 올립니다(14일 보관).
스크립트의 13종 민감 권한 금지 검사와 고정 인증서 지문 대조는 이 에디션에도 그대로 적용됩니다.
