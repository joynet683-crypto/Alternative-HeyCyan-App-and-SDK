# 제미나이 포켓 (Gemini Pocket) — 폰 + 블루투스 이어폰 에디션

2026-12-16. W630 안경 빌드(v60, 브랜치 `w630-v60`)에서 갈라져 나온 별도 앱입니다.
안경 연결을 전부 배제하고, 폰 카메라와 블루투스 이어폰(마이크·스피커)만으로 P1~P27의
모든 AI 모드를 쓰는 것을 목표로 합니다.

## 정체성

| 항목 | 값 |
| --- | --- |
| applicationId | `com.joynet.geminipocket` (안경 빌드 `com.joynet.w630gemini`와 별도 앱으로 공존 설치) |
| 앱 이름 | 영문 `Gemini Pocket` · 한국어 `제미나이 포켓` (`values/strings.xml`, `values-ko/strings.xml`) |
| versionCode / versionName | `12` / `1.0.11` (v12, 2026-12-18) |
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
- 17가지 AI 모드 타일(v5): AI 비서관 · 초서 & 사색 · 말없는 동행자 · 팩트체크 귓속말 ·
  마주보기 통역(`EXTRA_INTERPRETER`) · 수학·영어 풀이 · 그림 도슨트 · 고등학생 과외 ·
  회의·칠판 요약 · 턴바이턴 길안내 · 개인 기억 (v3에서 분실물 기억 제거) ·
  화면 공유 코치 · 영어·면접 코치 · 5분 복습 라디오 · 해외 메뉴판·주문 · 텍스트·표 복사 · 가전·차량 진단 (v5) ·
  동시통역 듣기(`EXTRA_LISTEN`, v10) — 합계 18가지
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
- **🌐 마주보기 통역(v6 → v7 → v8 → v9)**: 이 모드에서만 통신(SCO) 라우트를 놓고 **폰 내장 마이크**로 듣고,
  내 번역은 **폰 스피커**, 상대 번역은 **A2DP 이어폰**으로 나눠 보냅니다. v7부터 폰 스피커 출력은
  OS 통화 스피커폰 경로(`MODE_IN_COMMUNICATION` + `setCommunicationDevice(TYPE_BUILTIN_SPEAKER)`)로
  강제하므로 A2DP 이어폰이 붙어 있어도 이어폰으로 새지 않습니다. v8부터는 **화자가 확정되기 전의
  번역 오디오를 모아 두었다가**(`InterpreterAudioHold`) 화자가 정해지는 즉시 그 방향으로 내보내므로,
  상대 영어의 한국어 번역이 폰 스피커로 새지 않고 처음부터 이어폰으로만 나갑니다. v9는 그 대기 상한을
  **600ms → 2.5초(240KB)**로 늘리고, 이어폰 덩어리에서 **스피커 꼬리를 기다리지 않고 스피커폰 경로를 즉시
  해제**하며 이어폰 트랙이 폰 스피커로 잡히면 경로를 다시 겁니다. 아래 v6·v7·v8·v9 절 참고.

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

## v5 (2026-12-17) — 6모드 추가(화면 공유·영어면접·복습라디오·메뉴판·텍스트복사·가전진단) · 시험 오답 스캔/모의고사 PDF · API 과금 가드레일 · 홈 위젯 · 자동 모드 연결/TOP3/커스텀 모드 · 연속 촬영·녹음 요약

성종님이 2026-12-17에 일곱 번에 나눠 요청한 기능을 모두 한 버전으로 묶었습니다. 홈은 **17가지 AI 모드**가
되었고, 그중 6개가 이번에 새로 붙었습니다(나머지 요청은 모드가 아닌 도구·화면·위젯입니다).

### 1) 📺 화면 공유 코치 (`ScreenShareCoach`, `ScreenShareCoachService`)

- 카메라 대신 폰 화면 자체(인강·유튜브·PDF 문제집·차트)를 Gemini의 눈으로 씁니다. Live 화면의
  `📺 화면 공유 코치 시작`(또는 홈 타일·위젯)을 누르면 시스템 화면 공유 승인 창
  (`MediaProjectionManager.createScreenCaptureIntent()`)이 뜨고, 승인 결과가 곧바로 포그라운드 서비스로 갑니다.
- **Android 14+ 순서 준수**: `mediaProjection|microphone` 타입으로 `startForeground`(중지 버튼 달린 알림)를 먼저
  띄운 뒤 `getMediaProjection()`을 부르고, `MediaProjection.Callback`을 등록합니다. 종료 시
  `ImageReader.close()` → `VirtualDisplay.release()` → `MediaProjection.stop()` → `stopForeground`를 한 번만 수행합니다.
  `SYSTEM_ALERT_WINDOW` 오버레이는 쓰지 않습니다.
- 캡처는 `ImageReader(RGBA_8888)`, 화면을 **폭 540px**로 축소 미러링하고 **0.7초 간격**으로 JPEG(품질 55)을 만들어
  `GeminiLiveVisionController.onScreenFrame()` → `client.sendContextFrame()`(`realtimeInput.video`)으로 보냅니다.
  프레임 게이트는 화면 공유용 3초(평소)·1초(말할 때) 간격을 씁니다.
- **백그라운드 예외**: 화면 공유 중에는 `stopVision()`·`pause()`가 세션을 멈추지 않아, 사용자가 강의 앱·PDF 뷰어로
  넘어가도 이어폰으로 코칭이 계속됩니다. Live 세션이 끝나거나 화면을 닫으면 공유도 함께 해제됩니다.
  서비스는 30초 동안 붙은 Live 세션이 없으면 스스로 종료합니다.

### 2) 🎙️ 영어·면접 스피킹 코치 (`AssistantMode.SPEAKING_COACH`)

- 영어 프리토킹 파트너 + 대입/취업 모의면접 면접관. 사용자 발화를 듣고 영어로 대화를 이어가며, "고쳐 줘"·
  어색한 표현에는 ① 원문 인용 ② 더 자연스러운 원어민 표현 ③ 이유 한 줄 ④ 예문 순서로 짧게 교정합니다.
  모의면접은 한 번에 질문 하나 → 좋았던 점 · STAR 보완점 · 모범 답변 뼈대 순서로 피드백합니다.
- `save_speaking_note` 도구 → `Documents/W630_Memos/SpeakingNotes/<날짜>.md`(하루 한 파일, `## [HH:mm:ss] 표현 · <문구>`
  아래 내가 한 말·더 자연스러운 표현·왜·예문). Live 화면 하단 독의 `📌 방금 교정한 표현 저장` 버튼으로 원터치 저장.
- 카메라를 쓰지 않는 음성 전용 모드입니다(프레임 소스 시작 안 함, 미리보기 카드 숨김).

### 3) 🛡️ API 과금 가드레일 (`LiveCostGuard`, `PocketLiveNotifications`)

- Live 상단 텔레메트리가 `⏱ 12:30 · 🖼 12 · ≈₩41`로 바뀌어 **경과 시간 + 보낸 프레임 + 추정 요금**을 한눈에 보여 줍니다.
  추정은 Gemini Live API 공개 단가(오디오 입력 $3/1M, 오디오 출력 $12/1M, 영상 입력 $3/1M 토큰)와 초당 32토큰·
  프레임당 258토큰 가정으로 계산하며, 화면에는 항상 `≈`(추정)로 표시합니다.
- **세션 시간 제한**(`Gemini 직접 연결` 설정): `10분 알림`(기본, 10분에 화면 칩·토스트·알림으로 한 번) /
  `15분 자동 종료`(14분부터 카운트다운, 15분에 세션 자체 종료) / `무제한`.
- **무발화 자동 절전은 그대로**(끔·3·5분)이고, 종료 시 🔋 안내 문구가 상태줄·토스트로 명확히 나옵니다.
- **백그라운드 가드**: 카메라·음성 모드에서 화면을 나가면 `⏹ 중지` 버튼이 있는 진행 알림을 띄우고, 설정한
  `📴 백그라운드 자동 종료`(끔/3/5분, 기본 5분) 뒤 세션을 끊습니다. 알림의 중지는 화면의 중지와 동일하게 동작합니다.
  화면 공유 코치는 이 규칙에서 제외됩니다.

### 4) 📱 홈 위젯 「제미나이 포켓 빠른 실행」 (`PocketWidgetProvider`)

- 4×2 Material 카드(`widget_gemini_pocket.xml`, `pocket_widget_info.xml`)에 `▶ Live` · `🌐 통역` · `🎓 과외` ·
  `📺 화면 공유` 네 버튼. 각 버튼은 `PendingIntent`로 `PocketHomeActivity`를 열고 `EXTRA_WIDGET_ACTION`을 실어
  해당 모드로 Live를 바로 시작합니다. 제목을 누르면 포켓 홈만 열립니다.

### 5) 📄 시험지 통째 스캔 · 🧪 내 오답 5문항 미니 모의고사 (`ExamScan`, `ExamMock`)

- 🎓 과외 모드의 Study Panel에 `📄 오답 스캔`·`🧪 5문항 모의고사` 칩을 추가했습니다. `[EXAM_SCAN]` 요청을 받으면
  Gemini가 페이지에서 **틀렸거나 체크된 문제만** 골라 `save_exam_scan`으로 넘기고, 앱은
  `Documents/W630_Memos/ExamNotes/<날짜>.md`에 기록하면서 각 문제를 🎓 과외 노트(`TutorNotebookStore`, kind `오답코칭`)에도
  쌓습니다(3/7/14일 복습·📻 복습 라디오와 같은 저장소).
- `🧪`는 쌓인 오답에서 5문항(오늘 복습 대상 우선 → 오답 태그 있는 것 → 최신)을 뽑아 **문제지와 정답·해설을 분리한 PDF**를
  Android `PdfDocument`로 만듭니다(A4, 문항당 답란, 새 페이지에서 정답·해설). `Documents/W630_Memos/ExamMocks/mock_<시각>.pdf`에
  저장하고 캐시 사본을 FileProvider로 공유 시트에 넘깁니다. 설정 화면의 `🧪 내 오답 5문항 모의고사 PDF` 버튼으로도 만들 수 있습니다.

### 6) 📻 5분 복습 라디오 (`AssistantMode.REVIEW_RADIO`, `ReviewRadio`)

- 실행하면 `TutorNotebookStore`의 오늘 복습 대상(+3/+7/+14일)·오답, `SpeakingNotes`의 최근 교정 표현,
  🧠 개인 기억의 최근 메모를 모아 **시작 프롬프트**로 넣고, 3~5분짜리 라디오를 3~4개 구간으로 진행하며
  구간 사이에 말 퀴즈를 냅니다. 카메라 없이 이어폰만으로 동작하고, 기록이 없으면 오늘 복습할 주제를 한 가지 묻습니다.

### 7) 🍽️ 해외 메뉴판·주문 (`AssistantMode.MENU_ORDER`, `MenuOrderCard`)

- 외국어 메뉴판을 비추면 메뉴 이름(현지어+한국어 뜻)·한 줄 설명·가격·**알레르기 위험**(표기·재료상 분명한 것만)을
  한국어로 읽어 주고, 한 번에 3~5개만 다룹니다.
- "이거 2개랑 물 하나 주문해 줘" → `show_order_card` 도구가 **현지어 주문 문장(30sp 큰 글씨)·한글 발음·한국어 뜻·
  메뉴·알레르기 제외 요청**을 전면 카드로 띄우고, 같은 문장을 음성으로 읽습니다. 카드의 `📤 직원에게 보여 주기`(공유 시트)·
  `📋 복사`로 바로 건네줄 수 있습니다. Live 하단 독의 `🍽️ 주문 카드` 버튼으로 다시 띄웁니다.

### 8) 📋 텍스트·표 복사 (`AssistantMode.TEXT_COPY`, `ClipboardCopy`)

- 칠판 시간표·손글씨 메모·책 속 표를 비추고 `📋 지금 화면 복사`(또는 "복사해 줘")라고 하면, 표는 **마크다운 표**,
  글은 줄바꿈만 잡은 텍스트로 정리해 `copy_to_clipboard` 도구로 `ClipboardManager`에 넣습니다. 읽기 어려운 글자는 `(?)`로
  표시하고, 복사 뒤 `📋 시간표 · 12줄 · 84자 복사됨` 칩을 8초간 보여 줍니다. "메모에도 저장"이라고 하면 `W630_Memos`에도 남깁니다.

### 9) 🔧 가전·차량 진단 (`AssistantMode.APPLIANCE_FIX`)

- 보일러·세탁기·에어컨 에러코드(E4·CH05·4E·UE 등), 자동차 계기판 경고등을 비추면 **안전 조치 먼저**(가스·CO·연기·감전,
  주행 중 경고등은 정차 우선) → 기기·코드 의미 → 지금 바로 할 **1~2단계 체크리스트** → A/S 전 준비물(모델명·구입 시기·
  코드가 뜬 상황·해 본 조치) 순서로 2~3문장씩 안내합니다. 직접 분해·수리는 지시하지 않습니다.

### 10) 🤖 말로 모드 자동 연결 (`SpecializedModePrompts.autoRouterInstruction`)

- 홈 최상단 `🤖 말로 모드 자동 연결` 버튼. Live가 이 라우터 지시와 함께 시작해, "영어 면접 연습하자"·"메뉴판 읽어 줘"·
  "에러코드 봐 줘" 같은 말을 들으면 `set_assistant_mode` 도구로 해당 모드(영어면접·메뉴판·가전진단·복습라디오·텍스트복사·
  과외·회의·도슨트·초서·동행자·귓속말·통역)로 즉시 전환하고 "○○ 모드로 전환합니다" 한 문장만 말합니다. 화면 공유가
  필요할 때는 📺 버튼을 한 번 누르라고 안내합니다.

### 11) ⭐ TOP 3 상단 고정 · ➕ 나만의 커스텀 모드 (`PocketModePins`)

- 모드 타일 오른쪽 `☆/⭐`를 누르면 홈 최상단 `⭐ 자주 쓰는 모드`에 큰 카드로 고정됩니다(최대 3개, SharedPreferences 저장,
  초과 시 안내). 고정 카드는 1탭으로 그 모드를 시작합니다.
- `➕ 나만의 커스텀 모드 만들기`: 이모지·모드 이름·AI 역할/프롬프트를 적어 저장하고, 타일을 누르면 그 프롬프트를
  첫 지시로 Live가 시작합니다. `✏️`로 수정, 편집 시트의 `삭제`로 지웁니다(핀도 함께 정리).

### 12) 📚 연속 다중 촬영 → 한 번에 통째 요약 (`BatchScan`)

- Live 화면 `📸 연속 촬영 (n/10)`으로 지금 카메라 프레임을 최대 10장까지 버퍼에 모으고, `📚 n장 한 번에 요약`을 누르면
  모인 이미지를 **한 번의 멀티이미지 요청**으로 보내 목차별 정리·꼭 외울 것·놓치기 쉬운 포인트를 받아
  `Documents/W630_Memos/BatchNotes/<날짜>.md`에 저장하고 공유 시트를 띄웁니다.

### 13) 🎙️ 녹음 파일 요약 (`AudioImport`)

- 홈 `🎙️ 녹음 파일 요약` → 시스템 파일 선택기(`ActivityResultContracts.OpenDocument`, `audio/*`)로 `.m4a/.mp3/.wav`를 고르면
  **권한 없이** content URI를 읽어(최대 18MB) `DirectGeminiClient.analyzeAudio()`의 `inlineData`로 Gemini에 보내고,
  한 줄 요약·핵심 요약·결정사항·할 일·다시 들을 구간을 `Documents/W630_Memos/AudioNotes/<날짜>_<시각>_<이름>.md`로 저장합니다.
  개인 Gemini API 키(직접 연결)가 필요하며, 결과는 토스트와 공유 시트로 바로 확인할 수 있습니다.

### 14) 🎨 UI/UX 리디자인 — 전문 디자이너 관점 정리 (2026-12-17)

성종님 지시: "어수선하게 보이게 하지 말고 전문디자이너 관점에서 화면 사용자 편의성 고려 최적화 설계해줘요".
기능은 그대로 두고 **시선 흐름·위계·여백**만 다시 잡았습니다.

- **홈 (`PocketHomeUi.kt` 신설, `PocketHomeActivity.kt`는 Activity만)**
  - 헤더: `제미나이 포켓`(22sp) + 우측 `🔑 설정`·`❓ 도움말` 원형 아이콘, 그 아래 **1줄 슬림 상태**(`🎧 … · 이어폰 마이크`).
  - **히어로 액션 1개**: `🤖 말로 바로 시작`(19sp, 살짝 밝은 서피스 + 1dp 액센트 테두리) → 바로 아래 1:1 보조 버튼
    `▶ 일반 Live` | `📺 화면 공유`.
  - **⭐ 내 즐겨찾기**: 3열 고정 카드(76dp, 이모지+이름 1줄). 고정 해제는 **길게 누르기**(`detectTapGestures(onLongPress)`).
  - **17개 모드 어수선함 제거**: `전체(17)` · `📚 학습·시험(5)` · `🌐 통역·여행(3)` · `💼 업무·생활(9)` · `⭐ 내 모드`
    가로 스크롤 필터 탭으로 나누고, 카드는 **톤온톤 서피스 + 1dp 테두리 + 16dp 라운딩 + 12dp 간격 + 92dp 고정 높이**로 통일.
    카드 안은 이모지 1개 · 굵은 제목 1줄 · 옅은 부제 1줄(`maxLines=1, Ellipsis`)뿐이고, ⭐는 고정된 모드에만 40% 투명도로
    아주 옅게 표시합니다(고정은 길게 누르기).
  - **하단 빠른 도구 3열**: `🎙️ 녹음 요약` · `🧪 모의고사 PDF` · `📁 보관함(개수)`. 보관함 카드·폴더 바로가기·Audio/Direct 카드는
    이 3열과 헤더 아이콘으로 흡수해 화면 길이를 크게 줄였습니다.
  - 모드 수 표기는 `POCKET_MODE_COUNT_LABEL = "17가지 AI 모드"` 한 상수로 모아 홈·검증·문서가 같은 값을 봅니다.
- **Live 화면 (`activity_gemini_live.xml`)**
  - 헤더: 제목 18sp + `🎧 오디오 경로`를 **배경 없는 11sp 1줄**(2dp 여백)로 낮춰 제목·상태·텔레메트리가 한 덩어리로 읽히게 했습니다.
  - 하단 독 버튼을 **아이콘 + 한 단어**로 통일: `▶ 시작` / `⏹ 중지`, `🔄 전환` / `📸 저장`, `🌐 통역`, `🎬 숏츠`,
    `🧭 길안내`, `🍳 레시피`, `📖 모드`, `📺 화면 공유`, `📸 연속 촬영` / `📚 요약`, 모드별 `🎧 용어`·`📚 풀이`·`🎨 도슨트`·`🎓 과외`·
    `📝 회의`·`📌 저장`·`🍽️ 주문`·`📋 복사`. 화면 공유 버튼은 `📺 화면 공유` ↔ `⏹ 화면 공유 중지`로 상태를 그대로 보여 줍니다.
- **검증 보강**: 컴파일된 매니페스트는 `foregroundServiceType`을 숫자 플래그(`0xA0` = mediaProjection|microphone)로,
  컴파일된 레이아웃은 id를 숫자로 남기므로, `pocket-verify.py`가 서비스 요소의 플래그를 파싱하고 새 버튼은
  화면 문구(한글)로 확인하도록 고쳤습니다(AXML 프린터가 이모지를 대체문자로 풀기 때문).

### v5 빌드 기록

- run [50004609473](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50004609473) **success**
  (2026-12-17T07:52:26Z 시작, 7분 58초), 코드 `d4418920`, versionCode **5**, versionName **1.0.4**.
- APK `downloads/gemini-pocket/app-debug-v5.apk`, **153,051,288 bytes (146.0 MB)**,
  SHA256 `f52a0791b919ff1d0f61e060bb0e793dbd7b1ca8f034407b773f35816eeaae6f`.
- `python3 work/pocket-verify.py downloads/gemini-pocket/app-debug-v5.apk` **PASS**: 패키지 `com.joynet.geminipocket`,
  versionCode 5 / versionName 1.0.4, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**,
  권한 32개(**민감 권한 0건**, 신규는 `FOREGROUND_SERVICE_MEDIA_PROJECTION` 하나), 네이티브 31개 24.7MB(llama·vlc 0개),
  백업 제외 7/14·시크릿 prefs 4/4, **v5 매니페스트 5/5**(ScreenShareCoachService `foregroundServiceType=0xA0`,
  위젯 리시버, appwidget), **위젯 리소스 2/2**, **Live 레이아웃 버튼 문구 7/7**, 32종 DEX 문자열 전부 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T08:00:15Z**.
- 빌드 실패 이력: run 49999095209(`RESULT_OK` 미해결·문자열 템플릿 `$TIME_ALERT_10분`), run 50000201537
  (Kotlin **중첩 블록 주석** — 문서 주석 안의 `audio/*`가 주석을 닫아 버림), run 50001544890(누락 파일
  AudioImport/BatchScan/PocketModePins + 중복 `menuOrderCardRequest`). 세 번 모두 고쳐 최종 성공.
- **실기 미검증**: ① 홈 리디자인(히어로·필터 탭·즐겨찾기 3열·빠른 도구)이 실제 화면에서 정렬·잘림 없이 보이는지
  ② ⭐ 길게 누르기·➕ 커스텀 모드 저장/수정/삭제 ③ 화면 공유 승인→코칭→백그라운드 유지→중지
  ④ 위젯 4버튼 1탭 실행 ⑤ 오답 스캔→모의고사 PDF 공유 ⑥ 연속 촬영 요약·녹음 요약(개인 API 키 필요)
  ⑦ 과금 가드레일 10분 알림/15분 자동 종료/백그라운드 자동 종료.

## v6 (2026-12-17) — 🌐 마주보기 통역 양방향 분리 입출력 (내 번역 → 폰 스피커 · 상대 번역 → 이어폰)

성종님이 2026-12-17 18:42~18:43 음성 통화에서 제보했습니다: "이어폰을 낀 상태에서 통역 모드를 실행했는데,
내가 한국말로 말하면 번역된 영어가 상대방이 들을 수 있게 휴대폰 스피커로 나가야 하는데 지금은 내 이어폰으로
들려버린다". 이어서 채팅으로 정확한 시나리오를 확정했습니다: **"상대방이 말한 영어는 내 폰을 이용하여 듣고
내 이어폰에 들을수 있게 해줘요"** — 즉 상대의 영어는 폰 마이크로 듣고, 그 한국어 번역은 내 이어폰으로.

### 1) v5까지 이어폰으로만 나간 이유

- Live 세션은 `AudioSessionRequest.Conversation(COMMUNICATION_BLUETOOTH_PREFERRED)`로 열려
  `AudioManager.mode = MODE_IN_COMMUNICATION` + `setCommunicationDevice(이어폰 SCO)`를 잡고, 모든 출력을
  `AudioTrack(USAGE_VOICE_COMMUNICATION)` **하나**로 내보냈습니다. 통신 사용량 트랙은 통신 장치(이어폰)로
  고정되므로 `setPreferredDevice(스피커)`를 걸어도 삼성 등 대부분 단말이 무시합니다.
- 같은 이유로 레코더(`VOICE_COMMUNICATION`)도 통신 장치인 **이어폰 마이크**로 붙어, 탁자 건너편 상대 목소리를
  폰 마이크로 듣기 어려웠습니다.

### 2) v6 구조

- **통역 중에는 통신(SCO) 라우트를 놓습니다** — `GeminiLiveAudioIo.configureAudioRoute()`가 통역 모드에서
  `AudioSessionHandle.leaveRoute()`를 불러 통신 장치·SCO·통신 모드를 되돌리고, 통역이 끝나면 같은 세션 요청으로
  다시 잡습니다. SCO 재협상 지연도 없어집니다.
- **입력(상대의 영어)**: `AudioRecord(VOICE_COMMUNICATION)` + `setPreferredDevice(TYPE_BUILTIN_MIC)`.
  `InterpreterMode.phoneMicFirstOutput`(🎤 폰 마이크 우선, 기본 켜짐)일 때 적용합니다.
- **출력 분리**: `USAGE_MEDIA`/`CONTENT_TYPE_SPEECH` 트랙 두 개를 만들어 `setPreferredDevice`로 방향을 나눕니다.
  - 내가 말한 한국어의 번역(`InterpreterSpeaker.ME`) → **`TYPE_BUILTIN_SPEAKER`** (상대가 듣는다)
  - 상대가 말한 외국어의 번역(`InterpreterSpeaker.PARTNER`) → **블루투스 A2DP 이어폰**(없으면 폰 스피커).
    A2DP는 SCO보다 음질이 좋고 모드 전환이 없습니다. A2DP가 없는 SCO 전용 헤드셋은 이 경로에서 쓰지 않습니다.
- **화자 판별 타이밍**: Live 첫 오디오 덩어리가 입력 전사보다 먼저 오거나 `speaker`가 아직 null일 수 있어,
  **확실히 PARTNER일 때만** 이어폰으로 보내고 그 외(ME·모름)는 폰 스피커로 보냅니다(`InterpreterOutputRouting`).
  화자는 입력 전사의 문자(한글/외국어)로 정해지고 모델 턴이 끝나면 초기화됩니다.
- **에코 방지**: 폰 스피커로 내 번역이 나는 동안만 폰 마이크를 막습니다(`speakerEchoGate`, 꼬리 400ms,
  바지인 차단). 스피커 소리가 폰 마이크로 되들어가 다시 번역되는 고리를 막기 위한 것으로, 이어폰 출력에는 걸지 않습니다.
- **출력 칩**(통역 화면 조작 막대): `🔊 내 번역→스피커 · 상대→🎧`(AUTO) → `🔊 모두 폰 스피커` → `🎧 모두 이어폰`.
  누를 때마다 바뀌고 고른 값은 다음 통역에도 기억됩니다(이어폰이 없으면 AUTO 칩은 `🔊 내 번역 → 폰 스피커`).
- **통역 시작·종료 훅**: `InterpreterMode.audioRouteListener`가 마이크를 새 경로로 다시 엽니다
  (`GeminiLiveClient.restartAudioInput()`). 음성 명령·화면 버튼·위젯 어느 경로로 통역을 켜도 같은 훅을 탑니다.
- **회귀 방지**: 일반 Live와 나머지 17개 모드는 지금까지처럼 통신 라우트(SCO/이어폰)와 이어폰 마이크를 그대로
  씁니다. 민감 권한 0건, `w630-v60` 브랜치 보존, v5의 기능·UI/UX 디자인 그대로.
- 순수 함수 `InterpreterOutputRouting`은 단위 테스트(`InterpreterOutputRoutingTest`)로 고정했습니다.

### v6 빌드 기록

- run [50024839924](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50024839924) **success**
  (빌드 스텝 2026-12-17T09:51:03Z → 09:56:58Z, 5분 55초), 코드 `e7b3ce37`, versionCode **6**, versionName **1.0.5**.
- APK `downloads/gemini-pocket/app-debug-v6.apk`, **153,067,672 bytes (146.0 MB)**,
  SHA256 `3bd0c0292f8f1cea54cec0252f6db6fd15db62f5047fea376e40db4478395501`.
- `python3 work/pocket-verify.py downloads/gemini-pocket/app-debug-v6.apk` **PASS**: 패키지 `com.joynet.geminipocket`,
  versionCode 6 / versionName 1.0.5, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**,
  권한 32개(**민감 권한 0건**), 네이티브 31개 24.7MB(llama·vlc 0개), 백업 제외 7/14·시크릿 prefs 4/4,
  v5 매니페스트 5/5·위젯 리소스 2/2·Live 레이아웃 버튼 문구 7/7 유지, DEX 문자열 32종 + **v6 10종**
  (`내 번역 → 폰 스피커`·`내 번역→스피커`·`모두 폰 스피커`·`모두 이어폰`·`InterpreterOutputRouting`·
  `InterpreterOutputRoute`·`speakerEchoGate`·`interpreterTrack`·`outputRouteOutput`·`setHeadsetConnected`) 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T09:56:58Z**.
- **실기 미검증**: ① 이어폰을 낀 채 통역 → 내 한국어가 폰 스피커 영어로 나가고, 상대 영어가 이어폰 한국어로
  들어오는지 ② 폰 마이크가 탁자 건너편 목소리를 잡는지 ③ 이어폰이 A2DP 출력으로 잡히는지(일부 단말은 SCO만
  노출 → 이때는 상대 번역도 폰 스피커로 나온다) ④ 스피커 재생 중 내 목소리가 잘리지 않는지
  ⑤ 출력 칩 3단계 전환이 다음 통역에도 유지되는지.

## v7 (2026-12-17) — 🌐 통역 폰 스피커를 OS 통화 스피커폰 경로로 강제 (v6 실기 "내말 번역이 여전히 이어폰으로 들림")

성종님이 v6 실기 테스트 후 제보했습니다: **"내말 번역이 여전히 이어폰으로 들림"**. v6은 스피커 트랙을
`USAGE_MEDIA` + `setPreferredDevice(TYPE_BUILTIN_SPEAKER)` 로 만들었지만, 블루투스 A2DP 이어폰이 붙은
삼성 갤럭시(One UI)에서는 OS(`AudioPolicyManager`)가 `setPreferredDevice` 를 무시하고 A2DP 로 보내 버립니다.
폰 스피커로 **100% 확실하게** 내보내려면 OS 의 **통화 스피커폰 경로**를 써야 합니다.

### 1) 폰 스피커 덩어리 (`InterpreterOutputDevice.SPEAKER`) — `engageSpeakerphone()`

- `audioManager.mode = MODE_IN_COMMUNICATION` → Android 12+(API 31+)은
  `availableCommunicationDevices` 에서 `TYPE_BUILTIN_SPEAKER` 를 찾아 `setCommunicationDevice(speaker)`.
  이전 선택(이어폰 SCO 등)이 남아 있거나 OS 가 스피커 덩어리를 다른 장치로 보냈으면(`routedDevice` 확인)
  `clearCommunicationDevice()` 후 다시 지정합니다.
- 레거시·보조: `@Suppress("DEPRECATION") isSpeakerphoneOn = true`.
- 폰 스피커 트랙은 **`USAGE_VOICE_COMMUNICATION` + `CONTENT_TYPE_SPEECH`** 로 만들고 `setPreferredDevice(스피커)` 도
  함께 겁니다. `MODE_IN_COMMUNICATION` 이면 통화 우선권을 쥔 앱의 통신 장치 선택이 최우선이라, 이 경로는
  통화 중 스피커폰을 켠 것과 같아 이어폰으로 새지 않습니다.
- **블루투스 SCO 는 절대 잡지 않습니다** — 통신 장치에 들어가는 것은 오직 `TYPE_BUILTIN_SPEAKER` 입니다.
- 통신 장치를 바꾼 직후 오디오 플링거가 경로를 옮기는 시간만큼(40ms) 그 덩어리에서만 기다려 첫 음절을 잃지 않습니다.
  전화 통화 중(`MODE_IN_CALL`)이면 이 경로를 건드리지 않습니다.

### 2) 상대 번역 덩어리 (`InterpreterOutputDevice.EARPHONE`)

- `USAGE_MEDIA` 트랙 + `setPreferredDevice(A2DP 이어폰)` 은 v6 그대로입니다(A2DP 미디어 경로는 통신 모드·통신 장치와 무관).
- 스피커폰 해제는 **폰 스피커 버퍼가 다 나간 뒤**에 합니다: `speakerEchoGate.playbackEndsAt()` + 120ms
  뒤에 `isSpeakerphoneOn = false` · `clearCommunicationDevice()` · `mode = MODE_NORMAL`(직전 모드로 복원).
  즉시 풀면 마지막 0.3초가 이어폰으로 튀기 때문입니다. `idlePlayback()` · `interruptPlayback()`(버퍼 폐기) ·
  통역 종료(`restartAudioInput` → `releaseInterpreterSpeaker()`) · 세션 종료에서도 원상복구합니다.

### 3) 마이크(폰 내장 유지)

- `startPhoneInput()` 은 통역(폰 마이크 우선)일 때 **`VOICE_RECOGNITION`** 으로 열고
  `setPreferredDevice(TYPE_BUILTIN_MIC)` 를 겁니다(통화 모드가 잠깐 켜져도 이어폰 마이크로 안 끌려가게).
  통역 중에는 `AudioSessionHandle.leaveRoute()` 로 SCO/헤드셋 통신 라우트를 잡지 않은 상태를 유지합니다.

### 4) 화자 판별·로그

- `InterpreterOutputRouting` 그대로: 확실히 `PARTNER` 이고 이어폰이 있을 때만 이어폰, `ME`/`null`(첫 덩어리가
  전사보다 먼저 오는 경우)은 폰 스피커. v7은 이 기본값이 실제로 폰 스피커로 나가도록 만든 것이 핵심입니다.
- 실제 적용 경로를 로그에 남깁니다: `Interpreter speaker route engaged → mode=3,comm=BUILTIN_SPEAKER,set=true speakerphone=true`,
  덩어리마다 `Interpreter SPEAKER audio routed=BUILTIN_SPEAKER mode=3 commDevice=BUILTIN_SPEAKER speakerphone=true`
  (바뀔 때만). `routedDevice` 가 스피커가 아니면 다음 덩어리에서 자동으로 다시 잡습니다.

### 5) 권한·회귀

- `setSpeakerphoneOn`/`setMode` 는 **일반 권한 `MODIFY_AUDIO_SETTINGS`** 가 필요해 매니페스트에 추가했습니다
  (설치 시 자동 허용, 민감 권한 13종에는 없음). 이 권한이 없으면 `setSpeakerphoneOn` 이 조용히 무시됩니다.
- 민감 권한 0건, `w630-v60` 브랜치 보존, v5·v6 기능과 UI/UX 그대로. 순수 함수 `InterpreterOutputRouting` 단위 테스트 유지.

### v7 빌드 기록

- run [50037197316](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50037197316) **success**
  (2026-12-17T10:59:53Z → 11:06:15Z, 6분 21초), 코드 `c716c19d`, versionCode **7**, versionName **1.0.6**.
- APK `downloads/gemini-pocket/app-debug-v7.apk`, **153,084,044 bytes (146.0 MB)**,
  SHA256 `eeb10652ebabebc416a22246c37163d7a91b40a1f79920d31945002d28a449ab`.
- `python3 work/pocket-verify.py downloads/gemini-pocket/app-debug-v7.apk` **PASS**: 패키지 `com.joynet.geminipocket`,
  versionCode 7 / versionName 1.0.6, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**,
  `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개(**민감 권한 0건**), 네이티브 31개 24.7MB(llama·vlc 0개),
  백업 제외 7/14·시크릿 prefs 4/4, v5 매니페스트 5/5(`foregroundServiceType=0xA0`)·위젯 리소스 2/2·
  Live 레이아웃 버튼 문구 7/7 유지, DEX 문자열 v5 32종 + v6 10종 + **v7 12종**
  (`engageSpeakerphone`·`releaseSpeakerphone`·`releaseSpeakerphoneAfterTail`·`releaseInterpreterSpeaker`·
  `communicationSpeakerDevice`·`getAvailableCommunicationDevices`·`setCommunicationDevice`·
  `clearCommunicationDevice`·`isSpeakerphoneOn`·`Interpreter speaker route engaged`·` audio routed=`·
  `BUILTIN_SPEAKER`) 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T11:06:14Z**.
- **실기 미검증**: ① 이어폰을 낀 채 통역 → 내 한국어의 외국어 번역이 폰 스피커로, 상대 외국어의 한국어 번역이
  이어폰으로 나뉘는지 ② 스피커 재생 중 반대편 목소리가 되들어가 재번역되지 않는지 ③ 통역을 끄면 일반 모드의
  이어폰 마이크·SCO 라우트로 정상 복귀하는지 ④ 통화와 겹칠 때 이 경로를 건드리지 않는지.
  참고: 폰 스피커 출력이 통화 사용량(`USAGE_VOICE_COMMUNICATION`)이라 볼륨은 미디어가 아니라 **통화 볼륨**을 따릅니다.

## v8 (2026-12-17) — 🌐 통역 화자 확정 대기 버퍼 (v7 실기 "외국어(영어)로 말하는 것이 이어폰으로 안 들리고 휴대폰 스피커로 바로 나옴")

성종님이 v7 실기 테스트 후 제보했습니다: **"외국어(영어)로 말하는 것이 이어폰으로 안 들리고 휴대폰
스피커로 바로 나옴"**. 원인은 화자 판별의 **타이밍**이었습니다.

1. `InterpreterMode.onTurnComplete()` 가 매 턴 끝에 `outputSpeakerOutput = null` 로 초기화합니다(다음 발화의
   입력 전사가 화자를 다시 정할 때까지 기본값).
2. Gemini Live 서버는 번역 음성(`audio/pcm`)을 먼저 스트리밍하고 `inputTranscription` 은 그보다 수백 ms 늦게
   보냅니다.
3. 그래서 상대가 영어로 말한 턴에서도 **첫 오디오 청크 시점에는 `speaker == null`** 이고,
   `InterpreterOutputRouting.device(AUTO, null, headsetConnected = true)` 가 `SPEAKER` 로 판정해
   `engageSpeakerphone()` 이 켜졌습니다. 뒤늦게 `PARTNER` 가 확정되어도 이미 스피커폰이 켜진 상태라
   문장 대부분이 폰 스피커로 나갔습니다.

### 1) 화자 확정 대기 버퍼 — `InterpreterAudioHold`(순수 Kotlin, 단위 테스트)

- `AUTO` + 이어폰 연결 + 화자 미확정(`InterpreterOutputRouting.waitsForSpeaker`)이면 번역 덩어리를 즉시
  재생하지 않고 버퍼에 모읍니다. **첫 덩어리를 붙잡은 시각**을 기록하고, **최대 600ms** 까지만 기다립니다
  (24kHz PCM16 600ms ≈ 28.8KB, 64KB 안전 상한을 넘으면 시간을 기다리지 않고 내보냅니다).
- 화자가 `ME`/`PARTNER` 로 확정되는 즉시(`InterpreterMode.onTranscript` →
  `InterpreterMode.audioHoldListener.onSpeakerResolved`) 모아 둔 덩어리를 들어온 순서 그대로, 확정된 방향으로
  한꺼번에 내보냅니다. 그래서 `PARTNER` 턴은 `engageSpeakerphone()` 이 **한 번도 호출되지 않고** 처음부터
  끝까지 `earphoneTrack`(`USAGE_MEDIA` + A2DP)으로만 나갑니다.
- 600ms 가 지나도 화자를 모르면 안전 폴백으로 내보냅니다(`Reason.TIMEOUT`). 턴이 끝났는데 버퍼가 남아 있으면
  `turns.snapshot().speaker` 또는 폰 스피커로 내보내고 비웁니다(`Reason.TURN_COMPLETE`, 서비스·화면 콜백이
  메인 스레드라 오디오 IO 코루틴에서 처리). `interruptPlayback()`·`stopPlayback()`·`InterpreterMode.deactivate()`
  에서는 남은 버퍼를 재생하지 않고 폐기합니다.
- 통역 트랙 쓰기는 `interpreterWriteLock` 으로 직렬화합니다(소켓 콜백 스레드와 600ms 타이머가 동시에 쓸 수 있음).
  버퍼에 담은 덩어리의 `onWritten`(출력 오디오 미터) 콜백은 flush 때 그대로 씁니다.
- 로그: `Interpreter audio held until the speaker is known bytes=… chunks=… held=…`,
  `Interpreter pending audio flush reason=SPEAKER_RESOLVED|TIMEOUT|TURN_COMPLETE chunks=… bytes=… speaker=…`,
  `Interpreter pending audio discarded reason=INTERRUPTED|STOPPED|DEACTIVATED …`.

### 2) 스피커폰 해제·턴 전환 보강 — `releaseSpeakerphoneForEarphone()`

- 이어폰(PARTNER) 덩어리를 내보내기 전에, 이전 `ME` 턴의 `speakerEchoGate.playbackEndsAt()` 가 **이미 지났으면**
  기다리지 않고 즉시 `releaseSpeakerphone()` — `MODE_NORMAL` + `clearCommunicationDevice()` +
  `isSpeakerphoneOn = false`. 아직 폰 스피커 버퍼·울림 꼬리가 남았을 때만 v7 의
  `releaseSpeakerphoneAfterTail()`(끝난 뒤 + 120ms)로 풉니다.

### 3) 그대로 유지한 것

- v5~v7 기능과 UI/UX, `ME` → 폰 스피커 강제 출력(통화 스피커폰 경로), 폰 내장 마이크 `VOICE_RECOGNITION`,
  출력 칩 3단계(AUTO → 모두 폰 스피커 → 모두 이어폰), `speakerEchoGate`, 민감 권한 0건, `w630-v60` 브랜치.
- 순수 Kotlin 판단은 단위 테스트로 검증합니다: `InterpreterOutputRoutingTest`(방향·폴백·칩 순환) +
  `InterpreterAudioHoldTest`(순서·600ms 경계·바이트 상한·새 대기 타이머 리셋·폐기 이유·동시 hold/drain 무손실·
  `waitsForSpeaker` 판단). CI 는 `assembleDebug` 만 돌리므로 이 테스트는 CI 단계에서 실행되지는 않습니다.
  버퍼 로직은 Kotlin 컴파일러로 따로 컴파일해 같은 항목을 직접 실행해 확인했습니다(전 항목 통과).

### v8 빌드 기록

- 1차 빌드 run [50057411565](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50057411565) 은
  구문 오류(`} val`, 문장 경계 줄바꿈 누락)로 실패해 `ed7b22c5` 로 고쳤습니다.
- 최종 run [50058963203](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50058963203) **success**
  (2026-12-17T13:01:51Z → 13:08:16Z, 6분 25초), 코드 `ed7b22c5`, versionCode **8**, versionName **1.0.7**.
- APK `downloads/gemini-pocket/app-debug-v8.apk`, **153,100,432 bytes (146.0 MB)**,
  SHA256 `aa9e362262451c606261912394cf80879fc4854b2e0b819c516b5fbb5d53b6a8`.
- `python3 work/pocket-verify.py downloads/gemini-pocket/app-debug-v8.apk` **PASS**: 패키지 `com.joynet.geminipocket`,
  versionCode 8 / versionName 1.0.7, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**,
  `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개(**민감 권한 0건**), 네이티브 31개 24.7MB(llama·vlc 0개),
  백업 제외 7/14·시크릿 prefs 4/4, v5 매니페스트 5/5(`foregroundServiceType=0xA0`)·위젯 리소스 2/2·
  Live 레이아웃 버튼 문구 7/7 유지, DEX 문자열 v5 32종 + v6 10종 + v7 12종 + **v8 11종**
  (`InterpreterAudioHold`·`waitsForSpeaker`·`pendingInterpreterAudio`·`flushPendingInterpreter`·
  `discardPendingInterpreter`·대기/flush/폐기 로그 3종·`onSpeakerResolved`·`audioHoldListener`·
  `releaseSpeakerphoneForEarphone`) 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T13:08:08Z**.
- **실기 미검증**: ① 이어폰을 낀 채 상대가 영어로 말할 때 한국어 번역이 **처음부터 이어폰으로만** 들리는지
  ② 내가 한국어로 말할 때는 그대로 폰 스피커로 나가는지 ③ 화자가 늦게 잡히는 발화에서 0.6초 이내 지연만
  생기고 문장이 잘리거나 순서가 뒤바뀌지 않는지 ④ 인터럽트·통역 종료 뒤에 남은 번역이 뒤늦게 나오지 않는지.

## v9 (2026-12-17) — 🌐 통역 대기 상한 2.5초 + 이어폰 전환 시 스피커폰 즉시 해제·라우팅 복구 (v8 실기 "이어폰으로 안들리고 바로 폰 스피커로 들림")

성종님이 v8 실기 테스트 후 제보했습니다: **"이어폰으로 안들리고 바로 폰 스피커로 들림"**(상대방 영어의
한국어 번역이 이어폰이 아니라 폰 스피커로 나옴). 화면 자막은 "정상으로 뜬거 같아요" — 화자 판별
자체는 맞게 되고 있었습니다. 원인은 두 가지 타이밍입니다.

1. `InterpreterAudioHold` 의 안전 상한 **600ms** 가 짧았습니다. Gemini Live 의
   `inputAudioTranscription`/`outputAudioTranscription` 은 번역 오디오가 시작된 뒤 **0.7~1.5초**에
   도착하는 경우가 흔합니다. 그러면 600ms 가 지나는 순간 `Reason.TIMEOUT` 폴백이 `SPEAKER` 로 나가
   `engageSpeakerphone()` 이 켜지고, 폰 스피커 경로가 살아 있는 동안 이어폰 트랙까지 폰 스피커로
   끌려갔습니다.
2. v8 `releaseSpeakerphoneForEarphone()` 은 `speakerEchoGate.playbackEndsAt()` 가 지나지 않았다는
   이유로 `releaseSpeakerphone()` 을 `releaseSpeakerphoneAfterTail()` 로 미뤘습니다. 그 사이
   `MODE_IN_COMMUNICATION + isSpeakerphoneOn = true + 통신 장치(BUILTIN_SPEAKER)` 가 살아 있으면
   삼성 갤럭시(One UI)가 `USAGE_MEDIA` 인 `earphoneTrack` 까지 폰 스피커로 라우팅합니다.

### 1) 대기 버퍼 타임아웃·용량 확대 — `InterpreterAudioHold.kt`

- `DEFAULT_MAX_HOLD_MS` **600ms → 2_500ms(2.5초)**, `DEFAULT_MAX_HOLD_BYTES` **64KB → 240 × 1024(240KB,
  약 5초분 24kHz PCM16)**. 화자를 모르는 동안 폰 스피커 폴백이 먼저 터질 여지를 없했습니다.
- 자막(`onTranscript`)이 도착하면 2.5초를 기다리지 않고 즉시 `SPEAKER_RESOLVED` 로 flush 되므로, 정상
  발화에서는 0.7~1.5초 안에 이어폰으로 재생되고 **0.6초 만에 폰 스피커로 새는 경로가 사라졌습니다**.
  2.5초·240KB 는 '끝내 화자를 모르는' 발화(잡음·짧은 감탄사)에서만 쓰는 안전 상한입니다.
- `InterpreterAudioHoldTest`: 600ms 경계 테스트를 **2.5초 경계**로 갱신(`5_000` 기준 `7_499` 미만료 /
  `7_500` 만료, `waitMs` 2_500 → 1 → 0), 기본값 단언(2_500ms·240KB), 2초분(96KB) 대기 지속,
  240KB 바이트 상한이 시간보다 먼저 flush 하는지 테스트를 추가했습니다.

### 2) 이어폰 출력 시 무조건 스피커폰 즉시 해제 — `GeminiLiveAudioIo.kt`

- `releaseSpeakerphoneForEarphone()`: PARTNER 번역(이어폰 출력)이 시작될 때는 `speakerEchoGate` 를
  기다리지 않고 **무조건 즉시** `releaseSpeakerphone()`(`isSpeakerphoneOn = false` →
  `clearCommunicationDevice()` → `audioManager.mode = MODE_NORMAL`). 남은 `speakerTrack` 버퍼가 있으면
  `pause()` + `flush()` 로 먼저 정리하고 `speakerEchoGate.onPlaybackFlushed()` 로 마이크 차단도 해제.
- `cutSpeakerResidueForEarphone()` (신규): 같은 턴에서 2.5초 `TIMEOUT` 폴백이 먼저 폰 스피커로 나간
  뒤에도, **뒤늦게 PARTNER 가 확정되는 순간** `speakerTrack` 을 pause/flush 하고 `releaseSpeakerphone()`
  으로 이어폰 경로를 확보합니다(`onSpeakerResolved(PARTNER)` → 이 후크 → 대기 버퍼 flush 순서).
- `recoverEarphoneRoute()` (신규): `logRoutedDevice` 에서 `speaker == false` 인데
  `track.routedDevice?.type == TYPE_BUILTIN_SPEAKER` 로 잡혔으면 ① `releaseSpeakerphone()` 을 한 번 더
  강제 실행하고 ② `earphoneTrack.setPreferredDevice(earphoneOutput())` 을 재적용하며 ③ 그래도 다음
  덩어리까지 폰 스피커로 잡히면 `earphoneRouteNeedsRebuild` 로 **이어폰 트랙을 재생성**합니다(한 세션
  `MAX_EARPHONE_ROUTE_RECOVERIES = 4` 회 상한, 이어폰 장치 변경·재생 해제 때 카운터 리셋).
- 로그: `Interpreter earphone chunk cuts the remaining phone-speaker audio`,
  `Interpreter PARTNER confirmed: phone-speaker residue stopped, earphone route taken`,
  `Interpreter earphone chunk left for the phone speaker (mode=… commDevice=… speakerphone=…)`,
  `Interpreter EARPHONE route re-asserted preferred=… device=…`.

### 3) 그대로 유지한 것

- v5~v8 기능·UI/UX, `ME` → 폰 스피커 강제(통화 스피커폰 경로), 폰 내장 마이크 `VOICE_RECOGNITION`,
  출력 칩 3단계(AUTO → 모두 폰 스피커 → 모두 이어폰), `speakerEchoGate`, 13종 민감 권한 **0건**,
  `w630-v60` 브랜치 보존. CI 는 `assembleDebug` 만 돌리므로 단위 테스트는 CI 에서 실행되지 않습니다.

### v9 빌드 기록

- run [50063985437](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50063985437) **success**
  (2026-12-17T13:28:30Z 시작, build 13:28:35Z → 13:36:27Z, 7분 52초), 코드 `c2210a90`, versionCode **9**, versionName **1.0.8**.
- APK `downloads/gemini-pocket/app-debug-v9.apk`, **153,100,432 bytes (146.0 MB)**,
  SHA256 `d87696144b902e0786ff94fc3dc9698d393e6932651ae898bae160ece4bb03d0`.
- `python3 work/pocket-verify.py downloads/gemini-pocket/app-debug-v9.apk` **PASS**(기대값 9 / 1.0.8 + DEX v9 7종):
  패키지 `com.joynet.geminipocket`, versionCode 9 / versionName 1.0.8, 런처 1개(`.ui.pocket.PocketHomeActivity`),
  서명 `acd8de4a…3a6295` **MATCH**, `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개(**민감 권한 0건**), 네이티브 31개 24.7MB
  (llama·vlc 0개), 백업 제외 7/14·시크릿 prefs 4/4, v5 매니페스트 5/5(`foregroundServiceType=0xA0`)·위젯 2/2·
  Live 레이아웃 버튼 문구 7/7 유지, DEX 문자열 v5 32 + v6 10 + v7 12 + v8 11 + **v9 7종**
  (`cutSpeakerResidueForEarphone`·`recoverEarphoneRoute`·`earphoneRouteNeedsRebuild` 및 새 복구 로그 4종) 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T13:36:27Z**.
- **실기 미검증**: ① 이어폰을 낀 채 상대가 영어로 말할 때 한국어 번역이 처음 음절부터 이어폰으로만 들리는지
  ② 내가 한국어로 말할 때 번역은 그대로 폰 스피커로 가는지 ③ 화자가 늦게 잡히는 발화에서 2.5초 안쪽 지연만
  생기고 문장이 잘리거나 순서가 뒤바뀌지 않는지 ④ 낑겨 쓰는 중간에 말이 끼면(인터럽트) 남은 번역이 뒤늦게
  나오지 않는지.

## v10 (2026-12-17) — 🎧 동시통역 듣기 (영어 세미나·회의·영화를 폰 마이크로 듣고 한국어를 이어폰으로만)

성종님 요청: **"별도로 영어 세미나, 영어회의, 영어 영화등 외국어를 동시통역으로 이어폰으로 들을수 있게
했으면 좋겠어요"** (v9 로 🌐 마주보기 통역이 잘 동작함을 확인한 뒤). 마주보기 통역과 **완전히 분리된
일방향 모드**로 만들어, 기존 통역 동작(출력 칩·화자 대기 버퍼·스피커폰 경로)은 한 줄도 건드리지 않았습니다.

### 1) 새 모드의 규칙 (`ListenMode.kt`)

- **입력**: 폰 내장 마이크 고정 (`TYPE_BUILTIN_MIC` + `VOICE_RECOGNITION`). 강단·회의실 탁자·영화/TV
  스피커 소리를 하나의 마이크로 받습니다. 블루투스 SCO 는 잡지 않습니다(마이크가 이어폰으로 끌려가면
  강단 소리가 멀어지고 2.4GHz 충돌도 생깁니다).
- **출력**: 오직 이어폰 — 블루투스 A2DP·유선·USB·BLE 헤드셋을 `USAGE_MEDIA` 트랙으로 씁니다. 폰
  스피커(`speakerphone`)는 **기본으로 아예 쓰지 않습니다**. 이어폰이 없으면 아무것도 재생하지 않고
  자막만 보여 주며, 화면 상단에 "이어폰이 연결되지 않았습니다" 배너를 띄웁니다. `🔊 스피커 허용`을
  직접 켜면 그때만 폰 스피커(통화 스피커폰 경로)를 씁니다(기본 꺼짐, `AssistantPrefs.Listen.speakerAllowed`).
  결정은 순수 함수 `ListenAudioRouting.target(headsetConnected, speakerAllowed)` → `EARPHONE` /
  `SPEAKER` / `SILENT` 하나로 모아 단위 테스트로 못박았습니다.
- **지연**: 화자를 기다릴 필요가 없으므로 v8/v9 의 `InterpreterAudioHold`(최대 2.5초)를 **태우지 않습니다**.
  `GeminiLiveAudioIo.play()` 가 듣기 모드에서 가장 먼저 `playListenChunk()` 로 분기해 들어온 즉시 이어폰으로
  내보냅니다(인터프트·중지·트랙 해제는 기존 경로 그대로).
- **끊지 않는 세션**: 듣기 모드로 시작한 세션은 `activityHandling` 을 `NO_INTERRUPTION` 으로 둡니다.
  강연·영화 소리는 계속 들어오므로, 새 말이 들릴 때마다 모델의 번역을 끊으면 문장이 조각납니다. 마주보기
  통역·일반 Live 는 `START_OF_ACTIVITY_INTERRUPTS` 그대로입니다.
- **전용 프롬프트** (`ListenPrompt.instruction`): "너는 … 실시간 동시통역기다. 들리는 외국어를 즉시
  자연스러운 한국어로만 구어체 동시통역해라 / 질문에 대답·요약·인사·감탄·해설을 절대 붙이지 마라 /
  한국어나 박수·배경음만 들릴 때는 아무 말도 하지 말고 기다려라" + 숫자·고유명사 보존·지연 최소화.
  `stop_simultaneous_listen` 으로 종료.

### 2) 화면 (`ListenOverlay.kt`) — 정방향 동시통역 자막 패널

- 위: 지금 들리는 **원문(외국어)** 과 그 **한국어 통역**(24sp 굵게)을 크게. 아래: 지난 문장이 시간순으로
  쌓이며 자동 스크롤(`LazyColumn` + `animateScrollToItem`). 마주보기 통역처럼 180° 뒤집지 않습니다.
- 조작 막대: 언어 칩 6종(영어·일본어·중국어·스페인어·베트남어·태국어, `InterpreterLanguage` 공유) ·
  `🔇 자막만 보기` · `🎧 이어폰만 / 🔊 스피커 허용` · `📋 전체 복사` · `💾 보관함 저장` · `동시통역 종료`.
  뒤로 가기 = 종료. 모드가 켜진 동안 화면은 꺼지지 않고(`keepScreenOnWhile`), 카메라는 쓰지 않습니다.
- `💾 보관함 저장`: 원문+한국어 전문을 `Documents/W630_Memos/동시통역노트/동시통역_<yyyyMMdd_HHmmss>.md`
  로 남깁니다(`ListenTranscript.markdown`). 보관함 개수에 그대로 잡히고, 종료할 때 아직 저장하지 않은
  문장이 있으면 자동 저장합니다. **음성 녹음은 하지 않습니다** — 영화관·세미나장에서 남의 말을 소리째
  파일로 남기지 않습니다(마주보기 통역의 🎙 저장과 다른 점).

### 3) 들어가는 길 세 가지

1. **홈 카드** `🎧 동시통역 듣기` (통역·여행 카테고리, 18번째 모드) → `EXTRA_LISTEN` + `EXTRA_AUTO_START`
2. **Live 화면 버튼** `🎧 동시통역` (`gemini_live_listen`, 🌐 통역 옆) → 세션이 없으면 마이크 권한 확인 후 바로 시작
3. **음성** — `start_simultaneous_listen` / `stop_simultaneous_listen` 도구를 모든 세션에 선언하고,
   `autoRouterInstruction` 에 "동시통역(영어 세미나·회의·강의·영화를 이어폰으로 듣기) → start_simultaneous_listen"
   을 넣어 `🤖 말로 바로 시작` 에서 "영어 세미나", "영어 회의", "영어 영화", "동시통역" 이 바로 연결됩니다.
- 두 모드는 서로를 닫고 켜집니다(`InterpreterMode.activate` ↔ `ListenMode.activate`). 세션이 끝나거나
  화면을 닫으면 남은 자막 패널도 함께 정리됩니다(서비스 `onDestroy`·`stopLive`, 화면 `onDestroy`, 세션 `stop`).

### 4) 그대로 유지한 것

- 🌐 마주보기 통역 v5~v9 동작(출력 칩 3단계·2.5초 화자 대기·스피커폰 경로·경로 복구) 전부 그대로.
  `InterpreterPrompt`/`InterpreterMode.state`/`InterpreterOverlay` 는 손대지 않았고, 새 코드는 듣기 모드
  분기(`ListenMode.isActive()`)로만 갈라집니다.
- 13종 민감 권한 **0건**, 고정 서명키 `acd8de4a…3a6295`, `w630-v60` 브랜치 보존, v5~v9 UI/UX.
- 단위 테스트: `ListenModeTest`(출력 라우팅 4경우·자막 조립·입력만 온 턴 보류·줄 수 상한·저장 md 형식·지시문),
  `InterpreterToolsTest` 를 도구 4개(마주보기 2 + 듣기 2)로 갱신. CI 는 `assembleDebug` 만 돌리므로
  테스트는 CI 에서 실행되지 않습니다.

### v10 빌드 기록

- 1차 run [50076435889](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50076435889)
  **실패** — Kotlin 문자열 템플릿 `"… ($printedLines문장)"` 에서 `printedLines문장` 을 한 식별자로 읽은
  구문 오류 1건(`ListenMode.kt:340`). `7424aee0` 로 `${printedLines}문장` 수정.
- 최종 run [50078455996](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50078455996)
  **success** (2026-12-17T14:40:22Z 시작, build 14:40:40Z → 14:46:46Z, 6분 6초), 코드 `7424aee0`,
  versionCode **10**, versionName **1.0.9**.
- APK `downloads/gemini-pocket/app-debug-v10.apk`, **153,198,800 bytes (146.1 MB)**,
  SHA256 `925000f8f2cf3747d4b10df8135523ef2f2394b8e8e2d961c9efd1adc7042186`.
- `python3 work/pocket-verify.py downloads/gemini-pocket/app-debug-v10.apk` **PASS**(기대값 10 / 1.0.9 + DEX v10 18종):
  패키지 `com.joynet.geminipocket`, versionCode 10 / versionName 1.0.9, 런처 1개(`.ui.pocket.PocketHomeActivity`),
  서명 `acd8de4a…3a6295` **MATCH**, `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개(**민감 권한 0건**), 네이티브 31개 24.7MB
  (llama·vlc 0개), 백업 제외 7/14·시크릿 prefs 4/4, v5 매니페스트 5/5(`foregroundServiceType=0xA0`)·위젯 2/2·
  Live 레이아웃 버튼 문구 7/7 유지, DEX 문자열 v5 32 + v6 10 + v7 12 + v8 11 + v9 7 + **v10 18종**
  (`ListenMode`·`ListenOverlay`·`ListenAudioRouting`·`ListenOutput`·`ListenPrompt`·`ListenTurns`·`ListenTranscript`·
  `playListenChunk`·`Listen audio routed=`·`start_simultaneous_listen`·`stop_simultaneous_listen`·
  `18가지 AI 모드`·`동시통역 듣기`·`동시통역노트`·`자막만 보기`·`보관함 저장` 등) 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T14:46:39Z**.
- **실기 미검증(성종님 폰 필요)**: ① 영어 강연·회의를 들을 때 한국어 번역이 이어폰으로만 나오고 폰
  스피커는 조용한지 ② 이어폰을 빼면 소리가 전혀 나지 않고 배너·자막만 뜨는지 ③ 번역 지연이 마주보기
  통역보다 짧은지(대기 버퍼 없음) ④ 영어 영화에서 배경음·음악에 통역이 끼어들지 않는지 ⑤ `💾 보관함
  저장` 파일이 보관함 개수·메모 폴더에 보이고, 종료 시 자동 저장되는지 ⑥ 화면의 🌐 통역은 예전 그대로인지.

## v11 (2026-12-18) — 🎧 동시통역 듣기 실기 "전혀 안됨" 수정 (연결·무응답)

성종님 제보: **"동시통역듣기 전혀 안됨. 재확인해봐요"** / **"화면은 열림"** — v10 패널은 열리는데 한국어
통역 소리도 자막도 전혀 나오지 않았다. 🌐 마주보기 통역(v9)은 같은 폰에서 정상이었다.

### 1) 원인 — 듣기 모드에만 넣었던 `activityHandling=NO_INTERRUPTION`

`GeminiLiveProtocol.buildSetup()` 이 v10 에서 **듣기 모드로 시작한 세션에만**
`realtimeInputConfig.activityHandling` 을 `"NO_INTERRUPTION"` 으로 보냈다(마주보기 통역·일반 Live 는
`"START_OF_ACTIVITY_INTERRUPTS"`). 그 값이면 현재 Live 모델·엔드포인트가 setup 을 받아 주지 않아
세션이 살아나지 못하고, 화면(자막 패널)만 열린 채 소리·자막이 전혀 없었다. 두 모드의 setup 차이는
이 한 값뿐이었고, 마주보기 통역이 정상이었던 사실과 정확히 맞아떨어진다.

- **수정**: `activityHandling` 은 마주보기 통역으로 검증된 **`START_OF_ACTIVITY_INTERRUPTS` 하나만** 쓴다.
  "계속 들어오는 강연·영화 소리에 번역을 끊기지 않게 한다"는 동작은 프롬프트(`ListenPrompt`)가 맡는다.
- **회귀 방지**: `GeminiLiveProtocolTest` 에 듣기 세션도 `START_OF_ACTIVITY_INTERRUPTS` 인지 확인하는
  테스트를 넣고, `pocket-verify.py` 는 APK DEX 에 `NO_INTERRUPTION` 이 **없는지**까지 검사한다.

### 2) 오디오 — 듣기 모드에서 통신(VOICE_COMMUNICATION) 재생 트랙을 열지 않는다

`GeminiLiveAudioIo.startPhoneInput()` 은 세션마다 `startPlayback(USAGE_VOICE_COMMUNICATION)` 으로 통신
재생 트랙을 함께 열었다. 듣기 모드의 소리는 이어폰 트랙(`USAGE_MEDIA`, `playListenChunk`)으로만 나가는데,
통신 사용량 트랙이 같이 열리면 OS 가 통화 오디오 경로를 잡아 A2DP 이어폰 라우팅과 폰 내장 마이크
경로를 흔들 수 있다(같은 이유로 마주보기 통역도 통신 라우트를 잡지 않는다).

- **수정**: `ListenMode.isActive()` 이면 그 트랙을 만들지 않고 `Live listen input: no communication
  playback track` 로그만 남긴다. 다른 모드·일반 Live 는 예전 그대로다.

### 3) 화면 — 연결 상태 배지 + 다시 시작 (`ListenOverlay.kt`)

v10 은 패널에 상태 표시가 없어 "연결 중"과 "아무 일도 없음"을 구별할 수 없었다. 머리말 아래에 작은
배지를 넣었다.

| 배지 | 뜻 |
| --- | --- |
| `연결 중…` | 토큰 요청·WebSocket 연결·재연결 중 |
| `🟢 듣는 중` | setup 완료 — 마이크가 Gemini 로 가고 있다 |
| `연결 오류` + 사유 | 세션이 오류로 끝났다(예: 마이크 초기화 실패) |
| `세션 대기` | 아직 세션이 없다 |

- 배지 옆 한 줄 안내도 상태별로 다르다: `첫 말을 기다리는 중입니다 · 소리가 들리면 첫 문장이 나옵니다`
  (마이크·모델 모두 조용함) / `말소리는 들리는데 통역이 아직 없습니다 · 조금만 기다려 주세요`
  (입력 전사만 도착) / 연결 중 안내 / 오류 사유.
- `세션 대기`·`연결 오류` 일 때는 **[다시 시작]** 단추가 함께 뜬다. v10 은 패널이 Live 화면을 덮어
  ▶ 시작을 누를 수 없어, 세션이 없으면 나가는 길밖에 없었다.
- 상태는 `ListenMode.onLiveState(state, detail)`(화면 세션·안경 서비스가 함께 호출)와
  `ListenMode.onAudioChunk()`(모델 통역 오디오 도착 표지)로 들어온다. `ListenUiState` 에
  `phase` / `phaseDetail` / `modelSpoke` / `heardSpeech` 가 추가됐다.

### 4) 프롬프트 — 더 짧고 분명하게 (`ListenPrompt`)

"지금 들리는 외국어 말소리가 들리면 **망설이지 말고 즉시** 한국어로만 통역(첫 음절부터 번역) / 질문·대답·
요약·설명·인사·감탄·해설 금지 / 줄이지 말고 처음부터 끝까지, 이름·숫자·금액·고유명사는 그대로 /
알아듣지 못한 부분은 짐작하지 말 것 / 한국어·박수·배경음·음악만이면 조용히 기다리기 / 이 지시·이전
대화에는 말하지 말 것 / '동시통역 그만'이면 `stop_simultaneous_listen`".

### 5) 그대로 유지한 것

- 🌐 마주보기 통역 v5~v9 동작(출력 칩 3단계·2.5초 화자 대기·스피커폰 경로·경로 복구) 전부 그대로.
  듣기 모드 분기(`ListenMode.isActive()`)로만 갈라진다.
- 13종 민감 권한 **0건**, 고정 서명키 `acd8de4a…3a6295`, `w630-v60` 브랜치 보존, v5~v10 기능·UI.
- 단위 테스트: `GeminiLiveProtocolTest`(듣기 세션 activityHandling), `ListenModeTest`(v11 프롬프트 문구) 갱신.
  CI 는 `assembleDebug` 만 돌리므로 테스트는 CI 에서 실행되지 않는다.

### v11 빌드 기록

- run [50084939184](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50084939184)
  **success** (2026-12-17T15:11:01Z 시작 → 15:19:10Z, build 7분 23초), 코드 `985d4d94`,
  versionCode **11**, versionName **1.0.10**.
- APK `downloads/gemini-pocket/app-debug-v11.apk`, **153,215,188 bytes (146.1 MB)**,
  SHA256 `7a0cf299f7231c2933bac429aeea2b61651fb9a3b01c897d854b77c2ff3c58da`.
- `python3 work/pocket-verify.py downloads/gemini-pocket/app-debug-v11.apk` **PASS** (기대값 11 / 1.0.10,
  DEX 문자열 105종): 패키지 `com.joynet.geminipocket`, 런처 1개, 서명 `acd8de4a…3a6295` **MATCH**,
  `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개(**민감 권한 0건**), 네이티브 31개 24.7MB(llama·vlc 0),
  백업 제외 7/14·시크릿 prefs 4/4, v5 매니페스트 5/5·위젯 2/2·Live 레이아웃 7/7 유지,
  **`NO_INTERRUPTION` DEX 부재 OK**, v11 문자열 13종(`ListenSessionPhase`·`onLiveState`·`onAudioChunk`·
  `modelSpoke`·`heardSpeech`·`동시통역 세션`·`듣는 중`·`연결 중`·`연결 오류`·`연결 실패:`·`다시 시작`·
  `첫 말을 기다리는 중입니다`·`말소리는 들리는데 통역이 아직 없습니다`·`no communication playback track`) 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T15:18:59Z**.
- **실기 확인 필요(성종님 폰)**: ① 홈 `🎧 동시통역 듣기` 카드 → 배지가 `연결 중…` → `🟢 듣는 중` 으로
  바뀌는지 ② 영어 영상·강연에서 한국어 통역이 **이어폰으로만** 들리는지 ③ 자막이 원문+한국어로 쌓이는지
  ④ 이어폰을 빼면 소리 없이 자막만 나오는지 ⑤ 배지가 `연결 오류`로 뜬다면 그 사유 문구.

## v12 (2026-12-18) — Live 첫 턴의 자동 '오늘의 추천 레시피' 안내 제거

성종님 요청: **"오늘의 추천레시피 첫턴 안내 빼줘요"** — Live 를 시작하면 하루 한 번, 첫 턴에
`RecipeGuide` 가 오늘의 추천 레시피를 먼저 말했다. 동시통역 듣기처럼 바로 소리를 들어야 하는 모드에서도
그 턴이 끼어들었다.

### 1) 자동 발송 블록 제거 (두 곳)

| 파일 | 이전 | v12 |
| --- | --- | --- |
| `GeminiLiveDestination.onSetupComplete()` | `queued == null && 초기 프롬프트·이미지 없음 && !통역` 이면 `shouldAnnounceToday()` → `markAnnouncedToday()` → `dailyPrompt()` 전송 | 블록 삭제(주석만 남김) |
| `GeminiLiveForegroundService.onSetupComplete()` | `turns.isEmpty() && !통역 && !듣기` 이면 같은 세 함수 호출 | 블록 삭제(주석만 남김) |

- 이제 어떤 경로로 Live 를 시작해도(홈 ▶ 시작 · 모드 타일 · 동시통역 듣기 · 마주보기 통역 · 질문·
  사진으로 시작 · 안경 버튼 서비스) 세션이 스스로 레시피를 꺼내지 않는다.

### 2) 설정 화면 — 죽은 스위치를 없앴다

- `🍳 오늘의 추천 레시피 자동 안내` 스위치(`PluginSwitchRow` + `screen.autoRecipe`)를 삭제했다. 자동
  발송이 없어졌으니 스위치를 켜 두어도 아무 일이 없는 상태가 되기 때문이다.
- 그 자리에 **"🍳 오늘의 레시피는 아래 버튼을 눌렀을 때만 나옵니다. Live를 시작해도 첫 턴에 자동으로
  끼어들지 않습니다."** 한 줄을 넣고, 재료 조언 설명과 `🍳 오늘의 레시피 보기` 버튼은 그대로 두었다.
- 도움말 화면(`W630HelpDestination.kt`)의 *"설정의 '🍳 요리 안내'가 켜져 있으면 하루 한 번, Live를
  시작할 때 … 먼저 제안합니다"* 도 **"Live 를 시작해도 자동으로 먼저 제안하지 않습니다. '🍳 오늘의
  레시피 보기' 버튼을 누르면 … 알려 줍니다(v12)"** 로 고쳤다.

### 3) `RecipeGuide` 정리

- 지운 것: `autoEnabled` · `setAutoEnabled` · `lastAnnouncedDate` · `today` · `shouldAnnounceToday` ·
  `markAnnouncedToday` · `dailyPrompt` · `describeNow`(자동 안내를 설명하던 문구).
- 남긴 것: `quickPrompt()`(버튼·음성 실행) · `timeSlot()` · `season()` · `SHOPPING_RULES` ·
  `NAVIGATION_RULES`. `AssistantPrefs` 의 옛 키(`autoRecipe`·`lastAutoRecipeDate`)는 건드리지 않았다
  (읽는 곳이 없어져 무해, 저장값만 남는다).

### 4) 그대로 유지한 것

- 🍳 오늘의 레시피 **수동** 실행 — 설정의 `🍳 오늘의 레시피 보기` 버튼(`startRecipeGuide()` →
  `EXTRA_INITIAL_PROMPT`)과 Live 화면의 레시피 버튼(`RecipeGuide.quickPrompt()`).
- 요리 안내 규칙(`SHOPPING_RULES`)은 AI 비서관 지시문에 그대로 붙어, 재료를 비추고 "뭐 해 먹지"라고
  물으면 계속 추천한다.
- 민감 권한 0건·고정 서명키·v5~v11 기능 전부.

### v12 빌드 기록

첫 빌드(run 50156291212) 뒤 도움말 화면(`W630HelpDestination.kt`)에 *"하루 한 번, Live 를 시작할 때 …
먼저 제안합니다"* 는 옛 설명이 남아 있는 것을 발견해 **같은 versionCode 12 / 1.0.11 로 다시 빌드**했다
(커밋 `1919d0f1`). 최종 APK 는 아래 두 번째 run 의 것이다.

| | run | 코드 | 결과 |
| --- | --- | --- | --- |
| 1차(도움말 문구 수정 전) | [50156291212](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50156291212) | `061f83f5` | success, 20:59:29Z → 21:08:51Z (9분 14초), APK SHA256 `c7fee296…9e0569` |
| **최종(도움말 수정 포함)** | [50159093511](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50159093511) | `1919d0f1` | **success**, 21:13:46Z → 21:22:15Z (build 8분 21초) |

- APK `downloads/gemini-pocket/app-debug-v12.apk`, **153,215,188 bytes (146.1 MB)**,
  SHA256 `57d9c52cd0038802c119276bf05f2583f1dd68dba0af2b24b33b50282f1c2c50`,
  versionCode **12**, versionName **1.0.11**.
  (v10~v12 APK 크기가 모두 같은 바이트 수 — zip 정렬 여백 때문에 생기는 일로, 내용은 SHA·DEX 문자열로 구분한다.)
- `python3 work/pocket-verify.py downloads/gemini-pocket/app-debug-v12.apk` **PASS** (기대값 12 / 1.0.11):
  패키지 `com.joynet.geminipocket`, 런처 1개, 서명 `acd8de4a…3a6295` **MATCH**,
  `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개(**민감 권한 0건**), 네이티브 31개 24.7MB(llama·vlc 0),
  백업 제외 7/14·시크릿 prefs 4/4, v5 매니페스트 5/5·위젯 2/2·Live 레이아웃 7/7 유지,
  **자동 안내 잔재 부재 OK**(`오늘의 추천 레시피 자동 안내`·`Live를 시작할 때 하루 한 번`·
  `shouldAnnounceToday`·`markAnnouncedToday`·`dailyPrompt`), **수동 경로 존재 OK**(`RecipeGuide`·
  `오늘의 레시피 보기`·`오늘의 레시피는 아래 버튼을 눌렀을 때만 나옵니다`·`오늘의 레시피] 오늘(`·
  `[쇼핑·요리 모드]`). 도움말 문구 `자동으로 먼저 제안하지 않습니다` 도 DEX 에서 확인.
- 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T21:22:08Z**.
- **실기 확인 필요(성종님 폰)**: ① 동시통역 듣기를 켜면 첫 소리가 레시피가 아니라 통역인지 ② 마주보기
  통역·일반 Live 첫 턴에 레시피가 없고 인사·질문만 있는지 ③ 설정 `🍳 요리 안내`에 스위치가 없고 버튼을
  누르면 레시피가 나오는지.

## 빌드

`ci/build-w630-apk.sh` 그대로: `Build W630 debug APK` 워크플로가 `main` 푸시에서 실행되고
`android/CyanBridge/app/build/outputs/apk/debug/*.apk`를 아티팩트로 올립니다(14일 보관).
스크립트의 13종 민감 권한 금지 검사와 고정 인증서 지문 대조는 이 에디션에도 그대로 적용됩니다.
